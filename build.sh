#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "$0")" && pwd)"
ANDROID_JAR="${ANDROID_JAR:-$ROOT/tools/android33.jar}"
SIGNING_ENV="${MANCAT_SIGNING_ENV:-$HOME/keys/mancat-release.env}"
DEBUG_KEYSTORE="$ROOT/tools/debug.keystore"
R8_JAR="$ROOT/tools/r8.jar"
OUT="$ROOT/build"
LIBDEX="$ROOT/.libdex"
MIN_SDK=26
TARGET_SDK=33

if [ -z "${JAVA_HOME:-}" ]; then
  for candidate in "${PREFIX:-/usr}/lib/jvm/java-21-openjdk" \
                   /usr/lib/jvm/java-21-openjdk; do
    [ -x "$candidate/bin/javac" ] && JAVA_HOME="$candidate" && break
  done
fi
if [ -z "${JAVA_HOME:-}" ] || [ ! -x "$JAVA_HOME/bin/javac" ]; then
  echo "JDK 21 not found. Set JAVA_HOME, or on Termux: pkg install openjdk-21" >&2
  exit 1
fi

for tool in aapt2 zipalign apksigner zip; do
  command -v "$tool" >/dev/null || {
    echo "$tool not found. On Termux: pkg install aapt2 apksigner zip" >&2
    exit 1
  }
done

if [ ! -f "$ANDROID_JAR" ] || [ ! -d "$ROOT/libs/res/gms-base" ] || [ ! -f "$ROOT/libs/mlkit-common-18.11.0.jar" ]; then
  echo ">> fetching libraries"
  "$ROOT/tools/fetch-libs.sh"
fi

if [ ! -f "$R8_JAR" ]; then
  echo ">> downloading r8"
  curl -sfL -o "$R8_JAR" https://dl.google.com/android/maven2/com/android/tools/r8/8.13.25/r8-8.13.25.jar
fi

JFAST=(-XX:+UseSerialGC -XX:TieredStopAtLevel=1 -Xss4m)
D8() { "$JAVA_HOME/bin/java" "${JFAST[@]}" -cp "$R8_JAR" com.android.tools.r8.D8 "$@"; }
APPDEX="$ROOT/.appdex"

RUNTIME_LIBS=()
for j in "$ROOT"/libs/*.jar; do
  case "$(basename "$j")" in jsr305-*|annotation-1*) ;; *) RUNTIME_LIBS+=("$j") ;; esac
done
CLASSPATH="$(printf '%s:' "$ROOT"/libs/*.jar)"

LIBSUM="$(cat "${RUNTIME_LIBS[@]}" | sha256sum | cut -c1-16)"
if [ ! -f "$LIBDEX/$LIBSUM/classes.dex" ]; then
  echo ">> d8 libraries (one time, a few minutes)"
  rm -rf "$LIBDEX" && mkdir -p "$LIBDEX/$LIBSUM"
  D8 --release --lib "$ANDROID_JAR" --min-api $MIN_SDK --output "$LIBDEX/$LIBSUM" "${RUNTIME_LIBS[@]}"
fi

rm -rf "$OUT"
mkdir -p "$OUT/gen" "$OUT/classes" "$OUT/dex"

echo ">> aapt2 compile"
aapt2 compile --dir "$ROOT/res" -o "$OUT/res.zip"
LIBRES=()
for d in "$ROOT"/libs/res/*/; do
  [ -d "$d" ] || continue
  name="$(basename "$d")"
  aapt2 compile --dir "$d" -o "$OUT/libres-$name.zip"
  LIBRES+=(-R "$OUT/libres-$name.zip")
done

DEV=false
[ "${MANCAT_DEV:-0}" = 1 ] && DEV=true
MANIFEST="$ROOT/AndroidManifest.xml"
if [ "$DEV" = false ]; then
  MANIFEST="$OUT/AndroidManifest.xml"
  python3 - "$ROOT/AndroidManifest.xml" "$MANIFEST" <<'PY'
import re, sys
src, dst = sys.argv[1:3]
text = open(src, encoding="utf-8").read()
text, n = re.subn(r'\n *<provider\s+android:name="com\.mancat\.app\.Probe".*?/>\n', "\n", text, flags=re.S)
if n != 1:
    sys.exit("Probe provider not found in manifest")
open(dst, "w", encoding="utf-8").write(text)
PY
fi
echo "   developer mode: $DEV"

