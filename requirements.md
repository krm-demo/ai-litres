# Requirements

What the library service must do, seen from the outside. How it is built is in [PROJECT.md](PROJECT.md) and
[system-design.md](system-design.md); how to call it is in [README.md](README.md).

**Status** of a requirement: *live* on https://books.krm-demo.org, *next* (wanted now, not live yet), *on hold*, or
*later* (a TODO, nothing is built).
**(proposed)** marks a detail that the owner has not asked for or confirmed. Everything else is the owner's wish.

## The main question

> Which books about this region, and maybe this period of history, did I read or buy?

## Who uses it

| Who | May |
|---|---|
| The owner | See and change everything |
| A visitor | Learn facts about the books that the owner made public. Never get a book |

## 1. Facts about my books

| # | Requirement | Status |
|---|---|---|
| 1.1 | Say whether I have a book, when I bought it (date and time), and whether and when I read it | live |
| 1.2 | Keep for each book its authors, series, genres, year written and the link to its litres page | live |
| 1.3 | Add, change and delete a book | live |
| 1.4 | Give the same answers as JSON (REST) and as HTML pages | live |
| 1.5 | Describe the API on a page where requests can be tried | live |
| 1.6 | Answer AI assistants through an MCP server | on hold |
| 1.7 | Show the litres rating on the 5-point scale, with the number of votes | next |
| 1.8 | Show the owner's own stars and the LiveLib rating next to it (proposed) | next |

Books bought after the last export from litres are missing until the next export is loaded.

## 2. Search by place, period and names

| # | Requirement | Status |
|---|---|---|
| 2.1 | Find books by place: a city, a country, or a larger region such as Europe or South Asia. A region also finds the books set in its countries and cities | next |
| 2.2 | Find books by the period they are about. This is not the year the book was written | next |
| 2.3 | Find books by names: real people and fictional heroes | next |
| 2.4 | Combine these with each other, with the litres genre, and with bought or read | next |
| 2.5 | Suggest places and names while the user types, as fast as auto-completion | next |
| 2.6 | Accept other names of the same place, in Russian and English: Бомбей, Мумбаи, Bombay (proposed) | next |
| 2.7 | Say for each found book why it matched (proposed) | next |

For fantasy and science fiction the place and the period may stay unknown. Unknown is empty, never guessed.

**Speed (proposed):** the service itself spends under 50 ms on a suggestion; the network comes on top.

## 3. The index behind that search

| # | Requirement | Status |
|---|---|---|
| 3.1 | An AI model fills in one record per book, in a fixed structure: places, periods, people | next |
| 3.2 | The record is part of the library item and says when it was made and by which AI model | next |
| 3.3 | It also says what it was made from (the litres description or the text), and whether the owner checked it (proposed) | next |
| 3.4 | A fact that the AI inferred, and did not read in the source, is marked (proposed) | next |
| 3.5 | A record can be made again later, by a better model or from the full text, and replaces the old one (proposed) | next |

- Building the index may take as long as it needs. Only the search must be fast.
- No automatic indexing service is needed: an AI assistant does it on request.
- The records are kept in DynamoDB, or in S3 if they turn out too big for it.
- Reviews at litres may help to find places, periods and names. Their texts belong to their writers, so the service
  does not store or show them (proposed).

## 4. Privacy and rights

| # | Requirement | Status |
|---|---|---|
| 4.1 | Never give a book, or a part of its text, to anybody | live |
| 4.2 | The texts used for indexing stay on the owner's computer: not in AWS, not in this repository | next |
| 4.3 | Every book is hidden until the owner makes it public, and visitors are not told that hidden books exist | live |
| 4.4 | This also holds for suggestions and counts: nothing in them comes from a hidden book (proposed) | next |
| 4.5 | The real book list, the index and the ratings are never committed: this repository is public | live |

## 5. Cost

The service should cost about $0 a month, without paid extras such as a separate firewall.

## 6. Later

### TODO: books sent to a family member's Kindle

The owner sends some books to the Kindle of a family member. The service must know which ones.

It should answer:

- Did I already send this book?
- Which books did I send, and when?
- Which books have I read but not sent? (proposed)

Nothing about this is shown to visitors, even for a public book (proposed).

To decide when the work starts:

- How is a sent book recorded: by hand on its page, or from the `*.mobi` files that the owner prepares for the Kindle?
- Is there one reader or several?
- Is it useful to know whether they have read the book, and whether they liked it?

## Out of scope

- Storing or sharing book files
- Signing in to litres from the service, or keeping a litres password

## Open questions

1. Which books become public first? Until some are, a visitor sees an empty library.
2. Is the full text of every book worth indexing, or is the litres description enough for most of them?
