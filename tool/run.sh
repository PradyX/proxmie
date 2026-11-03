#!/bin/bash
# Launch Proxmie, checking the host toolchain first.
# Usage: ./tool/run.sh [flutter run arguments]
#        ./tool/run.sh --check
set -euo pipefail

project_dir="$(cd "$(dirname "$0")/.." && pwd)"
cd "$project_dir"

check_only=false
run_args=()
for argument in "$@"; do
  case "$argument" in
    -h|--help)
      sed -n '2,4p' "$0" | sed 's/^# \{0,1\}//'
      exit 0
      ;;
    --check) check_only=true ;;
    *) run_args+=("$argument") ;;
  esac
done

if ! command -v flutter >/dev/null 2>&1; then
  echo 'Flutter is not on PATH. Install the Flutter SDK and add its bin directory to PATH.' >&2
  exit 1
fi

# A missing .env crashes startup; flutter run would only fail later, inside the app.
if [[ ! -f .env ]]; then
  echo 'The app loads .env at startup. Create it first with: cp .env.example .env' >&2
  exit 1
fi

# Default to the desktop build on macOS; other hosts keep Flutter's own choice.
device=''
have_device=false
previous=''
for argument in ${run_args[@]+"${run_args[@]}"}; do
  case "$previous" in
    -d|--device-id|-device-id)
      device="$argument"
      have_device=true
      ;;
  esac
  case "$argument" in
    -d) ;;
    -d?*)
      device="${argument#-d}"
      have_device=true
      ;;
    --device-id=?*|-device-id=?*)
      device="${argument#*=}"
      have_device=true
      ;;
  esac
  previous="$argument"
done
if [[ "$have_device" == false && "$(uname -s)" == Darwin ]]; then
  device='macos'
fi

# Xcode is only needed for the Apple targets; a macOS update or a Command Line
# Tools reinstall can reset the active developer directory to CommandLineTools,
# which Flutter reports as "Xcode not installed".
case "$device" in
  macos|ios) needs_xcode=true ;;
  *) needs_xcode=false ;;
esac

if [[ "$needs_xcode" == true ]]; then
  developer_dir="$(xcode-select -p 2>/dev/null || true)"
  xcode_app=/Applications/Xcode.app
  if [[ ! -d "$xcode_app" ]]; then
    xcode_app=''
    for candidate in /Applications/Xcode*.app; do
      [[ -d "$candidate" ]] && xcode_app="$candidate"
    done
  fi

  xcode_output=''
  if command -v xcodebuild >/dev/null 2>&1; then
    xcode_output="$(xcodebuild -version 2>&1)" || true
  fi

  if [[ ! "$xcode_output" =~ ^Xcode\ [0-9] ]]; then
    echo 'Xcode is not usable from the command line, so Flutter cannot build for macOS or iOS.' >&2
    if [[ "$developer_dir" == */CommandLineTools* ]]; then
      echo "The active developer directory is the standalone Command Line Tools: $developer_dir" >&2
    fi
    if [[ -n "$xcode_app" ]]; then
      echo "Activate the installed Xcode with:" >&2
      echo "  sudo xcode-select --switch $xcode_app/Contents/Developer" >&2
    else
      echo 'Install Xcode from https://developer.apple.com/xcode/, then run:' >&2
      echo '  sudo xcode-select --switch /Applications/Xcode.app/Contents/Developer' >&2
    fi
    if [[ "$xcode_output" == *[Ll]icense* ]]; then
      echo 'Then accept the Xcode license with: sudo xcodebuild -license accept' >&2
    fi
    exit 1
  fi
fi

if [[ "$check_only" == true ]]; then
  echo "Toolchain check passed for ${device:-this host}."
  exit 0
fi

if [[ "$have_device" == false && -n "$device" ]]; then
  run_args+=(-d "$device")
fi

if [[ ${#run_args[@]} -eq 0 ]]; then
  echo 'flutter run'
else
  echo "flutter run ${run_args[*]}"
fi
exec flutter run ${run_args[@]+"${run_args[@]}"}
