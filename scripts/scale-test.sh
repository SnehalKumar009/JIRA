#!/usr/bin/env bash
# M4 exit criterion: the issue view works against the target-scale dataset (FEATURES §5).
# Runs a separate, throwaway stack (project tracker-scale, its own env file and port), loads
# 100 projects × 1,000 issues with history and comments, times the main read paths, then removes
# the stack and its data. Your own stack and data are not touched.
#   scripts/scale-test.sh           # run and tear down
#   scripts/scale-test.sh --keep    # leave the scale stack running to explore
set -euo pipefail
export COMPOSE_PROJECT_NAME=tracker-scale
export TRACKER_ENV_FILE="$(cd "$(dirname "$0")/.." && pwd)/.env.scale"
source "$(dirname "$0")/lib.sh"

keep="${1:-}"
if [[ ! -f "$ENV_FILE" ]]; then
    "$REPO_ROOT/scripts/init-env.sh" 2>/dev/null  # writes $ENV_FILE with fresh secrets
    sed -i 's/^TRACKER_HTTPS_PORT=.*/TRACKER_HTTPS_PORT=9443/' "$ENV_FILE"
    source "$REPO_ROOT/scripts/lib.sh"            # pick up the scale stack's port
fi
cleanup() {
    if [[ "$keep" != "--keep" ]]; then
        log "Removing the scale stack"
        compose down -v > /dev/null 2>&1 || true
    fi
}
trap cleanup EXIT

log "Starting the scale stack on port $HTTPS_PORT"
compose up -d --wait --build > /dev/null 2>&1 || { compose logs --tail 50 >&2; fail "the scale stack did not start"; }
if [[ "$(compose exec -T postgres psql -U postgres -d tracker -tAc "SELECT count(*) FROM project WHERE key LIKE 'SEED%'")" == "0" ]]; then
    log "Loading 100 projects × 1,000 issues"
    start=$(date +%s)
    compose exec -T postgres psql -q -U postgres -d tracker < "$REPO_ROOT/infra/scale/seed.sql"
    log "Loaded in $(( $(date +%s) - start ))s"
    # Projects made by SQL get their default board (M6) when the app starts.
    compose restart app > /dev/null 2>&1
    compose up -d --wait > /dev/null 2>&1 || fail "the app did not restart"
fi
compose exec -T postgres psql -U postgres -d tracker -tAc \
    "SELECT 'issues: ' || (SELECT count(*) FROM issue) || ', history groups: ' || (SELECT count(*) FROM change_group)
       || ', history items: ' || (SELECT count(*) FROM change_item) || ', comments: ' || (SELECT count(*) FROM comment)" \
    | while read -r line; do log "$line"; done

# A throwaway access token for the seeded admin, made directly in this stack's database.
token="trk_pat_$(openssl rand -base64 32 | tr '+/' '-_' | tr -d '=')"
hash="$(printf '%s' "$token" | openssl dgst -sha256 -r | cut -d' ' -f1)"
compose exec -T postgres psql -q -U postgres -d tracker -c "INSERT INTO personal_access_token
    (user_id, name, token_hash, display_prefix, scopes, expires_at)
    VALUES ('00000000-0000-0000-5ca1-000000000000', 'scale test', decode('$hash', 'hex'), '${token:0:12}',
            ARRAY['read'], now() + interval '1 hour')" > /dev/null

export_ca
timed() {  # timed <label> <path> <max-seconds>
    local out
    out="$(https_get -H "Authorization: Bearer $token" -o /dev/null -w '%{http_code} %{time_total}' "$TRACKER_URL$2")"
    local code="${out% *}" seconds="${out#* }"
    [[ "$code" == "200" ]] || fail "$1 returned HTTP $code"
    log "$(printf '%-34s %6.3fs' "$1" "$seconds")"
    awk -v s="$seconds" -v max="$3" 'BEGIN { exit !(s < max) }' || fail "$1 took ${seconds}s (bound ${3}s)"
}
https_get -H "Authorization: Bearer $token" -o /dev/null "$TRACKER_URL/api/v1/issues/SEED050-500"  # warm up
timed "Project list (100 projects)"     "/api/v1/projects"                           2
timed "Issue list, first page"           "/api/v1/projects/SEED050/issues?limit=50"  1
timed "Issue list, deep page"            "/api/v1/projects/SEED050/issues?limit=50&before=100" 1
timed "Issue view"                       "/api/v1/issues/SEED050-500"                 1
timed "Issue history"                    "/api/v1/issues/SEED050-500/history"         1
timed "Comments"                         "/api/v1/issues/SEED050-500/comments"        1
# JQL (M5): common query shapes over all 100,000 issues, with the permission filter and a total.
jql() { python3 -c 'import sys, urllib.parse; print(urllib.parse.quote(sys.argv[1]))' "$1"; }
timed "JQL: everything, newest first"    "/api/v1/search?jql=" 1
timed "JQL: project and status"          "/api/v1/search?jql=$(jql 'project = SEED050 AND status = "In Progress" ORDER BY priority DESC')" 1
timed "JQL: assignee, not done"          "/api/v1/search?jql=$(jql 'assignee = seed-user7 AND statusCategory != Done')" 1
timed "JQL: label, recently updated"     "/api/v1/search?jql=$(jql 'labels = auth ORDER BY updated DESC')" 1
timed "JQL: unassigned bugs"             "/api/v1/search?jql=$(jql 'type = Bug AND assignee IS EMPTY ORDER BY key')" 1
timed "JQL: several projects by key"     "/api/v1/search?jql=$(jql 'project in (SEED001, SEED002, SEED003) ORDER BY key DESC')" 1
# Board (M6): all four columns of a 1,000-issue project in rank order, with exact totals.
board="$(https_get -H "Authorization: Bearer $token" "$TRACKER_URL/api/v1/projects/SEED050/boards" \
    | python3 -c 'import json, sys; print(json.load(sys.stdin)[0]["id"])')"
timed "Board, all columns"               "/api/v1/boards/$board/cards" 1
timed "Board configuration"              "/api/v1/boards/$board" 1
timed "Card moves (while dragging)"      "/api/v1/issues/SEED050-500/moves" 1
"$REPO_ROOT/scripts/measure-memory.sh"
log "Scale test passed"
