#!/usr/bin/env bash
# Builds TDLib, Telegram's official client library, as libtdjson.so for Android (arm64-v8a and
# x86_64), following TDLib's own example/android scripts with its JSON interface.
# Usage: scripts/tdlib-android.sh [work dir]   (ANDROID_ABIS narrows the ABIs)
#   The work dir (default core/target/tdlib) receives the TDLib checkout at the pinned commit,
#   OpenSSL, the builds and android/<abi>/libtdjson.so, which the Android build packages.
# Needs: git, cmake, ninja, gperf, perl, an Android NDK (ANDROID_NDK_HOME).
set -euo pipefail

TDLIB_COMMIT=b29c8c09a51ca05c7e74b075be5a275c597a0e32   # TDLib 1.8.71
OPENSSL_VERSION=openssl-3.5.4
API=29
read -r -a ABIS <<< "${ANDROID_ABIS:-arm64-v8a x86_64}"

root="$(cd "$(dirname "$0")/.." && pwd)"
work="${1:-$root/core/target/tdlib}"
mkdir -p "$work"
work="$(cd "$work" && pwd)"
ndk="${ANDROID_NDK_HOME:?ANDROID_NDK_HOME must point to an Android NDK}"
host="$(ls "$ndk/toolchains/llvm/prebuilt" | head -1)"
toolchain="$ndk/toolchains/llvm/prebuilt/$host"

# TDLib sources at the pinned commit.
if [[ ! -d "$work/td/.git" ]]; then
    git clone --filter=blob:none https://github.com/tdlib/td.git "$work/td"
fi
git -C "$work/td" fetch --quiet --depth 1 origin "$TDLIB_COMMIT" 2>/dev/null || true
git -C "$work/td" checkout --quiet "$TDLIB_COMMIT"

# Generated sources (TL schemes, MIME tables), built once for the host.
if [[ ! -f "$work/native/.done" ]]; then
    cmake -S "$work/td/example/android" -B "$work/native" -G Ninja -DTD_ANDROID_JSON=ON -DTD_GENERATE_SOURCE_FILES=ON
    cmake --build "$work/native"
    touch "$work/native/.done"
fi

# OpenSSL, static, per ABI.
if [[ ! -d "$work/$OPENSSL_VERSION" ]]; then
    curl -sfL "https://github.com/openssl/openssl/releases/download/$OPENSSL_VERSION/$OPENSSL_VERSION.tar.gz" | tar xz -C "$work"
fi
for abi in "${ABIS[@]}"; do
    prefix="$work/openssl/$abi"
    [[ -f "$prefix/lib/libssl.a" ]] && continue
    case "$abi" in
        arm64-v8a) target=android-arm64 ;;
        x86_64) target=android-x86_64 ;;
    esac
    rm -rf "$work/openssl-build-$abi"
    cp -R "$work/$OPENSSL_VERSION" "$work/openssl-build-$abi"
    (
        cd "$work/openssl-build-$abi"
        export ANDROID_NDK_ROOT="$ndk" PATH="$toolchain/bin:$PATH"
        ./Configure "$target" -D__ANDROID_API__=$API no-shared no-tests no-ui-console no-apps no-docs --prefix="$prefix" --libdir=lib
        make -j"$(sysctl -n hw.ncpu 2>/dev/null || nproc)" build_libs
        make install_dev
    )
done

# libtdjson.so per ABI, without debug information (it is stripped anyway, and linking it takes
# far less memory). Its OpenSSL stays private (BoringSSL lives in the same process for
# Signal), and the C++ runtime is linked in: TDLib only exposes the C functions of td_json_client.h.
for abi in "${ABIS[@]}"; do
    out="$work/android/$abi"
    build="$work/build-$abi"
    mkdir -p "$out"
    cmake -S "$work/td/example/android" -B "$build" -G Ninja \
        -DCMAKE_TOOLCHAIN_FILE="$ndk/build/cmake/android.toolchain.cmake" \
        -DANDROID_ABI="$abi" -DANDROID_PLATFORM="android-$API" -DANDROID_STL=c++_static \
        -DCMAKE_BUILD_TYPE=Release -DTD_ANDROID_JSON=ON -DTD_ENABLE_PCH=ON \
        -DOPENSSL_ROOT_DIR="$work/openssl/$abi" \
        -DCMAKE_SHARED_LINKER_FLAGS="-Wl,--exclude-libs,ALL -Wl,-z,max-page-size=16384"
    cmake --build "$build" --target tdjson
    "$toolchain/bin/llvm-strip" --strip-debug --strip-unneeded "$build/td/libtdjson.so" -o "$out/libtdjson.so"
done
echo "libtdjson.so built in $work/android"
