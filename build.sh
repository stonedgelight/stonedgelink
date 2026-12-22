#!/usr/bin/env bash
# Compila a StonedgeLink sem Gradle: aapt2 -> javac -> d8 -> zipalign -> apksigner.
# Uso (Git Bash):  KS_PASS=... bash build.sh [versionCode]
# Saída: build/StonedgeLink.apk, na pasta do projeto (ignorada pelo git).
#
# Variáveis de ambiente:
#   ANDROID_HOME  pasta do Android SDK (em alternativa, ANDROID_SDK_ROOT). Obrigatória.
#   JAVA_HOME     pasta do JDK. Sem ela, usa o java, o javac e o keytool que estiverem no PATH.
#   KS_PASS       palavra-passe do keystore e da chave de assinatura. Obrigatória, com 6 caracteres ou mais.
#   KEYSTORE      ficheiro do keystore. Por omissão ~/.android/stonedgelink.jks, fora do repositório.
#   OUT           pasta de saída, em caminho absoluto. Por omissão build/ na pasta do projeto.
set -euo pipefail

VC="${1:-1}"
VN="1.0.$VC"
SRC="$(cd "$(dirname "$0")" && pwd)"
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
if [ -z "$SDK" ]; then
  echo "ERRO: define ANDROID_HOME (ou ANDROID_SDK_ROOT) com a pasta do Android SDK." >&2
  exit 1
fi
KS_PASS="${KS_PASS:-}"
if [ "${#KS_PASS}" -lt 6 ]; then
  echo "ERRO: define KS_PASS com a palavra-passe do keystore de assinatura (6 caracteres ou mais)." >&2
  exit 1
fi
export KS_PASS
SDK="$(cygpath -u "$SDK")"
BT="$SDK/build-tools/36.1.0"
PLAT="$SDK/platforms/android-36/android.jar"
OUT="$(cygpath -u "${OUT:-$SRC/build}")"
KS="$(cygpath -u "${KEYSTORE:-$HOME/.android/stonedgelink.jks}")"
if [ -n "${JAVA_HOME:-}" ]; then
  JH="$(cygpath -u "$JAVA_HOME")"
  if [ ! -x "$JH/bin/javac" ]; then
    echo "ERRO: JAVA_HOME aponta para uma pasta sem JDK ($JAVA_HOME). Corrige-a, ou apaga-a para usar o JDK do PATH." >&2
    exit 1
  fi
  export JAVA_HOME="$JH"
  export PATH="$JH/bin:$PATH"
fi
if ! command -v javac >/dev/null 2>&1; then
  echo "ERRO: javac não encontrado. Define JAVA_HOME com a pasta do JDK ou põe o JDK no PATH." >&2
  exit 1
fi

rm -rf "$OUT/gen" "$OUT/classes" "$OUT/dex" "$OUT"/*.apk "$OUT/res.zip"
mkdir -p "$OUT/gen" "$OUT/classes" "$OUT/dex"

echo "== aapt2"
"$BT/aapt2.exe" compile --dir "$SRC/res" -o "$OUT/res.zip"
"$BT/aapt2.exe" link -I "$PLAT" --manifest "$SRC/AndroidManifest.xml" \
  --java "$OUT/gen" -o "$OUT/base.apk" "$OUT/res.zip" \
  --min-sdk-version 31 --target-sdk-version 34 \
  --version-code "$VC" --version-name "$VN" --auto-add-overlay

echo "== javac"
find "$SRC/java" "$OUT/gen" -name '*.java' | while read -r f; do cygpath -m "$f"; done > "$OUT/sources.txt"
javac -encoding UTF-8 --release 17 -nowarn -Xlint:-options -classpath "$PLAT" -d "$OUT/classes" @"$OUT/sources.txt"

echo "== d8"
CLASSES=$(cd "$OUT/classes" && find . -name '*.class' | sed "s#^\./#$OUT/classes/#")
"$BT/d8.bat" --release --min-api 31 --lib "$PLAT" --output "$OUT/dex" $CLASSES

echo "== empacotar"
cp "$OUT/base.apk" "$OUT/unsigned.apk"
(cd "$OUT/dex" && "$BT/aapt.exe" add "$OUT/unsigned.apk" classes.dex >/dev/null)
"$BT/zipalign.exe" -f -p 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"

# O keytool e o apksigner leem a palavra-passe da variável de ambiente KS_PASS, para ela não aparecer na linha de comandos.
if [ ! -f "$KS" ]; then
  echo "== chave nova"
  mkdir -p "$(dirname "$KS")"
  keytool -genkeypair -keystore "$KS" -alias stonedge -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass:env KS_PASS -keypass:env KS_PASS -dname "CN=StonedgeLink" >/dev/null 2>&1
fi
"$BT/apksigner.bat" sign --ks "$KS" --ks-pass env:KS_PASS --key-pass env:KS_PASS \
  --out "$OUT/StonedgeLink.apk" "$OUT/aligned.apk"
"$BT/apksigner.bat" verify "$OUT/StonedgeLink.apk"
ls -la "$OUT/StonedgeLink.apk"
echo "OK  versão $VN"
