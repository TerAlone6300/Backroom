#!/bin/sh
# Builds vk-mesh-test and runs it (under xvfb-run when there is no display; software Vulkan: apt install mesa-vulkan-drivers libvulkan-dev). The screen must be as large as the frame.
#   tools/scene-test/run-vk-mesh.sh mesh.dump out.ppm
set -e
cd "$(dirname "$0")"
CPP=../../app/src/main/cpp
g++ -O2 -std=c++17 -Wall -Wextra -Wno-missing-field-initializers -I. -I"$CPP" vk-mesh-test.cpp "$CPP/vk_core.cpp" "$CPP/vk_mesh.cpp" -lX11 -ldl -o vk-mesh-test
case "$1" in /*) dump="$1" ;; *) dump="$OLDPWD/$1" ;; esac
case "$2" in /*) out="$2" ;; *) out="$OLDPWD/$2" ;; esac
if [ -z "$DISPLAY" ]; then exec xvfb-run -a -s "-screen 0 1920x1080x24" ./vk-mesh-test "$dump" "$out"; else exec ./vk-mesh-test "$dump" "$out"; fi
