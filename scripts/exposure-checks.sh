#!/usr/bin/env bash
#
# Scripted checks (S1-S18) from the "Prod API exposure checklist" Confluence page, run through APIM
# against any API with credentials you already hold. Every input is an environment variable.
#
#   ENVIRONMENT=prod API_URL=https://sps-api-mgmt.api.hmcts.net/amp/rcc \
#   REQUEST_PATH=courthouses/57323172-1083-454d-8ab7-2455a8b993e7 \
#   AUDIENCE=b9981a51-e37c-4799-a642-d77af97a7fd6 CLIENT_ID=... CLIENT_SECRET=... SUB_KEY=... \
#   ./scripts/exposure-checks.sh
#
# Required:
#   ENVIRONMENT               sbox, demo or prod, which picks the Entra tenant
#   API_URL                   the API's base URL on the gateway
#   REQUEST_PATH              any GET that should return 200; its last segment is replaced for the
#                             bad-input probes
#   AUDIENCE                  the API's entra_client_id from its api repo's infrastructure/<env>.tfvars
#   CLIENT_ID, CLIENT_SECRET  a client holding ROLE on AUDIENCE
#   SUB_KEY                   the API's subscription key
#
# Optional, each check is SKIPped without its own. The OTHER_ values are a second API in the same
# environment:
#   OTHER_SUB_KEY             the other API's subscription key (S3)
#   OTHER_AUDIENCE            the other API's audience (S7)
#   OTHER_CLIENT_ID           a client holding ROLE on the other API but not on this one (S7, S9)
#   OTHER_CLIENT_SECRET
#   TOKEN                     a token to use instead of getting one for CLIENT_ID, e.g. one from
#                             another environment to see the gateway refuse it
#   EXPIRED_TOKEN             a token for AUDIENCE (S6). Each run prints its own, ready to paste in;
#                             S6 fails until that token expires, then passes
#   ROLE                      role the client must hold, default app.read
#   PACE                      seconds between calls, default 2, to stay under per-key rate limits
#
# Needs the HMCTS VPN.
set -uo pipefail

die () { printf '%s\n' "$*" >&2; exit 2; }
command -v jq >/dev/null || die "jq is needed: brew install jq"

MISSING=""
for name in ENVIRONMENT API_URL REQUEST_PATH AUDIENCE CLIENT_ID CLIENT_SECRET SUB_KEY; do
  [ -n "${!name:-}" ] || MISSING+=" $name"
done
[ -z "$MISSING" ] || die "Missing:$MISSING. See the top of $0 for what each one is."

case "$ENVIRONMENT" in
  sbox) TENANT=d44f885c-4fac-47bf-afde-d7d861ec4d7b ;;
  demo) TENANT=db827888-77df-4707-b3d9-24a3dfe32889 ;;
  prod) TENANT=0d0315f6-3c04-4edb-ac37-b05f580cc122 ;;
  *)    die "ENVIRONMENT must be sbox, demo or prod, not $ENVIRONMENT" ;;
esac

BASE=${API_URL%/}
REQUEST_PATH=${REQUEST_PATH#/}

ROLE=${ROLE:-app.read}
PACE=${PACE:-2}
URL="$BASE/$REQUEST_PATH"
PARENT=${URL%/*}
OUT=$(mktemp -d)
PASSES=0 FAILS=0 SKIPS=0

pass () { PASSES=$((PASSES + 1)); printf '\033[32mPASS\033[0m %-8s %s\n' "$1" "$2"; }
fail () { FAILS=$((FAILS + 1));   printf '\033[31mFAIL\033[0m %-8s %s - %s\n' "$1" "$2" "$3"; }
skip () { SKIPS=$((SKIPS + 1));   printf '\033[33mSKIP\033[0m %-8s %s - %s\n' "$1" "$2" "$3"; }

# check <id> <description> <expected status regex> <curl args...>
check () {
  local id=$1 desc=$2 expect=$3; shift 3
  local code
  code=$(curl -sS -o "$OUT/$id.body" -D "$OUT/$id.headers" -w '%{http_code}' --max-time 20 "$@" 2>"$OUT/$id.err")
  sleep "$PACE"
  if [[ $code =~ ^($expect)$ ]]; then pass "$id" "$desc ($code)"; else fail "$id" "$desc" "expected $expect, got $code"; fi
}

# token_for <audience or scope> [clientId] [clientSecret]
token_for () {
  local scope=$1
  [[ $scope == */.default ]] || scope="$scope/.default"
  curl -sS -X POST "https://login.microsoftonline.com/$TENANT/oauth2/v2.0/token" \
    -d "client_id=${2:-$CLIENT_ID}" --data-urlencode "client_secret=${3:-$CLIENT_SECRET}" \
    -d grant_type=client_credentials --data-urlencode "scope=$scope" | jq -r '.access_token // empty'
}

