<img src=".github/icon.svg" width="128" alt="A book inside [( and )]">

# ai-litres

Ask about a personal book library: is this book in it, when was it bought, has it been read?

One AWS Lambda (Java 21) over one DynamoDB table answers in two ways:

- **REST API** with JSON, for websites, apps and scripts: read, add, change and delete books
- **HTML pages** for people, made with [th-tool](https://github.com/krm-demo/core-utils)

It runs at https://books.krm-demo.org.

An **MCP server** for AI assistants such as Claude, ChatGPT and Gemini is the next step: see [PROJECT.md](PROJECT.md)
for the architecture, privacy rules and stages.

The service stores only facts about books (title, author, dates, reading status). It never stores or shares book files, and it never needs Litres credentials.

This is a personal project, not affiliated with Litres.

## API

Read and try it on https://books.krm-demo.org/docs. The same as a file for programs:
[openapi.yaml](src/main/resources/openapi.yaml), served at `/openapi.yaml`. The tests fail when it and the code differ.

Everybody reads the books marked `is_public`. The owner sees and changes everything with a key, sent as
`Authorization: Bearer <key>`. A hidden book answers 404, exactly like one that does not exist.

| Request | Answer |
|---|---|
| `GET /api/v1/books` | Books, newest purchase first. Filters: `q` (title, author or series), `title`, `author`, `genre`, `series`, `year` (bought in), `status`. Pages: `limit` (1-200, default 50), `offset` |
| `GET /api/v1/books/search?title=&author=` | "Do I have this book?" One of the two is enough |
| `GET /api/v1/books/{id}` | One book; the id is the litres id |
| `POST /api/v1/books` | Adds a book (`title` is required); 409 if the id is taken |
| `PATCH /api/v1/books/{id}` | Changes only the given fields; `null` clears one |
| `DELETE /api/v1/books/{id}` | Deletes a book |
| `POST /api/v1/books/import` | Adds or refreshes up to 500 books from a JSON array; answers `{saved, rejected}` |
| `GET /api/v1/stats?year=` | Totals by status, purchase year, author and genre |

Lists answer `{total, offset, limit, match, books}`. Letter case, punctuation and е/ё do not matter, and a word may be
only started. When nothing matches as written, titles with a typo are returned with `"match": "similar"`; no result is
`"match": "none"`, not an error. Errors are `{"error": "..."}` with 400, 401, 404, 405, 409, 413, 415 or 500.

```bash
curl -s -G "$URL/api/v1/books/search" -H "Authorization: Bearer $KEY" --data-urlencode 'title=Мастер и Маргарита'
# On books.krm-demo.org a request with a body also needs: -H "x-amz-content-sha256: <SHA-256 of the body in hex>"
curl -s -X PATCH "$URL/api/v1/books/101" -H "Authorization: Bearer $KEY" -H 'Content-Type: application/json' \
     -d '{"status": "finished", "finished_on": "2026-12-20"}'
```

**Pages:** `/` (search and list), `/books/{id}`, `/stats`. `/docs` (the API reference, where requests can be
tried; its viewer Scalar comes from the jsDelivr CDN, pinned by hash). `/login` asks for the key and keeps the browser signed in for 90 days
with a cookie that scripts cannot read; `/logout` ends it.

### A book

| Fields | Meaning |
|---|---|
| `id`, `litres_id`, `title`, `title_alt` | `title_alt` is the title in another language, recorded by the owner |
| `authors`, `translators`, `series`, `genres` | Lists of names |
| `purchased_at`, `on_sale_at`, `last_read_at` | Date and time as litres gives them, `2026-06-02T11:09:22` |
| `date_written_at`, `publication_date`, `finished_on` | Dates, `2026-06-02` |
| `status` | `unread`, `reading`, `finished` or `abandoned`: what the owner recorded, else told by the reading progress |
| `read_percent`, `is_finished` | Reading progress at litres |
| `format`, `source`, `language`, `isbn`, `rightholder`, `length_raw`, `art_type` | `format` is `ebook`, `audiobook` or `paper` |
| `url`, `download_links` | The litres page, and a list of `{format, url}` that work only with the owner's own litres sign-in. Links with a session token are refused; `download_links` are shown only to the owner |
| `is_public` | Visible to everybody; false unless set |

An unknown value is `null`, never guessed.

## Code

Package `org.krmdemo.litres`:

| Class | What it does |
|---|---|
| `Library` | Every rule: who sees what, search, totals, changes. REST and pages only call it |
| `BookFields`, `TextMatch` | The fields and their checks; the comparison of words |
| `BookStore`, `DynamoBookStore` | The table: one item per book. A change writes only its own fields, so two edits do not undo each other |
| `LibraryApi`, `Pages`, `OwnerKey` | HTTP and JSON; th-tool templates in `src/main/resources/pages`; the owner's key |
| `openapi.yaml` (resources) | The description of the REST API; `OpenApiTest` compares it with the code |
| `LibraryHandler` | Lambda entry point (function URL, payload 2.0) |

Lists and searches read the whole table and keep it in memory for 30 seconds, which is cheap for a few thousand books.
A change made through one running copy of the Lambda can take that long to reach the lists of another.

```bash
mvn -B verify            # Java 21, Maven 3.9; the tests run on DynamoDB Local in memory
scripts/local.sh         # the whole service on http://localhost:8080, the key is "local"
```

## Deploy (AWS account owner)

[infra/library-api.yaml](infra/library-api.yaml) (us-east-1) has everything: the table, the Lambda with SnapStart and
its function URL. The table survives the deletion of the stack.
Who may do what to whom, component by component: [system-design.md](system-design.md).

```bash
scripts/deploy.sh                              # build, upload, create or update the stack; prints the URL
scripts/import.sh <url> litres-library.json    # load the books; safe to repeat
```

The first run makes the owner's key in `~/.config/ai-litres/key`; AWS gets only its SHA-256. `MAX_CONCURRENCY=5
scripts/deploy.sh` also limits the requests served at once, where the account allows it.

With a domain, CloudFront and its firewall stand in front, and the function URL accepts only them:

```bash
DOMAIN=books.krm-demo.org HOSTED_ZONE_ID=<id of the krm-demo.org zone> scripts/deploy.sh
```

This uses CloudFront's Free plan, which accounts on the AWS Free Tier cannot have.

## License

Licensed under the [Apache License 2.0](LICENSE). If you redistribute this project or a work based on it, keep the attribution from the [NOTICE](NOTICE) file, as section 4 of the license requires.
