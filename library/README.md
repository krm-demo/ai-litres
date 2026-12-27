# Index and reviews of the books

The master copy of what the context search and the book pages know about each of the 1,542 books, besides the Litres
export. One book per line, so a change of one book is a change of one line.

| File | What it has for each book |
|---|---|
| `index.json` | Places (also rivers, mountains, seas and lakes) and historical events with their role, periods, people; `places` and `events` on top link each one to the larger ones around it |
| `names/` | The lists that the rivers, mountains, seas, lakes and events are looked for with, and the corrections |
| `authors.json` | Not by book but by author: see [Authors](#authors) |
| `original-years.json` | `date_written_at` and its `source`, only for the books where litres gives the year of an edition instead of the year of the work |
| `reviews.json` | `keywords` tied to places and years, `gist` in one line, `review` in Russian and English |

The files join by the Litres id: `book_id` in the index (text), `litres_id` in the others (number). Years before
our era are negative.

## How they were made

An AI model wrote the index and the reviews, and nobody has checked them book by book: errors are possible. `processed` has the date
and the model; `basis` in the reviews (`processed.method` in the index) says what it worked from:

| `basis` | Books | Meaning |
|---|---|---|
| `text_names` | 1,534 | Names, places and years listed by a program from the whole text, the Litres description and general knowledge. The model did not read the book, so the review only says what it is about |
| `description` | 7 | The Litres description only (audiobooks and PDF) |
| `full_text` | 1 | The model read the whole book; the review also has an opinion |

The reviews are in the model's own words, without quotes from the books or from the Litres descriptions.

A single book was corrected later from what several readers tell about it at litres; such facts have the `basis` `reader_reviews` in the index.

## Rivers, mountains and historical events

These were not written by the model: `scripts/count-names.py` counted the names of `names/features.txt` and
`names/events.txt` in the texts of 1,527 books, and `scripts/tag-names.py` turned the counts into tags by one rule. `basis`
says where a tag comes from: `text_count` (then `mentions` is the count) or `review` (a keyword of the review).

| `role` | When | On the page |
|---|---|---|
| `main` | Named very often, or an event among the keywords of the review | Shown |
| `episode` | Named several times | Shown |
| `mentioned` | Named a few times; or an event outside the years of the book, named at least 8 times | Only found by a search |

A name that is rarer than that is left out. Some names mean other things too (Лена is a person, Урал a truck), so
those count only next to words such as "река" or "на берегу". Errors are still possible: a wrong tag goes into `not` of
`names/fixes.json`, a missing name into one of the lists. A new name needs a new count, a correction does not.

## Original years

Litres often has the year of a later edition as the year when a book was written. `original-years.json` has the right
one for the books where that was found, each with a source, approved by the owner. `scripts/import.sh` puts these years
in place of the litres ones, so a new export does not bring the wrong ones back. To correct another book, add a line and
import the export again. Import a year before our era only into a service that already has the code for it.

## Authors

`authors.json` has one author per line: `names` as they stand on the books, the years of life, a few sentences in Russian and
English, the articles in Wikipedia, the Wikidata id, and the photo with the name of its author, its licence and its page.

An AI model compiled the texts (`written_by`) from what `sources` names and from general knowledge, in its own words, and nobody has
checked them one by one: errors are possible. Everybody was matched to Wikipedia by their books, not only by the name, because
there are many namesakes. An author about whom nothing certain was found is not in the file.

The photos are from Wikimedia Commons and only under licences that allow this use; the page names the author and the licence
under each one, and says when a photo was cropped. The photos at litres have no such licence, so they are not used. The files
are not here but in the bucket of pictures.

To correct an author, edit the line and run `scripts/import-authors.sh <url>`.

## Change and load

Edit the line of the book (for rivers, mountains and events, the files in `names/`), then build and import the details as in the [README](../README.md#deploy-aws-account-owner).

Not here, because this repository is public: purchase dates, reading status, the owner's ratings and reviews, texts of the books,
descriptions and reviews from Litres.
