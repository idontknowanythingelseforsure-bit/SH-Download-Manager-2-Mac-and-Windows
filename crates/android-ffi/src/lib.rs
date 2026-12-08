#![allow(unsafe_code)]

use std::collections::HashMap;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Arc, Mutex, OnceLock};
use std::time::{Duration, Instant};

use jni::EnvUnowned;
use jni::errors::ThrowRuntimeExAndDefault;
use jni::objects::{JClass, JObject, JString};
use jni::sys::{jboolean, jint, jlong};
use mdm_engine::download::{Destination, Download, Options, Request, State};
use mdm_engine::hosts::HostLimits;
use mdm_engine::limiter::Limiter;
use mdm_engine::naming;
use mdm_engine::state::{ResumeState, state_path};
use mdm_torrent::{Config as TorrentConfig, Lookup, Phase as TorrentPhase, Source, Torrents};
use reqwest::header::{HeaderMap, HeaderName, HeaderValue};
use serde::{Deserialize, Serialize};
use tokio::runtime::Runtime;
use url::Url;

static CORE: OnceLock<Arc<AppCore>> = OnceLock::new();
static NEXT_ID: AtomicU64 = AtomicU64::new(1);
static PANIC_HOOK_INIT: std::sync::Once = std::sync::Once::new();
static LAST_PANIC: Mutex<Option<String>> = Mutex::new(None);

fn install_panic_hook() {
    PANIC_HOOK_INIT.call_once(|| {
        let prev = std::panic::take_hook();
        std::panic::set_hook(Box::new(move |info| {
            let loc = info
                .location()
                .map(|l| format!("{}:{}", l.file(), l.line()))
                .unwrap_or_else(|| "<unknown>".to_owned());
            let msg = if let Some(s) = info.payload().downcast_ref::<&'static str>() {
                (*s).to_owned()
            } else if let Some(s) = info.payload().downcast_ref::<String>() {
                s.clone()
            } else {
                "non-string panic payload".to_owned()
            };
            if let Ok(mut guard) = LAST_PANIC.lock() {
                *guard = Some(format!("Rust panic at {loc}: {msg}"));
            }
            prev(info);
        }));
    });
}

fn take_last_panic(payload: Box<dyn std::any::Any + Send>) -> String {
    if let Ok(mut guard) = LAST_PANIC.lock()
        && let Some(msg) = guard.take()
    {
        return msg;
    }
    if let Some(s) = payload.downcast_ref::<&'static str>() {
        format!("Rust panic: {s}")
    } else if let Some(s) = payload.downcast_ref::<String>() {
        format!("Rust panic: {s}")
    } else {
        "Rust panic".to_owned()
    }
}

