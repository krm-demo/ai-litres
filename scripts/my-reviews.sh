#!/usr/bin/env bash
# Turns the owner's own litres reviews into a JSON array for scripts/import.sh. Of several reviews of one book the
# newest wins. Safe to repeat with a longer file: a book that is not in it keeps its review. The site shows them
# to everybody, but the file and the result never go into this repository.
#
#   scripts/my-reviews.sh <my-reviews.json> > mine.json
#   scripts/import.sh <url> mine.json
#
#   my-reviews.json  [{litres_id, title, rating, text, created_at}]
#
# Needs: jq.
set -euo pipefail

jq 'group_by(.litres_id) | map(max_by(.created_at)
  | {litres_id, title, my_rating: .rating, my_review: .text, my_reviewed_at: .created_at}
  | with_entries(select(.value != null)))' "${1:?usage: scripts/my-reviews.sh <my-reviews.json>}"
