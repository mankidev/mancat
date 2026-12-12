#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
LIBS="$ROOT/libs"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
GOOGLE=https://dl.google.com/dl/android/maven2
CENTRAL=https://repo1.maven.org/maven2
mkdir -p "$LIBS"
fetch() {
  local out=$1 repo=$2 coord=$3 ext=$4 sum=$5
  [ -f "$LIBS/$out" ] && [ "$(sha256sum < "$LIBS/$out" | cut -d' ' -f1)" = "$sum" ] && return 0
  local g a v base
  IFS=: read -r g a v <<< "$coord"
  base=$GOOGLE
  [ "$repo" = C ] && base=$CENTRAL
  local file="$TMP/dl-$a-$v.$ext"
  curl -fsSL -o "$file" "$base/${g//.//}/$a/$v/$a-$v.$ext"
  if [ "$ext" = aar ]; then
    unzip -q -o -d "$TMP/$a" "$file" classes.jar
    mv "$TMP/$a/classes.jar" "$TMP/$out"
  else
    mv "$file" "$TMP/$out"
  fi
  [ "$(sha256sum < "$TMP/$out" | cut -d' ' -f1)" = "$sum" ] || { echo "checksum mismatch: $out" >&2; exit 1; }
  mv "$TMP/$out" "$LIBS/$out"
  echo "fetched $out"
}
res() {
  local coord=$1 dir=$2
  [ -d "$LIBS/res/$dir" ] && return 0
  local g a v
  IFS=: read -r g a v <<< "$coord"
  curl -fsSL -o "$TMP/$a.aar" "$GOOGLE/${g//.//}/$a/$v/$a-$v.aar"
  mkdir -p "$TMP/$a-res" "$LIBS/res"
  unzip -q -o -d "$TMP/$a-res" "$TMP/$a.aar" 'res/*'
  mv "$TMP/$a-res/res" "$LIBS/res/$dir"
  echo "fetched res/$dir"
}
fetch annotation-1.6.0.jar G androidx.annotation:annotation-jvm:1.6.0 jar 60b10b5ef5769b79570172e015b8159405c92f034ba88b9391a977589c9deb4e
fetch collection-1.1.0.jar G androidx.collection:collection:1.1.0 jar 632a0e5407461de774409352940e292a291037724207a787820c77daf7d33b72
fetch firebase-annotations-16.0.0.jar G com.google.firebase:firebase-annotations:16.0.0 jar 8830f2e8a5e434cbc5e4bd18133073b6e8518a8ce8ec2ce6f3b273c91d9664c2
fetch firebase-encoders-16.1.0.jar G com.google.firebase:firebase-encoders:16.1.0 jar 8f89a74298bbccc2c543385208a2f0c67f603ce67e6ec21cc772e98e688f7cf5
fetch javax.inject-1.jar C javax.inject:javax.inject:1 jar 91c77044a50c481636c32d916fd89c9118a72195390452c81065080f957de7ff
fetch jsr305-3.0.2.jar C com.google.code.findbugs:jsr305:3.0.2 jar 766ad2a0783f2687962c8ad74ceecc38a28b9f72a2d085ee438b7813e928d0c7
fetch lifecycle-common-2.5.1.jar G androidx.lifecycle:lifecycle-common:2.5.1 jar 20ad1520f625cf455e6afd7290988306d3a9886efa993e0860fbabf4bb3f7bda
fetch mlkit-common-18.11.0.jar G com.google.mlkit:common:18.11.0 aar a88fa28ffc01c41378e3ae490b33ea476af181c6ea5b98f18a80d7310bcf32d9
fetch mlkit-firebase-components-16.1.0.jar G com.google.firebase:firebase-components:16.1.0 aar 91ae1f81a54686161bb70784c74169bede50ab46a72efb83b6a7a64c0e915f2c
fetch mlkit-firebase-encoders-json-17.1.0.jar G com.google.firebase:firebase-encoders-json:17.1.0 aar 374b85218bc502f1cbcac64e22524bd508141ba8094ac7b3f66a74e73a4d9962
fetch mlkit-image-1.0.0-beta1.jar G com.google.android.odml:image:1.0.0-beta1 aar 10997b105eb5a8522c3bf19854e634e9df56464e820509d15eb3ca07f78cd76a
fetch mlkit-play-services-base-18.5.0.jar G com.google.android.gms:play-services-base:18.5.0 aar c5e550b08917ca9161292a1ffe0d9b4a2189a25703770588a053bdd291d0070c
fetch mlkit-play-services-basement-18.4.0.jar G com.google.android.gms:play-services-basement:18.4.0 aar 4837042af38d43c3bef38082767f3641b6306ccf7801a43c0ce5a9f24c490c9b
fetch mlkit-play-services-mlkit-text-recognition-19.0.2.jar G com.google.android.gms:play-services-mlkit-text-recognition:19.0.2 aar 33adae5dad20b1bfe009259efcac57a87daf1211655fb9e2e800d43f7a1e6d2c
fetch mlkit-play-services-mlkit-text-recognition-chinese-16.0.2.jar G com.google.android.gms:play-services-mlkit-text-recognition-chinese:16.0.2 aar 7a52deda943e3646abf633e964310c4f9a966a3c34914cd3f31e74095e295a1b
fetch mlkit-play-services-mlkit-text-recognition-common-19.1.1.jar G com.google.android.gms:play-services-mlkit-text-recognition-common:19.1.1 aar 57fd5e310dd5d2d91fffa8a0a9c8a7dfdcdff3ea2913107379c49a0fb45d0f20
fetch mlkit-play-services-mlkit-text-recognition-japanese-16.0.2.jar G com.google.android.gms:play-services-mlkit-text-recognition-japanese:16.0.2 aar 753b266c6298770f4e4d4f007aab4f540f0a17bcf56862599a6530c434c98181
fetch mlkit-play-services-mlkit-text-recognition-korean-16.0.2.jar G com.google.android.gms:play-services-mlkit-text-recognition-korean:16.0.2 aar 2e8d0d985df2d5309683459f7bbf423fec5aed16e0fcca15a7faeaffc342cf37
fetch mlkit-play-services-tasks-18.2.0.jar G com.google.android.gms:play-services-tasks:18.2.0 aar 00d1de46d6f573b05516e4bbff89e6e56f4cae938fb22e586512c316e68dc303
fetch mlkit-transport-api-2.2.1.jar G com.google.android.datatransport:transport-api:2.2.1 aar f053258a984b58c048b60f2d1e36691ecb629e9535069b1e3f5fc69697264757
fetch mlkit-transport-backend-cct-2.3.3.jar G com.google.android.datatransport:transport-backend-cct:2.3.3 aar f8e27d5b0b665a2bb566256b6bc121de9345ba4ccdf7273314d3c609114bd4df
fetch mlkit-transport-runtime-2.2.5.jar G com.google.android.datatransport:transport-runtime:2.2.5 aar 1aaaab6d10ab684c23f19b1c0d25b48ff1451deddb426a0f19bdd23bdd4962c9
fetch mlkit-vision-common-17.3.0.jar G com.google.mlkit:vision-common:17.3.0 aar 1200d5ae01b5b52a6a827834d9bb8b9652f5bca9c6336fd07048fd8b91c1bf0b
fetch mlkit-vision-interfaces-16.3.0.jar G com.google.mlkit:vision-interfaces:16.3.0 aar b9ef52c27a2a57365f2991cde786898667dce281f1bf42ec8d6e27e7feb8b98e
res com.google.android.gms:play-services-base:18.5.0 gms-base
res com.google.android.gms:play-services-basement:18.4.0 gms-common
JAR="$ROOT/tools/android33.jar"
if [ ! -f "$JAR" ]; then
  curl -fsSL -o "$TMP/platform.zip" https://dl.google.com/android/repository/platform-33_r02.zip
  unzip -p "$TMP/platform.zip" "*/android.jar" > "$TMP/android33.jar"
  [ "$(sha256sum < "$TMP/android33.jar" | cut -d' ' -f1)" = 14261d2817d558e7fbbf9848216c4f6ec37c134353325eab230acf2af0c25fe7 ] || { echo "checksum mismatch: android33.jar" >&2; exit 1; }
  mv "$TMP/android33.jar" "$JAR"
  echo "fetched android33.jar"
fi
