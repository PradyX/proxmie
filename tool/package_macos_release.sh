#!/bin/bash
# Package an existing local, ad-hoc macOS build without changing project signing.
set -euo pipefail

project_dir="$(cd "$(dirname "$0")/.." && pwd)"
app="$project_dir/build/macos/Build/Products/Release/Proxmie.app"
release_dir="$project_dir/build/releases"
version="${1:-}"
if [[ -z "$version" ]]; then
  version="$(sed -n 's/^version: *//p' "$project_dir/pubspec.yaml" | tr -d "\r\"\047 ")"
fi
if [[ ! "$version" =~ ^[0-9]+\.[0-9]+\.[0-9]+(\+[0-9]+)?$ ]]; then
  echo 'Expected a version such as 0.1.1+2.' >&2
  exit 1
fi

if [[ ! -d "$app" ]]; then
  echo 'Build the macOS release first: flutter build macos --release' >&2
  exit 1
fi

if ! codesign --display --verbose=2 "$app" 2>&1 | rg -q '^Signature=adhoc$'; then
  echo 'This packaging helper requires the existing local ad-hoc signature.' >&2
  exit 1
fi

mkdir -p "$release_dir"
staging_dir="$(mktemp -d "$release_dir/package.XXXXXX")"
trap 'rm -rf "$staging_dir"' EXIT
staged_app="$staging_dir/Proxmie.app"
ditto "$app" "$staged_app"

# A valid nested framework may differ from the outer resource seal.
# Re-seal only the copied outer app, preserving entitlements and requirements.
if ! codesign --verify --deep --strict "$staged_app" >/dev/null 2>&1; then
  codesign --force --sign - --preserve-metadata=identifier,entitlements,requirements "$staged_app"
fi
codesign --verify --deep --strict "$staged_app"
ditto -c -k --sequesterRsrc --keepParent "$staged_app" "$release_dir/Proxmie-$version-macos.zip"
echo "$release_dir/Proxmie-$version-macos.zip"