fn android_torrent_config(data_dir: &Path) -> TorrentConfig {
    let mut cfg = TorrentConfig::new(data_dir.join("torrent_state"));
    cfg.upnp = false;
    cfg.lsd = false;
    cfg
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum ItemKind {
    Http,
    Torrent,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum ItemStatus {
    Probing,
    Downloading,
    Paused,
    Checking,
    Finished,
    Failed,
}

#[derive(Clone, Debug, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DownloadRecord {
    pub id: String,
    pub kind: ItemKind,
    pub status: ItemStatus,
    pub title: String,
    pub url: String,
    pub dest_path: String,
    pub folder_path: String,
    pub total_bytes: Option<u64>,
    pub downloaded_bytes: u64,
    pub speed_bps: u64,
    pub eta_seconds: Option<u64>,
    pub resumable: bool,
    pub connections: u32,
    pub active_connections: u32,
    pub error: Option<String>,
    pub created_at_ms: i64,
    pub torrent_hash: Option<String>,
    pub peers_live: usize,
    pub peers_seen: usize,
    pub uploaded_bytes: u64,
    #[serde(default)]
    pub headers: HashMap<String, String>,
    #[serde(default)]
    pub user_agent: Option<String>,
}

#[derive(Default, Serialize, Deserialize)]
struct PersistedStore {
    items: Vec<DownloadRecord>,
    #[serde(default)]
    global_speed_limit_bps: Option<u64>,
}

struct ActiveHttp {
    dl: Download,
    last_bytes: u64,
    last_at: Instant,
    smoothed_bps: u64,
}

struct AppState {
    records: Vec<DownloadRecord>,
    active_http: HashMap<String, ActiveHttp>,
    torrents: Option<Arc<Torrents>>,
    global_speed_limit_bps: Option<u64>,
}

struct AppCore {
    rt: Runtime,
    data_dir: PathBuf,
    global_limiter: Arc<Limiter>,
    host_limits: Arc<HostLimits>,
    state: Mutex<AppState>,
}

impl AppCore {
    fn new(data_dir: PathBuf) -> Result<Self, String> {
        std::fs::create_dir_all(&data_dir).map_err(|e| format!("create data dir: {e}"))?;
        let rt = Runtime::new().map_err(|e| format!("tokio runtime: {e}"))?;
        let store_path = data_dir.join("android_downloads.json");
        let mut store: PersistedStore = std::fs::read(&store_path)
            .ok()
            .and_then(|b| serde_json::from_slice(&b).ok())
            .unwrap_or_default();

        let mut max_num = 1u64;
        for rec in &mut store.items {
            if let Some(n) = rec
                .id
                .strip_prefix("dl-")
                .and_then(|s| s.parse::<u64>().ok())
            {
                max_num = max_num.max(n + 1);
            }
            if rec.kind == ItemKind::Http
                && matches!(rec.status, ItemStatus::Downloading | ItemStatus::Probing)
            {
                rec.status = ItemStatus::Paused;
                rec.speed_bps = 0;
                rec.active_connections = 0;
                if let Ok(saved) = ResumeState::load(&state_path(Path::new(&rec.dest_path))) {
                    rec.downloaded_bytes = saved.downloaded();
                    rec.total_bytes = Some(saved.size);
                    rec.resumable = true;
                }
            }
        }
        NEXT_ID.store(max_num, Ordering::Relaxed);

        let has_torrents = store.items.iter().any(|r| r.kind == ItemKind::Torrent);
        let torrents = if has_torrents {
            let cfg = android_torrent_config(&data_dir);
            rt.block_on(Torrents::start(cfg)).ok().map(Arc::new)
        } else {
            None
        };

        let core = AppCore {
            rt,
            data_dir,
            global_limiter: Arc::new(Limiter::new(store.global_speed_limit_bps)),
            host_limits: Arc::new(HostLimits::default()),
            state: Mutex::new(AppState {
                records: store.items,
                active_http: HashMap::new(),
                torrents,
                global_speed_limit_bps: store.global_speed_limit_bps,
            }),
        };
        let st = core.lock_state();
        core.save_locked(&st);
        drop(st);
        Ok(core)
    }

    fn lock_state(&self) -> std::sync::MutexGuard<'_, AppState> {
        self.state.lock().unwrap_or_else(|e| e.into_inner())
    }

    fn ensure_torrents(&self) -> Result<Arc<Torrents>, String> {
        if let Some(t) = self.lock_state().torrents.clone() {
            return Ok(t);
        }
        let cfg = android_torrent_config(&self.data_dir);
        let t = self
            .rt
            .block_on(Torrents::start(cfg))
            .map(Arc::new)
            .map_err(|e| e.to_string())?;
        let mut st = self.lock_state();
        if let Some(existing) = &st.torrents {
            return Ok(existing.clone());
        }
        st.torrents = Some(t.clone());
        Ok(t)
    }

    fn save_locked(&self, st: &AppState) {
        let store = PersistedStore {
            items: st.records.clone(),
            global_speed_limit_bps: st.global_speed_limit_bps,
        };
        if let Ok(json) = serde_json::to_vec_pretty(&store) {
            let _ =
                craft_atomic::atomic_write(&self.data_dir.join("android_downloads.json"), &json);
        }
    }

    fn build_options(&self, connections: u32, user_agent: Option<&str>) -> Options {
        let mut opts = Options {
            max_connections: connections.clamp(1, 32),
            global: Some(self.global_limiter.clone()),
            host_limits: Some(self.host_limits.clone()),
            ..Default::default()
        };
        if let Some(ua) = user_agent.filter(|s| !s.trim().is_empty()) {
            opts.user_agent = ua.to_owned();
        }
        opts
    }

    fn probe_url(&self, url_str: &str, headers: HashMap<String, String>) -> serde_json::Value {
        let Ok(url) = Url::parse(url_str.trim()) else {
            return serde_json::json!({ "ok": false, "error": "Invalid URL" });
        };
        let hdrs = build_headers(&headers);
        let opts = self.build_options(8, headers.get("User-Agent").map(String::as_str));
        match self.rt.block_on(mdm_engine::probe(url, hdrs, &opts)) {
            Ok(info) => serde_json::json!({
                "ok": true,
                "finalUrl": info.final_url.as_str(),
                "fileName": info.file_name,
                "size": info.size,
            }),
            Err(e) => serde_json::json!({ "ok": false, "error": e.to_string() }),
        }
    }

    fn start_http(&self, req: StartHttpReq) -> serde_json::Value {
        let Ok(url) = Url::parse(req.url.trim()) else {
            return serde_json::json!({ "ok": false, "error": "Invalid URL" });
        };
        let dest_dir = PathBuf::from(&req.dest_dir);
        if let Err(e) = std::fs::create_dir_all(&dest_dir) {
            return serde_json::json!({ "ok": false, "error": format!("Cannot create folder: {e}") });
        }

        let raw_name = req
            .file_name
            .as_deref()
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .map(naming::sanitize)
            .unwrap_or_else(|| naming::file_name(None, &url));

        let dest = naming::unique_path(&dest_dir, &raw_name);
        let title = dest
            .file_name()
            .map(|n| n.to_string_lossy().into_owned())
            .unwrap_or_else(|| raw_name.clone());

        let hdrs = build_headers(&req.headers);
        let conns = req.connections.unwrap_or(8).clamp(1, 32);
        let opts = self.build_options(conns, req.user_agent.as_deref());
        let engine_req = Request {
            url: url.clone(),
            headers: hdrs,
            dest: Destination::File(dest.clone()),
        };

        let _guard = self.rt.enter();
        let dl = Download::start(engine_req, opts);
        let id = format!("dl-{}", NEXT_ID.fetch_add(1, Ordering::Relaxed));
        let now_ms = chrono::Utc::now().timestamp_millis();

        let rec = DownloadRecord {
            id: id.clone(),
            kind: ItemKind::Http,
            status: ItemStatus::Probing,
            title,
            url: url.to_string(),
            dest_path: dest.to_string_lossy().into_owned(),
            folder_path: dest_dir.to_string_lossy().into_owned(),
            total_bytes: None,
            downloaded_bytes: 0,
            speed_bps: 0,
            eta_seconds: None,
            resumable: false,
            connections: conns,
            active_connections: 0,
            error: None,
            created_at_ms: now_ms,
            torrent_hash: None,
            peers_live: 0,
            peers_seen: 0,
            uploaded_bytes: 0,
            headers: req.headers,
            user_agent: req.user_agent,
        };

        let mut st = self.lock_state();
        st.records.insert(0, rec.clone());
        st.active_http.insert(
            id.clone(),
            ActiveHttp {
                dl,
                last_bytes: 0,
                last_at: Instant::now(),
                smoothed_bps: 0,
            },
        );
        self.save_locked(&st);

        serde_json::json!({ "ok": true, "id": id, "item": rec })
    }

    fn pause(&self, id: &str) -> serde_json::Value {
        let (kind, hash) = {
            let mut st = self.lock_state();
            if let Some(active) = st.active_http.remove(id) {
                active.dl.cancel();
                let _ = self.rt.block_on(active.dl.wait());
            }
            let Some(rec) = st.records.iter_mut().find(|r| r.id == id) else {
                return serde_json::json!({ "ok": false, "error": "Download not found" });
            };
            let hash = rec.torrent_hash.clone();
            let kind = rec.kind;
            if kind == ItemKind::Http && rec.status != ItemStatus::Finished {
                rec.status = ItemStatus::Paused;
                rec.speed_bps = 0;
                rec.active_connections = 0;
                if let Ok(saved) = ResumeState::load(&state_path(Path::new(&rec.dest_path))) {
                    rec.downloaded_bytes = saved.downloaded();
                    rec.total_bytes = Some(saved.size);
                    rec.resumable = true;
                }
                self.save_locked(&st);
            }
            (kind, hash)
        };

        if kind == ItemKind::Torrent
            && let Some(hash) = hash
            && let Ok(torrents) = self.ensure_torrents()
        {
            let _ = self.rt.block_on(torrents.pause(&hash));
            let mut st = self.lock_state();
            if let Some(rec) = st.records.iter_mut().find(|r| r.id == id) {
                rec.status = ItemStatus::Paused;
                rec.speed_bps = 0;
            }
            self.save_locked(&st);
        }

        serde_json::json!({ "ok": true })
    }

    fn resume(&self, id: &str) -> serde_json::Value {
        let rec_opt = {
            let st = self.lock_state();
            if st.active_http.contains_key(id) {
                return serde_json::json!({ "ok": true });
            }
            st.records.iter().find(|r| r.id == id).cloned()
        };
        let Some(rec) = rec_opt else {
            return serde_json::json!({ "ok": false, "error": "Download not found" });
        };

        if rec.kind == ItemKind::Torrent {
            let Some(hash) = rec.torrent_hash.as_deref() else {
                return serde_json::json!({ "ok": false, "error": "Missing torrent hash" });
            };
            let torrents = match self.ensure_torrents() {
                Ok(t) => t,
                Err(e) => return serde_json::json!({ "ok": false, "error": e }),
            };
            if let Err(e) = self.rt.block_on(torrents.resume(hash)) {
                return serde_json::json!({ "ok": false, "error": e.to_string() });
            }
            let mut st = self.lock_state();
            if let Some(item) = st.records.iter_mut().find(|r| r.id == id) {
                item.status = ItemStatus::Downloading;
                item.error = None;
            }
            self.save_locked(&st);
            return serde_json::json!({ "ok": true });
        }

        let dest = PathBuf::from(&rec.dest_path);
        let sp = state_path(&dest);
        let hdrs = build_headers(&rec.headers);
        let opts = self.build_options(rec.connections, rec.user_agent.as_deref());

        let _guard = self.rt.enter();
        let dl = if sp.is_file() {
            match Download::resume(sp, hdrs.clone(), opts.clone()) {
                Ok(d) => d,
                Err(_) => {
                    let Ok(url) = Url::parse(&rec.url) else {
                        return serde_json::json!({ "ok": false, "error": "Invalid URL" });
                    };
                    Download::start(
                        Request {
                            url,
                            headers: hdrs,
                            dest: Destination::File(dest),
                        },
                        opts,
                    )
                }
            }
        } else {
            let Ok(url) = Url::parse(&rec.url) else {
                return serde_json::json!({ "ok": false, "error": "Invalid URL" });
            };
            Download::start(
                Request {
                    url,
                    headers: hdrs,
                    dest: Destination::File(dest),
                },
                opts,
            )
        };

        let mut st = self.lock_state();
        st.active_http.insert(
            id.to_owned(),
            ActiveHttp {
                dl,
                last_bytes: rec.downloaded_bytes,
                last_at: Instant::now(),
                smoothed_bps: 0,
            },
        );
        if let Some(item) = st.records.iter_mut().find(|r| r.id == id) {
            item.status = ItemStatus::Downloading;
            item.error = None;
        }
        self.save_locked(&st);
        serde_json::json!({ "ok": true })
    }

    fn remove(&self, id: &str, delete_files: bool) -> serde_json::Value {
        let removed = {
            let mut st = self.lock_state();
            if let Some(active) = st.active_http.remove(id) {
                active.dl.cancel();
                let _ = self.rt.block_on(active.dl.wait());
            }
            let pos = st.records.iter().position(|r| r.id == id);
            let rec = pos.map(|i| st.records.remove(i));
            self.save_locked(&st);
            rec
        };

        let Some(rec) = removed else {
            return serde_json::json!({ "ok": true });
        };

        if rec.kind == ItemKind::Torrent {
            if let Some(hash) = rec.torrent_hash
                && let Ok(torrents) = self.ensure_torrents()
            {
                let _ = self.rt.block_on(torrents.remove(&hash, delete_files));
            }
        } else if delete_files {
            let dest = PathBuf::from(&rec.dest_path);
            let _ = std::fs::remove_file(&dest);
            let _ = std::fs::remove_file(naming::part_path(&dest));
            let _ = std::fs::remove_file(state_path(&dest));
        }

        serde_json::json!({ "ok": true })
    }

    fn set_global_speed_limit(&self, bps: u64) -> serde_json::Value {
        let limit = (bps > 0).then_some(bps);
        self.global_limiter.set(limit);
        let mut st = self.lock_state();
        st.global_speed_limit_bps = limit;
        if let Some(t) = &st.torrents {
            t.set_download_limit(limit);
        }
        self.save_locked(&st);
        serde_json::json!({ "ok": true })
    }

    fn set_download_connections(&self, id: &str, connections: u32) -> serde_json::Value {
        let conns = connections.clamp(1, 32);
        let mut st = self.lock_state();
        if let Some(rec) = st.records.iter_mut().find(|r| r.id == id) {
            rec.connections = conns;
            self.save_locked(&st);
            serde_json::json!({ "ok": true })
        } else {
            serde_json::json!({ "ok": false, "error": "Download not found" })
        }
    }

    fn lookup_torrent(&self, source: &str, is_file_path: bool) -> serde_json::Value {
        let torrents = match self.ensure_torrents() {
            Ok(t) => t,
            Err(e) => return serde_json::json!({ "ok": false, "error": e }),
        };
        let src = if is_file_path {
            match mdm_torrent::read_file(Path::new(source)) {
                Ok(b) => Source::File(b),
                Err(e) => return serde_json::json!({ "ok": false, "error": e.to_string() }),
            }
        } else {
            match Source::magnet(source) {
                Some(m) => m,
                None => return serde_json::json!({ "ok": false, "error": "Invalid magnet link" }),
            }
        };

        let lookup = Lookup::default();
        let meta =
            match self
                .rt
                .block_on(torrents.metadata(&src, Duration::from_secs(60), Some(&lookup)))
            {
                Ok(m) => m,
                Err(e) => return serde_json::json!({ "ok": false, "error": e.to_string() }),
            };

        let cache_dir = self.data_dir.join("torrents");
        let _ = std::fs::create_dir_all(&cache_dir);
        let torrent_path = cache_dir.join(format!("{}.torrent", meta.info_hash));
        if let Err(e) = std::fs::write(&torrent_path, &meta.torrent) {
            return serde_json::json!({ "ok": false, "error": e.to_string() });
        }

        let files: Vec<_> = meta
            .files
            .iter()
            .enumerate()
            .filter(|(_, f)| !f.padding)
            .map(|(idx, f)| {
                serde_json::json!({
                    "index": idx,
                    "path": f.path.to_string_lossy(),
                    "size": f.size,
                })
            })
            .collect();

        serde_json::json!({
            "ok": true,
            "name": meta.name,
            "infoHash": meta.info_hash,
            "totalSize": meta.total(),
            "torrentPath": torrent_path.to_string_lossy(),
            "files": files,
        })
    }

    fn add_torrent(&self, req: AddTorrentReq) -> serde_json::Value {
        let torrents = match self.ensure_torrents() {
            Ok(t) => t,
            Err(e) => return serde_json::json!({ "ok": false, "error": e }),
        };
        let bytes = match mdm_torrent::read_file(Path::new(&req.torrent_path)) {
            Ok(b) => b,
            Err(e) => return serde_json::json!({ "ok": false, "error": e.to_string() }),
        };
        let meta = match self.rt.block_on(torrents.metadata(
            &Source::File(bytes.clone()),
            Duration::from_secs(15),
            None,
        )) {
            Ok(m) => m,
            Err(e) => return serde_json::json!({ "ok": false, "error": e.to_string() }),
        };

        let dest_dir = PathBuf::from(&req.dest_dir);
        let _ = std::fs::create_dir_all(&dest_dir);
        let files_opt = if req.selected_indices.is_empty() {
            None
        } else {
            Some(req.selected_indices.clone())
        };
        let total_selected: u64 = meta
            .files
            .iter()
            .enumerate()
            .filter(|(idx, f)| {
                !f.padding
                    && (req.selected_indices.is_empty() || req.selected_indices.contains(idx))
            })
            .map(|(_, f)| f.size)
            .sum();

        let save_target = meta.folder_in(&dest_dir);
        let dest_file_or_folder = if meta.files.iter().filter(|f| !f.padding).count() == 1 {
            meta.files
                .iter()
                .find(|f| !f.padding)
                .map(|f| dest_dir.join(&f.path))
                .unwrap_or_else(|| save_target.clone())
        } else {
            save_target.clone()
        };

        let hash = match self.rt.block_on(torrents.add(
            &bytes,
            &save_target,
            files_opt,
            meta.peers,
            req.paused,
        )) {
            Ok(h) => h,
            Err(e) => return serde_json::json!({ "ok": false, "error": e.to_string() }),
        };

        let mut st = self.lock_state();
        if let Some(existing) = st
            .records
            .iter()
            .find(|r| r.torrent_hash.as_deref() == Some(hash.as_str()))
            .cloned()
        {
            return serde_json::json!({ "ok": true, "id": existing.id, "item": existing });
        }

        let id = format!("dl-{}", NEXT_ID.fetch_add(1, Ordering::Relaxed));
        let rec = DownloadRecord {
            id: id.clone(),
            kind: ItemKind::Torrent,
            status: if req.paused {
                ItemStatus::Paused
            } else {
                ItemStatus::Downloading
            },
            title: meta.name,
            url: mdm_torrent::magnet_link(&bytes)
                .unwrap_or_else(|| format!("magnet:?xt=urn:btih:{hash}")),
            dest_path: dest_file_or_folder.to_string_lossy().into_owned(),
            folder_path: save_target.to_string_lossy().into_owned(),
            total_bytes: Some(total_selected),
            downloaded_bytes: 0,
            speed_bps: 0,
            eta_seconds: None,
            resumable: true,
            connections: 0,
            active_connections: 0,
            error: None,
            created_at_ms: chrono::Utc::now().timestamp_millis(),
            torrent_hash: Some(hash),
            peers_live: 0,
            peers_seen: 0,
            uploaded_bytes: 0,
            headers: HashMap::new(),
            user_agent: None,
        };
        st.records.insert(0, rec.clone());
        self.save_locked(&st);
        serde_json::json!({ "ok": true, "id": id, "item": rec })
    }

    fn torrent_details(&self, hash: &str) -> serde_json::Value {
        let Ok(torrents) = self.ensure_torrents() else {
            return serde_json::json!({ "ok": false, "error": "Torrent session not running" });
        };
        let peers: Vec<_> = torrents
            .peers(hash)
            .into_iter()
            .take(50)
            .map(|p| {
                serde_json::json!({
                    "addr": p.addr,
                    "client": p.client,
                    "fetched": p.fetched,
                    "uploaded": p.uploaded,
                    "kind": p.kind,
                })
            })
            .collect();
        let stats = torrents.stats(hash).ok();
        let files = torrents
            .files(hash)
            .map(|(entries, only, _)| {
                entries
                    .into_iter()
                    .enumerate()
                    .filter(|(_, f)| !f.padding)
                    .map(|(idx, f)| {
                        let done = stats
                            .as_ref()
                            .and_then(|s| s.file_done.get(idx).copied())
                            .unwrap_or(0);
                        let selected = only.as_ref().is_none_or(|o| o.contains(&idx));
                        serde_json::json!({
                            "index": idx,
                            "path": f.path.to_string_lossy(),
                            "size": f.size,
                            "done": done,
                            "selected": selected,
                        })
                    })
                    .collect::<Vec<_>>()
            })
            .unwrap_or_default();
        let trackers = torrents.trackers(hash);
        serde_json::json!({
            "ok": true,
            "peers": peers,
            "files": files,
            "trackers": trackers,
        })
    }

    fn snapshot(&self) -> serde_json::Value {
        let mut st = self.lock_state();
        let mut finished_ids = Vec::new();
        let mut changed = false;

        {
            let AppState {
                records,
                active_http,
                torrents,
                ..
            } = &mut *st;

            for rec in records.iter_mut() {
                match rec.kind {
                    ItemKind::Http => {
                        if let Some(active) = active_http.get_mut(&rec.id) {
                            let snap = active.dl.snapshot();
                            let now = Instant::now();
                            let dt = now.duration_since(active.last_at).as_secs_f64();
                            if dt >= 0.4 {
                                let delta = snap.downloaded.saturating_sub(active.last_bytes);
                                let inst = (delta as f64 / dt) as u64;
                                active.smoothed_bps = if active.smoothed_bps == 0 {
                                    inst
                                } else {
                                    (active.smoothed_bps * 3 + inst) / 4
                                };
                                active.last_bytes = snap.downloaded;
                                active.last_at = now;
                            }
                            rec.downloaded_bytes = snap.downloaded;
                            if snap.size.is_some() {
                                rec.total_bytes = snap.size;
                            }
                            if let Some(r) = snap.resumable {
                                rec.resumable = r;
                            }
                            if let Some(f) = &snap.file {
                                rec.dest_path = f.to_string_lossy().into_owned();
                                if let Some(name) = f.file_name() {
                                    rec.title = name.to_string_lossy().into_owned();
                                }
                            }
                            rec.active_connections =
                                snap.connections
                                    .iter()
                                    .filter(|c| {
                                        matches!(
                                            c.status,
                                            mdm_engine::download::ConnStatus::Receiving
                                                | mdm_engine::download::ConnStatus::Connecting
                                        )
                                    })
                                    .count() as u32;

                            match snap.state {
                                State::Probing => {
                                    rec.status = ItemStatus::Probing;
                                    rec.speed_bps = 0;
                                    rec.eta_seconds = None;
                                }
                                State::Downloading | State::Verifying | State::Completing => {
                                    rec.status = ItemStatus::Downloading;
                                    rec.speed_bps = active.smoothed_bps;
                                    rec.eta_seconds = rec.total_bytes.and_then(|tot| {
                                        (rec.speed_bps > 0 && tot > rec.downloaded_bytes)
                                            .then_some((tot - rec.downloaded_bytes) / rec.speed_bps)
                                    });
                                }
                                State::Done => {
                                    rec.status = ItemStatus::Finished;
                                    rec.speed_bps = 0;
                                    rec.eta_seconds = Some(0);
                                    rec.active_connections = 0;
                                    if let Some(tot) = rec.total_bytes {
                                        rec.downloaded_bytes = tot;
                                    }
                                    finished_ids.push(rec.id.clone());
                                    changed = true;
                                }
                                State::Failed => {
                                    rec.status = ItemStatus::Failed;
                                    rec.speed_bps = 0;
                                    rec.eta_seconds = None;
                                    rec.active_connections = 0;
                                    rec.error = snap.error.clone();
                                    finished_ids.push(rec.id.clone());
                                    changed = true;
                                }
                                State::Cancelled => {
                                    rec.status = ItemStatus::Paused;
                                    rec.speed_bps = 0;
                                    rec.eta_seconds = None;
                                    rec.active_connections = 0;
                                    finished_ids.push(rec.id.clone());
                                    changed = true;
                                }
                            }
                        }
                    }
                    ItemKind::Torrent => {
                        if let (Some(t), Some(hash)) =
                            (torrents.as_ref(), rec.torrent_hash.as_deref())
                            && let Ok(Ok(ts)) =
                                std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
                                    t.stats(hash)
                                }))
                        {
                            rec.downloaded_bytes = ts.done;
                            rec.total_bytes = Some(ts.total);
                            rec.uploaded_bytes = ts.uploaded;
                            rec.peers_live = ts.peers_live;
                            rec.peers_seen = ts.peers_seen;
                            rec.active_connections = ts.peers_live as u32;
                            rec.speed_bps = ts.down_speed.max(0.0) as u64;
                            rec.eta_seconds = (rec.speed_bps > 0 && ts.total > ts.done)
                                .then_some((ts.total - ts.done) / rec.speed_bps);
                            rec.error = ts.error;
                            let new_status = match ts.phase {
                                TorrentPhase::Checking => ItemStatus::Checking,
                                TorrentPhase::Downloading => ItemStatus::Downloading,
                                TorrentPhase::Finished => ItemStatus::Finished,
                                TorrentPhase::Paused => ItemStatus::Paused,
                                TorrentPhase::Error => ItemStatus::Failed,
                            };
                            if rec.status != new_status {
                                rec.status = new_status;
                                changed = true;
                            }
                        }
                    }
                }
            }
        }

        for id in finished_ids {
            st.active_http.remove(&id);
        }
        if changed {
            self.save_locked(&st);
        }

        serde_json::json!({
            "ok": true,
            "globalSpeedLimitBps": st.global_speed_limit_bps,
            "items": st.records,
        })
    }
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct StartHttpReq {
    url: String,
    dest_dir: String,
    file_name: Option<String>,
    connections: Option<u32>,
    #[serde(default)]
    headers: HashMap<String, String>,
    user_agent: Option<String>,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct AddTorrentReq {
    torrent_path: String,
    dest_dir: String,
    #[serde(default)]
    selected_indices: Vec<usize>,
    #[serde(default)]
    paused: bool,
}

fn build_headers(map: &HashMap<String, String>) -> HeaderMap {
    let mut out = HeaderMap::new();
    for (k, v) in map {
        if let (Ok(name), Ok(val)) = (
            HeaderName::from_bytes(k.as_bytes()),
            HeaderValue::from_str(v),
        ) {
            out.insert(name, val);
        }
    }
    out
}

fn core() -> Result<&'static Arc<AppCore>, String> {
    CORE.get()
        .ok_or_else(|| "NativeBridge not initialized".to_owned())
}

