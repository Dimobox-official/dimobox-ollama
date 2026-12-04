#!/data/data/com.termux/files/usr/bin/bash
# Build a lightweight Java Android project on-device.
set -euo pipefail

fail() { printf '%s\n' "$*" >&2; exit 1; }
[[ $# -ge 1 ]] || fail 'Использование: build-apk <папка проекта> [имя.apk]'
PROJECT=$(cd -- "$1" && pwd -P) || fail "Папка проекта не найдена: $1"
OUT_NAME=${2:-app-debug.apk}
[[ "$OUT_NAME" == *.apk && "$OUT_NAME" != */* && "$OUT_NAME" != *\\* ]] ||
  fail 'Второй аргумент должен быть именем файла .apk, без пути.'
SDK_DIR="${ANDROID_HOME:-$HOME/android-sdk}"
ANDROID_JAR="${DIMOBOX_ANDROID_JAR:-$SDK_DIR/platforms/android-33/android.jar}"
KEYSTORE="$HOME/android-sdk/debug.keystore"
[[ -f "$PROJECT/AndroidManifest.xml" ]] || fail 'Ожидается простой проект Java: AndroidManifest.xml и src/. Для Gradle/Kotlin используйте gradlew assembleDebug.'
[[ -s "$ANDROID_JAR" ]] || fail 'Нет android.jar. Установите Android SDK из терминала Dimobox.'
[[ -f "$KEYSTORE" ]] || fail 'Нет debug.keystore. Повторите настройку Android SDK.'
for tool in aapt2 javac d8 apksigner zip; do
  command -v "$tool" >/dev/null || fail "Нет $tool. Повторите настройку Android SDK."
done
BUILD=$(mktemp -d "${TMPDIR:-$HOME}/dimobox-apk.XXXXXX")
trap 'rm -rf -- "$BUILD"' EXIT
mkdir -p "$BUILD/gen" "$BUILD/classes" "$BUILD/dex"

echo '[1/5] Ресурсы'
link=(--manifest "$PROJECT/AndroidManifest.xml" -I "$ANDROID_JAR" --java "$BUILD/gen")
if [[ -d "$PROJECT/res" && -n $(find "$PROJECT/res" -type f -print -quit) ]]; then
  aapt2 compile -o "$BUILD/res.zip" --dir "$PROJECT/res"
  link+=("$BUILD/res.zip")
fi
if [[ -d "$PROJECT/assets" ]]; then link+=(-A "$PROJECT/assets"); fi
aapt2 link -o "$BUILD/base.apk" "${link[@]}"

echo '[2/5] Java'
sources=()
if [[ -d "$PROJECT/src" ]]; then
  while IFS= read -r -d '' file; do sources+=("$file"); done < <(find "$PROJECT/src" -type f -name '*.java' -print0)
fi
while IFS= read -r -d '' file; do sources+=("$file"); done < <(find "$BUILD/gen" -type f -name '*.java' -print0)
libs=()
classpath="$ANDROID_JAR"
if [[ -d "$PROJECT/libs" ]]; then
  while IFS= read -r -d '' file; do
    libs+=("$file")
    classpath+=":$file"
  done < <(find "$PROJECT/libs" -maxdepth 1 -type f -name '*.jar' -print0)
fi
if (( ${#sources[@]} )); then
  javac -source 8 -target 8 -encoding UTF-8 -bootclasspath "$ANDROID_JAR" \
    -classpath "$classpath" -d "$BUILD/classes" "${sources[@]}"
fi

echo '[3/5] DEX'
classes=()
while IFS= read -r -d '' file; do classes+=("$file"); done < <(find "$BUILD/classes" -type f -name '*.class' -print0)
if (( ${#classes[@]} + ${#libs[@]} )); then
  d8 --output "$BUILD/dex" --lib "$ANDROID_JAR" "${classes[@]}" "${libs[@]}"
  (cd "$BUILD/dex" && zip -q -j "$BUILD/base.apk" classes*.dex)
fi

echo '[4/5] Подпись'
if command -v zipalign >/dev/null 2>&1; then
  zipalign -f 4 "$BUILD/base.apk" "$BUILD/aligned.apk"
else
  cp "$BUILD/base.apk" "$BUILD/aligned.apk"
fi
apksigner sign --ks "$KEYSTORE" --ks-key-alias androiddebugkey \
  --ks-pass pass:android --key-pass pass:android --out "$BUILD/$OUT_NAME" "$BUILD/aligned.apk"
apksigner verify "$BUILD/$OUT_NAME"

echo '[5/5] Готовый пакет'
mkdir -p "$PROJECT/build"
cp "$BUILD/$OUT_NAME" "$PROJECT/build/$OUT_NAME"
printf 'APK: %s\n' "$PROJECT/build/$OUT_NAME"
if [[ "${DIMOBOX_SKIP_DOWNLOADS:-0}" != 1 && -d "$HOME/storage/shared/Download" && -w "$HOME/storage/shared/Download" ]]; then
  cp "$BUILD/$OUT_NAME" "$HOME/storage/shared/Download/$OUT_NAME"
  printf 'Загрузки: %s\n' "$HOME/storage/shared/Download/$OUT_NAME"
fi
