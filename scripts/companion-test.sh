#!/usr/bin/env bash
# Runs the companion's Windows tests on Linux: cross-compiled, then run under Wine. Arguments go to the tests.
# Needs (Debian/Ubuntu): sudo apt install mingw-w64 wine64 wine lld nasm; rustup target add x86_64-pc-windows-gnu
set -euo pipefail
cd "$(dirname "$0")/../companion"
for tool in x86_64-w64-mingw32-gcc wine ld.lld cargo; do
  command -v "$tool" > /dev/null || { echo "Missing $tool; see the top of $0" >&2; exit 1; }
done
# A Wine home of its own, so the tests never touch another one.
export WINEPREFIX="${WINEPREFIX:-${XDG_CACHE_HOME:-$HOME/.cache}/homedeck-wine}" WINEDEBUG=-all
mkdir -p "$WINEPREFIX"
export CARGO_TARGET_X86_64_PC_WINDOWS_GNU_RUSTFLAGS="-Clink-arg=-fuse-ld=lld" # GNU ld needs minutes and gigabytes here
export CARGO_TARGET_X86_64_PC_WINDOWS_GNU_RUNNER="env -u DISPLAY wine"
export CARGO_PROFILE_DEV_DEBUG=0
exec cargo test --locked --target x86_64-pc-windows-gnu -- "$@"
