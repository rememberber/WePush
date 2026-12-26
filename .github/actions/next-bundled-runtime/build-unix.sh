#!/usr/bin/env bash
set -euo pipefail

: "${JAVA_HOME:?Temurin JDK is required}"
: "${SOURCE_DIRECTORY:?Slim distribution directory is required}"
: "${OUTPUT_DIRECTORY:?Output directory is required}"
work=$(mktemp -d "${RUNNER_TEMP:-${TMPDIR:-/tmp}}/wepush-next-runtime.XXXXXX")
trap 'rm -rf "$work"' EXIT
mkdir -p "$OUTPUT_DIRECTORY" "$work/staging"
output=$(cd "$OUTPUT_DIRECTORY" && pwd)
case "$(uname -s)" in
  Linux) os=linux; platform=linux ;;
  Darwin) os=mac; platform=macos ;;
  *) echo "Unsupported operating system: $(uname -s)" >&2; exit 1 ;;
esac
case "$(uname -m)" in
  x86_64|amd64) arch=x64; adoptium_arch=x64 ;;
  arm64|aarch64) arch=arm64; adoptium_arch=aarch64 ;;
  *) echo "Unsupported architecture: $(uname -m)" >&2; exit 1 ;;
esac

# The installed setup-java distribution might omit jmods. Download the jmods for its
# exact Temurin build instead of downloading "latest" or modifying JAVA_HOME.
jmods="$JAVA_HOME/jmods"
if [[ ! -f "$jmods/java.base.jmod" ]]; then
  temurin=$(sed -n 's/^IMPLEMENTOR_VERSION="Temurin-\([^"]*\)"/\1/p' "$JAVA_HOME/release")
  test -n "$temurin"
  encoded=${temurin//+/%2B}
  curl --fail --location --silent --show-error --retry 3 --output "$work/jmods.tar.gz" \
    "https://api.adoptium.net/v3/binary/version/jdk-$encoded/$os/$adoptium_arch/jmods/hotspot/normal/eclipse?project=jdk"
  mkdir "$work/jmods"
  tar -xzf "$work/jmods.tar.gz" -C "$work/jmods"
  jmod=$(find "$work/jmods" -type f -name java.base.jmod -print -quit)
  test -n "$jmod"
  jmods=$(dirname "$jmod")
fi
test -f "$jmods/java.base.jmod"
echo "Using $(find "$jmods" -maxdepth 1 -name '*.jmod' | wc -l | tr -d ' ') matching JDK modules"

shopt -s nullglob
archives=("$SOURCE_DIRECTORY"/wepush-next-[0-9]*.tar.gz)
if [[ ${#archives[@]} -ne 1 ]]; then
  echo "Expected exactly one slim tar.gz archive in $SOURCE_DIRECTORY" >&2; exit 1
fi
tar -xzf "${archives[0]}" -C "$work/staging"
roots=("$work/staging"/wepush-next-*)
if [[ ${#roots[@]} -ne 1 || ! -d "${roots[0]}" ]]; then
  echo "Expected exactly one distribution root" >&2; exit 1
fi
root=${roots[0]}
test -f "$root/lib/wepush-next-service.jar"
"$JAVA_HOME/bin/jlink" --module-path "$jmods" --add-modules ALL-MODULE-PATH \
  --strip-debug --no-header-files --no-man-pages --compress=2 --output "$root/runtime"
"$root/runtime/bin/java" -version
name=$(basename "$root")
if [[ "$platform" == macos ]]; then
  ditto -c -k --sequesterRsrc --keepParent "$root" "$output/$name-$platform-$arch.zip"
else
  tar -C "$work/staging" -czf "$output/$name-$platform-$arch.tar.gz" "$name"
fi