fn err_json(msg: impl std::fmt::Display) -> String {
    serde_json::json!({ "ok": false, "error": msg.to_string() }).to_string()
}

fn with_core_json<'local>(
    env: &mut jni::Env<'local>,
    f: impl FnOnce(&AppCore) -> serde_json::Value,
) -> jni::errors::Result<JString<'local>> {
    install_panic_hook();
    let out = match core() {
        Ok(c) => match std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| f(c))) {
            Ok(val) => val.to_string(),
            Err(payload) => err_json(take_last_panic(payload)),
        },
        Err(e) => err_json(e),
    };
    JString::from_str(env, out)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_shdownloadmanager2_native_NativeBridge_nativeInit<'caller>(
    mut unowned_env: EnvUnowned<'caller>,
    _class: JClass<'caller>,
    context: JObject<'caller>,
    data_dir: JString<'caller>,
) -> JString<'caller> {
    install_panic_hook();
    unowned_env
        .with_env(|env| -> jni::errors::Result<JString<'caller>> {
            #[cfg(target_os = "android")]
            rustls_platform_verifier::android::init_with_env(env, context)?;
            #[cfg(not(target_os = "android"))]
            let _ = context;

            let dir = data_dir.try_to_string(env)?;
            let out = if CORE.get().is_some() {
                serde_json::json!({ "ok": true }).to_string()
            } else {
                match std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
                    AppCore::new(PathBuf::from(dir))
                })) {
                    Ok(Ok(c)) => {
                        let _ = CORE.set(Arc::new(c));
                        serde_json::json!({ "ok": true }).to_string()
                    }
                    Ok(Err(e)) => err_json(e),
                    Err(payload) => err_json(take_last_panic(payload)),
                }
            };
            JString::from_str(env, out)
        })
        .resolve::<ThrowRuntimeExAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_shdownloadmanager2_native_NativeBridge_nativeProbeUrl<'caller>(
    mut unowned_env: EnvUnowned<'caller>,
    _class: JClass<'caller>,
    url: JString<'caller>,
    headers_json: JString<'caller>,
) -> JString<'caller> {
    unowned_env
        .with_env(|env| {
            let url = url.try_to_string(env)?;
            let hdr_str = headers_json.try_to_string(env)?;
            let hdrs: HashMap<String, String> = serde_json::from_str(&hdr_str).unwrap_or_default();
            with_core_json(env, |c| c.probe_url(&url, hdrs))
        })
        .resolve::<ThrowRuntimeExAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_shdownloadmanager2_native_NativeBridge_nativeStartDownload<
    'caller,