echo ">> aapt2 link"
aapt2 link -o "$OUT/base.apk" \
  -I "$ANDROID_JAR" \
  --manifest "$MANIFEST" \
  -A "$ROOT/assets" \
  "${LIBRES[@]}" \
  -R "$OUT/res.zip" \
  --java "$OUT/gen" \
  --min-sdk-version $MIN_SDK \
  --target-sdk-version $TARGET_SDK \
  --auto-add-overlay \
  --extra-packages com.google.android.gms.base:com.google.android.gms.common

KEYF="${MANCAT_ENV:-$HOME/keys/mancat.env}"
TMDB_KEY="$(sed -n 's/^TMDB=//p' "$KEYF" 2>/dev/null | head -1 | tr -d '"')"
[ -n "$TMDB_KEY" ] || echo "no TMDB key in $KEYF, anime backdrops are off" >&2
mkdir -p "$OUT/gen/com/mancat/local"
TMDB_KEY="$TMDB_KEY" python3 - "$OUT/gen/com/mancat/local/Keys.java" <<'PY'
import os, sys, random

def mask(text):
    data = text.encode("utf-8")
    seed = random.randrange(1, 2**31)
    s = seed
    out = []
    for b in data:
        s = (s * 1103515245 + 12345) & 0xffffffff
        v = b ^ ((s >> 16) & 0xff)
        out.append(v - 256 if v > 127 else v)
    return seed, out

def field(name, modifier, text):
    seed, out = mask(text)
    arr = ",".join(str(v) for v in out)
    return ("    private static final byte[] %s_B = {%s};\n"
            "    %s String %s = d(%s_B, %d);\n" % (name, arr, modifier, name, name, seed))

out = sys.argv[1]
body = []
body.append(field("TMDB", "static final", os.environ["TMDB_KEY"]))
decode = ("    private static String d(byte[] x, int seed) {\n"
          "        int s = seed;\n"
          "        byte[] o = new byte[x.length];\n"
          "        for (int i = 0; i < x.length; i++) {\n"
          "            s = s * 1103515245 + 12345;\n"
          "            o[i] = (byte) (x[i] ^ ((s >>> 16) & 0xff));\n"
          "        }\n"
          "        return new String(o, java.nio.charset.StandardCharsets.UTF_8);\n"
          "    }\n")
with open(out, "w") as f:
    f.write("package com.mancat.local;\n\npublic final class Keys {\n")
    f.write("".join(body))
    f.write(decode)
    f.write("\n    private Keys() {\n    }\n}\n")
PY
rm -rf "$OUT/gen/com/mancat/source"
mkdir -p "$OUT/gen/com/mancat/app"
printf 'package com.mancat.app;\n\npublic final class Flavor {\n    public static final boolean DEV = %s;\n\n    private Flavor() {\n    }\n}\n' "$DEV" > "$OUT/gen/com/mancat/app/Flavor.java"

echo ">> javac"
command find "$ROOT/src" "$OUT/gen" -name '*.java' > "$OUT/sources.txt"
"$JAVA_HOME/bin/javac" -J-XX:+UseSerialGC -J-XX:TieredStopAtLevel=1 -parameters --release 11 -encoding UTF-8 \
  -nowarn -Xlint:-options \
  -cp "$ANDROID_JAR:$CLASSPATH" \
  -d "$OUT/classes" "@$OUT/sources.txt" 2>"$OUT/javac.log" || { cat "$OUT/javac.log" >&2; exit 1; }

echo ">> d8 app"
CPARGS=()
for j in "${RUNTIME_LIBS[@]}"; do CPARGS+=(--classpath "$j"); done
rm -rf "$APPDEX/cache"
mkdir -p "$APPDEX/units" "$OUT/dexnew"
python3 - "$OUT/classes" "$APPDEX/units" "$OUT/need.txt" "$OUT/keys.txt" <<'PY'
import hashlib, os, sys
root, units, need, keys = sys.argv[1:5]
groups = {}
for d, _, files in os.walk(root):
    for f in files:
        if f.endswith(".class"):
            p = os.path.join(d, f)
            rel = os.path.relpath(p, root)
            top = rel.split("$")[0].removesuffix(".class")
            groups.setdefault(top, []).append(p)
n, k = [], []
for top, paths in groups.items():
    sha = hashlib.sha1()
    for p in sorted(paths):
        sha.update(os.path.relpath(p, root).encode())
        sha.update(open(p, "rb").read())
    key = sha.hexdigest()
    k.append(key)
    if not os.path.isfile(os.path.join(units, key, "done")):
        n.append((top, key, paths))
