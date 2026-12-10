#!/bin/bash
# ============================================================================
# Compares each service's committed */openapi.json with the published contract.
# Run from the repository root by ci.yml's "openapi-diff" step (pull requests only).
#
# Usage: ci-openapi-diff.sh BASE_REF
#
# The rule (owner, 2026-12-08, narrowed 2026-12-10): a breaking change is judged against the latest RELEASE, the
# newest final `vX.Y.Z` tag in semantic version order, because that is the contract callers actually hold. It is
# enforced only from v1.0.0 (semver: a 0.x release may break the API; ADR-0028).
#   - Newest final tag is v1.0.0 or higher: a spec in the release must still exist here, and every spec present in
#     both is diffed with --fail-on-incompatible. A spec the release lacks (a new service) passes.
#   - Newest final tag is v0.x.y: the same comparison against that tag, but advisory. No --fail-on-incompatible, the
#     full change log is printed, and a ::notice says v0.x releases may break the API and enforcement starts at
#     v1.0.0. Deleting a published spec is a breaking change too, so it is advisory here as well (a ::warning names it).
#   - No tag at all (true until the first release): each spec that exists on the PR's base branch is diffed against it
#     WITHOUT --fail-on-incompatible, and a ::notice says so. A deleted spec only warns here as well.
# Nothing is enforced before v1.0.0.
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
enforce=true
if [ -n "$tag" ]; then
    git fetch --no-tags --depth=1 origin "refs/tags/$tag:refs/tags/$tag"
    baseline="refs/tags/$tag"
    label="release $tag"
    major="${tag#v}"
    major="${major%%.*}"
    if [ "$major" -ge 1 ]; then
        flag=--fail-on-incompatible
    else
        enforce=false
        flag=
        echo "::notice::The newest release is $tag, and v0.x releases may break the API, so the OpenAPI contract is advisory: the change log against $tag is printed for review, and a breaking change (a deleted spec included) is enforced from v1.0.0."
    fi
else
    git fetch --no-tags --depth=1 origin "$BASE_REF"
    baseline="$(git rev-parse FETCH_HEAD)"
    label="$BASE_REF"
    flag=
    enforce=false
    echo "::notice::No v* release yet, so the OpenAPI contract is advisory: the change log against $BASE_REF is printed for review, and a breaking change is enforced from the first v* release."
fi

# A published contract is not deleted: a spec in the baseline must still exist here. Before v1.0.0 a release is
# allowed to break the API, and deleting a spec is breaking, so before v1.0.0 (a v0.x release or none) it only warns.
while IFS= read -r spec; do
    if [ ! -f "$spec" ]; then
        if [ "$enforce" = true ]; then
            echo "::error::$spec exists in $label but this change deletes it."
            exit 1
        fi
        echo "::warning::$spec exists in $label but this change deletes it. That is allowed before v1.0.0."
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
