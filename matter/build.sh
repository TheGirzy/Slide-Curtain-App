#!/usr/bin/env bash
set -eo pipefail
project_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
matter_sdk_dir="${MATTER_SDK_DIR:-$PWD}"
cd "$matter_sdk_dir"
test -f scripts/build/build_examples.py
: "${ANDROID_HOME:?Set ANDROID_HOME to the build host's Android SDK}"
: "${ANDROID_NDK_HOME:?Set ANDROID_NDK_HOME to the build host's Android NDK}"
./scripts/checkout_submodules.py --platform android --shallow
python3 "$project_dir/matter/prepare.py" "$PWD"
printf "rootProject.name = 'matter-android-deps'\n" > third_party/android_deps/settings.gradle
if [ -f .environment/activate.sh ]; then
    source scripts/activate.sh
else
    source scripts/bootstrap.sh
fi
if [ ! -f "$ANDROID_HOME/platforms/android-36/android.jar" ]; then
    sdk_manager="$(find "$ANDROID_HOME" /opt -type f -path '*/bin/sdkmanager' -print -quit)"
    test -n "$sdk_manager"
    "$sdk_manager" --sdk_root="$ANDROID_HOME" "platforms;android-36"
fi
./scripts/build/build_examples.py --target android-arm64-virtual-device-app build
libs=examples/virtual-device-app/android/App/app/libs
mkdir -p "$project_dir/app/libs" "$project_dir/app/src/main/jniLibs"
cp "$libs"/*.jar "$project_dir/app/libs/"
cp -R "$libs"/jniLibs/. "$project_dir/app/src/main/jniLibs/"
if [ "${1:-}" != "--sdk-only" ]; then
    cd "$project_dir"
    bash gradlew --no-daemon :app:assembleDebug
fi
