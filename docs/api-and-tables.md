# The tables and the API from the command line

What is stored in DynamoDB, attribute by attribute, and ready commands for the Mac to read it and to call the API of
https://books.krm-demo.org. Every command here only reads.

- [The tables](#the-tables): what there is, the keys, the attributes
- [Commands for the API](#commands-for-the-api)
- [Commands for DynamoDB](#commands-for-dynamodb)

Compared with the real tables and the code on 27 Dec 2026. A table knows only its keys; every other attribute exists only on the
items that have it. So this list can become old, and [one command](#which-attributes-are-really-there) shows what is there now.

## The tables

Six tables in the region `us-east-1`. None has a secondary index, streams or an expiry time. All are paid per request.

| Table | One item is | Partition key | Sort key | Items | Size | Point-in-time recovery | Stack |
|---|---|---|---|---|---|---|---|
| [`ai-litres-books`](#ai-litres-books) | a book | `id` (S) | | 1,542 and a counter | 8.9 MB | yes | [`ai-litres`](../infra/library-api.yaml) |
| [`ai-litres-authors`](#ai-litres-authors) | an author | `id` (S) | | 347 | 0.3 MB | no | [`ai-litres`](../infra/library-api.yaml) |
| [`ai-litres-reviews`](#ai-litres-reviews) | a page of readers' reviews of a book | `id` (S) | `page` (N) | 3,092 | 34 MB | no | [`ai-litres`](../infra/library-api.yaml) |
| [`ai-litres-files`](#ai-litres-files) | a MOBI file | `sha256` (S) | | 1,741 | 0.6 MB | yes | [`ai-litres-files`](../infra/book-files.yaml) |
| [`ai-litres-bookshelf-downloads`](#ai-litres-bookshelf-downloads) | a download from the closed shelf, or a visit there | `bookId` (S) | `downloadedAt` (S) | 0 | 0 | no | [`ai-litres-bookshelf`](../infra/bookshelf.yaml) |
| [`sites-visits`](#sites-visits) | page views, for all sites of krm-demo.org | `pk` (S) | `sk` (S) | 184 | 18 KB | yes | [ai-sites-visits](https://github.com/krm-demo/ai-sites-visits) |

How they belong together, always by the id of the book:

```
ai-litres-books.id  <--  ai-litres-reviews.id
                    <--  ai-litres-files.litresId
                    <--  ai-litres-bookshelf-downloads.bookId     (not of a visit)
ai-litres-books.authors[]  <-->  ai-litres-authors.names[]     (the same text, letter by letter)
```

The types are those of DynamoDB: `S` text, `N` number, `BOOL` true or false, `L` list, `M` map (an object), `SS` set of texts, `B` bytes.
Dates are texts. "Always" means that every item has the attribute today; the table itself demands only the keys.

### ai-litres-books

`id` is the litres id as text. The item with the id `_version` is not a book: its only other attribute `changes` (N) counts the changes, so that the
Lambda knows when to read the books again.

"Owner" marks what the API shows only with the owner's key.

| Attribute | Type | Stored | Owner | Meaning |
|---|---|---|---|---|
| `id` | S | always | | The key |
| `litres_id` | N | always | | The same id as a number |
| `title` | S | always | | |
| `title_alt` | S | not yet | | The title in another language |
| `authors`, `translators`, `series`, `genres` | L of S | always | | Names; the list may be empty |
| `language` | S | always | | `ru` |
| `format` | S | not yet | | `ebook`, `audiobook` or `paper`. The API works it out from `art_type` |
| `source` | S | not yet | | The API says `litres` for a book with a `litres_id` |
| `purchased_at` | S | always | yes | Date and time, `2026-06-02T11:09:22` |
| `date_written_at` | S | when known | | Date, `1998-01-01` when only the year is known, `-0050-01-01` for 50 BCE |
| `publication_date` | S | when known | | Date of the edition |
| `on_sale_at` | S | when known | | Date and time |
| `status` | S | not yet | yes | `unread`, `reading`, `finished` or `abandoned`. The API works it out from the next two |
| `read_percent` | N | always | yes | 0 to 100 |
| `is_finished` | BOOL | always | yes | |
| `finished_on` | S | not yet | yes | Date |
| `last_read_at` | S | when known | yes | Date and time |
| `isbn`, `rightholder` | S | when known | | |
| `length_raw` | N | always | | The length as litres gives it |
| `art_type` | N | always | | The kind at litres: 1 is an audiobook, the others (0 and 4) are texts |
| `url` | S | always | | The page at litres |
| `download_links` | L of M | always | yes | `format` S, `url` S. They work only with the owner's sign-in at litres |
| `cover` | M | always | | `path` S, `widths` L of N, `width` N, `height` N. A file is `<path>-<width>.webp` on the site |
| `rating_avg`, `rating_count` | N | always | | The readers' rating at litres, 0 to 5, and how many gave one |
| `my_rating` | N | when given | yes, unless there is `my_review` | 1 to 5 |
| `my_review`, `my_reviewed_at` | S | when given | | The owner's own review, and its date and time |
| `sent` | L of M | when sent | yes | `to` S (a short name), `date` S, `by` S (`email`) |
| `gist` | S | always | | One sentence |
| `review_ru`, `review_en` | S | always | | A review by an AI model |
| `setting` | S | when known | | `real`, `alternate_history` or `invented` |
| `places` | L of M | when known | | `id` S, `names` L of S, `kind` S (`city`, `country`, `region`, `river`, `sea`, …), `role` S (`main`, `episode`, `mentioned`), `within` L of S |
| `periods` | L of M | when known | | `from` N, `to` N (years, negative is BCE), `approximate` BOOL |
| `events` | L of M | when known | | `id` S, `names` L of S, `kind` S (`war`, `battle`, `revolution`, …), `from` N, `to` N, `role` S, `within` L of S |
| `people` | L of M | when known | | `name` S, `kind` S (`fictional`, `real`), `role` S (`main`, `secondary`, `mentioned`) |
| `keywords` | L of M | always | | `text` S, `en` S, `kind` S (`topic`, `person`, `place`, …), `from` N, `to` N, `places` L of S |
| `reader_words` | L of S | when known | | Words of the litres readers, for the search |
| `index_basis` | S | always | | What the AI model worked from: `full_text`, `text_names` or `description` |
| `indexed_on`, `indexed_by` | S | always | | The date, and the model |
| `description` | S | when known | yes | The publisher's text |
| `recommended` | BOOL | always | yes | Whether the closed shelf recommends it. Missing counts as true |
| `is_public` | BOOL | always | yes | Whether visitors see the book. Missing counts as false |

The rules behind the fields are in the [README](../README.md#a-book), their checks in
[BookFields](../src/main/java/org/krmdemo/litres/BookFields.java).

### ai-litres-authors

| Attribute | Type | Stored | Meaning |
|---|---|---|---|
| `id` | S | always | The key, like `aleksandr-bushkov` |
| `name`, `name_en` | S | always | |
| `names` | L of S | always | The names exactly as they stand in `authors` of the books |
| `born`, `died` | N | when known | Years, negative is BCE |
| `about_ru`, `about_en` | S | always | A few sentences |
| `wikipedia_ru`, `wikipedia_en` | S | when there is one | Links |
| `wikidata` | S | when there is one | The id there, like `Q42` |
| `photo` | M | when there is a free one | `path` S, `widths` L of N, `width` N, `height` N, like `cover` of a book |
| `photo_by`, `photo_license`, `photo_source` | S | with a photo | Who made it, the licence, its page |
| `photo_license_url` | S | with most photos | |
| `photo_cropped` | BOOL | with some photos | |
| `sources` | L of S | always | Where the text comes from |
| `written_on`, `written_by` | S | always | The date, and the AI model |

### ai-litres-reviews

What readers wrote at litres, 50 reviews on a page. The table has only three attributes, because a page is one packed text:

| Attribute | Type | Stored | Meaning |
|---|---|---|---|
| `id` | S | always | The partition key: `id` of the book |
| `page` | N | always | The sort key, from 1 |
| `content` | B | always | JSON packed with gzip: `total`, `stars`, `page`, `pages` and `reviews` |

A review inside has `reader` (a random number instead of the name), `written`, `per_day`, `stars`, `date`, `likes`, `dislikes`, `source` and `text`.

### ai-litres-files

The owner's MOBI files. The files are in S3; the site has no access to this table, the closed shelf reads it.

| Attribute | Type | Stored | Meaning |
|---|---|---|---|
| `sha256` | S | always | The key: SHA-256 of the file in hex |
| `title` | S | always | As written inside the file |
| `authors` | L of S | always | The same |
| `fileDate` | S | always | Date of the file on the computer, UTC: `2026-12-27T08:23:00Z` |
| `size` | N | always | Bytes |
| `s3Key` | S | always | `books/<sha256>.mobi` in the closed bucket |
| `fileNames` | L of S | always | Names of the file and its copies on the computer |
| `published` | BOOL | always | `false` everywhere |
| `litresId` | S | when a book was found | `id` of the book in `ai-litres-books`. A book can have several files |

### ai-litres-bookshelf-downloads

The history of the closed shelf. On 27 Dec 2026 it was still empty, so these attributes come from the code
([ShelfStore](../src/main/java/org/krmdemo/litres/ShelfStore.java), [ShelfSite](../src/main/java/org/krmdemo/litres/ShelfSite.java)).

| Attribute | Type | Stored | Meaning |
|---|---|---|---|
| `bookId` | S | always | The partition key: `id` of the book |
| `downloadedAt` | S | always | The sort key: the time in UTC, `2026-12-27T12:00:00.000Z` |
| `computer` | BOOL | always | Whether it was a desktop or a laptop |
| `email`, `googleId` | S | always | The Google account of the reader |
| `ip` | S | when known | The address of the visitor |
| `userAgent` | S | when known | What the browser says about itself, 500 characters at most |

A visit is an item of the same table, one for every opening of the list. No book has its `bookId`:

| Attribute | Type | Stored | Meaning |
|---|---|---|---|
| `bookId` | S | always | `#visit` |
| `downloadedAt` | S | always | When the list was opened, written like the time of a download |
| `email` | S | always | The Google account of the reader |
| `device` | S | when known | The device and the browser in plain words: `iPhone, Safari` |

These are data about people: do not copy them into this repository, an issue or a chat.

### sites-visits

It belongs to [ai-sites-visits](https://github.com/krm-demo/ai-sites-visits) and counts the page views of all sites, also of the two of this project. Two
kinds of items share it:

| Item | `pk` | `sk` | Other attributes |
|---|---|---|---|
| A site | `SITE` | `books.krm-demo.org` | `origins` SS, `zone` S |
| Views of one day | `books.krm-demo.org#2026-12-26` | `country\|region\|city\|device\|os\|browser\|lang\|version\|page` | `n` N (how many), `lat` N, `lon` N |

The day is the one of the site's own time zone, `America/New_York`.

## Commands for the API

Everything that the API can do is in the [README](../README.md#api) and, to try it in a browser, on https://books.krm-demo.org/docs. Here is how to
ask it from the Terminal.

They need `curl` and `jq`. New versions of macOS have both; otherwise `brew install jq`. Paste this once into a Terminal window, or put it into
`~/.zshrc` to have it always:

```bash
_lib() {
  local at=$1 arg args=()
  shift
  for arg in "$@"; do args+=(--data-urlencode "$arg"); done
  curl -sS --fail-with-body -K - -G "${args[@]}" "https://books.krm-demo.org/api/v1/$at" | jq .
}
lib() { _lib "$@" < /dev/null; }
mylib() { printf 'header = "authorization: Bearer %s"\n' "$(cat ~/.config/ai-litres/key)" | _lib "$@"; }
```

`lib` asks as a visitor. `mylib` asks as the owner, with the key that `scripts/deploy.sh` left on this Mac; the key is neither shown nor visible in the list of
processes. First comes the path, then any parameters as `name=value`, in quotes when there is a space.

| Question | Command |
|---|---|
| Search by anything | `lib books 'q=Крым 1941-1945' limit=5` |
| "Do I have this book?" | `lib books/search 'title=Последний шторм войны'` |
| Books of an author, the best rated first | `lib books author=Бушков sort=rating limit=5` |
| Books with my own review, the last written one first | `lib books my_review=true` |
| One book | `lib books/72720973` |
| What readers wrote about it | `lib books/72720973/reviews page=1` |
| All authors, one author | `lib authors`, `lib authors/aleksandr-bushkov` |
| Totals | `lib stats` |
| Calls of the Lambda by day | `lib usage` |
| What I am reading now (owner) | `mylib books status=reading` |
| Bought in 2026 (owner) | `mylib books year=2026 sort=bought` |
| Totals with statuses and years of purchase (owner) | `mylib stats` |

A book has many fields. `jq` leaves the ones you want:

```bash
lib books 'q=Крым 1941-1945' limit=5 | jq -r '.books[] | [.id, .title, .authors[0]] | @tsv'
```

A list gives 50 books, or up to 200 with `limit=200`; `total` says how many there are, and `offset=200` gives the next ones.

The page views have an API of their own, for `days` from 1 to 92:

```bash
curl -s 'https://visits.krm-demo.org/stats?site=books.krm-demo.org&days=7' | jq '[.rows[].n] | add'
```

The closed shelf has no API: it is only a site with the sign-in of Google.

## Commands for DynamoDB

They need the [AWS CLI](https://docs.aws.amazon.com/cli/latest/userguide/getting-started-install.html), with the same sign-in to AWS that
`scripts/deploy.sh` uses, and `jq`. Paste this once, as above:

```bash
export AWS_DEFAULT_REGION=us-east-1 AWS_PAGER=""
plain() {
  jq 'def v: if has("S") then .S elif has("N") then (.N | tonumber) elif has("BOOL") then .BOOL
             elif has("L") then [.L[] | v] elif has("M") then (.M | map_values(v))
             elif has("SS") then .SS elif has("B") then .B else null end;
      if has("Items") then [.Items[] | map_values(v)] elif has("Item") then (.Item | map_values(v)) else . end'
}
```

DynamoDB writes the type beside each value, `{"title": {"S": "…"}}`. `| plain` makes ordinary JSON of it.

### What tables there are

```bash
aws dynamodb list-tables --output json
```

```bash
aws dynamodb describe-table --table-name ai-litres-books --output json \
  --query 'Table.{keys: KeySchema, types: AttributeDefinitions, items: ItemCount, bytes: TableSizeBytes}'
```

AWS refreshes `items` and `bytes` about every six hours. The exact number:

```bash
aws dynamodb scan --table-name ai-litres-books --select COUNT --query Count --output json
```

### Which attributes are really there

It reads the whole table and prints how many items have an attribute, its name and its type:

```bash
attributes() {
  aws dynamodb scan --table-name "$1" --output json |
    jq -r '[.Items[] | to_entries[] | "\(.key)\t\(.value | keys[0])"] | group_by(.)[] | "\(length)\t\(.[0])"'
}
attributes ai-litres-books
```

### One item by its key

This is the cheapest and the fastest question: it reads one item and nothing else.

```bash
aws dynamodb get-item --table-name ai-litres-books --key '{"id": {"S": "72720973"}}' --output json | plain
```

The same in the manner of SQL, only some attributes:

```bash
aws dynamodb execute-statement --output json \
  --statement "SELECT title, authors, gist FROM \"ai-litres-books\" WHERE id = '72720973'" | plain
```

> [!WARNING]
> `execute-statement` also understands `INSERT`, `UPDATE` and `DELETE`, and does them at once. Use it only with `SELECT`, and only with the key in
> `WHERE`. Without the key it silently answers from the first megabyte of the table: a search for `Крым` in the titles found 1 book of 6.

### Search in a whole table

`scan` reads all pages of the table. The case of the letters matters here, unlike in the API:

```bash
aws dynamodb scan --table-name ai-litres-books --output json \
  --filter-expression 'contains(title, :w)' --expression-attribute-values '{":w": {"S": "Крым"}}' \
  --projection-expression 'id, title' | plain
```

Some names, like `status`, `language` and `format`, are words of DynamoDB itself. They need another name with `#`:

```bash
aws dynamodb scan --table-name ai-litres-books --output json --select COUNT --query Count \
  --filter-expression '#l = :l' --expression-attribute-names '{"#l": "language"}' \
  --expression-attribute-values '{":l": {"S": "ru"}}'
```

### The other tables

The files of a book:

```bash
aws dynamodb scan --table-name ai-litres-files --output json \
  --filter-expression 'litresId = :id' --expression-attribute-values '{":id": {"S": "72720973"}}' | plain
```

An author:

```bash
aws dynamodb get-item --table-name ai-litres-authors --key '{"id": {"S": "aleksandr-bushkov"}}' --output json | plain
```

A page of reviews, unpacked:

```bash
aws dynamodb get-item --table-name ai-litres-reviews --key '{"id": {"S": "72720973"}, "page": {"N": "1"}}' \
  --query Item.content.B --output text | base64 --decode | gunzip | jq '{total, stars, page, pages}'
```

The downloads of one book, the last one first:

```bash
aws dynamodb query --table-name ai-litres-bookshelf-downloads --output json --no-scan-index-forward \
  --key-condition-expression 'bookId = :b' --expression-attribute-values '{":b": {"S": "72720973"}}' | plain
```

The visits of the shelf since a day, the first one first:

```bash
aws dynamodb query --table-name ai-litres-bookshelf-downloads --output json \
  --key-condition-expression 'bookId = :v AND downloadedAt >= :d' \
  --expression-attribute-values '{":v": {"S": "#visit"}, ":d": {"S": "2026-12-29"}}' | plain
```

The page views of one day:

```bash
aws dynamodb query --table-name sites-visits --output json \
  --key-condition-expression 'pk = :d' --expression-attribute-values '{":d": {"S": "books.krm-demo.org#2026-12-26"}}' | plain
```

### What it costs

`get-item` and `query` read only what they return. `scan` reads the whole table, also with a filter: about 1,100 read units for the books and 4,200 for the
reviews. A million units costs $0.125, so a scan of the books costs about a hundredth of a cent. The site does not feel it.
