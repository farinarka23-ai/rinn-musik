#!/data/data/com.termux/files/usr/bin/bash
set -e

echo "== Pasang paket =="
pkg install -y openjdk-21 aapt2 unzip wget git

export JAVA_HOME=$PREFIX/lib/jvm/java-21-openjdk
export ANDROID_HOME=$HOME/android-sdk
export PATH=$JAVA_HOME/bin:$ANDROID_HOME/cmdline-tools/latest/bin:$PATH

echo "== Pasang Android cmdline-tools =="
if [ ! -d "$ANDROID_HOME/cmdline-tools/latest" ]; then
  mkdir -p "$ANDROID_HOME/cmdline-tools"
  cd "$ANDROID_HOME"
  wget -O cmdtools.zip https://dl.google.com/android/repository/commandlinetools-linux-11076708_latest.zip
  unzip -q cmdtools.zip -d cmdline-tools
  mv cmdline-tools/cmdline-tools cmdline-tools/latest
  rm cmdtools.zip
  cd - >/dev/null
fi

echo "== Lisensi + platform API 37 =="
yes | sdkmanager --licenses >/dev/null 2>&1 || true
sdkmanager "platforms;android-37" "build-tools;36.0.0" || true

echo "sdk.dir=$ANDROID_HOME" > local.properties
chmod +x gradlew

echo "== Build debug APK =="
./gradlew :app:assembleDebug --no-daemon \
  -Pandroid.aapt2FromMavenOverride=$PREFIX/bin/aapt2 \
  -Dorg.gradle.jvmargs="-Xmx2g" \
  -Pkotlin.daemon.jvmargs="-Xmx1g"

echo "== Salin APK =="
mkdir -p ~/storage/downloads
find app/build/outputs/apk -name "*.apk" -exec cp -v {} ~/storage/downloads/ \;
echo "Selesai. APK ada di folder Download."
