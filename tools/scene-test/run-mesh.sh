#!/bin/sh
# Builds gles-mesh-test and runs it (under xvfb-run when there is no display). Needs libegl-dev, libgles-dev and Mesa.
#   tools/scene-test/run-mesh.sh mesh.dump out.ppm
set -e
cd "$(dirname "$0")"
g++ -O2 -std=c++17 -Wall -Wextra -I. gles-mesh-test.cpp -lX11 -lEGL -lGLESv2 -o gles-mesh-test
case "$1" in /*) dump="$1" ;; *) dump="$OLDPWD/$1" ;; esac
case "$2" in /*) out="$2" ;; *) out="$OLDPWD/$2" ;; esac
if [ -z "$DISPLAY" ]; then exec xvfb-run -a -s "-screen 0 1920x1080x24" ./gles-mesh-test "$dump" "$out"; else exec ./gles-mesh-test "$dump" "$out"; fi
