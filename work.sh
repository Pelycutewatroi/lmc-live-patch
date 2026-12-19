set -eo pipefail
export PATH="$ANDROID_HOME/build-tools/35.0.0:$PATH"
bash test.sh
python3 assemble.py
zipalign -f -P 16 4 unsigned.apk aligned.apk
aapt dump badging aligned.apk > private/badging
grep -F "package: name='com.google.android.GoogleCameraLive18'" private/badging
grep -F "application-label:'LMC 8.4 Live'" private/badging
aapt dump xmltree aligned.apk AndroidManifest.xml >private/manifest.txt
! grep -i 'EngR18F1' private/manifest.txt || exit 3
