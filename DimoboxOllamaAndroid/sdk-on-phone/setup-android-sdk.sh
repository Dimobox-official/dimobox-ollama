#!/data/data/com.termux/files/usr/bin/bash
# setup-android-sdk.sh — среда сборки Android APK прямо на телефоне (Termux).
# Запуск: curl -sL https://raw.githubusercontent.com/Dimobox-official/dimobox-ollama/main/DimoboxOllamaAndroid/sdk-on-phone/setup-android-sdk.sh | bash
# Или из приложения Dimobox: Терминал → кнопка «Android SDK (Termux)».
set -e

echo "=== Dimobox: Android SDK на телефоне ==="

# 1. Пакеты Termux: компиляторы и инструменты APK.
echo "[1/5] Устанавливаю пакеты Termux (aapt2, d8, apksigner, openjdk-17...)"
pkg update -y || true
PKGS="aapt aapt2 apksigner dx d8 ecj openjdk-17 zipalign kotlin gradle git curl"
for p in $PKGS; do
  if command -v "$p" >/dev/null 2>&1; then
    echo "  ✓ $p уже установлен"
  else
    pkg install -y "$p" 2>/dev/null && echo "  ✓ $p" || echo "  ✗ $p не найден в репозитории — пропускаю (не критично)"
  fi
done

# 2. android.jar (реальный SDK-платформенный jar для компиляции и aapt2 link).
SDK_DIR="$HOME/android-sdk"
PLATFORM_DIR="$SDK_DIR/platforms/android-33"
mkdir -p "$PLATFORM_DIR" "$SDK_DIR/build-tools" "$HOME/bin"
echo "[2/5] Скачиваю android.jar (API 33)..."
if [ ! -f "$PLATFORM_DIR/android.jar" ]; then
  curl -sL -o "$PLATFORM_DIR/android.jar" \
    "https://raw.githubusercontent.com/Sable/android-platforms/master/android-33/android.jar" \
    || curl -sL -o "$PLATFORM_DIR/android.jar" \
    "https://github.com/Sable/android-platforms/raw/master/android-33/android.jar"
fi
ls -la "$PLATFORM_DIR/android.jar"

# 3. Ключ подписи debug.
echo "[3/5] Создаю debug-ключ подписи..."
if [ ! -f "$SDK_DIR/debug.keystore" ]; then
  keytool -genkey -v -keystore "$SDK_DIR/debug.keystore" \
    -alias androiddebugkey -storepass android -keypass android \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Android Debug,O=Dimobox,C=RU" 2>/dev/null || echo "  keytool пропущен"
fi

# 4. build-apk.sh — конвейер сборки APK без Gradle.
echo "[4/5] Устанавливаю ~/bin/build-apk ..."
curl -sL -o "$HOME/bin/build-apk" \
  "https://raw.githubusercontent.com/Dimobox-official/dimobox-ollama/main/DimoboxOllamaAndroid/sdk-on-phone/build-apk.sh"
chmod +x "$HOME/bin/build-apk"

# 5. Доступ к памяти (для выкладывания APK в Загрузки).
echo "[5/5] Проверяю доступ к памяти телефона..."
[ -d "$HOME/storage/shared" ] || termux-setup-storage || true

echo ""
echo "=== Готово! ==="
echo "Сборка APK:  build-apk <папка_проекта> [имя.apk]"
echo "Проект: AndroidManifest.xml + src/**/*.java (+ res/, assets/)"
echo "Готовый APK появится в <проект>/build/ и в Загрузках телефона."
echo "Gradle тоже установлен — для больших проектов: gradle -p <проект> assembleDebug"