claims () { b64url_decode "$(cut -d. -f2 <<<"$1")"; }
has_role () { claims "$1" | jq -e --arg role "$ROLE" '.roles // [] | index($role)' >/dev/null; }
expiry () { claims "$1" | jq -r '.exp'; }
at () { date -r "$1" '+%H:%M:%S %d %b' 2>/dev/null || date -d "@$1" '+%H:%M:%S %d %b'; }

b64url_encode () { openssl base64 -A | tr '+/' '-_' | tr -d '='; }
b64url_decode () {
  local s
  s=$(tr '_-' '/+' <<<"$1")
  while (( ${#s} % 4 )); do s+="="; done
  openssl base64 -d -A <<<"$s"
}

echo "Running against $ENVIRONMENT: $BASE (tenant $TENANT, audience $AUDIENCE)"
echo "Responses saved in $OUT"

TOKEN=${TOKEN:-$(token_for "$AUDIENCE")}
[ -n "$TOKEN" ] || die "Could not get a token for $AUDIENCE with CLIENT_ID $CLIENT_ID"
IFS=. read -r JWT_HEADER JWT_PAYLOAD JWT_SIG <<<"$TOKEN"
has_role "$TOKEN" \
  || die "The token has no $ROLE role, so the happy path cannot pass. Check the role assignment."

AUTH=(-H "Authorization: Bearer $TOKEN")
KEY=(-H "Ocp-Apim-Subscription-Key: $SUB_KEY")
CORR=(-H "X-Correlation-Id: $(uuidgen | tr 'A-Z' 'a-z')")

printf '\n\033[1mHappy path\033[0m\n'
check S1 "Valid token + sub key + correlation id" '200' "${AUTH[@]}" "${KEY[@]}" "${CORR[@]}" "$URL"
jq -e 'length > 0' "$OUT/S1.body" >/dev/null 2>&1 \
  || fail S1-body "Data returned as JSON" "body was not non-empty JSON"

printf '\n\033[1mSubscription key\033[0m\n'
check S2 "No sub key" '401' "${AUTH[@]}" "${CORR[@]}" "$URL"
if [ -n "${OTHER_SUB_KEY:-}" ]; then
  check S3 "Sub key for a different product" '401' "${AUTH[@]}" -H "Ocp-Apim-Subscription-Key: $OTHER_SUB_KEY" "${CORR[@]}" "$URL"
else
  skip S3 "Sub key for a different product" "set OTHER_SUB_KEY"
fi

printf '\n\033[1mToken\033[0m\n'
check S5 "No Authorization header" '401' "${KEY[@]}" "${CORR[@]}" "$URL"
if [ -z "${EXPIRED_TOKEN:-}" ]; then
  skip S6 "Expired token" "set EXPIRED_TOKEN to this run's token (below)"
elif [ "$(claims "$EXPIRED_TOKEN" | jq -r '.aud')" != "$AUDIENCE" ]; then
  fail S6 "Expired token" "EXPIRED_TOKEN is for audience $(claims "$EXPIRED_TOKEN" | jq -r '.aud'), not $AUDIENCE, so a 401 would prove nothing. Use this run's token (below)"
else
  check S6 "Expired token (expires $(at "$(expiry "$EXPIRED_TOKEN")"))" '401' -H "Authorization: Bearer $EXPIRED_TOKEN" "${KEY[@]}" "${CORR[@]}" "$URL"
fi
GRAPH_TOKEN=$(token_for "https://graph.microsoft.com/.default")
if [ -n "$GRAPH_TOKEN" ]; then
  check S7-graph "Token for Microsoft Graph" '401' -H "Authorization: Bearer $GRAPH_TOKEN" "${KEY[@]}" "${CORR[@]}" "$URL"
else
  skip S7-graph "Token for Microsoft Graph" "could not get a Graph token"
fi
if [ -n "${OTHER_AUDIENCE:-}" ] && [ -n "${OTHER_CLIENT_ID:-}" ] && [ -n "${OTHER_CLIENT_SECRET:-}" ]; then
  OTHER_API_TOKEN=$(token_for "$OTHER_AUDIENCE" "$OTHER_CLIENT_ID" "$OTHER_CLIENT_SECRET")
  if [ -n "$OTHER_API_TOKEN" ] && has_role "$OTHER_API_TOKEN"; then
    check S7-pair "Valid token for the other API" '401' -H "Authorization: Bearer $OTHER_API_TOKEN" "${KEY[@]}" "${CORR[@]}" "$URL"
  else
    fail S7-pair "Valid token for the other API" "OTHER_CLIENT_ID got no token carrying $ROLE for $OTHER_AUDIENCE"
  fi
  NO_ROLE_TOKEN=$(token_for "$AUDIENCE" "$OTHER_CLIENT_ID" "$OTHER_CLIENT_SECRET")
  if [ -z "$NO_ROLE_TOKEN" ]; then
    skip S9 "Token without $ROLE" "Entra issued OTHER_CLIENT_ID no token for $AUDIENCE"
  elif has_role "$NO_ROLE_TOKEN"; then
    skip S9 "Token without $ROLE" "OTHER_CLIENT_ID holds $ROLE here too; pair a client that only holds the other API"
  else
    check S9 "Token without $ROLE" '401|403' -H "Authorization: Bearer $NO_ROLE_TOKEN" "${KEY[@]}" "${CORR[@]}" "$URL"
  fi
else
  skip S7-pair "Valid token for the other API" "set OTHER_AUDIENCE, OTHER_CLIENT_ID and OTHER_CLIENT_SECRET"
  skip S9 "Token without $ROLE" "set OTHER_AUDIENCE, OTHER_CLIENT_ID and OTHER_CLIENT_SECRET"
fi
TAMPERED_SIG="${JWT_SIG:0:10}$([ "${JWT_SIG:10:1}" = A ] && echo B || echo A)${JWT_SIG:11}"
check S10-sig "Tampered signature" '401' -H "Authorization: Bearer $JWT_HEADER.$JWT_PAYLOAD.$TAMPERED_SIG" "${KEY[@]}" "${CORR[@]}" "$URL"
NONE_HEADER=$(printf '{"alg":"none","typ":"JWT"}' | b64url_encode)
check S10-none "alg: none" '401' -H "Authorization: Bearer $NONE_HEADER.$JWT_PAYLOAD." "${KEY[@]}" "${CORR[@]}" "$URL"
FUTURE_PAYLOAD=$(b64url_decode "$JWT_PAYLOAD" | jq -c --argjson nbf $(( $(date +%s) + 3600 )) '.nbf = $nbf' | b64url_encode)
check S10-nbf "Future nbf" '401' -H "Authorization: Bearer $JWT_HEADER.$FUTURE_PAYLOAD.$JWT_SIG" "${KEY[@]}" "${CORR[@]}" "$URL"

printf '\n\033[1mSurface\033[0m\n'
for method in POST PUT DELETE PATCH TRACE OPTIONS; do
  check "S11-$method" "$method on a GET-only resource" '4[0-9][0-9]' -X "$method" "${AUTH[@]}" "${KEY[@]}" "${CORR[@]}" "$URL"
done
for path in actuator/health actuator/env swagger-ui/index.html v3/api-docs does-not-exist; do
  check "S12-$(tr / - <<<"$path")" "/$path through the gateway" '404' "${AUTH[@]}" "${KEY[@]}" "${CORR[@]}" "$BASE/$path"
done
check S13-http "Plain HTTP" '000|30[1278]|40[0-9]' "${AUTH[@]}" "${KEY[@]}" "${CORR[@]}" "${URL/https:/http:}"
check S13-tls "TLS 1.1 or lower" '000' --tlsv1.0 --tls-max 1.1 "${AUTH[@]}" "${KEY[@]}" "${CORR[@]}" "$URL"

printf '\n\033[1mInput\033[0m\n'
check S14-404 "Unknown id" '404' "${AUTH[@]}" "${KEY[@]}" "${CORR[@]}" "$PARENT/$(uuidgen | tr 'A-Z' 'a-z')"
check S17-uuid "Id not a UUID" '400|404' "${AUTH[@]}" "${KEY[@]}" "${CORR[@]}" "$PARENT/not-a-uuid"
check S17-huge "Id of 5000 chars" '400|404|414' "${AUTH[@]}" "${KEY[@]}" "${CORR[@]}" "$PARENT/$(printf 'x%.0s' $(seq 1 5000))"
check S17-trav "Path traversal in id" '400|404' "${AUTH[@]}" "${KEY[@]}" "${CORR[@]}" "$PARENT/..%2F..%2Factuator%2Fenv"
check S17-null "Null byte in id" '400|404' "${AUTH[@]}" "${KEY[@]}" "${CORR[@]}" "$PARENT/%00"
check S17-sql "SQL-ish id" '400|404' "${AUTH[@]}" "${KEY[@]}" "${CORR[@]}" "$PARENT/%27%20OR%201%3D1--"

check S18 "No X-Correlation-Id" '200' "${AUTH[@]}" "${KEY[@]}" "$URL"
grep -qi '^x-correlation-id:' "$OUT/S18.headers" \
  || fail S18-hdr "Gateway sets X-Correlation-Id when none is sent" "no X-Correlation-Id in the response"

printf '\n\033[1mCORS\033[0m\n'
EVIL=https://exposure-check.example.com
check S16-pre "CORS preflight from $EVIL" '[0-9]+' -X OPTIONS -H "Origin: $EVIL" -H "Access-Control-Request-Method: GET" "$URL"
check S16-get "GET with Origin $EVIL" '[0-9]+' -H "Origin: $EVIL" "${AUTH[@]}" "${KEY[@]}" "${CORR[@]}" "$URL"
for id in S16-pre S16-get; do
  allowed=$(grep -i '^access-control-allow-origin:' "$OUT/$id.headers" | tr -d '\r' | cut -d' ' -f2-)
  if [ "$allowed" = "*" ] || [ "$allowed" = "$EVIL" ]; then
    fail "$id-acao" "Access-Control-Allow-Origin" "allows $allowed"
  else
    pass "$id-acao" "Access-Control-Allow-Origin not open (${allowed:-absent})"
  fi
done

printf '\n\033[1mLeakage across every response\033[0m\n'
LEAKS=$(grep -l -i -E 'exception|\.java:[0-9]+|stack ?trace|springframework|hibernate|sqlstate|cjscp|svc\.cluster\.local|ccp-marketplace|prdamp' "$OUT"/*.body 2>/dev/null)
if [ -n "$LEAKS" ]; then fail S14 "Error bodies" "internal detail in: $(xargs -n1 basename <<<"$LEAKS" | tr '\n' ' ')"; else pass S14 "No stack traces or internal hosts in bodies"; fi
HEADER_LEAKS=$(grep -H -i -E '^(server|x-powered-by|x-aspnet-version|x-aspnetmvc-version):|cjscp|svc\.cluster\.local|ccp-marketplace|prdamp' "$OUT"/*.headers 2>/dev/null \
  | grep -v -i -E ':server: Microsoft-Azure-Application-Gateway/v2.?$' \
  | sed "s|$OUT/||" | tr -d '\r' | sort -u -t: -k2)
if [ -n "$HEADER_LEAKS" ]; then fail S15 "Response headers" "$(printf '\n%s' "$HEADER_LEAKS")"; else pass S15 "No server, framework or backend headers"; fi

printf '\nThis run'"'"'s token, for S6 after %s:\nEXPIRED_TOKEN="%s"\n' "$(at "$(expiry "$TOKEN")")" "$TOKEN"
printf '\n%d passed, %d failed, %d skipped. Responses in %s\n' "$PASSES" "$FAILS" "$SKIPS" "$OUT"
[ "$FAILS" -eq 0 ]
