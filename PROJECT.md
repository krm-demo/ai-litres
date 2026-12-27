# My Library: REST API and MCP server

Status: the core library, the REST API, the HTML pages and the MCP server are written. The API is in [README.md](README.md).
What the service must do, including search by place and period and what is left for later: [requirements.md](requirements.md).

## Goal

Answer questions about my personal book collection (bought mostly on Litres):

- Do I have this book?
- When did I buy it?
- Have I read it, and when?

The same answers must be available in two ways:

1. a REST API on my own domain
2. an MCP server, so that anybody who connects it can ask from Claude, ChatGPT or Gemini

Second goal: a small, complete example of one service exposed through both REST and MCP.

## Not in scope

- Showing or giving book files on the public site. The owner's own files are in a closed S3 bucket, apart from the service: [README.md](README.md#the-book-files). Only the readers on a private list get them, on the [closed shelf](README.md#the-closed-shelf)
- Logging in to Litres from the server, or storing Litres credentials anywhere in this project
- Changing data without the owner's key, or through MCP tools (read-only)

## Architecture

    Litres -> my book list -> import script -> DynamoDB
                                                  |
                                             core library
                                             /          \
                                       REST API      MCP server
                                       /api/v1          /mcp
                                          |               |
                                   websites, apps   Claude, ChatGPT, Gemini

Main rule: search, privacy and permission logic lives only in the core library.
REST and MCP are thin layers that call the same functions, so they cannot give different answers.

## Data model

One DynamoDB table with one item per book, keyed by the litres id, and one with the reviews of other readers. The fields are in [README.md](README.md#a-book).

An unknown date stays empty and is reported as "unknown". It is never guessed.

## Operations

| Core function | REST | MCP tool |
|---|---|---|
| Find a book by title and/or author | `GET /api/v1/books/search?title=&author=` | `search_books` |
| Find books by anything known about them, list by filters | `GET /api/v1/books?q=&author=&place=` | `search_books` |
| Read one book | `GET /api/v1/books/{id}` | `get_book` |
| Totals for a year | `GET /api/v1/stats?year=` | |

`search_books` must handle:

- Russian and English titles ("Мастер и Маргарита" / "Master and Margarita")
- typos, letter case, and е/ё
- several matches: return all of them, do not choose silently
- no match: say so clearly, as a normal result and not an error

## Privacy and security

- Books are hidden by default. Anonymous callers see only `is_public = true`.
- Anonymous callers are not told that hidden books exist.
- Secrets go in environment variables, never in the repository.
- HTTPS only, a limit of parallel requests, a maximum number of rows per response.
- Only the owner's key allows changes; AWS holds only its SHA-256.

## Technology

- Java 21 on AWS Lambda with SnapStart, a function URL, DynamoDB
- th-tool for the HTML pages
- CloudFormation, Maven

## Stages

1. **Core, local.** Database, 20 sample books, `find_book`, tests.
   Done when Russian, English and misspelled titles all find the right book.
2. **REST API, local.** Done when the three endpoints work and OpenAPI docs are generated.
3. **MCP server, local.** Done when Claude answers "do I have ...?" through `search_books`.
4. **Real data.** Import the full list. Done when totals match Litres.
5. **Hosting.** Public HTTPS address on my domain. Done when an invited person connects and gets an answer.
6. **Login.** Done when an invited person sees more than an anonymous caller does.

## Open questions

- How does an invited person sign in: with GitHub?

## Instructions for the AI assistant

- Work one stage at a time. Do not start the next stage until the current one is done.
- Keep business logic in the core library, never in the REST or MCP layer.
- Write a test for every matching or privacy rule.
- Check current documentation for the MCP SDK and spec before using them, because they change often.
- Ask before adding a dependency, a paid service, or anything that writes data.
- Never ask for Litres credentials. This repository is public.
  [library/](library/README.md) is the only library data in it; never commit purchase dates, reading status, the owner's
  ratings, book texts, or the descriptions and reviews from Litres.
