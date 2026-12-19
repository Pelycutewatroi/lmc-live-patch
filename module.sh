set -eo pipefail
android="$ANDROID_HOME/platforms/android-35/android.jar"
mkdir -p classes extra
javac -source 8 -target 8 -bootclasspath "$android" -d classes java/*.java
d8 --min-api 29 --lib "$android" --output extra classes/live/*.class
