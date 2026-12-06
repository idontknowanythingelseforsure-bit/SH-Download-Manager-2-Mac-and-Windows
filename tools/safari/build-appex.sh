#!/usr/bin/env bash
# Builds the Safari extension (an app extension, "appex") into a SH Download Manager 2.app:
#   tools/safari/build-appex.sh <app> <swift target|universal> <extension folder> <helper> <version> [identity]
#     <app>               the .app to put it in (Contents/PlugIns/)
#     <swift target>      universal, or arm64-apple-macos11.0 / x86_64-apple-macos11.0
#     <extension folder>  target/extension/safari (tools/extension/pack.ps1): the web extension,
#                         the same files as for the other browsers
#     <helper>            the release shdownloadmanager2-nmhost (universal or matching processor):
#                         copied in and signed to run inside the extension's sandbox (the app's
#                         own copy, which the other browsers start, must not carry that signature)
#     [identity]          codesign identity; "-" (ad hoc) when left out
# No Xcode project: the extension is one Swift file (SafariWebExtensionHandler.swift) and a plist,
# compiled with swiftc, so there is nothing to keep in step with Xcode's versions. Sign the app
# after this (the extension is sealed into it).
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
app="$1" target="$2" ext="$3" helper="$4" version="$5" identity="${6:--}"
bundle_id="io.github.anefzaoui.shdownloadmanager2.safari"
appex="$app/Contents/PlugIns/SH Download Manager 2.appex"

# A real identity: the hardened runtime and Apple's timestamp, which notarization asks for.
opts=()
[ "$identity" = "-" ] || opts=(--options runtime --timestamp)

rm -rf "$appex"
mkdir -p "$appex/Contents/MacOS" "$appex/Contents/Resources"

# -e _NSExtensionMain: an app extension starts in the system's extension host, not in main().
out_bin="$appex/Contents/MacOS/SHDownloadManager2Extension"
if [ "$target" = "universal" ]; then
  min_macos="11.0"
  tmp_arm="$(mktemp)"
  tmp_x64="$(mktemp)"
  trap 'rm -f "$tmp_arm" "$tmp_x64"' EXIT
  xcrun swiftc -O -parse-as-library -application-extension \
    -module-name SHDownloadManager2Extension -target "arm64-apple-macos$min_macos" \
    -framework SafariServices -Xlinker -e -Xlinker _NSExtensionMain \
    -o "$tmp_arm" "$here/SafariWebExtensionHandler.swift"
  xcrun swiftc -O -parse-as-library -application-extension \
    -module-name SHDownloadManager2Extension -target "x86_64-apple-macos$min_macos" \
    -framework SafariServices -Xlinker -e -Xlinker _NSExtensionMain \
    -o "$tmp_x64" "$here/SafariWebExtensionHandler.swift"
  lipo -create "$tmp_arm" "$tmp_x64" -output "$out_bin"
else
  min_macos="${target##*macos}"
  xcrun swiftc -O -parse-as-library -application-extension \
    -module-name SHDownloadManager2Extension -target "$target" \
    -framework SafariServices -Xlinker -e -Xlinker _NSExtensionMain \
    -o "$out_bin" "$here/SafariWebExtensionHandler.swift"
fi

sed -e "s|@BUNDLE_ID@|$bundle_id|" -e "s|@VERSION@|$version|" -e "s|@MIN_MACOS@|$min_macos|" \
  "$here/Info.plist.in" > "$appex/Contents/Info.plist"
cp -R "$ext/." "$appex/Contents/Resources/"
cp "$helper" "$appex/Contents/MacOS/shdownloadmanager2-nmhost"

# Inside the sandbox the extension has: the helper takes it on (com.apple.security.inherit).
codesign --force --sign "$identity" ${opts[@]+"${opts[@]}"} \
  --entitlements "$here/helper.entitlements" "$appex/Contents/MacOS/shdownloadmanager2-nmhost"
codesign --force --sign "$identity" ${opts[@]+"${opts[@]}"} \
  --entitlements "$here/extension.entitlements" "$appex"
