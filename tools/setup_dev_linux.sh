#!/usr/bin/env bash
# Copyright (c) 2026-2027 zbc
# 内容：准备 Uni-RoboController Linux 开发环境（JDK17/Android SDK/C++/Python），
#       构建 Android APK 与 C++ Agent/mock，并跑基础测试。
# 用法：
#   bash tools/setup_dev_linux.sh [--check|--android|--agent|--all]
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
MODE="all"
for arg in "$@"; do
    case "$arg" in
        --check) MODE="check" ;;
        --android) MODE="android" ;;
        --agent) MODE="agent" ;;
        --all|"") MODE="all" ;;
        -h|--help)
            sed -n '2,9p' "$0"
            exit 0
            ;;
        *)
            echo "unknown argument: $arg" >&2
            exit 2
            ;;
    esac
done

SUDO=""
if [ "$(id -u)" -ne 0 ]; then
    SUDO="sudo"
fi

need_apt() {
    if ! command -v apt-get >/dev/null 2>&1; then
        echo "this script targets Debian/Ubuntu (apt-get not found)" >&2
        exit 2
    fi
}

install_apt() {
    need_apt
    $SUDO apt-get update
    $SUDO apt-get install -y openjdk-17-jdk cmake g++ libssl-dev python3 python3-venv \
        python3-pip curl unzip git
}

check_java() {
    if ! command -v java >/dev/null 2>&1; then
        return 1
    fi
    java -version 2>&1 | grep -q 'version "17' || return 1
}

ensure_java() {
    if check_java; then
        echo "[ok] JDK 17"
        return
    fi
    install_apt
    if ! check_java; then
        echo "JDK 17 not found; install openjdk-17-jdk and set JAVA_HOME" >&2
        exit 1
    fi
}

ensure_python() {
    if ! command -v python3 >/dev/null 2>&1; then
        install_apt
    fi
    cd "$ROOT"
    if [ ! -d .venv ]; then
        python3 -m venv .venv
    fi
    . .venv/bin/activate
    pip install --quiet --upgrade pip
    pip install --quiet pytest jsonschema zstandard cryptography
    echo "[ok] python venv: $ROOT/.venv"
}

ensure_android_sdk() {
    local sdk="${ANDROID_HOME:-$HOME/android-sdk}"
    local sdkmanager="$sdk/cmdline-tools/latest/bin/sdkmanager"
    if [ ! -x "$sdkmanager" ]; then
        echo "[info] installing Android commandline-tools into $sdk"
        mkdir -p "$sdk/cmdline-tools"
        local tmp
        tmp="$(mktemp -d)"
        curl -fL --retry 3 -o "$tmp/tools.zip" \
            https://dl.google.com/android/repository/commandlinetools-linux-11076708_latest.zip
        unzip -q "$tmp/tools.zip" -d "$tmp"
        mv "$tmp/cmdline-tools" "$sdk/cmdline-tools/latest"
        rm -rf "$tmp"
    fi
    export ANDROID_HOME="$sdk"
    export ANDROID_SDK_ROOT="$sdk"
    yes | "$sdkmanager" --licenses >/dev/null 2>&1 || true
    "$sdkmanager" "platforms;android-35" "build-tools;35.0.0" "platform-tools"
    echo "sdk.dir=$sdk" > "$ROOT/android/local.properties"
    chmod +x "$ROOT/android/gradlew" "$ROOT"/tools/*.sh
    echo "[ok] Android SDK: $sdk"
}

build_agent() {
    cd "$ROOT/agent"
    cmake -S . -B build -DURC_BUILD_APPS=ON -DURC_WERROR=ON -DURC_ENABLE_TEST_HOOKS=ON
    cmake --build build -j"$(nproc 2>/dev/null || echo 2)"
    ctest --test-dir build --output-on-failure
    echo "[ok] C++ agent/mock built"
}

build_android() {
    cd "$ROOT/android"
    ./gradlew :app:assembleDebug --no-daemon
    echo "[ok] APK: $ROOT/android/app/build/outputs/apk/debug/app-debug.apk"
}

run_static_cts() {
    cd "$ROOT"
    . .venv/bin/activate
    python -m pytest conformance -m static -q
    echo "[ok] static CTS"
}

case "$MODE" in
    check)
        check_java && echo "[ok] JDK 17" || echo "[missing] JDK 17"
        command -v cmake >/dev/null && echo "[ok] cmake" || echo "[missing] cmake"
        command -v g++ >/dev/null && echo "[ok] g++" || echo "[missing] g++"
        command -v python3 >/dev/null && echo "[ok] python3" || echo "[missing] python3"
        echo "ANDROID_HOME=${ANDROID_HOME:-<unset>}"
        ;;
    android)
        ensure_java
        ensure_android_sdk
        build_android
        ;;
    agent)
        ensure_java
        ensure_python
        build_agent
        run_static_cts
        ;;
    all)
        ensure_java
        ensure_android_sdk
        ensure_python
        build_agent
        build_android
        run_static_cts
        ;;
esac
