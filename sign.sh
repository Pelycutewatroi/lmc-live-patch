set -eo pipefail
export PATH="$ANDROID_HOME/build-tools/35.0.0:$PATH"
printf '%s' "$SIGNER" | base64 -d > "$RUNNER_TEMP/live.p12"
apksigner sign --ks "$RUNNER_TEMP/live.p12" --ks-pass env:SIGNPASS --out private/live.apk aligned.apk
apksigner verify --verbose --print-certs private/live.apk
zipalign -c -P 16 4 private/live.apk
sha256sum private/live.apk
