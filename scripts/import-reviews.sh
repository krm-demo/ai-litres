#!/usr/bin/env bash
# Sends the files of scripts/reader-reviews.py to the library. Safe to repeat: the reviews of a book are replaced.
#
#   scripts/import-reviews.sh <url> <directory>
#
# The owner's key comes from AI_LITRES_KEY, else from ~/.config/ai-litres/key (scripts/deploy.sh). Needs: curl, jq.
set -euo pipefail

URL="${1:?usage: scripts/import-reviews.sh <url> <directory>}"
DIR="${2:?usage: scripts/import-reviews.sh <url> <directory>}"
KEY="${AI_LITRES_KEY:-$(cat "${AI_LITRES_KEY_FILE:-$HOME/.config/ai-litres/key}")}"
sha256() { if command -v sha256sum >/dev/null; then sha256sum; else shasum -a 256; fi | cut -d' ' -f1; }  # Linux / macOS

SAVED=0
REJECTED=0
for FILE in "$DIR"/*.json; do
  # The key goes through a config on file descriptor 3, so it is not visible in the list of processes.
  ANSWER=$(curl -sS --fail-with-body -X POST "${URL%/}/api/v1/reviews/import" \
    -H 'content-type: application/json' -H "x-amz-content-sha256: $(sha256 <"$FILE")" --data-binary "@$FILE" \
    -K /dev/fd/3 3<<<"header = \"authorization: Bearer $KEY\"") || {
    echo "$FILE failed: $ANSWER" >&2
    exit 1
  }
  SAVED=$((SAVED + $(jq .saved <<<"$ANSWER")))
  REJECTED=$((REJECTED + $(jq '.rejected | length' <<<"$ANSWER")))
  jq -r '.rejected[] | "rejected: book \(.id): \(.error)"' <<<"$ANSWER" >&2
  echo "$FILE"
done
echo "books with reviews: saved $SAVED, rejected $REJECTED"
[ "$REJECTED" -eq 0 ]
