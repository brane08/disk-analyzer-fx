#!/bin/sh
# CI-agnostic build entry point. Usage: sh ci/build.sh [verify|package|native|all]
#   verify   build + all tests + coverage check (default)
#   package  shaded CLI jar (tests skipped) and a --help smoke run
#   native   GraalVM native CLI into dist/ (needs GraalVM as JAVA_HOME or native-image on PATH)
#   all      verify, then native
set -eu

cd "$(dirname "$0")/.."
MVN=${MVN:-mvn}
MODE=${1:-verify}

verify() {
  "$MVN" -B -ntp verify
}

package() {
  "$MVN" -B -ntp -DskipTests -pl analyzer-cli -am package
  java -jar analyzer-cli/target/analyzer-cli-*-SNAPSHOT.jar --help >/dev/null
  echo "shaded jar OK"
}

native() {
  if ! command -v native-image >/dev/null 2>&1 && [ ! -x "${JAVA_HOME:-/nonexistent}/bin/native-image" ]; then
    echo "native-image not found: set JAVA_HOME to a GraalVM JDK" >&2
    exit 2
  fi
  "$MVN" -B -ntp -Pnative -DskipTests -pl analyzer-cli -am clean package
  bin=analyzer-cli/target/analyzer
  [ -f "$bin.exe" ] && bin=$bin.exe
  [ -f "$bin" ] || { echo "native binary not produced" >&2; exit 3; }
  "$bin" --help >/dev/null
  mkdir -p dist
  os=$(uname -s | tr '[:upper:]' '[:lower:]')
  case "$os" in mingw*|msys*|cygwin*) os=windows ;; esac
  out=dist/analyzer-$os-$(uname -m)
  case "$bin" in *.exe) out=$out.exe ;; esac
  cp "$bin" "$out"
  echo "native binary: $out"
}

case "$MODE" in
  verify) verify ;;
  package) package ;;
  native) native ;;
  all) verify; native ;;
  *) echo "usage: sh ci/build.sh [verify|package|native|all]" >&2; exit 64 ;;
esac
