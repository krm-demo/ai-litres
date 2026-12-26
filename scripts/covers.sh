#!/usr/bin/env bash
# Gets the covers of the books from litres and makes them in several sizes (scripts/pictures.py).
#
#   scripts/covers.sh <litres-library.json> <folder>
#
# Then: scripts/upload-pictures.sh <folder>, and scripts/import.sh <url> <folder>/covers-import.json.
# Safe to repeat: what is already downloaded is not asked for again. Needs: jq, python3 with Pillow.
set -euo pipefail

BOOKS="${1:?usage: scripts/covers.sh <litres-library.json> <folder>}"
DIR="${2:?usage: scripts/covers.sh <litres-library.json> <folder>}"
mkdir -p "$DIR"
jq 'map({key: (.litres_id | tostring), value: "https://cdn.litres.ru/pub/c/cover_max1500/\(.litres_id).jpg"}) | from_entries' \
  "$BOOKS" >"$DIR/covers-sources.json"
STATUS=0
"$(dirname "$0")/pictures.py" covers "$DIR/covers-sources.json" "$DIR" || STATUS=$?  # the covers that were made still count
jq --slurpfile covers "$DIR/covers.json" \
  'map({litres_id, title, cover: $covers[0][.litres_id | tostring]} | select(.cover))' "$BOOKS" >"$DIR/covers-import.json"
echo "$(jq length "$DIR/covers-import.json") books with a cover in $DIR/covers-import.json"
exit "$STATUS"
