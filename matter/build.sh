#!/usr/bin/env bash
set -eo pipefail
git config --global --add safe.directory "$PWD"
./scripts/checkout_submodules.py --platform android --shallow
git config --global --add safe.directory "$PWD/third_party/pigweed/repo"
python3 /src/matter/prepare.py "$PWD"
printf "rootProject.name = 'matter-android-deps'\n" > third_party/android_deps/settings.gradle
source scripts/bootstrap.sh
./scripts/build/build_examples.py --target android-arm64-virtual-device-app build
libs=examples/virtual-device-app/android/App/app/libs
mkdir -p /src/app/libs /src/app/src/main/jniLibs
cp "$libs"/*.jar /src/app/libs/
cp -R "$libs"/jniLibs/. /src/app/src/main/jniLibs/
cd /src
if [ ! -f "$ANDROID_HOME/platforms/android-36/android.jar" ]; then
    sdkmanager "platforms;android-36"
fi
chmod +x gradlew
./gradlew --no-daemon :app:assembleDebug
