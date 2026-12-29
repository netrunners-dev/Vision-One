#!/usr/bin/env bash
# Builds and runs the host tests, then draws docs/images/glasses-ui.png and .gif.
# Needs uv, which fetches the pinned compiler and image library.
set -euo pipefail
cd "$(dirname "$0")/../../.."
out=firmware/build/host
mkdir -p "$out" docs/images
cxx() { uvx --from ziglang==0.17.1 python -m ziglang c++ -std=c++17 -Wall -Wextra -Werror -O1 -Ifirmware/lib/protocol/src -Ifirmware/lib/ui/src "$@"; }
cxx firmware/lib/protocol/src/*.cpp firmware/test/host/test_protocol.cpp -o "$out/protocol.exe" &
protocol=$!
cxx firmware/lib/protocol/src/*.cpp firmware/lib/ui/src/*.cpp firmware/test/host/test_ui.cpp -o "$out/ui.exe" &
ui=$!
wait $protocol && wait $ui
"$out/protocol.exe" docs/protocol-vectors.txt docs/sound-vectors.txt
"$out/ui.exe" "$out"
uvx --with pillow==13.0.0 python firmware/tools/preview.py "$out" docs/images
