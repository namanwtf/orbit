#!/usr/bin/env bash
# Uploads the region packs a "Region packs" run built (its pack-* artifacts)
# to their GitHub releases, ONE ARTIFACT AT A TIME, so the disk only ever
# holds the biggest artifact, not the whole run (a whole-world run builds
# well over 100 GB). Used by the publish job of .github/workflows/packs.yml.
#
#   publish-packs.sh --run RUN_ID --release TAG --notes-file FILE --entries-dir DIR
#                    --out-entries FILE [--target SHA] [--work DIR] [--deadline EPOCH]
#
# RUN_ID must be a trusted Region packs run (check-publish-run.sh: this
# repository's packs.yml, on main, started by workflow_dispatch or schedule,
# every build succeeded) or the current run (GITHUB_RUN_ID); any other run is
# refused before its artifacts are read (exit status 1).
#
# For each pack-* artifact of run RUN_ID (listed through the REST API; expired
# ones are skipped with a warning):
#   1. download it alone into --work (default: work), from the artifact's
#      REST zip (gh run download when that fails);
#   2. per region in it (<id>.region.json): plan its release assets and check
#      every file's size, sha256 and format against the entry
#      (packs_manifest.py assets --verify --content-names); a region the
#      published packs.json has a newer build of is skipped;
#   3. make sure its release(s) exist (gh-release-ensure.sh; title "Region
#      packs" for TAG, "Region packs: <rest of the tag>" otherwise, notes from
#      --notes-file) and upload each file and copy under its content name
#      ("kenya-3fa2b1c4d5e6.pmtiles": the first 12 hex digits of its sha256),
#      the asset its rewritten entry's "url" names. A published asset is never
#      replaced: the files the live packs.json names stay as they are until a
#      later run's manifest no longer names them (release_assets.py prune), so
#      phones keep downloading and checking them while new files go up. A file
#      the release already holds with the same sha256 (the asset's "digest")
#      is not sent again, so a second run over the same artifacts skips what
#      is there;
#   4. copy the small rewritten <id>.region.json into --entries-dir and list
#      it in --out-entries (the manifest step merges these, after every upload);
#   5. delete the downloaded files.
# A region whose download, check or upload fails keeps its published files
# and manifest entry (its new files, if any went up, are named by no manifest
# and removed later): an error is logged and the others go on.
#
# --deadline (seconds since the epoch): no artifact or region is started
# after it, so the job keeps time to publish the manifest for what is
# uploaded; the rest is reported "not reached" (run it again: files already
# published are skipped). Waiting for the API rate limit stops there too.
#
# Exit status: 0 when every region was published; 3 when some were left out
# but at least one was published (--out-entries lists those); 1 when nothing
# can be published (an untrusted run, no artifact, TAG cannot be created, the
# listing fails).
#
# Needs gh and curl (GH_TOKEN with contents: write and actions: read;
# GH_REPO=owner/repo), jq, python3. PUBLISH_ATTEMPTS (default 3) and
# PUBLISH_BACKOFF_SECONDS (default 30) set the retries of downloads and uploads.
# PACK_DELTAS (default off): when set, a region already in the published
# packs.json also gets a small map delta (its current published map is
# downloaded and diffed against this build's map); on any problem the full map
# is published as today. No prior map is downloaded when PACK_DELTAS is unset.
set -euo pipefail

here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

usage() {
  echo "usage: $0 --run RUN_ID --release TAG --notes-file FILE --entries-dir DIR --out-entries FILE" \
    "[--target SHA] [--work DIR] [--deadline EPOCH]" >&2
  exit 2
}

run="" release="" notes_file="" entries_dir="" out_entries="" target="" work="work" deadline=0
while [[ $# -gt 0 ]]; do
  [[ $# -ge 2 ]] || usage
  case "$1" in
    --run) run="$2" ;;
    --release) release="$2" ;;
    --notes-file) notes_file="$2" ;;
    --entries-dir) entries_dir="$2" ;;
    --out-entries) out_entries="$2" ;;
    --target) target="$2" ;;
    --work) work="$2" ;;
    --deadline) deadline="$2" ;;
    *) usage ;;
  esac
  shift 2
