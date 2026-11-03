#!/bin/sh
# Keep the vendored android/skills copy fresh.
#
#   sh tools/update-android-skills.sh --check   # exit 0 = current, 1 = behind, 2 = error (e.g. offline)
#   sh tools/update-android-skills.sh           # re-copy upstream when behind
#   sh tools/update-android-skills.sh --force   # re-copy even with local skills/ edits
#
# Any agent can run this; it needs only git + sh. The vendored commit is
# recorded in skills/.upstream-sha (recreated on every update).

set -u

UPSTREAM="https://github.com/android/skills"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SKILLS_DIR="$ROOT/skills"
SHA_FILE="$SKILLS_DIR/.upstream-sha"

usage() {
    echo "usage: $0 [--check] [--force]" >&2
    exit 2
}

MODE="update"
for arg in "$@"; do
    case "$arg" in
        --check) MODE="check" ;;
        --force) FORCE=1 ;;
        -h|--help) usage ;;
        *) usage ;;
    esac
done

if ! command -v git >/dev/null 2>&1; then
    echo "update-android-skills: git not found" >&2
    exit 2
fi

LOCAL_SHA=""
[ -f "$SHA_FILE" ] && LOCAL_SHA="$(cat "$SHA_FILE" 2>/dev/null | tr -d ' \n\r\t')"

REMOTE_SHA="$(git ls-remote "$UPSTREAM" HEAD 2>/dev/null | awk '{print $1}')"
if [ -z "$REMOTE_SHA" ]; then
    echo "update-android-skills: cannot reach $UPSTREAM (offline?)" >&2
    exit 2
fi

if [ "$LOCAL_SHA" = "$REMOTE_SHA" ]; then
    echo "update-android-skills: current ($REMOTE_SHA)"
    exit 0
fi

if [ "$MODE" = "check" ]; then
    echo "update-android-skills: behind (local ${LOCAL_SHA:-unknown} -> upstream $REMOTE_SHA)"
    exit 1
fi

if [ -z "${FORCE:-}" ] && [ -n "$(git -C "$ROOT" status --short -- "$SKILLS_DIR" 2>/dev/null)" ]; then
    echo "update-android-skills: skills/ has local changes; re-run with --force to overwrite" >&2
    exit 2
fi

TMPDIR="$(mktemp -d 2>/dev/null || mktemp -d -t android-skills)" || exit 2
trap 'rm -rf "$TMPDIR"' EXIT INT TERM

if ! git clone --depth 1 --quiet "$UPSTREAM" "$TMPDIR/upstream" 2>/dev/null; then
    echo "update-android-skills: clone failed" >&2
    exit 2
fi

rm -rf "$SKILLS_DIR"
mkdir -p "$SKILLS_DIR"
(cd "$TMPDIR/upstream" && tar cf - --exclude=.git .) | (cd "$SKILLS_DIR" && tar xf -)
printf '%s\n' "$REMOTE_SHA" > "$SHA_FILE"

COUNT="$(find "$SKILLS_DIR" -name 'SKILL.md' | wc -l | tr -d ' ')"
echo "update-android-skills: updated ${LOCAL_SHA:-unknown} -> $REMOTE_SHA ($COUNT skills)"
