#!/usr/bin/env bash
# Sends library/authors.json to the library. Safe to repeat: what was known about each author in it is replaced.
# Upload the photos first (scripts/upload-pictures.sh), or the pages point at pictures that are not there yet.
#
#   scripts/import-authors.sh <url> [<authors.json>]
#
# The owner's key comes from AI_LITRES_KEY, else from ~/.config/ai-litres/key (scripts/deploy.sh). Needs: curl, jq.
set -euo pipefail

URL="${1:?usage: scripts/import-authors.sh <url> [<authors.json>]}"
FILE="${2:-$(dirname "$0")/../library/authors.json}"
KEY="${AI_LITRES_KEY:-$(cat "${AI_LITRES_KEY_FILE:-$HOME/.config/ai-litres/key}")}"
sha256() { if command -v sha256sum >/dev/null; then sha256sum; else shasum -a 256; fi | cut -d' ' -f1; }  # Linux / macOS

SAVED=0
REJECTED=0
TOTAL=$(jq length "$FILE")
for ((FROM = 0; FROM < TOTAL; FROM += 250)); do
  BODY=$(jq -c ".[$FROM:$((FROM + 250))]" "$FILE")
  # The key goes through a config on file descriptor 3, so it is not visible in the list of processes.
  ANSWER=$(curl -sS --fail-with-body -X POST "${URL%/}/api/v1/authors/import" \
    -H 'content-type: application/json' -H "x-amz-content-sha256: $(printf %s "$BODY" | sha256)" --data-binary @- \
    -K /dev/fd/3 3<<<"header = \"authorization: Bearer $KEY\"" < <(printf %s "$BODY")) || {
    echo "failed: $ANSWER" >&2
    exit 1
  }
  SAVED=$((SAVED + $(jq .saved <<<"$ANSWER")))
  REJECTED=$((REJECTED + $(jq '.rejected | length' <<<"$ANSWER")))
  jq -r '.rejected[] | "rejected: author \(.id): \(.error)"' <<<"$ANSWER" >&2
done
echo "authors: saved $SAVED, rejected $REJECTED"
[ "$REJECTED" -eq 0 ]
