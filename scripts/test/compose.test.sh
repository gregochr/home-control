#!/bin/bash
# Tests compose.yaml's resolved configuration (`docker compose config`, which needs no daemon): every service has the
# same hardening, the same healthcheck and a fallback image that deploy.sh replaces, and only hue-service holds a
# secret. A new service that forgets the shared anchor, or a secret given to the wrong one, fails here.

HERE="$(cd "$(dirname "$0")" && pwd)"
# shellcheck source=/dev/null
. "$HERE/helpers.sh"
COMPOSE="$HERE/../../compose.yaml"

for tool in docker jq; do
    if ! command -v "$tool" >/dev/null 2>&1; then
        echo "$tool is required to run this test (CI's ubuntu-latest has docker with compose v2 and jq)"
        exit 1
    fi
done
if ! docker compose version >/dev/null 2>&1; then
    echo "docker compose v2 is required to run this test (the 'docker compose' plugin)"
    exit 1
fi

WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT

# compose.yaml mounts ./config.yaml, ./music (music-service only) and the secret ./secrets/hue.app-key, so stubs sit next to the copy.
mkdir -p "$WORK/secrets"
cp "$COMPOSE" "$WORK/compose.yaml"
echo "home: {}" > "$WORK/config.yaml"
echo "stub" > "$WORK/secrets/hue.app-key"

if ! CONFIG=$(docker compose --project-directory "$WORK" -f "$WORK/compose.yaml" config --format json 2>"$WORK/err"); then
    cat "$WORK/err"
    bad "docker compose config accepts compose.yaml"
    finish_tests
    exit 1
fi
ok "docker compose config accepts compose.yaml"

echo "the services"
assert_eq "exactly the five apps" "admin-app deck-adapter hue-service music-service sonos-service" \
    "$(jq -r '.services | keys | join(" ")' <<< "$CONFIG")"

for service in admin-app deck-adapter hue-service music-service sonos-service; do
    echo "$service"
    s=".services[\"$service\"]"
    assert_eq "host network" "host" "$(jq -r "$s.network_mode" <<< "$CONFIG")"
    assert_eq "read-only root file system" "true" "$(jq -r "$s.read_only" <<< "$CONFIG")"
    assert_eq "every capability dropped" "ALL" "$(jq -r "$s.cap_drop | join(\",\")" <<< "$CONFIG")"
    assert_eq "no new privileges" "no-new-privileges:true" "$(jq -r "$s.security_opt | join(\",\")" <<< "$CONFIG")"
    assert_eq "a healthcheck" "true" "$(jq "($s.healthcheck.test | length) > 0" <<< "$CONFIG")"
    assert_eq "no env_file" "false" "$(jq "$s | has(\"env_file\")" <<< "$CONFIG")"
    assert_eq "the config is read-only" "true" "$(jq "$s.volumes | map(select(.target == \"/config/config.yaml\" and .read_only == true)) | length == 1" <<< "$CONFIG")"
    assert_eq "the image is the fallback deploy.sh replaces" "true" \
        "$(jq "$s.image | test(\"^ghcr\\\\.io/gregochr/home-control-$service:set-by-deploy-sh\$\")" <<< "$CONFIG")"
done

echo "parity"
# The one difference allowed beyond the image and the secrets: music-service's mount of the music folder.
assert_eq "every service is identical but its image, secrets and music-service's music mount" "true" \
    "$(jq '[.services | to_entries[] | .key as $name | .value | del(.image, .secrets)
        | if $name == "music-service" then .volumes |= map(select(.target != "/music")) else . end]
        | unique | length == 1' <<< "$CONFIG")"

echo "the music folder"
assert_eq "only music-service mounts it" "music-service" \
    "$(jq -r '[.services | to_entries[] | select(.value.volumes | any(.target == "/music")) | .key] | join(" ")' <<< "$CONFIG")"
mount='.services["music-service"].volumes[] | select(.target == "/music")'
assert_eq "it mounts it once, beside config.yaml" "/config/config.yaml /music" \
    "$(jq -r '.services["music-service"].volumes | map(.target) | sort | join(" ")' <<< "$CONFIG")"
assert_eq "a bind mount" "bind" "$(jq -r "$mount | .type" <<< "$CONFIG")"
# The folder, not the file: a mount of the file keeps the old one after an editor replaces it.
assert_eq "of the folder ./music, not of the file in it" "music" "$(jq -r "$mount | .source | split(\"/\") | last" <<< "$CONFIG")"
assert_eq "read-only" "true" "$(jq "$mount | .read_only == true" <<< "$CONFIG")"
assert_eq "Docker never creates a missing folder" "false" "$(jq "$mount | .bind.create_host_path == true" <<< "$CONFIG")"
assert_contains "and compose.yaml says so itself" "$(sed -n '/^  music-service:/,/^secrets:/p' "$COMPOSE")" "create_host_path: false"
assert_eq "the example config reads the list from the mounted folder" "  file: /music/music.yaml" \
    "$(grep -E '^  file: /music/' "$HERE/../../config.example.yaml" | sed 's/ *#.*//')"

echo "secrets"
assert_eq "hue-service has the Hue app key" "hue.app-key" "$(jq -r '.services["hue-service"].secrets | map(.source) | join(",")' <<< "$CONFIG")"
assert_eq "sonos-service has no secret" "false" "$(jq '.services["sonos-service"] | has("secrets")' <<< "$CONFIG")"
assert_eq "deck-adapter has no secret" "false" "$(jq '.services["deck-adapter"] | has("secrets")' <<< "$CONFIG")"
assert_eq "deck-adapter waits for nothing" "false" "$(jq '.services["deck-adapter"] | has("depends_on")' <<< "$CONFIG")"
assert_eq "admin-app has no secret" "false" "$(jq '.services["admin-app"] | has("secrets")' <<< "$CONFIG")"
assert_eq "admin-app waits for nothing" "false" "$(jq '.services["admin-app"] | has("depends_on")' <<< "$CONFIG")"
assert_eq "music-service has no secret" "false" "$(jq '.services["music-service"] | has("secrets")' <<< "$CONFIG")"
assert_eq "music-service waits for nothing" "false" "$(jq '.services["music-service"] | has("depends_on")' <<< "$CONFIG")"

finish_tests