done
[[ "$run" =~ ^[0-9]+$ && -n "$release" && -f "$notes_file" && -n "$entries_dir" && -n "$out_entries" &&
  "$deadline" =~ ^[0-9]+$ ]] || usage
: "${GH_REPO:?GH_REPO (owner/repo) must be set}"
api="${GITHUB_API_URL:-https://api.github.com}"
download_base="${GITHUB_SERVER_URL:-https://github.com}/$GH_REPO/releases/download/"
attempts="${PUBLISH_ATTEMPTS:-3}"
backoff="${PUBLISH_BACKOFF_SECONDS:-30}"
[[ "$attempts" =~ ^[1-9][0-9]*$ && "$backoff" =~ ^[0-9]+$ ]] || usage

target_args=()
if [[ -n "$target" ]]; then target_args=(--target "$target"); fi

tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
mkdir -p "$entries_dir"
: > "$out_entries"

# retry CMD… — CMD up to $attempts times, waiting longer after each failure.
retry() {
  local i
  for ((i = 1; ; i++)); do
    "$@" && return 0
    [[ "$i" -lt "$attempts" ]] || return 1
    echo "failed (try $i of $attempts); trying again in $((backoff * i)) s" >&2
    sleep $((backoff * i))
  done
}

# True once the deadline (if any) has passed.
past_deadline() { [[ "$deadline" -gt 0 && "$(date +%s)" -ge "$deadline" ]]; }

# A whole-world publish makes thousands of API calls: when the token's hourly
# allowance is nearly used up, wait for it to refill (not past the deadline)
# instead of failing regions.
wait_for_rate_limit() {
  local left reset wait
  read -r left reset < <(gh api rate_limit --jq '"\(.resources.core.remaining) \(.resources.core.reset)"' \
    2>/dev/null || echo "x x")
  [[ "$left" =~ ^[0-9]+$ && "$reset" =~ ^[0-9]+$ && "$left" -lt 50 ]] || return 0
  wait=$((reset - $(date +%s) + 5))
  if [[ "$deadline" -gt 0 && $((deadline - $(date +%s))) -lt "$wait" ]]; then wait=$((deadline - $(date +%s))); fi
  if [[ "$wait" -gt 0 ]]; then
    echo "API rate limit: $left requests left; waiting $wait s"
    sleep "$wait"
  fi
}

# Releases this run uploads to: "ok" or "failed" (each is created at most once).
declare -A release_state=()
ensure_release() {
  local tag="$1" title="Region packs"
  if [[ -z "${release_state[$tag]:-}" ]]; then
    [[ "$tag" == "$release" ]] || title="Region packs: ${tag#packs-}"
    echo "$tag: $("$here/gh-release-ensure.sh" "$tag" "${target_args[@]}" --title "$title" \
      --notes-file "$notes_file" || echo FAILED)"
    if gh release view "$tag" >/dev/null 2>&1; then
      release_state[$tag]=ok
      list_published "$tag"
    else
      release_state[$tag]=failed
      echo "::error::could not create the release $tag; its regions keep their published files (see the log above)"
    fi
  fi
  [[ "${release_state[$tag]}" == ok ]]
}

# "<tag>/<name>" -> "sha256:<hex>" of the assets already in the releases.
declare -A published=()
list_published() {
  local tag="$1" id page=1 rows name digest
  id="$(gh api "repos/$GH_REPO/releases/tags/$tag" --jq .id 2>/dev/null)" || return 0
  while :; do
    rows="$(gh api "repos/$GH_REPO/releases/$id/assets?per_page=100&page=$page" \
      --jq '.[] | [.name, (.digest // "")] | @tsv' 2>/dev/null)" || return 0
    [[ -n "$rows" ]] || break
    while IFS=$'\t' read -r name digest; do
      published["$tag/$name"]="$digest"
    done <<< "$rows"
    page=$((page + 1))
  done
}

