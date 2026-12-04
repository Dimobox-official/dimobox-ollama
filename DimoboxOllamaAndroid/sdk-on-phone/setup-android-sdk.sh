#!/data/data/com.termux/files/usr/bin/bash
set -euo pipefail

echo '[1/4] Инструменты сборки'
pkg update -y
pkg install -y openjdk-21 aapt2 d8 apksigner zip curl
for tool in javac keytool aapt2 d8 apksigner zip curl; do
  command -v "$tool" >/dev/null || { echo "Не установлен $tool" >&2; exit 1; }
done

SDK_DIR="$HOME/android-sdk"
PLATFORM_DIR="$SDK_DIR/platforms/android-33"
mkdir -p "$PLATFORM_DIR" "$HOME/bin"
work=$(mktemp -d "${TMPDIR:-$HOME}/dimobox-sdk.XXXXXX")
trap 'rm -rf -- "$work"' EXIT

echo '[2/4] Android API 33'
if [[ ! -s "$PLATFORM_DIR/android.jar" ]] || ! jar tf "$PLATFORM_DIR/android.jar" >/dev/null 2>&1; then
  curl -fL --retry 2 -o "$work/android.jar" \
    'https://raw.githubusercontent.com/Sable/android-platforms/master/android-33/android.jar'
  jar tf "$work/android.jar" >/dev/null
  mv "$work/android.jar" "$PLATFORM_DIR/android.jar"
fi

echo '[3/4] Ключ подписи для тестовых APK'
if [[ ! -s "$SDK_DIR/debug.keystore" ]]; then
  keytool -genkeypair -keystore "$SDK_DIR/debug.keystore" -alias androiddebugkey \
    -storepass android -keypass android -keyalg RSA -keysize 2048 -validity 10000 \
    -dname 'CN=Android Debug,O=Dimobox'
fi
keytool -list -keystore "$SDK_DIR/debug.keystore" -storepass android -alias androiddebugkey >/dev/null

echo '[4/4] Установка build-apk'
if [[ -n "${DIMOBOX_BUILD_APK_SOURCE:-}" ]]; then
  cp "$DIMOBOX_BUILD_APK_SOURCE" "$work/build-apk"
else
  curl -fL --retry 2 -o "$work/build-apk" \
    'https://raw.githubusercontent.com/Dimobox-official/dimobox-ollama/main/DimoboxOllamaAndroid/sdk-on-phone/build-apk.sh'
fi
bash -n "$work/build-apk"
# Install into Termux's PATH for non-interactive commands from Dimobox as well.
install -m 755 "$work/build-apk" "$PREFIX/bin/build-apk"
printf 'Сборка: build-apk <папка проекта> [имя.apk]\n'
