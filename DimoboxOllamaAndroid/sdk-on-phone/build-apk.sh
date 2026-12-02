#!/data/data/com.termux/files/usr/bin/bash
# build-apk — сборка Android APK на телефоне без ПК и Android Studio.
# Использование: build-apk <папка_проекта> [имя_выходного.apk]
# Структура проекта:
#   AndroidManifest.xml
#   src/**           — .java файлы (с папками пакетов)
#   res/             — ресурсы (опционально)
#   assets/          — сырые файлы (опционально)
#   libs/*.jar       — сторонние библиотеки (опционально)
set -e

PROJECT="${1:?Укажи папку проекта: build-apk <папка> [имя.apk]}"
OUT_NAME="${2:-app-debug.apk}"
SDK_DIR="$HOME/android-sdk"
ANDROID_JAR="$SDK_DIR/platforms/android-33/android.jar"
KEYSTORE="$SDK_DIR/debug.keystore"
BUILD="$PROJECT/build"

[ -f "$PROJECT/AndroidManifest.xml" ] || { echo "Ошибка: нет $PROJECT/AndroidManifest.xml"; exit 1; }
[ -f "$ANDROID_JAR" ] || { echo "Ошибка: нет android.jar — запусти setup-android-sdk.sh"; exit 1; }

echo "=== Сборка $PROJECT → $OUT_NAME ==="
rm -rf "$BUILD"
mkdir -p "$BUILD/gen" "$BUILD/classes" "$BUILD/res"

# 1. Ресурсы: aapt2 compile → link (+R.java).
if [ -d "$PROJECT/res" ]; then
  echo "[1/6] aapt2 compile..."
  aapt2 compile -o "$BUILD/res/res.zip" --dir "$PROJECT/res"
else
  echo "[1/6] ресурсов нет — создаю пустой архив"
  (cd "$BUILD/res" && zip -q res.zip --filesync -r . 2>/dev/null || touch res.zip)
fi

echo "[2/6] aapt2 link..."
AAPT2_LINK_RES="$BUILD/res/res.zip"
[ -s "$AAPT2_LINK_RES" ] || AAPT2_LINK_RES=""   # пустой zip не передаём
if [ -n "$AAPT2_LINK_RES" ]; then
  aapt2 link -o "$BUILD/base.apk" -I "$ANDROID_JAR" \
    --manifest "$PROJECT/AndroidManifest.xml" \
    --java "$BUILD/gen" "$AAPT2_LINK_RES" ${PROJECT/assets/-A "$PROJECT/assets"} 2>/dev/null || \
  aapt2 link -o "$BUILD/base.apk" -I "$ANDROID_JAR" \
    --manifest "$PROJECT/AndroidManifest.xml" \
    --java "$BUILD/gen" "$AAPT2_LINK_RES"
else
  aapt2 link -o "$BUILD/base.apk" -I "$ANDROID_JAR" \
    --manifest "$PROJECT/AndroidManifest.xml" --java "$BUILD/gen"
fi

# 2. Java: javac (OpenJDK 17) с android.jar.
echo "[3/6] javac..."
SOURCES=$(find "$PROJECT/src" "$BUILD/gen" -name "*.java" 2>/dev/null || true)
LIBS=$(find "$PROJECT/libs" -name "*.jar" 2>/dev/null | tr '\n' ':' || true)
if [ -n "$SOURCES" ]; then
  javac -source 11 -target 11 -nowarn \
    -bootclasspath "$ANDROID_JAR" \
    -classpath "$ANDROID_JAR:$LIBS" \
    -d "$BUILD/classes" $SOURCES
else
  echo "  .java файлов нет — только ресурсы"
fi

# 3. DEX: d8 (или dx как запасной вариант).
echo "[4/6] d8 → classes.dex..."
CLASSES=$(find "$BUILD/classes" -name "*.class" 2>/dev/null || true)
if [ -n "$CLASSES" ]; then
  if command -v d8 >/dev/null 2>&1; then
    d8 --output "$BUILD" --lib "$ANDROID_JAR" $CLASSES $LIBS
  else
    dx --dex --output="$BUILD/classes.dex" "$BUILD/classes" $LIBS
  fi
  # Вставляем classes.dex в APK.
  (cd "$BUILD" && zip -q -j base.apk classes.dex)
fi

# 4. Выравнивание и подпись.
echo "[5/6] zipalign..."
if command -v zipalign >/dev/null 2>&1; then
  zipalign -f 4 "$BUILD/base.apk" "$BUILD/aligned.apk"
else
  cp "$BUILD/base.apk" "$BUILD/aligned.apk"
fi

echo "[6/6] apksigner..."
apksigner sign --ks "$KEYSTORE" --ks-key-alias androiddebugkey \
  --ks-pass pass:android --key-pass pass:android \
  --out "$BUILD/$OUT_NAME" "$BUILD/aligned.apk"

# 5. Копия в Загрузки телефона (видна файловым менеджерам).
if [ -d "$HOME/storage/shared/Download" ]; then
  cp "$BUILD/$OUT_NAME" "$HOME/storage/shared/Download/$OUT_NAME"
  echo "Скопировано: ~/storage/shared/Download/$OUT_NAME"
fi

echo "=== Готово: $BUILD/$OUT_NAME ==="
echo "Установка на этот телефон: открой APK из Загрузок."
echo "Установка на другое устройство: adb_install из приложения Dimobox."
