# My Library: REST API and MCP server

Status: idea agreed, no code yet. Brief written 2026-12-21.

## Goal

Answer questions about my personal book collection (bought mostly on Litres):

- Do I have this book?
- When did I buy it?
- Have I read it, and when?

The same answers must be available in two ways:

1. a REST API on my own domain
2. an MCP server, so that I and people I invite can ask from Claude, ChatGPT or Gemini

Second goal: a small, complete example of one service exposed through both REST and MCP.

## Not in scope

- Storing, uploading or downloading book files
- Logging in to Litres from the server, or storing Litres credentials anywhere in this project
- Changing data through the public API or MCP tools (read-only)

## Architecture

    Litres -> my book list -> import script -> database
                                                  |
                                             core library
                                             /          \
                                       REST API      MCP server
                                       /api/v1          /mcp
                                          |               |
                                   websites, apps   Claude, ChatGPT, Gemini

Main rule: search, privacy and permission logic lives only in the core library.
REST and MCP are thin layers that call the same functions, so they cannot give different answers.

## Data model (draft)

Table `books`

| Column | Type | Meaning |
|---|---|---|
| id | integer | Internal identifier |
| title | text | Title as shown in the store |
| title_alt | text, optional | Title in another language |
| author | text | Author |
| format | text | `ebook`, `audiobook` or `paper` |
| source | text | Where it was bought, e.g. `litres` |
| purchased_on | date, optional | Purchase date |
| status | text | `unread`, `reading`, `finished` or `abandoned` |
| finished_on | date, optional | Date finished, recorded by me |
| is_public | boolean, default false | Visible without login |

An unknown date stays empty and is reported as "unknown". It is never guessed.

## Operations

| Core function | REST | MCP tool |
|---|---|---|
| Find a book by title and/or author | `GET /api/v1/books/search?title=&author=` | `find_book` |
| List books by author, year, status | `GET /api/v1/books?author=&year=&status=` | `list_books` |
| Totals for a year | `GET /api/v1/stats?year=` | `reading_stats` |

`find_book` must handle:

- Russian and English titles ("Мастер и Маргарита" / "Master and Margarita")
- typos, letter case, and е/ё
- several matches: return all of them, do not choose silently
- no match: say so clearly, as a normal result and not an error

## Privacy and security

- Books are hidden by default. Anonymous callers see only `is_public = true`.
- Anonymous callers are not told that hidden books exist.
- Secrets go in environment variables, never in the repository.
- HTTPS only, rate limits, a maximum number of rows per response, parameterized SQL.

## Technology (proposed, not final)

- Python, FastAPI for REST, the official MCP Python SDK for MCP (Streamable HTTP)
- SQLite for local work, PostgreSQL when hosted
- One container serving both `/api/v1` and `/mcp`

## Stages

1. **Core, local.** Database, 20 sample books, `find_book`, tests.
   Done when Russian, English and misspelled titles all find the right book.
2. **REST API, local.** Done when the three endpoints work and OpenAPI docs are generated.
3. **MCP server, local.** Done when Claude answers "do I have ...?" through `find_book`.
4. **Real data.** Import the full list. Done when totals match Litres.
5. **Hosting.** Public HTTPS address on my domain. Done when an invited person connects and gets an answer.
6. **Login.** Done when an invited person sees more than an anonymous caller does.

## Open questions

- Which domain or subdomain, and where will it be hosted?
- How do I get the book list out of Litres? No official API for a personal library was found.
- Is Python the right language for me?
- Does Litres show the purchase date for every book?

## Instructions for the AI assistant

- Work one stage at a time. Do not start the next stage until the current one is done.
- Keep business logic in the core library, never in the REST or MCP layer.
- Write a test for every matching or privacy rule.
- Check current documentation for the MCP SDK and spec before using them, because they change often.
- Ask before adding a dependency, a paid service, or anything that writes data.
- Never ask for Litres credentials. Never commit the real book list: this repository is public.
