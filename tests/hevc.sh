#!/usr/bin/env bash
set -eu
mkdir -p build/check
for size in 3840x2160 1920x1080; do
 for pix in yuv420p10le yuv420p; do
  "${FFMPEG:-ffmpeg}" -nostdin -loglevel error -y -f lavfi -i "color=black:s=$size:r=24,format=$pix" -frames:v 2 -c:v libx265 -preset ultrafast -x265-params pools=1:frame-threads=1:log-level=error -f hevc "build/$size-$pix.h265"
 done
done
javac -cp build/classes -d build/check tests/HevcCheck.java
java -cp build/classes:build/check studio.rinnco.frame.HevcCheck build/3840x2160-yuv420p10le.h265 build/3840x2160-yuv420p.h265 build/1920x1080-yuv420p10le.h265
for size in 1080x1080 1440x1080 1920x360 2160x2160 2880x2160 3840x720; do
 "${FFMPEG:-ffmpeg}" -nostdin -loglevel error -y -f lavfi -i "color=black:s=$size:r=30,format=yuv420p10le" -frames:v 1 -c:v libx265 -preset ultrafast -x265-params pools=1:frame-threads=1:log-level=error -f hevc "build/$size-yuv420p10le.h265"
done
javac -cp build/classes -d build/check tests/CropHevcCheck.java
java -ea -cp build/classes:build/check studio.rinnco.frame.CropHevcCheck
