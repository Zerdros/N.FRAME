#!/usr/bin/env bash
set -eu
cd "$(dirname "$0")"
if [ ! -f build/debug.p12 ]; then ./build.sh; fi
dir=$(mktemp -d build/lab.XXXXXX)
cp -R AndroidManifest.xml build.sh res src tests "$dir/"
mkdir "$dir/build"
ln -s "$PWD/build/debug.p12" "$dir/build/debug.p12"
(
  cd "$dir"
  patch -p1 < ../../lab.patch
  ./build.sh
)
cp "$dir/N.FRAME.apk" N.FRAME-LAB.apk
