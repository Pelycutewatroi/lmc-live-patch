set -eo pipefail
export PATH="$ANDROID_HOME/build-tools/35.0.0:$PATH"
bash test.sh
bash module.sh
java -Xmx6g -jar apktool.jar d -r -f -o decoded base.apk
python3 patch.py
java -Xmx6g -jar apktool.jar b -j 4 decoded -o re.apk
mkdir replace
unzip -q re.apk classes.dex classes2.dex classes3.dex -d replace
python3 assemble.py
zipalign -f -P 16 4 unsigned.apk aligned.apk
aapt dump badging aligned.apk > private/badging
grep -F "package: name='com.google.android.GoogleCameraLive18'" private/badging
grep -F "application-label:'LMC 8.4 Live'" private/badging
grep -F "versionCode='64764893'" private/badging
aapt dump xmltree aligned.apk AndroidManifest.xml >private/manifest.txt
! grep -i 'EngR18F1' private/manifest.txt || exit 3
