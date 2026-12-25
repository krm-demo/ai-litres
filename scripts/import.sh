#!/usr/bin/env bash
# Sends a litres export (a JSON array of books) to the library, 200 books at a time. Safe to repeat: it refreshes the
# fields in the file and keeps everything else, like the status or finish date recorded by hand. Where a book has
# date_written_at, the year in library/original-years.json wins over it.
#
#   scripts/import.sh <url> <file.json>
#
# The owner's key comes from AI_LITRES_KEY, else from ~/.config/ai-litres/key (scripts/deploy.sh). Needs: curl, jq.
set -euo pipefail

URL="${1:?usage: scripts/import.sh <url> <file.json>}"
FILE="${2:?usage: scripts/import.sh <url> <file.json>}"
KEY="${AI_LITRES_KEY:-$(cat "${AI_LITRES_KEY_FILE:-$HOME/.config/ai-litres/key}")}"
YEARS="$(dirname "$0")/../library/original-years.json"
SIZE=200
sha256() { if command -v sha256sum >/dev/null; then sha256sum; else shasum -a 256; fi | cut -d' ' -f1; }  # Linux / macOS

TOTAL=$(jq 'if type == "array" then length else error("not a JSON array") end' "$FILE")
SAVED=0
REJECTED=0
for ((i = 0; i < TOTAL; i += SIZE)); do
  # The key goes through a config on file descriptor 3, so it is not visible in the list of processes.
  # CloudFront signs the request for the Lambda and needs the SHA-256 of the body for that.
  BOOKS=$(jq -c --slurpfile years "$YEARS" --argjson i "$i" --argjson size "$SIZE" '
    ($years[0] | map({key: (.litres_id | tostring), value: .date_written_at}) | from_entries) as $right
    | .[$i:$i + $size]
    | map(if has("date_written_at") then .date_written_at = ($right[.litres_id | tostring] // .date_written_at) else . end)
  ' "$FILE")
  ANSWER=$(printf '%s' "$BOOKS" | curl -sS --fail-with-body -X POST "${URL%/}/api/v1/books/import" \
    -H 'content-type: application/json' -H "x-amz-content-sha256: $(printf '%s' "$BOOKS" | sha256)" --data-binary @- -K /dev/fd/3 3<<<"header = \"authorization: Bearer $KEY\"") || {
    echo "books $i-$((i + SIZE - 1)) failed: $ANSWER" >&2
    exit 1
  }
  SAVED=$((SAVED + $(jq .saved <<<"$ANSWER")))
  REJECTED=$((REJECTED + $(jq '.rejected | length' <<<"$ANSWER")))
  jq -r --argjson from "$i" '.rejected[] | "rejected: book \(.index + $from) (litres \(.litres_id)): \(.error)"' <<<"$ANSWER" >&2
  echo "$((i + SIZE < TOTAL ? i + SIZE : TOTAL)) of $TOTAL"
done
echo "saved $SAVED, rejected $REJECTED"
[ "$REJECTED" -eq 0 ]