>(
    mut unowned_env: EnvUnowned<'caller>,
    _class: JClass<'caller>,
    req_json: JString<'caller>,
) -> JString<'caller> {
    unowned_env
        .with_env(|env| {
            let raw = req_json.try_to_string(env)?;
            with_core_json(env, |c| match serde_json::from_str::<StartHttpReq>(&raw) {
                Ok(req) => c.start_http(req),
                Err(e) => serde_json::json!({ "ok": false, "error": e.to_string() }),
            })
        })
        .resolve::<ThrowRuntimeExAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_shdownloadmanager2_native_NativeBridge_nativePauseDownload<
    'caller,
>(
    mut unowned_env: EnvUnowned<'caller>,
    _class: JClass<'caller>,
    id: JString<'caller>,
) -> JString<'caller> {
    unowned_env
        .with_env(|env| {
            let id = id.try_to_string(env)?;
            with_core_json(env, |c| c.pause(&id))
        })
        .resolve::<ThrowRuntimeExAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_shdownloadmanager2_native_NativeBridge_nativeResumeDownload<
    'caller,
>(
    mut unowned_env: EnvUnowned<'caller>,
    _class: JClass<'caller>,
    id: JString<'caller>,
) -> JString<'caller> {
    unowned_env
        .with_env(|env| {
            let id = id.try_to_string(env)?;
            with_core_json(env, |c| c.resume(&id))
        })
        .resolve::<ThrowRuntimeExAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_shdownloadmanager2_native_NativeBridge_nativeRemoveDownload<
    'caller,
