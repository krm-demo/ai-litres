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
| A visitor | See the book list, search it, read our reviews, and follow the link to litres. Never get a book from us |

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
| 1.8 | Show the LiveLib rating next to it, and to the owner also their own stars (proposed) | next |

Books bought after the last export from litres are missing until the next export is loaded.

## 2. The site books.krm-demo.org

| # | Requirement | Status |
|---|---|---|
| 2.1 | The book list is public: a visitor sees it and searches it without signing in | next |
| 2.2 | The start page shows a short list of the top 10 to 20 books | next |
| 2.3 | Search by author, title, year written, year published and the epoch the book describes, and the context search of section 3 | next |
| 2.4 | The main result of a search is the link to the book's page at litres. A user signed in there can download the book they bought, in the format they like | next |
| 2.5 | Every book has a short readable review, written by the AI as its own summary | next |
| 2.6 | The API page can be reached from the site | next |
| 2.7 | The header has the bigger logo `[( krm-demo / books )]`; the small one stays | next |

The year published that litres gives often only repeats the year written, so search by it can be wrong.

## 3. Context search: place, period and names

| # | Requirement | Status |
|---|---|---|
| 3.1 | Find books by place: a city, a country, or a larger region such as Europe or South Asia. A region also finds the books set in its countries and cities | next |
| 3.2 | Find books by the period they are about. This is not the year the book was written | next |
| 3.3 | Find books by names: real people and fictional heroes | next |
| 3.4 | Combine these with each other, with the litres genre, and with bought or read | next |
| 3.5 | Suggest places and names while the user types, as fast as auto-completion | next |
| 3.6 | Accept other names of the same place, in Russian and English: Бомбей, Мумбаи, Bombay (proposed) | next |
| 3.7 | Say for each found book why it matched (proposed) | next |

For fantasy and science fiction the place and the period may stay unknown. Unknown is empty, never guessed.

Search may run in the browser, in the Lambda, or in both: a quick one in the browser next to a more advanced one in the
Lambda. The search of [krm-demo.org](https://krm-demo.org) is the example to follow.

**Speed (proposed):** the service itself spends under 50 ms on a suggestion; the network comes on top.

## 4. The index behind that search

| # | Requirement | Status |
|---|---|---|
| 4.1 | An AI model fills in one record per book, in a fixed structure: places, periods, people | next |
| 4.2 | Every book also gets a short technical review: the words that people are most likely to search for, tied to a time and a place | next |
| 4.3 | The record is part of the library item and says when it was made and by which AI model | next |
| 4.4 | It also says what it was made from (the litres description or the text), and whether the owner checked it (proposed) | next |
| 4.5 | A fact that the AI inferred, and did not read in the source, is marked (proposed) | next |
| 4.6 | A record can be made again later, by a better model or from the full text, and replaces the old one (proposed) | next |

- A published book never changes, so it is indexed once. Only a new book needs new work.
- Building the index may take as long as it needs. Only the search must be fast, with whatever modern technology fits.
- No automatic indexing service is needed: an AI assistant does it on request.
- The records and the dictionary of words are kept in DynamoDB or in S3, whichever suits their size.

## 5. Privacy and rights

| # | Requirement | Status |
|---|---|---|
| 5.1 | Never give a book, or a part of its text, to anybody | live |
| 5.2 | The book texts stay on the owner's computer for now, and never go into this repository | live |
| 5.3 | Reviews written by other litres users are not shown for now | live |
| 5.4 | Purchase dates and the owner's own stars are seen only by the owner, also when the book is public | next |
| 5.5 | A single book can still be hidden. Visitors are not told that it exists, and no suggestion or count comes from it (proposed) | next |
| 5.6 | The real book list, the index and the ratings are never committed: this repository is public | live |

## 6. Cost

The service should cost about $0 a month, without paid extras such as a separate firewall.

## 7. Later

### TODO: reviews at litres

Seeing and correcting one's own reviews is very inconvenient at litres. This site should make it easy:

- The owner sees all their recent litres reviews in one place.
- The owner corrects typos in them, or adds further thoughts.
- The owner writes a new review here, and it is posted to litres.
- The litres reviews of a book can be read here.

To decide when the work starts:

- Does litres let a review be edited and posted from outside its own site? This must be checked first.
- How does it act for the owner at litres, when the service must not keep a litres password?

### TODO: book texts in S3

The texts are saved in S3 later, in a bucket closed to the public. Requirement 5.1 still holds.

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

- Giving book files to anybody
- Keeping a litres password in the service

## Open questions

1. What makes a book one of the "top" 10 to 20 on the start page: the litres rating, the last purchases, or the owner's choice?
2. May visitors see which books the owner has read, and when?
