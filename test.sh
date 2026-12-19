set -eo pipefail
javac -d unit java/{Ring,Photo}.java Test.java
ffmpeg -loglevel error -f lavfi -i testsrc2=size=320x240:rate=24 -f lavfi -i sine=frequency=800 -t 3 -c:v libx264 -g 12 -bf 0 -c:a aac clip.mp4
ffmpeg -loglevel error -ss 1.5 -i clip.mp4 -frames:v 1 still.jpg
java -ea -cp unit live.Test
python3 check_motion.py test.MP.jpg --expected clip.mp4
ffmpeg -v error -xerror -i clip.mp4 -f null -
