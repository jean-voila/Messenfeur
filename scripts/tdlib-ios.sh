#!/usr/bin/env bash
# Build the arm64 device and simulator TDLib JSON frameworks for iOS.
set -euo pipefail

root="$(cd "$(dirname "$0")/.." && pwd)"
work="${1:-$root/core/target/tdlib}"
mkdir -p "$work"
work="$(cd "$work" && pwd)"
commit=b29c8c09a51ca05c7e74b075be5a275c597a0e32
openssl_version=openssl-3.5.4
jobs="${TDLIB_JOBS:-4}"
read -r -a sdks <<< "${TDLIB_IOS_SDKS:-iphoneos iphonesimulator}"

if [[ ! -d "$work/td/.git" ]]; then
    git clone --filter=blob:none --no-checkout https://github.com/tdlib/td.git "$work/td"
fi
if ! git -C "$work/td" cat-file -e "$commit^{commit}" 2>/dev/null; then
    git -C "$work/td" fetch --depth 1 origin "$commit"
fi
if [[ $(git -C "$work/td" rev-parse HEAD 2>/dev/null || true) != "$commit" ]]; then
    git -C "$work/td" checkout --detach --quiet "$commit"
fi
if [[ ! -f "$work/td/td/generate/auto/td/telegram/td_api.h" ]]; then
    cmake -S "$work/td" -B "$work/native-ios" -G Ninja -DTD_GENERATE_SOURCE_FILES=ON
    cmake --build "$work/native-ios" --parallel "$jobs"
fi
if [[ ! -d "$work/$openssl_version" ]]; then
    curl -fsSL "https://github.com/openssl/openssl/releases/download/$openssl_version/$openssl_version.tar.gz" | tar xz -C "$work"
fi

for sdk in "${sdks[@]}"; do
    case "$sdk" in iphoneos|iphonesimulator) ;; *) echo "Unsupported iOS SDK: $sdk" >&2; exit 2 ;; esac
    sysroot="$(xcrun --sdk "$sdk" --show-sdk-path)"
    clang="$(xcrun --sdk "$sdk" --find clang)"
    prefix="$work/openssl/$sdk-26.0"
    openssl_build="$work/openssl-build-$sdk-26.0"
    if [[ ! -f "$prefix/lib/libssl.a" ]]; then
        openssl_target=ios64-xcrun
        deployment_flag=-miphoneos-version-min=26.0
        if [[ $sdk == iphonesimulator ]]; then
            openssl_target=iossimulator-arm64-xcrun
            deployment_flag=-mios-simulator-version-min=26.0
        fi
        mkdir -p "$openssl_build"
        (
            cd "$openssl_build"
            export CC="$clang" CROSS_TOP="${sysroot%/SDKs/*}" CROSS_SDK="${sysroot##*/}" SDKROOT="$sysroot"
            "$work/$openssl_version/Configure" "$openssl_target" "$deployment_flag" no-shared no-tests no-ui-console no-apps no-docs --prefix="$prefix" --libdir=lib
            make -j"$jobs" build_libs
            make install_dev
        )
    fi
    build="$work/build-$sdk"
    cmake -S "$work/td" -B "$build" -G Ninja \
        -DCMAKE_SYSTEM_NAME=iOS -DCMAKE_OSX_SYSROOT="$sysroot" -DCMAKE_OSX_ARCHITECTURES=arm64 \
        -DCMAKE_OSX_DEPLOYMENT_TARGET=26.0 -DCMAKE_BUILD_TYPE=Release -DTD_ENABLE_PCH=ON \
        -DCMAKE_INSTALL_NAME_DIR=@rpath/tdjson.framework -DOPENSSL_ROOT_DIR="$prefix" -DOPENSSL_USE_STATIC_LIBS=TRUE \
        -DOPENSSL_INCLUDE_DIR="$prefix/include" -DOPENSSL_CRYPTO_LIBRARY="$prefix/lib/libcrypto.a" \
        -DOPENSSL_SSL_LIBRARY="$prefix/lib/libssl.a"
    cmake --build "$build" --target tdjson --parallel "$jobs"
    framework="$work/ios/$sdk/tdjson.framework"
    mkdir -p "$framework"
    cp "$build/libtdjson.dylib" "$framework/tdjson"
    xcrun install_name_tool -id @rpath/tdjson.framework/tdjson "$framework/tdjson"
    python3 - "$framework/Info.plist" "$sdk" <<'PY'
import plistlib
import sys
with open(sys.argv[1], 'wb') as stream:
    plistlib.dump({
        'CFBundleIdentifier': 'org.telegram.tdlib.tdjson', 'CFBundleExecutable': 'tdjson',
        'CFBundleName': 'TDLib', 'CFBundlePackageType': 'FMWK', 'CFBundleVersion': '1',
        'CFBundleShortVersionString': '1.8.71', 'MinimumOSVersion': '26.0',
        'CFBundleSupportedPlatforms': ['iPhoneOS' if sys.argv[2] == 'iphoneos' else 'iPhoneSimulator'],
    }, stream)
PY
    xcrun lipo -verify_arch arm64 "$framework/tdjson"
done
