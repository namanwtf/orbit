#!/usr/bin/env bash
# Makes sure a GitHub release exists, creating it when it does not, with
# retries. Used by the workflows that publish release assets (packs.yml,
# world-base.yml, android.yml) before they upload anything.
#
#   gh-release-ensure.sh TAG --title TITLE (--notes TEXT | --notes-file FILE|-)
#                        [--target SHA] [--prerelease] [--latest]
#
# Prints "exists" or "created" on stdout (messages go to stderr) and exits 0
# when the release is there; exits 1 with an error otherwise. By default the
# release is not marked "Latest" (--latest=false): the asset-only pack and
# world-base releases only hold assets. Pass --latest to mark it Latest, for
# the official app release (release.yml), which is a real versioned release.
#
# Creation is retried GH_RELEASE_ATTEMPTS times (default 5) with exponential
# backoff from GH_RELEASE_BACKOFF_SECONDS (default 10: 10, 20, 40, 80 s, plus
# jitter) on HTTP 403, 429 and 5xx and on network errors. A release that
# appears meanwhile (another run created it, or a try that reported an error
# created it after all) counts as there. Other errors are not retried.
#
# HTTP 403 "Resource not accessible by integration" was seen for the workflow
# token on some new releases with --target "$GITHUB_SHA", while the same step
# created others; the cause is not known. When every try with --target fails,
# the release is created once more WITHOUT --target: GitHub then tags the
# default branch's latest commit. That is fine for these asset-only releases
# (nothing reads the tag's commit; the files are what is published).
#
# Needs gh with GH_TOKEN (and GH_REPO, or a checkout of the repository).
set -euo pipefail

usage() {
  echo "usage: $0 TAG --title TITLE (--notes TEXT | --notes-file FILE|-) [--target SHA] [--prerelease] [--latest]" >&2
  exit 2
}

[[ $# -ge 1 && "$1" != -* ]] || usage
tag="$1"
shift
title="" notes="" notes_file="" target="" latest="--latest=false" extra=()
while [[ $# -gt 0 ]]; do
  case "$1" in
    --title) [[ $# -ge 2 ]] || usage; title="$2"; shift 2 ;;
    --notes) [[ $# -ge 2 ]] || usage; notes="$2"; shift 2 ;;
    --notes-file) [[ $# -ge 2 ]] || usage; notes_file="$2"; shift 2 ;;
    --target) [[ $# -ge 2 ]] || usage; target="$2"; shift 2 ;;
    --prerelease) extra+=(--prerelease); shift ;;
    --latest) latest="--latest"; shift ;;
    *) usage ;;
  esac
done
[[ -n "$title" ]] || usage
[[ -n "$notes" || -n "$notes_file" ]] || usage

attempts="${GH_RELEASE_ATTEMPTS:-5}"
backoff="${GH_RELEASE_BACKOFF_SECONDS:-10}"
[[ "$attempts" =~ ^[1-9][0-9]*$ ]] || { echo "GH_RELEASE_ATTEMPTS must be a number (got $attempts)" >&2; exit 2; }
[[ "$backoff" =~ ^[0-9]+$ ]] || { echo "GH_RELEASE_BACKOFF_SECONDS must be a number (got $backoff)" >&2; exit 2; }

log() { printf '[gh-release-ensure] %s\n' "$*" >&2; }
annotate() {  # annotate LEVEL MESSAGE — a GitHub Actions annotation, or a plain line
  if [[ -n "${GITHUB_ACTIONS:-}" ]]; then echo "::$1 title=release $tag::$2" >&2; else log "$1: $2"; fi
}

# The notes go to a file once, so that every try sends the same text (stdin
# can only be read once).
tmp="$(mktemp)"
trap 'rm -f "$tmp"' EXIT
if [[ -n "$notes_file" ]]; then
  if [[ "$notes_file" == - ]]; then cat > "$tmp"; else cat -- "$notes_file" > "$tmp"; fi
else
  printf '%s\n' "$notes" > "$tmp"
fi

exists() { gh release view "$tag" --json tagName >/dev/null 2>&1; }

# retryable OUTPUT — true for errors worth another try.
retryable() {
  grep -qiE 'HTTP (403|429|5[0-9][0-9])|timeout|timed out|connection (reset|refused)|EOF|TLS handshake|temporar' <<<"$1"
}

# create [--target SHA] — one try; the output (errors included) in $out.
out=""
create() {
  out="$(gh release create "$tag" "$@" "${extra[@]}" "$latest" --title "$title" --notes-file "$tmp" 2>&1)"
}

if exists; then
  log "release $tag exists"
  echo exists
  exit 0
fi

with_target=()
if [[ -n "$target" ]]; then with_target=(--target "$target"); fi
try=1
while :; do
  if create "${with_target[@]}"; then
    log "created release $tag${target:+ at $target}"
    echo created
    exit 0
  fi
  if exists; then
    log "release $tag is there now (created meanwhile): $out"
    echo exists
    exit 0
  fi
  log "creating release $tag failed (try $try of $attempts): $out"
  if ! retryable "$out" || [[ "$try" -ge "$attempts" ]]; then break; fi
  wait=$((backoff * (1 << (try - 1))))
  if [[ "$wait" -gt 0 ]]; then wait=$((wait + RANDOM % (wait / 2 + 1))); fi
  log "trying again in $wait s"
  sleep "$wait"
  try=$((try + 1))
done

if [[ -n "$target" ]]; then
  # See the note at the top: the tag then points at the default branch.
  annotate warning "could not create $tag at $target ($out); creating it without --target (the tag points at the default branch)"
  if create; then
    log "created release $tag without --target"
    echo created
    exit 0
  fi
  if exists; then
    echo exists
    exit 0
  fi
fi
annotate error "could not create release $tag: $out"
exit 1
