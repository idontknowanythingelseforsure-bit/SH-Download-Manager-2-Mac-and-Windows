#!/usr/bin/env bash
# Builds the Universal macOS release into target/dist/:
#   SHDownloadManager2-<version>-macos-universal.dmg   (Apple Silicon arm64 + Intel x86_64)
#
# Ad-hoc signed by default: without an Apple Developer ID, macOS asks before the first start
# (right-click the app -> Open). The app carries the Safari extension (tools/safari). Safari loads
# an ad-hoc signed one only with Develop -> Allow Unsigned Extensions (each time Safari starts);
# signed with a Developer ID (MDM_MACOS_IDENTITY="Developer ID Application: ..."), it is an
# ordinary extension. MDM_NOTARY_PROFILE=<name> (a `xcrun notarytool store-credentials` profile)
# also has Apple notarize the app and the .dmg.
# Needs: macOS with Xcode's command line tools (swiftc, lipo, codesign, hdiutil), rustup, pwsh.
#   tools/installer/build-macos.sh [--no-build]
set -euo pipefail
root="$(cd "$(dirname "$0")/../.." && pwd)"
dist="$root/target/dist"
version="$(sed -n 's/^version *= *"\([^"]*\)".*/\1/p' "$root/Cargo.toml" | head -1)"
[ -n "$version" ] || { echo "no version in Cargo.toml" >&2; exit 1; }
programs=(shdownloadmanager2 shdownloadmanager2-nmhost shdownloadmanager2-cli shdownloadmanager2-mcp)
# Rust's target and the processor's name in symbol archives (as macOS calls it), with ':'.
targets=(aarch64-apple-darwin:arm64 x86_64-apple-darwin:x86_64)

# Keep in sync with LSMinimumSystemVersion in Info.plist.
export MACOSX_DEPLOYMENT_TARGET=11.0

if [ "${1:-}" != "--no-build" ]; then
  for pair in "${targets[@]}"; do
    t="${pair%%:*}"
    rustup target add "$t"
    # The build machine's paths out of the programs (#25), as build-linux.sh does.
    CARGO_ENCODED_RUSTFLAGS="--remap-path-prefix=${CARGO_HOME:-$HOME/.cargo}=cargo"$'\x1f'"--remap-path-prefix=$root=mdm" \
      cargo build --release --locked --target "$t" -p mdm-app -p mdm-nmhost -p mdm-cli -p mdm-mcp
  done
fi
pwsh -NoProfile -File "$root/tools/extension/pack.ps1"
sign="${MDM_MACOS_IDENTITY:--}"
# A real identity also gets the hardened runtime (notarization needs it).
sign_opts=()
[ "$sign" = "-" ] || sign_opts=(--options runtime --timestamp)

mkdir -p "$dist"
stage="$dist/stage-macos"
rm -rf "$stage"
mkdir -p "$stage"

# The icon: every size macOS asks for, from art/shdm2.png (1024x1024).
set_dir="$stage/AppIcon.iconset"
mkdir -p "$set_dir"
for s in 16 32 128 256 512; do
  sips -z "$s" "$s" "$root/art/shdm2.png" --out "$set_dir/icon_${s}x${s}.png" >/dev/null
  d=$((s * 2))
  sips -z "$d" "$d" "$root/art/shdm2.png" --out "$set_dir/icon_${s}x${s}@2x.png" >/dev/null
done
iconutil -c icns "$set_dir" -o "$stage/AppIcon.icns"

# Crash reports: extract per-arch .dSYM archives before combining into Universal binaries.
for pair in "${targets[@]}"; do
  t="${pair%%:*}"
  arch="${pair##*:}"
  syms=()
  for p in "${programs[@]}"; do
    dsymutil "$root/target/$t/release/$p" -o "$stage/$arch/dsym/$p.dSYM"
    syms+=("$stage/$arch/dsym/$p.dSYM")
  done
  python3 "$root/tools/installer/symbols.py" "macos-$arch" "$version" "$dist" "${syms[@]}"
done

# Assemble the Universal .app bundle.
name="SHDownloadManager2-$version-macos-universal"
app="$stage/dmg/SH Download Manager 2.app"
mkdir -p "$app/Contents/MacOS" "$app/Contents/Resources"

for p in "${programs[@]}"; do
  inputs=()
  for pair in "${targets[@]}"; do
    t="${pair%%:*}"
    inputs+=("$root/target/$t/release/$p")
  done
  lipo -create "${inputs[@]}" -output "$app/Contents/MacOS/$p"
  strip -S -x "$app/Contents/MacOS/$p"
  lipo -info "$app/Contents/MacOS/$p"
done

cp -r "$root/target/extension/chromium" "$app/Contents/Resources/extension-chromium"
cp "$root/target/extension/mdm-firefox.xpi" "$root/LICENSE" "$root/ATTRIBUTION.md" "$app/Contents/Resources/"
cp "$stage/AppIcon.icns" "$app/Contents/Resources/AppIcon.icns"

cat > "$app/Contents/Info.plist" <<EOF
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
  <key>CFBundleDevelopmentRegion</key><string>en</string>
  <key>CFBundleName</key><string>SH Download Manager 2</string>
  <key>CFBundleDisplayName</key><string>SH Download Manager 2</string>
  <key>CFBundleIdentifier</key><string>io.github.anefzaoui.shdownloadmanager2</string>
  <key>CFBundleInfoDictionaryVersion</key><string>6.0</string>
  <key>CFBundleVersion</key><string>$version</string>
  <key>CFBundleShortVersionString</key><string>$version</string>
  <key>CFBundlePackageType</key><string>APPL</string>
  <key>CFBundleSignature</key><string>????</string>
  <key>CFBundleExecutable</key><string>shdownloadmanager2</string>
  <key>CFBundleIconFile</key><string>AppIcon</string>
  <key>LSApplicationCategoryType</key><string>public.app-category.utilities</string>
  <key>LSMinimumSystemVersion</key><string>11.0</string>
  <key>NSHighResolutionCapable</key><true/>
  <key>NSSupportsAutomaticGraphicsSwitching</key><true/>
  <key>NSRequiresAquaSystemAppearance</key><false/>
</dict>
</plist>
EOF
plutil -lint "$app/Contents/Info.plist"
printf 'APPL????' > "$app/Contents/PkgInfo"

# The Universal Safari extension (it carries its own copy of the Universal helper, signed for its sandbox).
"$root/tools/safari/build-appex.sh" "$app" universal "$root/target/extension/safari" \
  "$app/Contents/MacOS/shdownloadmanager2-nmhost" "$version" "$sign"

# Sign inside-out: nested binaries first, then the app bundle itself (not --deep, so the Safari
# extension keeps its own entitlements).
for p in "${programs[@]}"; do
  [ "$p" = shdownloadmanager2 ] || codesign --force ${sign_opts[@]+"${sign_opts[@]}"} --sign "$sign" "$app/Contents/MacOS/$p"
done
codesign --force ${sign_opts[@]+"${sign_opts[@]}"} --sign "$sign" "$app/Contents/MacOS/shdownloadmanager2"
codesign --force ${sign_opts[@]+"${sign_opts[@]}"} --sign "$sign" "$app"
codesign --verify --strict --deep --verbose=2 "$app"

if [ -n "${MDM_NOTARY_PROFILE:-}" ]; then
  # Apple scans a zip of the app; the ticket is stapled to the app, so it also opens offline.
  ditto -c -k --keepParent "$app" "$stage/notarize.zip"
  xcrun notarytool submit "$stage/notarize.zip" --keychain-profile "$MDM_NOTARY_PROFILE" --wait
  xcrun stapler staple "$app"
  rm -f "$stage/notarize.zip"
fi

# Retry hdiutil operations on transient CI runner "Resource busy" errors.
hdiutil_retry() {
  local what="$1" attempt
  shift
  for attempt in 1 2 3 4 5; do
    if hdiutil "$@"; then
      return 0
    fi
    [ "$attempt" = 5 ] && { echo "hdiutil $what failed 5 times" >&2; return 1; }
    echo "hdiutil $what failed (attempt $attempt of 5); retrying in $((attempt * 10))s" >&2
    sleep $((attempt * 10))
  done
}

# The disk image: the app next to a link to Applications, to drag it there.
ln -s /Applications "$stage/dmg/Applications"
rm -f "$dist/$name.dmg"
hdiutil_retry create create -srcfolder "$stage/dmg" -volname "SH Download Manager 2" \
  -fs HFS+ -format UDZO -imagekey zlib-level=9 -ov "$dist/$name.dmg"

# Verify the .app inside the mounted DMG still passes strict codesign and carries both architectures.
mount_dir="$stage/dmg-check"
mkdir -p "$mount_dir"
hdiutil_retry attach attach -nobrowse -readonly -mountpoint "$mount_dir" "$dist/$name.dmg" >/dev/null
check_ok=0
if codesign --verify --strict --deep --verbose=2 "$mount_dir/SH Download Manager 2.app"; then
  archs="$(lipo -archs "$mount_dir/SH Download Manager 2.app/Contents/MacOS/shdownloadmanager2")"
  echo "DMG app architectures: $archs"
  case " $archs " in
    *" arm64 "* ) case " $archs " in *" x86_64 "* ) check_ok=1 ;; esac ;;
  esac
fi
hdiutil_retry detach detach "$mount_dir" >/dev/null || true
[ "$check_ok" = 1 ] || { echo "error: Universal DMG verification failed" >&2; exit 1; }

if [ -n "${MDM_NOTARY_PROFILE:-}" ]; then
  codesign --force --sign "$sign" --timestamp "$dist/$name.dmg"
  xcrun notarytool submit "$dist/$name.dmg" --keychain-profile "$MDM_NOTARY_PROFILE" --wait
  xcrun stapler staple "$dist/$name.dmg"
fi

rm -rf "$stage"
(cd "$dist" && shasum -a 256 "$name.dmg" > SHA256SUMS-macos.txt)
ls -lh "$dist"