>(
    mut unowned_env: EnvUnowned<'caller>,
    _class: JClass<'caller>,
    id: JString<'caller>,
    delete_files: jboolean,
) -> JString<'caller> {
    unowned_env
        .with_env(|env| {
            let id = id.try_to_string(env)?;
            with_core_json(env, |c| c.remove(&id, delete_files))
        })
        .resolve::<ThrowRuntimeExAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_shdownloadmanager2_native_NativeBridge_nativeSetGlobalSpeedLimit<
    'caller,
>(
    mut unowned_env: EnvUnowned<'caller>,
    _class: JClass<'caller>,
    bytes_per_sec: jlong,
) -> JString<'caller> {
    unowned_env
        .with_env(|env| {
            let bps = bytes_per_sec.max(0) as u64;
            with_core_json(env, |c| c.set_global_speed_limit(bps))
        })
        .resolve::<ThrowRuntimeExAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_shdownloadmanager2_native_NativeBridge_nativeSetDownloadConnections<
    'caller,
>(
    mut unowned_env: EnvUnowned<'caller>,
    _class: JClass<'caller>,
    id: JString<'caller>,
    connections: jint,
) -> JString<'caller> {
    unowned_env
        .with_env(|env| {
            let id = id.try_to_string(env)?;
            let conns = connections.max(1) as u32;
            with_core_json(env, |c| c.set_download_connections(&id, conns))
        })
        .resolve::<ThrowRuntimeExAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_shdownloadmanager2_native_NativeBridge_nativeLookupTorrent<
    'caller,
