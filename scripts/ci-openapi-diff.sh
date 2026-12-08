#!/bin/bash
# ============================================================================
# Compares each service's committed */openapi.json with the published contract.
# Run from the repository root by ci.yml's "openapi-diff" step (pull requests only).
#
# Usage: ci-openapi-diff.sh BASE_REF
#
# The rule (owner, 2026-12-08): a breaking change is judged against the latest RELEASE, the newest `v*` tag in
# semantic version order, because that is the contract callers actually hold.
#   - With a release tag: a spec in the release must still exist here, and every spec present in both is diffed
#     with --fail-on-incompatible. A spec the release lacks (a new service) passes.
#   - With no release tag (true until v1): nobody consumes the API yet, so the diff is advisory. Each spec that
#     exists on the PR's base branch is diffed against it WITHOUT --fail-on-incompatible, which prints the full
#     change log for review, and a ::notice says the contract is enforced from the first v* release. The check
#     that a spec on the base is not deleted stays a hard failure.
#
# OPENAPI_DIFF_CMD (optional) replaces the pinned docker image; it is called as: CMD BASE.json HEAD.json [FLAG].
# The shell tests use it to stub the tool.
# ============================================================================
set -euo pipefail

BASE_REF="${1:?usage: ci-openapi-diff.sh BASE_REF}"
DIFF_IMAGE=openapitools/openapi-diff:2.1.7
DIFF_DIGEST=sha256:82291446e5554742d9c0725d7b315d18e93958c5526f9a663e8885227bdd6cb6

work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

run_diff() { # BASE.json MODULE [FLAG]
    local base_json="$1" module="$2"
    shift 2
    if [ -n "${OPENAPI_DIFF_CMD:-}" ]; then
        "$OPENAPI_DIFF_CMD" "$base_json" "$PWD/$module/openapi.json" "$@"
    else
        docker run --rm -v "$(dirname "$base_json"):/base:ro" -v "$PWD/$module:/head:ro" \
            "$DIFF_IMAGE@$DIFF_DIGEST" "/base/$(basename "$base_json")" /head/openapi.json "$@"
    fi
}

# ls-remote sorts in version order and, unlike a glob refspec in `git fetch` (which exits 1 when nothing matches),
# is quiet when there is no tag. Only the newest tag is then fetched, shallowly.
# Only final releases (vMAJOR.MINOR.PATCH) count: a prerelease such as v1.0.0-rc1 is not a contract callers hold.
# ls-remote runs on its own so that a network or auth failure stops the script (set -e) instead of looking like
# "no release yet"; only the grep, which exits 1 when nothing matches, is allowed to fail.
tags="$(git ls-remote --tags --refs --sort=-v:refname origin 'v*')"
tag="$(printf '%s\n' "$tags" | sed 's|.*refs/tags/||' | { grep -E '^v[0-9]+\.[0-9]+\.[0-9]+$' || true; } | sed -n 1p)"
if [ -n "$tag" ]; then
    git fetch --no-tags --depth=1 origin "refs/tags/$tag:refs/tags/$tag"
    baseline="refs/tags/$tag"
    label="release $tag"
    flag=--fail-on-incompatible
else
    git fetch --no-tags --depth=1 origin "$BASE_REF"
    baseline="$(git rev-parse FETCH_HEAD)"
    label="$BASE_REF"
    flag=
    echo "::notice::No v* release yet, so the OpenAPI contract is advisory: the change log against $BASE_REF is printed for review, and a breaking change is enforced from the first v* release."
fi

# A published contract is not deleted: a spec in the baseline must still exist here.
while IFS= read -r spec; do
    if [ ! -f "$spec" ]; then
        echo "::error::$spec exists in $label but this change deletes it."
        exit 1
    fi
done < <(git ls-tree -r --name-only "$baseline" | grep -E '^[^/]+/openapi\.json$' || true)

for spec in */openapi.json; do
    module="$(dirname "$spec")"
    if git cat-file -e "$baseline:$spec" 2>/dev/null; then
        git show "$baseline:$spec" > "$work/$module.json"
        run_diff "$work/$module.json" "$module" ${flag:+"$flag"}
    else
        echo "$label has no $spec: nothing to compare, so this passes."
    fi
done
