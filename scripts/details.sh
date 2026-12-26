#!/usr/bin/env bash
# Joins what is known about the books besides the litres export into one JSON array for scripts/import.sh: places with
# the larger areas around them, periods, events, people, reviews and ratings. The result is private like the export itself.
#
#   scripts/details.sh <index.json> <ratings.json> [<reviews.json>] > details.json
#   scripts/import.sh <url> details.json
#
#   index.json    {"places": [{id, names, kind, within}], "events": [{id, names, kind, from, to, within}],
#                  "books": [{book_id, setting, places, periods, people, events, processed}]}
#   ratings.json  [{litres_id, rating_avg, rating_count, my_rating, description}]
#   reviews.json  [{litres_id, gist, review: {ru, en}, keywords, basis, processed}]
#
# Needs: jq.
set -euo pipefail

INDEX="${1:?usage: scripts/details.sh <index.json> <ratings.json> [<reviews.json>]}"
RATINGS="${2:?usage: scripts/details.sh <index.json> <ratings.json> [<reviews.json>]}"
REVIEWS="${3:-/dev/null}"

jq -n --slurpfile index "$INDEX" --slurpfile ratings "$RATINGS" --slurpfile reviews "$REVIEWS" '
  def known: with_entries(select(.value != null and .value != "" and .value != []));
  def by_id(f): map({key: (f | tostring), value: .}) | from_entries;

  ($index[0].places | by_id(.id)) as $places
  | ($ratings[0] | by_id(.litres_id)) as $rating
  | (($reviews[0] // []) | by_id(.litres_id)) as $review

  # Every larger area around a place, once.
  | def around: [recurse($places[.].within[]?)][1:] | unique;
    ([$places | keys[] | {key: ., value: (. as $id | {id: $id, names: $places[$id].names,
      kind: $places[$id].kind,
      within: ([$id | around[] | $places[.].names[]] | unique)} | known)}] | from_entries) as $described
  | ($index[0].events // [] | by_id(.id)) as $events
  # An event with the names of the larger ones that it is a part of.
  | def larger: [recurse($events[.].within[]?)][1:] | unique;
    ([$events | keys[] | . as $id | {key: ., value: ($events[$id] | {id, names, kind, from, to,
      within: [$id | larger[] | $events[.].names[]]} | known)}] | from_entries) as $history

  | [$index[0].books[]
     | ($review[.book_id] // {}) as $r
     | ($rating[.book_id] // {}) as $n
     | (.places | map(.place)) as $own
     | {
         litres_id: (.book_id | tonumber),
         title,
         setting: (if .setting == "unknown" then null else .setting end),
         # A river that is only named somewhere does not tell that the book is about its country.
         places: ([.places[] | $described[.place] + {role}
             | if .role == "mentioned" and .kind != null and (.kind | IN("river", "mountains", "sea", "lake")) then del(.within) else . end]
           # A place that only an event of the book names is worth finding too.
           + [([$r.keywords[]?.places[]?] | unique)[] | select(IN($own[]) | not) | $described[.] // empty | . + {role: "mentioned"}]),
         periods: [.periods[] | {from, to, approximate} | known],
         events: [.events[]? | $history[.event] + {role}],
         people: [.people[] | {name, kind, role} | known],
         keywords: [$r.keywords[]? | {text, en, kind, from, to, places} | known],
         gist: $r.gist,
         review_ru: $r.review.ru,
         review_en: $r.review.en,
         index_basis: ($r.basis // (.processed.method)),
         indexed_on: ($r.processed.at // .processed.at),
         indexed_by: ($r.processed.model // .processed.model),
         rating_avg: $n.rating_avg,
         rating_count: $n.rating_count,
         my_rating: $n.my_rating,
         description: $n.description
       }
     | known]'
