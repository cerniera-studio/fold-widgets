#!/usr/bin/env bash
# Google Play's rules for this app, read from the built APK itself (23 Dec 2026), so nothing merged in
# from a library or the wrong source set can slip through. Leaves play-test.apk, signed so an emulator
# will install it: with the upload key if it was there, else with a key made here and thrown away.
set -euo pipefail
APK=$(ls app/build/outputs/apk/play/release/*.apk | head -1)
BT="$(ls -d "$ANDROID_HOME"/build-tools/*/ | sort -V | tail -1)"
bad=0
fail() { echo "::error::Play gate: $*"; bad=1; }

"$BT/aapt2" dump badging "$APK" > badging.txt
"$BT/aapt2" dump xmltree "$APK" --file AndroidManifest.xml > manifest.txt
target=$(sed -n "s/^targetSdkVersion:'\([0-9]*\)'.*/\1/p" badging.txt)
[ "${target:-0}" -ge 36 ] || fail "targets API ${target:-unknown}; Play needs 36"
for p in MANAGE_EXTERNAL_STORAGE QUERY_ALL_PACKAGES BIND_ACCESSIBILITY_SERVICE CorniceProvider; do
  if grep -q "$p" manifest.txt; then fail "$p is in the manifest"; fi
done
if grep -q "accessibilityservice" manifest.txt; then fail "an accessibility service is in the manifest"; fi
if grep -q "application-debuggable" badging.txt; then fail "the build is debuggable"; fi
ls app/build/outputs/bundle/playRelease/*.aab > /dev/null || fail "no bundle was built"

if "$BT/apksigner" verify "$APK" > /dev/null 2>&1; then cp "$APK" play-test.apk; else
  keytool -genkeypair -keystore throwaway.jks -storepass throwaway -keypass throwaway -alias t -keyalg RSA -validity 2 -dname CN=test 2>/dev/null
  "$BT/zipalign" -f -p 4 "$APK" aligned.apk
  "$BT/apksigner" sign --ks throwaway.jks --ks-pass pass:throwaway --out play-test.apk aligned.apk
fi
[ "$bad" = 0 ] && echo "::notice::Play gate: API $target, none of the three refused permissions, $(du -k "$APK" | cut -f1) KB, permissions: $(sed -n "s/^uses-permission: name='\([^']*\)'.*/\1/p" badging.txt | sed 's/.*permission\.//' | paste -sd' ')"
exit $bad