# The run's pack-* artifacts, "id<TAB>name<TAB>expired<TAB>bytes" sorted by
# name. Paged by hand: --paginate is not reliable for this endpoint.
list_artifacts() {
  local page=1 rows
  while :; do
    rows="$(retry gh api "repos/$GH_REPO/actions/runs/$run/artifacts?per_page=100&page=$page" \
      --jq '.artifacts[] | [.id, .name, .expired, .size_in_bytes] | @tsv')" || return 1
    [[ -n "$rows" ]] || break
    printf '%s\n' "$rows"
    page=$((page + 1))
  done
}

# download ID NAME — the one artifact into $work (emptied first): its REST
# zip (one API call; the redirect to the storage host goes without the
# token), unpacked with Python's zipfile (Zip64 for artifacts over 4 GB);
# gh run download if that fails.
download() {
  local id="$1" name="$2" i zip="$tmp/artifact.zip"
  for ((i = 1; ; i++)); do
    rm -rf "$work" "$zip"
    mkdir -p "$work"
    if curl -fsSL --retry 3 -H "Authorization: Bearer $GH_TOKEN" -H "Accept: application/vnd.github+json" \
      -o "$zip" "$api/repos/$GH_REPO/actions/artifacts/$id/zip" &&
      python3 -I -m zipfile -e "$zip" "$work"; then
      rm -f "$zip"
      return 0
    fi
    rm -rf "$zip" "$work"
    mkdir -p "$work"
    echo "downloading the zip of $name failed; trying gh run download"
    if gh run download "$run" -n "$name" -D "$work"; then return 0; fi
    [[ "$i" -lt "$attempts" ]] || return 1
    echo "downloading $name failed (try $i of $attempts); trying again in $((backoff * i)) s" >&2
    sleep $((backoff * i))
  done
}

# "<tag>/<asset name>" of every file the published packs.json names: those
# are never replaced (see upload_asset).
declare -A referenced=()
load_published_manifest() {
  local url name
  mkdir -p "$tmp/published"
  if ! gh release download "$release" --pattern packs.json --dir "$tmp/published" --clobber >/dev/null 2>&1; then
    echo "no published packs.json read: no region is skipped as older than the published one"
    rm -f "$tmp/published/packs.json"
    return 0
  fi
  while IFS=$'\t' read -r name url; do
    if [[ "$url" =~ /releases/download/([^/]+)/([^/]+)$ ]]; then
      referenced["${BASH_REMATCH[1]}/${BASH_REMATCH[2]}"]=1
    else
      referenced["$release/$name"]=1
    fi
  done < <(jq -r '.regions[].files[] | (., .gzip // empty) | [.name, (.url // "")] | @tsv' \
    "$tmp/published/packs.json" 2>/dev/null || true)
}

# upload_asset TAG FILE SHA256 — upload FILE (already under its content
# name) to TAG, retried. A same-named asset with the right digest is there
# already (an earlier try got through): done. One with another digest is a
# broken copy (an upload that died half-way): it is replaced, unless the
# published manifest names it, which is refused.
upload_asset() {
  local tag="$1" file="$2" want="$3" name have i
  local -a args
  name="$(basename "$file")"
  for ((i = 1; ; i++)); do
    args=()
    if [[ -n "${published[$tag/$name]+x}" ]]; then
      have="${published[$tag/$name]}"
      if [[ "$have" == "sha256:$want" ]]; then return 0; fi
      if [[ -n "${referenced[$tag/$name]:-}" ]]; then
        echo "::error::$tag/$name is named by the published packs.json but its digest is ${have:-unknown}, not" \
          "sha256:$want: not replaced"
        return 1
      fi
      args=(--clobber)
    fi
    if gh release upload "$tag" "$file" "${args[@]}"; then
      published["$tag/$name"]="sha256:$want"
      return 0
    fi
    [[ "$i" -lt "$attempts" ]] || return 1
    echo "uploading $tag/$name failed (try $i of $attempts); trying again in $((backoff * i)) s" >&2
    sleep $((backoff * i))
    # What did the failed try leave behind?
    list_published "$tag"
  done
}

