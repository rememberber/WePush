#!/usr/bin/env sh
# Run only against a checksum-verified extracted official distribution.
set -eu
here=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
context=$(CDPATH= cd -- "${1:?pass an extracted verified distribution directory}" && pwd)
version=${2:?pass the distribution version}
revision=${3:-local}
case "$version" in *[!0-9A-Za-z.-]*|'') echo "Invalid version" >&2; exit 1;; esac
test -s "$context/lib/wepush-next-service.jar"
test -s "$context/lib/wepush-next-agent.jar"
test -s "$context/web/index.html"
for component in service agent; do
  docker build --build-arg "VERSION=$version" --build-arg "REVISION=$revision" \
    --tag "ghcr.io/rememberber/wepush-next-$component:$version" \
    --file "$here/$component.Dockerfile" "$context"
done
