package com.shdownloadmanager2.ui.screens

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.shdownloadmanager2.data.DownloadRepository
import java.io.ByteArrayInputStream

private val AD_HOST_KEYWORDS = listOf(
    "doubleclick.net", "googlesyndication.com", "googleadservices.com",
    "adservice.google", "adnxs.com", "taboola.com", "outbrain.com",
    "popads.net", "scorecardresearch.com", "facebook.com/tr"
)

private val QUICK_SITES = listOf(
    "YouTube" to "https://m.youtube.com",
    "Facebook" to "https://m.facebook.com",
    "Instagram" to "https://www.instagram.com",
    "Internet Archive" to "https://archive.org"
)

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun BrowserScreen(
    initialUrl: String? = null,
    adBlockEnabled: Boolean,
    onToggleAdBlock: (Boolean) -> Unit,
    onVideoDetectedDownload: (String) -> Unit,
    onDirectFileDownload: (String) -> Unit,
    onTorrentDownload: (String) -> Unit
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val startUrl = initialUrl?.takeIf { it.isNotBlank() } ?: "https://m.youtube.com"
    var addressInput by remember(startUrl) { mutableStateOf(startUrl) }
    var currentUrl by remember(startUrl) { mutableStateOf(startUrl) }
    var progress by remember { mutableIntStateOf(100) }
    var blockedCount by remember { mutableIntStateOf(0) }
    var canGoBack by remember { mutableStateOf(false) }
    var detectedMediaUrl by remember { mutableStateOf<String?>(null) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    val pageLooksPlayable = DownloadRepository.looksLikeVideoPage(currentUrl) || detectedMediaUrl != null

    fun navigateTo(raw: String) {
        val trimmed = raw.trim()
        val finalUrl = when {
            trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true) -> trimmed
            trimmed.contains('.') && !trimmed.contains(' ') -> "https://$trimmed"
            else -> "https://duckduckgo.com/?q=${trimmed.replace(' ', '+')}"
        }
        addressInput = finalUrl
        detectedMediaUrl = null
        webViewRef?.loadUrl(finalUrl)
        keyboard?.hide()
    }

    Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Address Bar + AdBlock Shield
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                IconButton(
                    onClick = { webViewRef?.goBack() },
                    enabled = canGoBack,
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(Icons.Rounded.ArrowBack, contentDescription = "Back")
                }

                OutlinedTextField(
                    value = addressInput,
                    onValueChange = { addressInput = it },
                    singleLine = true,
                    shape = RoundedCornerShape(20.dp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { navigateTo(addressInput) }),
                    trailingIcon = {
                        IconButton(onClick = { webViewRef?.reload() }) {
                            Icon(Icons.Rounded.Refresh, contentDescription = "Reload", modifier = Modifier.size(18.dp))
                        }
                    },
                    modifier = Modifier.weight(1f)
                )

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = if (adBlockEnabled) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .clickable { onToggleAdBlock(!adBlockEnabled) }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            Icons.Rounded.Shield,
                            contentDescription = "AdBlocker",
                            tint = if (adBlockEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = if (adBlockEnabled) "$blockedCount" else "Off",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            // Quick Links Row
            LazyRow(
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(QUICK_SITES) { (label, siteUrl) ->
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable { navigateTo(siteUrl) }
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(4.dp))

            if (progress in 1..99) {
                LinearProgressIndicator(
                    progress = { progress / 100f },
                    modifier = Modifier.fillMaxWidth().height(2.dp)
                )
            }

            AndroidView(
                factory = { ctx ->
                    WebView(ctx).apply {
                        CookieManager.getInstance().setAcceptCookie(true)
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.mediaPlaybackRequiresUserGesture = true
                        settings.useWideViewPort = true
                        settings.loadWithOverviewMode = true

                        webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                progress = newProgress
                            }
                        }

                        webViewClient = object : WebViewClient() {
                            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                if (!url.isNullOrBlank()) {
                                    currentUrl = url
                                    addressInput = url
                                    canGoBack = view?.canGoBack() == true
                                    if (!DownloadRepository.looksLikeVideoPage(url)) {
                                        detectedMediaUrl = null
                                    }
                                }
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                CookieManager.getInstance().flush()
                                if (!url.isNullOrBlank()) {
                                    currentUrl = url
                                    addressInput = url
                                    canGoBack = view?.canGoBack() == true
                                }
                            }

                            override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                                if (!url.isNullOrBlank()) {
                                    currentUrl = url
                                    addressInput = url
                                    canGoBack = view?.canGoBack() == true
                                }
                            }

                            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                val reqUrl = request?.url?.toString() ?: return false
                                if (reqUrl.startsWith("magnet:", ignoreCase = true) || reqUrl.endsWith(".torrent", ignoreCase = true)) {
                                    onTorrentDownload(reqUrl)
                                    return true
                                }
                                return false
                            }

                            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                                val u = request?.url?.toString() ?: return null
                                val low = u.lowercase()
                                if (adBlockEnabled && AD_HOST_KEYWORDS.any { low.contains(it) }) {
                                    blockedCount += 1
                                    return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                                }
                                if ((low.contains(".mp4") || low.contains(".m3u8")) && !low.contains("youtube.com") && !low.contains("googlevideo.com")) {
                                    detectedMediaUrl = u
                                }
                                return super.shouldInterceptRequest(view, request)
                            }
                        }

                        setDownloadListener { dlUrl, _, _, _, _ ->
                            if (dlUrl.startsWith("magnet:", true) || dlUrl.endsWith(".torrent", true)) {
                                onTorrentDownload(dlUrl)
                            } else {
                                onDirectFileDownload(dlUrl)
                            }
                        }

                        loadUrl(currentUrl)
                        webViewRef = this
                    }
                },
                modifier = Modifier.weight(1f).fillMaxWidth()
            )
        }

        // Green Floating "Video found" pill (or "Download page media")
        ExtendedFloatingActionButton(
            onClick = {
                val activeUrl = webViewRef?.url ?: currentUrl
                val target = if (DownloadRepository.looksLikeVideoPage(activeUrl)) activeUrl else (detectedMediaUrl ?: activeUrl)
                onVideoDetectedDownload(target)
            },
            containerColor = if (pageLooksPlayable) Color(0xFF22C55E) else MaterialTheme.colorScheme.primaryContainer,
            contentColor = if (pageLooksPlayable) Color(0xFF052E16) else MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp),
            icon = {
                Icon(
                    imageVector = if (pageLooksPlayable) Icons.Rounded.Movie else Icons.Rounded.Download,
                    contentDescription = null
                )
            },
            text = {
                Text(
                    text = if (pageLooksPlayable) "Video found" else "Grab video",
                    fontWeight = FontWeight.ExtraBold
                )
            }
        )
    }
}
