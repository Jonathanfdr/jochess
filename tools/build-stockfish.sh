#!/usr/bin/env bash
# Builds Stockfish (GPLv3) from the official sources as Android executables.
# The binaries are packaged as lib*.so so Android extracts them into nativeLibraryDir,
# the only place from which an app may execute code.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SDK="${ANDROID_HOME:-$HOME/Android/Sdk}"
NDK="${ANDROID_NDK_HOME:-$SDK/ndk/27.3.13750724}"
TC="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin"
TAG=sf_19
SRC="$ROOT/third_party/Stockfish-$TAG"
if [ ! -d "$SRC" ]; then
  mkdir -p "$ROOT/third_party"
  curl -sSL "https://github.com/official-stockfish/Stockfish/archive/refs/tags/$TAG.tar.gz" | tar xz -C "$ROOT/third_party"
fi
export PATH="$TC:$PATH"
build() { # abi arch clang
  local work
  work="$(mktemp -d)"
  cp -r "$SRC/." "$work/"
  make -C "$work/src" -j"$(nproc)" build ARCH="$2" COMP=ndk CXX="$3" EXTRALDFLAGS="-Wl,-z,max-page-size=16384" >"$work/build.log" 2>&1 || { tail -40 "$work/build.log"; exit 1; }
  mkdir -p "$ROOT/chess-engine/src/main/jniLibs/$1"
  "$TC/llvm-strip" "$work/src/stockfish" -o "$ROOT/chess-engine/src/main/jniLibs/$1/libstockfish.so"
  cp "$work/src"/nn-*.nnue "$SRC/src/" 2>/dev/null || true
  rm -rf "$work"
}
build arm64-v8a armv8 aarch64-linux-android26-clang++
build x86_64 x86-64-sse41-popcnt x86_64-linux-android26-clang++
ls -la "$ROOT"/chess-engine/src/main/jniLibs/*/
