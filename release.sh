#!/usr/bin/env bash
# Starts the GitHub "Release" workflow with the next version number.
#
#   ./release.sh                  # next patch version (0.1.0 -> 0.1.1)
#   ./release.sh minor            # 0.1.0 -> 0.2.0
#   ./release.sh major            # 0.1.0 -> 1.0.0
#   ./release.sh 0.3.0            # this version
#   ./release.sh minor --dry-run  # build and check only: nothing is committed, tagged or released
#
# The current version is the one in gradle.properties on origin/main. The workflow builds origin/main,
# updates the version and CHANGELOG.md, commits "Release x.y.z", tags and releases; run "git pull" afterwards.
# Needs the GitHub CLI (gh), logged in.
set -euo pipefail
cd "$(dirname "$0")"

bump=patch
dry_run=false
for arg in "$@"; do
  case "$arg" in
    --dry-run) dry_run=true ;;
    patch | minor | major | [0-9]*.[0-9]*.[0-9]*) bump=$arg ;;
    -h | --help) sed -n '2,11p' "$0" | sed 's/^# \{0,1\}//'; exit 0 ;;
    *) echo "Unknown argument: $arg (see ./release.sh --help)" >&2; exit 1 ;;
  esac
done

fail() { echo "Error: $*" >&2; exit 1; }

command -v gh > /dev/null || fail "the GitHub CLI (gh) is not installed"
gh auth status > /dev/null 2>&1 || fail "gh is not logged in (gh auth login)"

git fetch --quiet --tags origin main
[[ "$(git rev-parse --abbrev-ref HEAD)" == main ]] || echo "Note: you are not on main; the release is built from origin/main."
ahead=$(git rev-list --count origin/main..main)
[[ "$ahead" == 0 ]] || fail "local main has $ahead commit(s) not pushed to origin; push first (the release is built from origin/main)"
[[ -z "$(git status --porcelain --untracked-files=no)" ]] || echo "Note: you have uncommitted changes; they are not part of the release."

current=$(git show origin/main:gradle.properties | sed -n 's/^version *= *//p' | tr -d '\r')
[[ "$current" =~ ^([0-9]+)\.([0-9]+)\.([0-9]+)$ ]] || fail "can't read the version in gradle.properties on origin/main ('$current')"
major=${BASH_REMATCH[1]} minor=${BASH_REMATCH[2]} patch=${BASH_REMATCH[3]}
case "$bump" in
  patch) next="$major.$minor.$((patch + 1))" ;;
  minor) next="$major.$((minor + 1)).0" ;;
  major) next="$((major + 1)).0.0" ;;
  *) next=$bump ;;
esac
[[ "$next" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] || fail "not a version: $next"
git rev-parse -q --verify "refs/tags/v$next" > /dev/null && fail "tag v$next already exists"

# What goes into the release: the "Unreleased" section of CHANGELOG.md on origin/main.
git cat-file -e origin/main:CHANGELOG.md 2> /dev/null || fail "CHANGELOG.md is not on origin/main yet; commit and push it first"
notes=$(git show origin/main:CHANGELOG.md | tr -d '\r' | awk '/^## /{ if (on) exit; on = /^## \[?Unreleased\]?$/; next } on')
[[ -n "$(tr -d '[:space:]' <<< "$notes")" ]] || fail "the Unreleased section of CHANGELOG.md on origin/main is empty; add the changes first"

echo "Current version: $current"
echo "Next version:    $next$([[ $dry_run == true ]] && echo ' (dry run)')"
echo
echo "Changelog:"
sed 's/^/  /' <<< "$notes" | sed '/^ *$/d'
echo
read -r -p "Start the release workflow for $next? [y/N] " answer
[[ "$answer" =~ ^[yY] ]] || { echo "Cancelled."; exit 0; }

gh workflow run release.yml --ref main -f version="$next" -f dry-run="$dry_run"

# Find the run just started and follow it.
sleep 3
run_id=$(gh run list --workflow release.yml --limit 1 --json databaseId --jq '.[0].databaseId')
gh run watch "$run_id" --exit-status && status=0 || status=$?
if [[ $status == 0 ]]; then
  if [[ $dry_run == true ]]; then
    echo "Dry run passed; the plugin zip is attached to the run as an artifact."
  else
    echo "Released v$next: $(gh release view "v$next" --json url --jq .url)"
    echo "Run 'git pull' to get the \"Release $next\" commit."
  fi
else
  echo "The release workflow failed: gh run view $run_id --log-failed" >&2
  exit "$status"
fi
