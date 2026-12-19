set -eo pipefail
export PATH="$ANDROID_HOME/build-tools/35.0.0:$PATH"
aapt dump badging base.apk > private/badging
java -Xmx6g -jar apktool.jar d -f -o decoded base.apk
python3 inspect_apk.py
