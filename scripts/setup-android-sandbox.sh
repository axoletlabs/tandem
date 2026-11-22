#!/usr/bin/env bash
set -euo pipefail
sdk_root="${ANDROID_HOME:-$HOME/android-sdk}"
mkdir -p "$sdk_root/cmdline-tools"
if [ ! -x "$sdk_root/cmdline-tools/latest/bin/sdkmanager" ]; then
  curl --fail --location --retry 3 https://dl.google.com/android/repository/commandlinetools-linux-13114758_latest.zip -o /tmp/watchparty-cmdline.zip
  unzip -q /tmp/watchparty-cmdline.zip -d "$sdk_root/cmdline-tools"
  mv "$sdk_root/cmdline-tools/cmdline-tools" "$sdk_root/cmdline-tools/latest"
fi
export ANDROID_HOME="$sdk_root"
export ANDROID_SDK_ROOT="$sdk_root"
sdkmanager="$sdk_root/cmdline-tools/latest/bin/sdkmanager"
yes | "$sdkmanager" --licenses >/dev/null || true
"$sdkmanager" --install 'platform-tools' 'platforms;android-36' 'build-tools;36.0.0'
if [ "${1:-}" = "--emulator" ]; then
  "$sdkmanager" --install 'emulator' 'system-images;android-35;google_apis;x86_64'
  echo no | "$sdk_root/cmdline-tools/latest/bin/avdmanager" create avd --force --name watchparty --package 'system-images;android-35;google_apis;x86_64' --device pixel_6
fi
