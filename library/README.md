# Index and reviews of the books

The master copy of what the context search and the book pages know about each of the 1,542 books, besides the Litres
export. One book per line, so a change of one book is a change of one line.

| File | What it has for each book |
|---|---|
| `index.json` | Places with their role, periods, people; `places` on top links every place to the larger areas around it |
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

## Original years

Litres often has the year of a later edition as the year when a book was written. `original-years.json` has the right
one for the books where that was found, each with a source, approved by the owner. `scripts/import.sh` puts these years
in place of the litres ones, so a new export does not bring the wrong ones back. To correct another book, add a line and
import the export again. Import a year before our era only into a service that already has the code for it.

## Change and load

Edit the line of the book, then build and import the details as in the [README](../README.md#deploy-aws-account-owner).

Not here, because this repository is public: purchase dates, reading status, the owner's ratings and reviews, texts of the books,
descriptions and reviews from Litres.
