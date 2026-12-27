#!/usr/bin/env bash
set -euo pipefail

script_dir=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
next_root=$(CDPATH= cd -- "$script_dir/.." && pwd)
cd "$next_root"

# The signed plugin manifest and factory descriptor must carry the same version.
# Check before Maven so a missed version bump fails ordinary CI, not just release.
project_version=$(awk 'match($0, /<version>[^<]+<\/version>/) { print substr($0, RSTART + 9, RLENGTH - 19); exit }' pom.xml)
factory=plugins/provider-carrier-common/src/main/java/com/fangxuele/wepush/next/plugin/carriersms/CarrierSmsProviderFactory.java
if [[ -z "$project_version" ]] || ! grep -Fq "public static final String VERSION = \"$project_version\";" "$factory"; then
  echo "Carrier SMS factory version must match the Next project version: $project_version" >&2
  exit 1
fi
for protocol in cmpp smgp sgip smpp; do
  props="plugins/provider-$protocol/src/main/resources/plugin.properties"
  if ! grep -Fxq "plugin.version=$project_version" "$props"; then
    echo "Carrier plugin manifest version mismatch: $props" >&2
    exit 1
  fi
done
echo "Carrier plugin descriptor and manifest versions are aligned: $project_version"

hash_stream() {
  if command -v sha256sum >/dev/null 2>&1; then
    sha256sum | awk '{print $1}'
  else
    shasum -a 256 | awk '{print $1}'
  fi
}

expected_openapi=$(tr -d '[:space:]' < compatibility/0.1.0-beta.1-openapi.sha256)
stored_baseline=$(sed -E 's/^  version: .*/  version: __VERSION__/' \
  service/service-api/src/test/resources/compatibility/1.0.0-openapi.yaml | hash_stream)
if [[ "$stored_baseline" != "$expected_openapi" ]]; then
  echo "The stored 1.0.0 OpenAPI compatibility baseline was modified" >&2
  echo "Expected normalized SHA-256: $expected_openapi" >&2
  echo "Actual normalized SHA-256:   $stored_baseline" >&2
  exit 1
fi

./mvnw -q -pl service/service-api -Dtest=OpenApiContractTest test

current_keys=$(mktemp "${TMPDIR:-/tmp}/wepush-next-config-keys.XXXXXX")
cleanup() { rm -f "$current_keys"; }
trap cleanup EXIT HUP INT TERM
grep -Eho 'WEPUSH_[A-Z0-9_]+' service/service-app/src/main/resources/application.yaml \
  distribution/src/main/distribution/config/*.example | sort -u > "$current_keys"
while IFS= read -r required_key; do
  required_key=${required_key%$'\r'}
  [[ -z "$required_key" ]] || grep -Fxq "$required_key" "$current_keys" || {
    echo "Configuration key from 0.1.0-beta.1 is no longer accepted: $required_key" >&2
    exit 1
  }
done < compatibility/0.1.0-beta.1-config-keys.txt

echo "The 1.0 OpenAPI contract and Beta.1 configuration baselines are preserved"
