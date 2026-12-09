#!/usr/bin/env bash
# Refuses to publish the packs of a workflow run unless it is a trusted
# "Region packs" run. Used by the publish job of .github/workflows/packs.yml
# (the "publish_run" input) and by publish-packs.sh itself, before any
# artifact of that run is read.
#
#   check-publish-run.sh RUN_ID
#
# RUN_ID is accepted only when the run is ALL of:
#   * a run of the Region packs workflow (.github/workflows/packs.yml, by
#     workflow id and path);
#   * from this repository, not a fork (head_repository == repository ==
#     GH_REPO);
#   * for the main branch (head_branch main);
#   * started by workflow_dispatch or schedule (never a push or a pull
#     request: a fork's pull request can upload artifacts of any name);
#   * completed, with every "Build <batch>" job concluded success (the latest
#     attempt of each, so "Re-run failed jobs" makes a run acceptable).
# The current run (GITHUB_RUN_ID) is always accepted: its packs were built by
# this very run.
#
# Exit status: 0 when the run is accepted (a one-line description is printed),
# 1 when it is refused (each reason is printed as a GitHub error annotation),
# 2 on bad arguments. Needs gh (GH_TOKEN with actions: read; GH_REPO=owner/repo).
set -euo pipefail

workflow_path=".github/workflows/packs.yml"
branch="main"

run="${1:-}"
[[ $# -eq 1 && "$run" =~ ^[0-9]+$ ]] || { echo "usage: $0 RUN_ID" >&2; exit 2; }
: "${GH_REPO:?GH_REPO (owner/repo) must be set}"

if [[ -n "${GITHUB_RUN_ID:-}" && "$run" == "$GITHUB_RUN_ID" ]]; then
  echo "run $run: this run"
  exit 0
fi

refuse() {
  echo "::error::run $run cannot be published: $*"
  bad=1
}

if ! want_id="$(gh api "repos/$GH_REPO/actions/workflows/${workflow_path##*/}" --jq .id)" ||
  [[ ! "$want_id" =~ ^[0-9]+$ ]]; then
  echo "::error::could not read the id of the $workflow_path workflow"
  exit 1
fi

if ! info="$(gh api "repos/$GH_REPO/actions/runs/$run" --jq '[.workflow_id, .path, .event, .head_branch,
  (.head_repository.full_name // ""), (.repository.full_name // ""), .status, (.conclusion // ""),
  .run_number, .created_at] | map(tostring) | @tsv')" || [[ -z "$info" ]]; then
  echo "::error::could not read run $run of $GH_REPO"
  exit 1
fi
IFS=$'\t' read -r wid path event head_branch head_repo repo status conclusion number created <<< "$info"

bad=0
[[ "$wid" == "$want_id" && "$path" == "$workflow_path" ]] ||
  refuse "it is a run of $path (workflow $wid), not of $workflow_path (workflow $want_id)"
[[ "$repo" == "$GH_REPO" && "$head_repo" == "$GH_REPO" ]] ||
  refuse "its code comes from ${head_repo:-an unknown repository}, not from $GH_REPO"
[[ "$head_branch" == "$branch" ]] ||
  refuse "it ran on the branch '$head_branch', not on $branch"
[[ "$event" == workflow_dispatch || "$event" == schedule ]] ||
  refuse "it was started by '$event'; only workflow_dispatch and schedule runs are published"
[[ "$status" == completed ]] ||
  refuse "it is $status, not completed"

# The latest attempt of every job; paged by hand (a whole-world run has many).
builds=0 page=1
while [[ "$status" == completed ]]; do
  if ! rows="$(gh api "repos/$GH_REPO/actions/runs/$run/jobs?filter=latest&per_page=100&page=$page" \
    --jq '.jobs[] | [.name, .status, (.conclusion // "")] | @tsv')"; then
    refuse "its jobs could not be listed"
    break
  fi
  [[ -n "$rows" ]] || break
  while IFS=$'\t' read -r name job_status job_conclusion; do
    [[ "$name" == "Build "* ]] || continue
    builds=$((builds + 1))
    [[ "$job_status" == completed && "$job_conclusion" == success ]] ||
      refuse "its job '$name' is ${job_conclusion:-$job_status}, not success"
  done <<< "$rows"
  page=$((page + 1))
done
if [[ "$status" == completed && "$bad" == 0 && "$builds" == 0 ]]; then
  refuse "it has no Build job (no region pack was built)"
fi

[[ "$bad" == 0 ]] || exit 1
echo "run $run: $path #$number ($event on $head_branch, $status ${conclusion:-}, $created), $builds builds"
