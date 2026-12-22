set -eo pipefail
python3 check_preview.py
javac -d unit java/{Ring,Photo,CapturePolicy}.java Test.java
if ! command -v ffmpeg >/dev/null; then sudo apt-get update -qq && sudo apt-get install -y -qq ffmpeg; fi
ffmpeg -loglevel error -f lavfi -i testsrc2=size=320x240:rate=24 -f lavfi -i sine=frequency=800 -t 3 -c:v libx265 -tag:v hvc1 -x265-params pools=2:frame-threads=2 -g 12 -bf 0 -c:a aac clip.mp4
ffmpeg -loglevel error -ss 1.5 -i clip.mp4 -frames:v 1 still.jpg
java -ea -cp unit live.Test
python3 check_motion.py test.MP.jpg --expected clip.mp4
ffprobe -v error -select_streams v:0 -show_entries stream=codec_name -of csv=p=0 clip.mp4 | grep -Fx hevc
ffmpeg -v error -xerror -i clip.mp4 -f null -