# maybe_add_delta ENTRY FILES_DIR — when PACK_DELTAS is set and this region is
# already in the published packs.json, download that region's CURRENT published
# map and rebuild ENTRY (same files in FILES_DIR) with packs_manifest.py
# "entry --delta-base", so its map gains a small ".pmd" delta. Best-effort and
# CI-only: any failure (no published map, download or diff fails, not
# worthwhile) leaves ENTRY as it was and the full map is published as today.
# Called in a tested context (|| true), so set -e does not abort on a failure.
maybe_add_delta() {
  local entry="$1" dir="$2" rid pub="$tmp/published/packs.json" tmpd url tag asset
  local -a args
  [[ -n "${PACK_DELTAS:-}" && -s "$pub" ]] || return 0
  rid="$(basename "$entry" .region.json)"
  # The previous published map's download URL, if this region is published with one.
  url="$(python3 -I - "$pub" "$rid" <<'PY' || true
import json, sys
try:
    regions = json.load(open(sys.argv[1], encoding="utf-8"))["regions"]
except (OSError, ValueError, KeyError, TypeError):
    sys.exit(0)
r = next((x for x in regions if isinstance(x, dict) and x.get("id") == sys.argv[2]), None)
m = (r or {}).get("files", {}).get("map") if isinstance(r, dict) else None
if isinstance(m, dict) and isinstance(m.get("url"), str):
    print(m["url"])
PY
)"
  [[ -n "$url" && "$url" =~ /releases/download/([^/]+)/([^/]+)$ ]] || return 0
  tag="${BASH_REMATCH[1]}"
  asset="${BASH_REMATCH[2]}"
  tmpd="$(mktemp -d)"
  if ! retry gh release download "$tag" --pattern "$asset" --dir "$tmpd" --clobber; then
    echo "::notice title=$rid::no map delta: could not download the published map $tag/$asset"
    rm -rf "$tmpd"
    return 0
  fi
  # Rebuild the flags from the built entry so version, built_at and urls are
  # preserved exactly; the entry's own files in FILES_DIR are read again.
  args=()
  mapfile -d '' -t args < <(python3 -I - "$entry" "$pub" <<'PY'
import json, sys
try:
    e = json.load(open(sys.argv[1], encoding="utf-8"))
    files = e["files"]
    url = files["map"]["url"]           # the base-url to re-apply (plain names, as the build wrote)
except (OSError, ValueError, KeyError, TypeError):
    sys.exit(0)
if not isinstance(url, str) or "/" not in url:
    sys.exit(0)
out = ["--id", e["id"], "--name", e["name"], "--bbox", ",".join(str(x) for x in e["bbox"]),
       "--version", e["version"], "--base-url", url.rsplit("/", 1)[0] + "/"]
for key, flag in (("country", "--country"), ("built_at", "--built-at"), ("continent", "--continent"),
                  ("parent", "--parent")):
    if e.get(key):
        out += [flag, e[key]]
if e.get("path"):
    out += ["--path", "|".join(e["path"])]
if e.get("countries"):
    out += ["--countries", " ".join(e["countries"])]
src = e.get("source")
if isinstance(src, dict):
    for u in src.get("urls", []):
        out += ["--source-url", u]
    if src.get("clip"):
        out += ["--source-clip", src["clip"]]
    if src.get("fallback"):
        out += ["--source-fallback"]
for kind, f in files.items():
    if isinstance(f, dict) and "gzip" in f:
        out += ["--gzip", kind]
for kind, f in files.items():
    if isinstance(f, dict) and "xz" in f:
        out += ["--xz", kind]
carried = set(e.get("carried_over") or ())
if "transit" in files and "transit" not in carried:
    out += ["--transit"]
if "search-index-v2" in files:
    out += ["--search-index"]
if "terrain" in files:
    out += ["--terrain"]
if "transit" in carried:
    out += ["--keep-published", "transit", "--published", sys.argv[2]]
sys.stdout.write("\0".join(out))
PY
)
  if [[ ${#args[@]} -eq 0 ]]; then
    echo "::notice title=$rid::no map delta: could not read the built entry to rebuild it"
    rm -rf "$tmpd"
    return 0
  fi
  cp "$entry" "$tmpd/entry.bak"
  if python3 -I "$here/packs_manifest.py" entry "${args[@]}" --delta-base "$tmpd/$asset" \
      --packs-dir "$dir" --out "$entry" >&2 &&
     python3 -I -c 'import json,sys; sys.exit(0 if "delta" in json.load(open(sys.argv[1]))["files"]["map"] else 1)' \
      "$entry"; then
    echo "$rid: a map delta against $tag/$asset was added to the entry"
  else
    cp "$tmpd/entry.bak" "$entry"
  fi
  rm -rf "$tmpd"
  return 0
}

# publish_region ENTRY FILES_DIR — check, upload. 0 when the region is
# published, 1 when it failed, 2 when the deadline came first, 4 when the
# published manifest has a newer build of it.
publish_region() {
  local entry="$1" dir="$2" rid tag path asset want name
  local -a tags rows published_args=()
  rid="$(basename "$entry" .region.json)"
  if [[ -s "$tmp/published/packs.json" ]]; then published_args=(--published "$tmp/published/packs.json"); fi
  # Add a small map delta against the published map when PACK_DELTAS is set (best-effort, CI-only).
  maybe_add_delta "$entry" "$dir" || true
  rm -rf "$tmp/entries"
  if ! python3 -I "$here/packs_manifest.py" assets --verify --files-dir "$dir" --default-release "$release" \
    --content-names --download-base "$download_base" --entries-out-dir "$tmp/entries" "${published_args[@]}" \
    --out-tsv "$tmp/assets.tsv" --out-entries "$tmp/ok.txt" "$entry"; then
    echo "::error title=$rid::$rid was left out (see the log); it keeps its published files"
    return 1
  fi
  # Not an error: the published entry is newer (an older run published again).
  if [[ ! -s "$tmp/ok.txt" ]]; then return 4; fi
  mapfile -t tags < <(cut -f1 "$tmp/assets.tsv" | sort -u)
  wait_for_rate_limit
  if past_deadline; then return 2; fi
  for tag in "${tags[@]}"; do
    if ! ensure_release "$tag"; then
      echo "::error title=$rid::$rid was not uploaded: release $tag is missing; it keeps its published files"
      return 1
    fi
    mapfile -t rows < <(awk -F'\t' -v t="$tag" '$1 == t' "$tmp/assets.tsv")
    for row in "${rows[@]}"; do
      IFS=$'\t' read -r _ path asset want <<< "$row"
      if [[ "${published[$tag/$asset]:-}" == "sha256:$want" ]]; then
        echo "$tag/$asset: already published"
        skipped=$((skipped + 1))
        continue
      fi
      # Uploaded under its content name (gh names an asset after its file).
      name="$(dirname "$path")/$asset"
      mv -f "$path" "$name"
      echo "$tag: uploading $asset ($rid)"
      if ! upload_asset "$tag" "$name" "$want"; then
        echo "::error title=$rid::uploading $rid to $tag failed; its manifest entry stays as it was"
        return 1
      fi
      uploaded=$((uploaded + 1))
      touched["$tag"]=1
    done
  done
}

# Only the packs of a trusted run: never a fork's pull request, a push or
# another branch (check-publish-run.sh).
if ! "$here/check-publish-run.sh" "$run"; then exit 1; fi

# The manifest release first: without it nothing can be published.
if ! ensure_release "$release"; then exit 1; fi
load_published_manifest

if ! listing="$(list_artifacts)"; then
  echo "::error::could not list the artifacts of run $run"
  exit 1
fi
mapfile -t artifacts < <(awk -F'\t' '$2 ~ /^pack-/' <<< "$listing" | sort -t$'\t' -k2,2)
if [[ ${#artifacts[@]} -eq 0 ]]; then
  echo "::error::run $run has no pack-* artifact: no region pack was built"
  exit 1
fi
total=0
for row in "${artifacts[@]}"; do total=$((total + $(cut -f4 <<< "$row"))); done
echo "run $run: ${#artifacts[@]} pack artifacts, $((total / 1000000)) MB"

declare -A touched=() kept=()
failed=() expired=() bad_artifacts=() not_reached=() older=()
uploaded=0 skipped=0 n=0
shopt -s nullglob
for row in "${artifacts[@]}"; do
  IFS=$'\t' read -r id name is_expired bytes <<< "$row"
  n=$((n + 1))
  if [[ "$is_expired" == true ]]; then
    echo "::warning::artifact $name has expired; its regions keep their published files"
    expired+=("$name")
    continue
  fi
  if past_deadline; then
    not_reached+=("$name")
    continue
  fi
  echo "::group::$name ($n of ${#artifacts[@]}, $((bytes / 1000000)) MB)"
  if ! download "$id" "$name"; then
    echo "::error title=$name::could not download artifact $name; its regions keep their published files"
    bad_artifacts+=("$name")
    echo "::endgroup::"
    continue
  fi
  # The files are at the top of the artifact; some gh versions unpack into a
  # sub-directory named after it.
  dir="$work"
  if [[ -d "$work/$name" ]]; then dir="$work/$name"; fi
  entries=("$dir"/*.region.json)
  if [[ ${#entries[@]} -eq 0 ]]; then echo "::warning::artifact $name holds no region"; fi
  for entry in "${entries[@]}"; do
    rid="$(basename "$entry" .region.json)"
    rc=0
    publish_region "$entry" "$dir" || rc=$?
    case "$rc" in
      0) cp "$tmp/entries/$rid.region.json" "$entries_dir/"; kept["$rid"]=1 ;;
      2) not_reached+=("$rid") ;;
      4) older+=("$rid") ;;
      *) failed+=("$rid") ;;
    esac
  done
  rm -rf "$work"
  df -h / | tail -1
  echo "::endgroup::"
done

for rid in $(printf '%s\n' "${!kept[@]}" | sort); do echo "$entries_dir/$rid.region.json"; done > "$out_entries"

for tag in $(printf '%s\n' "${!touched[@]}" | sort); do
  count="$(gh release view "$tag" --json assets --jq '.assets | length' || echo 0)"
  if [[ "$count" -gt 900 ]]; then
    echo "::warning::release $tag has $count assets (GitHub allows 1000): split its regions over more releases"
  fi
done

summary="${#kept[@]} regions published ($uploaded files uploaded, $skipped already there) from run $run"
echo "$summary"
if [[ ${#older[@]} -gt 0 ]]; then
  echo "::notice::not published, the published packs.json has a newer build: ${older[*]}"
fi
if [[ ${#not_reached[@]} -gt 0 ]]; then
  echo "::error::not reached before the time limit: ${not_reached[*]}. Publish them with another run" \
    "(publish_run=$run); files already published are skipped"
fi
if [[ -n "${GITHUB_STEP_SUMMARY:-}" ]]; then
  {
    echo "### Uploads"
    echo "$summary"
    if [[ ${#failed[@]} -gt 0 ]]; then echo "Left out (keep their published files): ${failed[*]}"; fi
    if [[ ${#older[@]} -gt 0 ]]; then echo "Skipped, a newer build is published: ${older[*]}"; fi
    if [[ ${#bad_artifacts[@]} -gt 0 ]]; then echo "Artifacts that could not be downloaded: ${bad_artifacts[*]}"; fi
    if [[ ${#not_reached[@]} -gt 0 ]]; then
      echo "Not reached before the time limit (run again with publish_run=$run): ${not_reached[*]}"
    fi
    if [[ ${#expired[@]} -gt 0 ]]; then echo "Expired artifacts: ${expired[*]}"; fi
  } >> "$GITHUB_STEP_SUMMARY"
fi
if [[ ${#kept[@]} -eq 0 ]]; then
  echo "::error::no region can be published"
  exit 1
fi
if [[ ${#failed[@]} -gt 0 || ${#bad_artifacts[@]} -gt 0 || ${#not_reached[@]} -gt 0 ]]; then
  left=("${failed[@]}" "${bad_artifacts[@]}")
  if [[ ${#left[@]} -gt 0 ]]; then echo "::error::left out: ${left[*]}"; fi
  exit 3
fi
