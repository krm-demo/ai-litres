<img src=".github/icon.svg" width="128" alt="A book inside [( and )]">

# ai-litres

Ask about a personal book library: is this book in it, when was it bought, has it been read?

One AWS Lambda (Java 21) over three DynamoDB tables answers in three ways:

- **REST API** with JSON, for websites, apps and scripts: read, add, change and delete books
- **HTML pages** for people, made with [th-tool](https://github.com/krm-demo/core-utils)
- **MCP server** for AI assistants such as Claude, ChatGPT and Gemini: [below](#ai-assistants)

It runs at https://books.krm-demo.org, and it is serverless: Lambda, DynamoDB, S3 and CloudFront are services of AWS, so there is no server or cluster to look after.

The architecture, privacy rules and stages are in [PROJECT.md](PROJECT.md).
The DynamoDB tables with all attributes, and commands for the Terminal, are in [docs/api-and-tables.md](docs/api-and-tables.md).
How the search finds a book while you type, and how fast, is in [docs/search.md](docs/search.md).
What the library would look like on Google Cloud is in [docs/aws-and-google-cloud.md](docs/aws-and-google-cloud.md).
What it would take to survive the failure of a whole AWS region, with DynamoDB global tables, is in [docs/regions.md](docs/regions.md).

The service stores only facts about books (title, author, dates, reading status). It never shares book files ([the owner's own](#the-book-files) are kept apart from it), and it never needs Litres credentials. The people on a private list take files from a separate [closed shelf](#the-closed-shelf).

This is a personal project, not affiliated with Litres.

## API

Read and try it on https://books.krm-demo.org/docs. The same as a file for programs:
[openapi.yaml](src/main/resources/openapi.yaml), served at `/openapi.yaml`. The tests fail when it and the code differ.

Everybody reads the books marked `is_public`, without the purchase dates, the reading progress, the owner's ratings
without a review, and the marks of sent books (`Library.OWNER_ONLY`). The owner sees and changes everything with a key, sent as
`Authorization: Bearer <key>`. A hidden book answers 404, exactly like one that does not exist.

| Request | Answer |
|---|---|
| `GET /api/v1/books` | Books. `q` searches the context (below). Filters: `title`, `author`, `genre`, `series`, `place` (also a river, mountains, a sea or a lake), `event` (a war, a battle, a revolution), `year` (bought in) and `status` (both only for the owner), `format`, `language`, `my_review` (`true`: only the books that the owner wrote a review of), and years from and to: `epoch_from`/`epoch_to` (described in the book), `written_from`/`_to`, `published_from`/`_to`. Order: `sort` = `bought`, `rating`, `written`, `published`, `title`, `reviewed` (the owner's last written reviews first); without it the best matches of a search come first, with `my_review=true` the last written reviews, otherwise the newest purchases, for visitors too (they never see the dates). Pages: `limit` (1-200, default 50), `offset` |
| `GET /api/v1/books/search?title=&author=` | "Do I have this book?" One of the two is enough |
| `GET /api/v1/books/{id}` | One book; the id is the litres id |
| `POST /api/v1/books` | Adds a book (`title` is required); 409 if the id is taken |
| `PATCH /api/v1/books/{id}` | Changes only the given fields; `null` clears one |
| `DELETE /api/v1/books/{id}` | Deletes a book |
| `POST /api/v1/books/import` | Adds or refreshes up to 500 books from a JSON array; answers `{saved, rejected}` |
| `GET /api/v1/books/{id}/reviews?page=` | What readers at litres wrote about a book, 50 on a page, with the totals by stars |
| `POST /api/v1/reviews/import` | Replaces the reviews of up to 500 books |
| `GET /api/v1/authors`, `/api/v1/authors/{id}` | What is known about the authors: a short text, years, Wikipedia articles, the photo with its licence |
| `POST /api/v1/authors/import` | Adds or replaces up to 500 authors |
| `DELETE /api/v1/authors/{id}` | Deletes an author, not the books |
| `GET /api/v1/usage` | Calls of the Lambda by day, as AWS counts them |
| `GET /api/v1/suggestions` | All titles and names, for completion in the browser; with an `ETag` |
| `GET /api/v1/stats?year=` | Totals by author and genre; for the owner also by status and purchase year |

Lists answer `{total, offset, limit, match, books}`. Letter case, punctuation and е/ё do not matter, and a word may be
only started. When nothing matches as written, titles with a typo are returned with `"match": "similar"`; no result is
`"match": "none"`, not an error. Errors are `{"error": "..."}` with 400, 401, 404, 405, 409, 413, 415 or 500.

```bash
curl -s -G "$URL/api/v1/books/search" -H "Authorization: Bearer $KEY" --data-urlencode 'title=Мастер и Маргарита'
# On books.krm-demo.org a request with a body also needs: -H "x-amz-content-sha256: <SHA-256 of the body in hex>"
curl -s -X PATCH "$URL/api/v1/books/101" -H "Authorization: Bearer $KEY" -H 'Content-Type: application/json' \
     -d '{"status": "finished", "finished_on": "2026-12-20"}'
```

**The context search** (`q`) finds books by their titles, people, places, times, events and reviews: `Крым 1941-1945`,
`шпион 1970-е`, `Japan 17th century`. Every word must be found somewhere, in any grammatical form (Russian words are
compared by their stems), and may be only started. When no book has every word of a longer description, such as `Лыков с
помощником вверх по Лене`, the ones with most of it come back with `"match": "partial"`; a rare word counts more than a common one. The index is built in the memory of the Lambda from the table
([ContextIndex](src/main/java/org/krmdemo/litres/ContextIndex.java)); a search takes a few milliseconds. More: [docs/search.md](docs/search.md).

### AI assistants

The [MCP](https://modelcontextprotocol.io) server is at `https://books.krm-demo.org/mcp`. Anybody may connect it, without a
sign-in. It only reads and knows no key: it shows what a visitor of the site sees.

| Tool | What it does |
|---|---|
| `search_books` | Finds books by anything known about them (`query`), by `title`, `author`, `place`, `event`, `genre` and the years described. Says how well they match, and gives the links |
| `get_book` | Everything about one book, with its review |

| Assistant | How to connect (checked on 26 Dec 2026) |
|---|---|
| Claude | Settings → Connectors → add a custom connector with the address, sign-in "No sign-in". Every plan; the free one allows one such connector |
| ChatGPT | On the web: Plugins → + → add a custom MCP server, "No authentication". Not on every plan |
| Gemini | gemini.google.com → Settings → Connected Apps → add a custom app. Google asks for a personal account, age 18+, the US, English and History turned on. Its help does not say whether a server without a sign-in is accepted |

Google Search and its AI Mode have no such setting. The server speaks MCP 2026-07-28 and the versions from 2025-03-26 to 2025-11-25
([McpServer](src/main/java/org/krmdemo/litres/McpServer.java)), without an SDK: it has two tools and keeps no sessions.

```bash
curl -s https://books.krm-demo.org/mcp -H 'content-type: application/json' -d '{"jsonrpc": "2.0", "id": 1, "method": "tools/call",
  "params": {"name": "search_books", "arguments": {"query": "Лыков с помощником вверх по Лене"}}}'
```

**Pages:** `/` (the best rated books, search while typing, filters), `/books/{id}`, `/stats`. `/docs` (the API reference, where requests can be
tried; its viewer Scalar comes from the jsDelivr CDN, pinned by hash). No page signs a browser in: the owner's key goes only
into the header `Authorization`. The menu also leads to [the closed shelf](#the-closed-shelf).

The header is the [header kit](https://krm-demo.org/kit/v1/) of krm-demo.org. The skin is switched as there, with the same
cookie, so a choice on one site is the choice on the other. So is the language, English or Russian: every text of ours stands
in the templates in both, as `{{Найти|Find}}`, while titles, descriptions and names stay as the books have them. A review and a
text about an author start in that language and have `EN` and `RU` of their own, which change only that text and are not kept.

The tip link leads to the tips page of krm-demo.org and is the only link that names the page it stands on (`referrerpolicy`), so
that the tips page can lead back to it. Beside it stands the link "About me" to the author's page there: the rule of krm-demo.org is
that the two always go together.

The last line leads to the API reference and to this repository, and says which build made the page and when: the number of the
run of [build.yml](.github/workflows/build.yml), as a link to that run, and the time. A program that was built by hand names no
build. On a narrow screen a line gets shorter until it fits.

**The order** is the same here and on the closed shelf: the last bought book first; of those bought together the last one on sale at
litres, then the last written. The switch "My reviews" on the start page (`/?my_review=true`) leaves only the books that the
owner wrote a review of, the last written review first. The reviews open and close in the list: with the switch on they are open,
with it off closed. The browser keeps what was opened or closed by hand (`localStorage`: the last 20 books for each position
of the switch, for 90 days); it never goes to the server.

**Traffic** is counted twice, and `/stats` shows both. Page views come from the shared
[visit counter](https://github.com/krm-demo/ai-sites-visits), without cookies, IP addresses and known robots. Calls of the
Lambda come from its CloudWatch metric `Invocations`: every page, search and API request. AWS keeps that count anyway, so
nothing is written per request.

### A book

| Fields | Meaning |
|---|---|
| `id`, `litres_id`, `title`, `title_alt` | `title_alt` is the title in another language, recorded by the owner |
| `authors`, `translators`, `series`, `genres` | Lists of names |
| `purchased_at`, `on_sale_at`, `last_read_at` | Date and time as litres gives them, `2026-06-02T11:09:22` |
| `date_written_at`, `publication_date`, `finished_on` | Dates, `2026-06-02`. `date_written_at` is when the work first appeared (`1998-01-01` when only the year is known, `-0050-01-01` for 50 BCE); `publication_date` is the edition at litres |
| `status` | `unread`, `reading`, `finished` or `abandoned`: what the owner recorded, else told by the reading progress |
| `read_percent`, `is_finished` | Reading progress at litres |
| `format`, `source`, `language`, `isbn`, `rightholder`, `length_raw`, `art_type` | `format` is `ebook`, `audiobook` or `paper` |
| `url`, `download_links` | The litres page, and a list of `{format, url}` that work only with the owner's own litres sign-in. Links with a session token are refused; `download_links` are shown only to the owner |
| `cover` | The cover: `{path, widths, width, height}`. A file is `<path>-<width>.webp` on this host; `width` and `height` are those of the original |
| `rating_avg`, `rating_count`, `my_rating` | The readers' rating at litres, and the owner's one |
| `my_review`, `my_reviewed_at` | The owner's own review, below the one of the AI model on the page of the book, and when it was written. Everybody sees them, with `my_rating`; an import without them keeps them |
| `sent` | To whom the owner has sent the book: a list of `{to, date, by}`, a short name, a date and optionally the way, such as `email`. Shown only to the owner; an import without it keeps it |
| `gist`, `review_ru`, `review_en` | One sentence and a review, written by an AI model |
| `places`, `periods`, `people`, `keywords`, `setting` | What the book describes: where, when and who. Years BCE are negative. The `kind` of a place tells a city from a `river`, `mountains`, a `sea` or a `lake` |
| `events` | Historical events in the book: a list of `{id, names, kind, from, to, within, role}`. `within` names the larger events, so a search for the Second World War also finds the books about Stalingrad. `role` is `main`, `episode` or `mentioned` (found by a search, not shown) |
| `reader_words` | Up to 40 words that several litres readers used about this book and few used about others: heroes, places, things of the plot. Counted by a program, for the search |
| `index_basis`, `indexed_on`, `indexed_by` | What the model worked from (`full_text`, `text_names` or `description`), when, and which model |
| `description` | The publisher's text; searched, but shown only to the owner |
| `recommended` | Whether the owner recommends the book to the readers of the [closed shelf](#the-closed-shelf); true unless set. Shown only to the owner; an import without it keeps it |
| `is_public` | Visible to everybody; false unless set |

An unknown value is `null`, never guessed.

### Reviews of other readers

A book page has the reviews that readers left at litres: the totals by stars, and a folded list in small print. The name
of a reader is replaced by a random number. Beside it stands how many books of this library the reader wrote about; who
wrote about five or more books in one day comes last. Nobody can tell from this who really read a book.

### Authors

A book page tells about the author after everything about the book: a few sentences, the years, a photo where a free one exists, and
a sign when Wikipedia has an article. The name leads to `/authors/{id}` with all their books in this library. An author joins
the books by `names`, exactly as they stand on the books; one with a pen name has both. An author whose books are
all hidden answers 404 to visitors. The texts and links are in [library/authors.json](library/README.md#authors).

## Code

Package `org.krmdemo.litres`:

| Class | What it does |
|---|---|
| `Library` | Every rule: who sees what, search, totals, changes. REST and pages only call it |
| `ContextIndex`, `Stem` | The search by context: an inverted index of all words and years; the stems of Russian words |
| `BookFields`, `TextMatch` | The fields and their checks; the comparison of words |
| `ReviewStore` | The reviews of the readers in a table of their own, one item per page of a book |
| `AuthorStore`, `AuthorFields` | The authors in a table of their own, and the checks of their fields |
| `BookStore`, `DynamoBookStore` | The table: one item per book. A change writes only its own fields, so two edits do not undo each other |
| `McpServer` | The MCP server for AI assistants: the protocol and its two tools |
| `LibraryApi`, `Pages`, `OwnerKey` | HTTP and JSON; th-tool templates in `src/main/resources/pages`; the owner's key |
| `LambdaCalls`, `CloudWatchCalls` | How often the Lambda was called; asked from CloudWatch at most every 10 minutes |
| `openapi.yaml` (resources) | The description of the REST API; `OpenApiTest` compares it with the code |
| `LibraryHandler`, `LambdaHttp` | Lambda entry point; HTTP as a function URL speaks it (payload 2.0) |
| `Shelf`, `ShelfStore` | The rules of the [closed shelf](#the-closed-shelf); the files and the marks of downloads |
| `ShelfSite`, `ShelfPages`, `GoogleSignIn`, `ShelfSession`, `ShelfConfig`, `ShelfSecrets` | Its HTTP and pages; the sign-in, the signed cookie, the list of people, the secrets |
| `ShelfHandler`, `ShelfLinks` | The entry point of its own Lambda; the links of one minute to the files |

Lists and searches work in memory. The books and their index are read once, when a version of the Lambda is published,
and travel in its SnapStart snapshot. Every change counts up the item `_version` of the table; a running copy looks at
it at most every 30 seconds and reads the books again only when it is different. So a change made through one copy
reaches the lists of another within 30 seconds, and one made past the service (in the AWS console) within 10 minutes.

```bash
mvn -B verify            # Java 21, Maven 3.9; the tests run on DynamoDB Local in memory
scripts/local.sh         # the whole service on http://localhost:8080, the key is "local"
```

## Deploy (AWS account owner)

[infra/library-api.yaml](infra/library-api.yaml) (us-east-1) has everything: the three tables, the bucket of pictures, the Lambda with SnapStart and
its function URL. The tables survive the deletion of the stack.
Who may do what to whom, component by component: [system-design.md](system-design.md).

```bash
scripts/deploy.sh                              # build, upload, create or update the stack; prints the URL
scripts/import.sh <url> litres-library.json    # load the books with the years of library/original-years.json; safe to repeat

# places, periods, people, reviews and ratings
scripts/details.sh library/index.json ratings.json library/reviews.json > details.json
scripts/import.sh <url> details.json

# rivers, mountains and historical events, counted in the texts of the books: only for new books or new names
scripts/count-names.py <folder with *.txt.zip> > counts.json
scripts/tag-names.py counts.json               # writes them into library/index.json; then build the details as above

# words of the readers for the search, counted in their reviews
scripts/reader-words.py reviews.jsonl.gz > reader-words.json
scripts/import.sh <url> reader-words.json

# the owner's own reviews at litres: they are only in the table, not in this repository
scripts/my-reviews.sh my-reviews.json > mine.json
scripts/import.sh <url> mine.json

# the reviews of other readers; readers.json ties the random numbers to litres, so keep it private and keep it
scripts/reader-reviews.py reviews.jsonl.gz readers.json <new directory>
scripts/import-reviews.sh <url> <that directory>
```

The covers of the books, in several sizes, go to the bucket of pictures first and to the books after that:

```bash
pip install Pillow
scripts/covers.sh litres-library.json <folder>     # downloads the covers from litres and makes the sizes; safe to repeat
scripts/upload-pictures.sh <folder>                # new files only
scripts/import.sh <url> <folder>/covers-import.json
```

What is known about the authors is in this repository; their photos, in several sizes, go to the same bucket first:

```bash
scripts/upload-pictures.sh <folder with pictures/authors>
scripts/import-authors.sh <url>                    # sends library/authors.json; safe to repeat
```

The first run makes the owner's key in `~/.config/ai-litres/key`; AWS gets only its SHA-256. `MAX_CONCURRENCY=5
scripts/deploy.sh` also limits the requests served at once, where the account allows it. `REQUESTS_PER_IP=5000` changes how many requests
one address may send in 5 minutes; pictures count too, and the search while typing needs several a word.

With a domain, CloudFront and its firewall stand in front, and the function URL accepts only them:

```bash
DOMAIN=books.krm-demo.org HOSTED_ZONE_ID=<id of the krm-demo.org zone> scripts/deploy.sh
```

The visit counter must know the address once: in a clone of ai-sites-visits,
`scripts/add-site.sh books.krm-demo.org America/New_York https://books.krm-demo.org`.

This uses CloudFront's Free plan, which accounts on the AWS Free Tier cannot have.

### Pictures

`https://books.krm-demo.org/pictures/...` comes from the bucket `ai-litres-pictures-<account>` through CloudFront, past the
Lambda. The bucket itself is closed; CloudFront shows its files to everybody who knows an address, also the cover of a hidden
book. The key of a file is its address: `pictures/<kind>/<id>/<hash>-<width>.webp`, where the kind is `covers` or
`authors`, and the hash is the start of the SHA-256 of the original. The widths are 160, 320, 640 and 1280 pixels, never
more than the original has. Another picture gets another name, so browsers and CloudFront keep a file for a year.
[scripts/pictures.py](scripts/pictures.py) makes the files. `PICTURES=<folder> scripts/local.sh` shows them locally.

### Through GitHub

This is the ordinary way. The scripts above stay for a first deployment into another account and for what GitHub may not do.

**The site.** Every merge into `main` puts the tested jar and `infra/library-api.yaml` on the site: the job `deploy` of
[build.yml](.github/workflows/build.yml) runs [scripts/deploy-main.sh](scripts/deploy-main.sh). No AWS keys are stored.
[infra/github-deploy.yaml](infra/github-deploy.yaml) says what it may change; the owner creates that stack once, and its
output `RoleArn` is the repository secret `AWS_DEPLOY_ROLE`. It cannot delete a table or a bucket, or change the domain, the
certificate or the CloudFront plan. An update that needs more fails, and CloudFormation takes it back.

**The data** is private, so it is in the private repository `krm-demo/ai-litres-data`, with its own workflow
([the original](infra/data-repo/load.yml)). A push of `books/*.json` or `reviews/<name>/*.json` to its `main` imports these
files, and a push of `pictures/*.tar` (up to about 50 MB) uploads the pictures. A bigger set of pictures goes into a release
of that repository, and the workflow is started by hand with its tag. The owner's key is the secret `LIBRARY_KEY` there,
never here.

### The book files

The owner's MOBI files are kept apart from the site, in their own stack `ai-litres-files`: a closed S3 bucket with versions
and a DynamoDB table. The Lambda has no access to either, so the site can neither show nor serve them.

```bash
aws cloudformation deploy --region us-east-1 --stack-name ai-litres-files --template-file infra/book-files.yaml
scripts/upload-books.py --report report.json ~/Downloads     # any number of folders; safe to repeat
```

An object is `books/<SHA-256>.mobi`, so a duplicate is stored once. Its item in the table `ai-litres-files`:

| Field | Type | Meaning |
|---|---|---|
| `sha256` | string, the key | SHA-256 of the file, in hex |
| `title`, `authors` | string, list | As written inside the file |
| `fileDate` | string | Date of the file on the computer, UTC; the earliest one of its copies |
| `size` | number | Bytes |
| `s3Key` | string | Name of the object in the bucket |
| `fileNames` | list | Names of the file and its copies on the computer |
| `published` | boolean | `false` until the owner decides otherwise |
| `litresId` | string | `id` of the book in `ai-litres-books`; absent when no single book matches |

### The closed shelf

https://bookshelf.krm-demo.org is a page of its own, apart from the public site: the people on a private list sign in with
Google and download [book files](#the-book-files) for a Kindle. What it does is in
[requirements.md](requirements.md#7-the-closed-shelf-bookshelfkrm-demoorg).

The stack `ai-litres-bookshelf` ([infra/bookshelf.yaml](infra/bookshelf.yaml)) has CloudFront with the certificate and the
name, one Lambda with its own role and the table `ai-litres-bookshelf-downloads`. The Lambda runs the same jar as the site, from
another entry point. It only reads the files, and of a book it changes only `recommended`. When a book has several files, the shelf gives the newest one.

The table is the history of the downloads, one item for each. The two keys together make the history of one book a single quick
query, already in the order of time.

| Field | Type | Meaning |
|---|---|---|
| `bookId` | string, partition key | `id` of the book in `ai-litres-books` |
| `downloadedAt` | string, sort key | The time in UTC, always with milliseconds: `2026-12-27T12:00:00.000Z` |
| `computer` | boolean | Whether the browser said that it runs on a desktop or a laptop. Only such a download makes a mark |
| `email`, `googleId` | string | The account of Google that signed in: its address, and its number, which stays when the address changes |
| `ip` | string | The IP address of the visitor, as CloudFront saw it |
| `userAgent` | string | What the browser says about itself, 500 characters at most |

A file without a book in the library has no `bookId`, so its downloads are not kept. When the owner clears the history of a book, its
items are deleted.

The visits are in this table too, one small item for every opening of the list: `bookId` is `#visit`, `downloadedAt` the time, with the
`email` and the `device` in plain words. The page `/visits` counts them by reader, without those of the owner, and so does the last line of the list for the readers. For the owner it adds what the visit counter
below knows: the visits from before there were names, the places and the devices.

**Private parts**, never in this repository:

| What | Where |
|---|---|
| The heading, in English too as `heading_en`, and the people, each with `email`, `role` (`owner` or `reader`) and a `name`, which the other readers see in the history and at the books that this person downloaded | `config/bookshelf.json` in the bucket `ai-litres-files-<account>`; the shape is in [bookshelf.example.json](infra/bookshelf.example.json). It is read on every request, so a change works at once |
| The sign-in client of Google, and the key that signs the cookies | SSM Parameter Store, encrypted: `/ai-litres/bookshelf/google-client` and `/ai-litres/bookshelf/cookie-key` |

**The first deployment**, by the owner:

1. In the [Google Auth Platform](https://console.cloud.google.com/auth/clients) create a client of the type *Web application* with
   the redirect address `https://bookshelf.krm-demo.org/callback`, and press *Download JSON*. The audience is *External*. The
   shelf asks only for the address, so Google needs neither a review nor a list of test users.
2. `scripts/bookshelf-secrets.sh` puts that file and a new cookie key into AWS.
3. Put the list in place: `aws s3 cp bookshelf.json s3://ai-litres-files-<account>/config/bookshelf.json`
4. Create the stack with a jar that the job `deploy` has uploaded:

```bash
aws cloudformation deploy --region us-east-1 --stack-name ai-litres-bookshelf --template-file infra/bookshelf.yaml \
  --capabilities CAPABILITY_NAMED_IAM --parameter-overrides HostedZoneId=<id of the krm-demo.org zone> \
  CodeBucket=ai-litres-artifacts-<account> CodeKey=lambda/ai-litres-<commit>-<hash>.jar
```

After that every merge into `main` puts the new code on the shelf: the job `deploy-bookshelf` of
[build.yml](.github/workflows/build.yml). It may change only the Lambda; other changes of the template are deployed by hand, as in step 4.

The list has the [visit counter](https://github.com/krm-demo/ai-sites-visits) of krm-demo.org at the bottom. Only the list is counted, as the
page `/`, and not when the owner opens it; the counter learns no book, search or name. It must know the address once, as [the public site](#deploy-aws-account-owner):
`scripts/add-site.sh bookshelf.krm-demo.org America/New_York https://bookshelf.krm-demo.org`. Its numbers are public.

The owner can look at the shelf on behalf of a reader, with the rights of that reader. This stands in the signed cookie and is checked against
the list on every request, so it does nothing for anybody else. Nothing is recorded meanwhile, and no file is given.

To let somebody in or out, copy the list from S3, change it and copy it back. To end all sessions, delete the parameter
`cookie-key` and run `scripts/bookshelf-secrets.sh` again; the old key is forgotten within 5 minutes.

## License

Licensed under the [Apache License 2.0](LICENSE). If you redistribute this project or a work based on it, keep the attribution from the [NOTICE](NOTICE) file, as section 4 of the license requires.