>(
    mut unowned_env: EnvUnowned<'caller>,
    _class: JClass<'caller>,
    source: JString<'caller>,
    is_file_path: jboolean,
) -> JString<'caller> {
    unowned_env
        .with_env(|env| {
            let src = source.try_to_string(env)?;
            with_core_json(env, |c| c.lookup_torrent(&src, is_file_path))
        })
        .resolve::<ThrowRuntimeExAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_shdownloadmanager2_native_NativeBridge_nativeAddTorrent<'caller>(
    mut unowned_env: EnvUnowned<'caller>,
    _class: JClass<'caller>,
    req_json: JString<'caller>,
) -> JString<'caller> {
    unowned_env
        .with_env(|env| {
            let raw = req_json.try_to_string(env)?;
            with_core_json(env, |c| match serde_json::from_str::<AddTorrentReq>(&raw) {
                Ok(req) => c.add_torrent(req),
                Err(e) => serde_json::json!({ "ok": false, "error": e.to_string() }),
            })
        })
        .resolve::<ThrowRuntimeExAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_shdownloadmanager2_native_NativeBridge_nativeGetTorrentDetails<
    'caller,
>(
    mut unowned_env: EnvUnowned<'caller>,
    _class: JClass<'caller>,
    hash: JString<'caller>,
) -> JString<'caller> {
    unowned_env
        .with_env(|env| {
            let h = hash.try_to_string(env)?;
            with_core_json(env, |c| c.torrent_details(&h))
        })
        .resolve::<ThrowRuntimeExAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_shdownloadmanager2_native_NativeBridge_nativeGetSnapshot<
    'caller,