with open(need, "w") as f:
    for top, key, paths in n:
        f.write(key + "\t" + top + "\t" + "\t".join(paths) + "\n")
with open(keys, "w") as f:
    f.write("\n".join(k) + "\n")
print("   %d of %d classes changed" % (len(n), len(groups)))
PY
if [ -s "$OUT/need.txt" ]; then
  cut -f3- "$OUT/need.txt" | tr '\t' '\n' > "$OUT/needclasses.txt"
  D8 --intermediate --file-per-class --lib "$ANDROID_JAR" "${CPARGS[@]}" --classpath "$OUT/classes" \
    --min-api $MIN_SDK --output "$OUT/dexnew" "@$OUT/needclasses.txt"
  python3 - "$OUT/dexnew" "$APPDEX/units" "$OUT/need.txt" <<'PY'
import os, shutil, sys
out, units, need = sys.argv[1:4]
tops = {}
for line in open(need):
    key, top = line.rstrip("\n").split("\t")[:2]
    tops[top] = key
files = []
for d, _, fs in os.walk(out):
    for f in fs:
        if f.endswith(".dex"):
            files.append(os.path.relpath(os.path.join(d, f), out)[:-4])
owner = {}
for f in files:
    best = None
    for top in tops:
        if f == top or (f.startswith(top) and f[len(top)] in "$-"):
            if best is None or len(top) > len(best):
                best = top
    if best is None:
        sys.exit("intermediate dex not assigned to a class: " + f)
    owner.setdefault(best, []).append(f)
for top, key in tops.items():
    if top not in owner:
        sys.exit("missing intermediate dex for " + top)
    unit = os.path.join(units, key)
    shutil.rmtree(unit, ignore_errors=True)
    os.makedirs(unit)
    for i, f in enumerate(sorted(owner[top])):
        shutil.move(os.path.join(out, f + ".dex"), os.path.join(unit, "%d.dex" % i))
    open(os.path.join(unit, "done"), "w").close()
PY
fi
: > "$OUT/have.txt"
while read -r key; do
  [ -n "$key" ] && command find "$APPDEX/units/$key" -name '*.dex' >> "$OUT/have.txt"
done < "$OUT/keys.txt"
D8 --release --lib "$ANDROID_JAR" --min-api $MIN_SDK --output "$OUT/dex" "@$OUT/have.txt"
command find "$APPDEX/units" -mindepth 1 -maxdepth 1 -type d -mtime +14 -exec rm -rf {} + 2>/dev/null || true

echo ">> packaging"
cp "$OUT/base.apk" "$OUT/unsigned.apk"
n=2
for dex in $(ls "$LIBDEX/$LIBSUM"/classes*.dex | sort -V); do
  cp "$dex" "$OUT/dex/classes$n.dex"
  n=$((n + 1))
done
(cd "$OUT/dex" && zip -q "$OUT/unsigned.apk" classes*.dex)

echo ">> zipalign"
zipalign -p -f 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"

echo ">> signing"
if [ -f "$SIGNING_ENV" ]; then
  set -a
  . "$SIGNING_ENV"
  set +a
  echo "   release key: $MANCAT_KEYSTORE"
  apksigner sign --ks "$MANCAT_KEYSTORE" --ks-key-alias "${MANCAT_KEY_ALIAS:-mancat}" \
    --ks-pass env:MANCAT_KS_PASS --key-pass env:MANCAT_KS_PASS \
    --min-sdk-version $MIN_SDK \
    --out "$OUT/mancat.apk" "$OUT/aligned.apk"
else
  if [ ! -f "$DEBUG_KEYSTORE" ]; then
    keytool -genkeypair -keystore "$DEBUG_KEYSTORE" -storetype PKCS12 -alias debug -keyalg RSA \
      -keysize 2048 -validity 10000 -storepass android -keypass android -dname "CN=Mancat Debug" >/dev/null
  fi
  echo "   debug key (set MANCAT_SIGNING_ENV for a release build)"
  apksigner sign --ks "$DEBUG_KEYSTORE" --ks-pass pass:android --key-pass pass:android \
    --min-sdk-version $MIN_SDK \
    --out "$OUT/mancat.apk" "$OUT/aligned.apk"
fi

apksigner verify --min-sdk-version $MIN_SDK "$OUT/mancat.apk"
echo ""
echo "OK -> $OUT/mancat.apk ($(du -h "$OUT/mancat.apk" | cut -f1))"