>(
    mut unowned_env: EnvUnowned<'caller>,
    _class: JClass<'caller>,
) -> JString<'caller> {
    unowned_env
        .with_env(|env| with_core_json(env, |c| c.snapshot()))
        .resolve::<ThrowRuntimeExAndDefault>()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn core_persists_and_initializes_cleanly() {
        let dir = tempfile::tempdir().unwrap();
        let core = AppCore::new(dir.path().to_path_buf()).unwrap();
        let snap = core.snapshot();
        assert_eq!(snap["ok"], serde_json::Value::Bool(true));
        assert!(dir.path().join("android_downloads.json").is_file());
    }

    #[test]
    fn snapshot_serializes_items_array_and_recovers_after_unwind() {
        install_panic_hook();
        let dir = tempfile::tempdir().unwrap();
        let core = AppCore::new(dir.path().to_path_buf()).unwrap();
        {
            let mut st = core.lock_state();
            st.records.push(DownloadRecord {
                id: "dl-99".to_owned(),
                kind: ItemKind::Torrent,
                status: ItemStatus::Downloading,
                title: "Ubuntu ISO".to_owned(),
                url: "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567".to_owned(),
                dest_path: "/tmp/ubuntu".to_owned(),
                folder_path: "/tmp".to_owned(),
                total_bytes: Some(1_048_576),
                downloaded_bytes: 524_288,
                speed_bps: 1024,
                eta_seconds: Some(512),
                resumable: true,
                connections: 4,
                active_connections: 2,
                error: None,
                created_at_ms: 1_700_000_000_000,
                torrent_hash: Some("0123456789abcdef0123456789abcdef01234567".to_owned()),
                peers_live: 2,
                peers_seen: 5,
                uploaded_bytes: 0,
                headers: HashMap::new(),
                user_agent: None,
            });
        }
        let snap = core.snapshot();
        assert_eq!(snap["ok"], serde_json::Value::Bool(true));
        assert_eq!(snap["items"][0]["id"], "dl-99");
        assert_eq!(snap["items"][0]["kind"], "torrent");

        let res = std::panic::catch_unwind(|| -> serde_json::Value {
            panic!("boom {}", 42);
        });
        let err_msg = take_last_panic(res.unwrap_err());
        assert!(err_msg.contains("boom 42"), "got {err_msg}");
    }
}
