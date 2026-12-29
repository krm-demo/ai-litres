# Requirements

What the library service must do, seen from the outside. How it is built is in [PROJECT.md](PROJECT.md) and
[system-design.md](system-design.md); how to call it is in [README.md](README.md).

**Status** of a requirement: *live* on https://books.krm-demo.org or on the closed shelf, *next* (wanted now, not live yet), *on hold*, or
*later* (a TODO, nothing is built).
**(proposed)** marks a detail that the owner has not asked for or confirmed. Everything else is the owner's wish.

**Before a change:** add the new wish here first, and look for rows that it contradicts. The newest decision of the owner
wins; the old row is changed, not left beside it.

## Words

| Word | Meaning |
|---|---|
| Book | One entry of the library, with all its facts: what the owner bought, read or added. The API and the pages call it so too |
| Item | Only the DynamoDB word for a stored record: one Book is one item of the table `ai-litres-books` |
| Author | A person who wrote a Book. The Book comes first, the Author second |
| Book file | A file with the content of a Book, kept apart from it (5.2) |

## The main question

> Which books about this region, and maybe this period of history, did I read or buy?

## Who uses it

| Who | May |
|---|---|
| The owner | See and change everything |
| A visitor | See the book list, search it, read our reviews, and follow the link to litres. Never get a book from us |
| A reader of the closed shelf | Whom the owner has put on a private list. Download book files for a Kindle after signing in (section 7) |

## 1. Facts about my books

| # | Requirement | Status |
|---|---|---|
| 1.1 | Say whether I have a book, when I bought it (date and time), and whether and when I read it | live |
| 1.2 | Keep for each book its authors, series, genres, year written and the link to its litres page | live |
| 1.3 | Add, change and delete a book | live |
| 1.4 | Give the same answers as JSON (REST) and as HTML pages | live |
| 1.5 | Describe the API on a page where requests can be tried | live |
| 1.6 | Answer AI assistants through an MCP server, which anybody can connect without a sign-in. It only reads, and shows what a visitor may see (decided on 26 Dec 2026) | live |
| 1.7 | Show the litres rating on the 5-point scale, with the number of votes | live |
| 1.8 | Show the owner their own stars next to it (proposed) | live |
| 1.9 | Show the LiveLib rating too (proposed) | next |
| 1.10 | Show the owner's own litres review on the page of the book, right below the one written by the AI, and mark the rated and reviewed books in the list with the owner's stars | live |
| 1.11 | Show the reviews of other litres readers folded and in small print, with their stars. Readers are graded by how much they write: who writes many reviews in one day comes last | next |
| 1.12 | The book files from the owner's `~/Downloads` are kept in S3. The content at litres has priority over a local file, because litres corrects mistakes that readers find | next |

Books bought after the last export from litres are missing until the next export is loaded.

## 2. The site books.krm-demo.org

| # | Requirement | Status |
|---|---|---|
| 2.1 | The book list is public: a visitor sees it and searches it without signing in | live |
| 2.2 | The start page shows a short list of 10 to 20 books: the newest in the library first (decided on 26 Dec 2026; before that, visitors saw the best rated first) | live |
| 2.3 | Search by author, title, year written, year published and the epoch the book describes, and the context search of section 3 | live |
| 2.4 | The main result of a search is the link to the book's page at litres. A user signed in there can download the book they bought, in the format they like | live |
| 2.5 | Every book has a short readable review, written by the AI as its own summary | live |
| 2.6 | The API page can be reached from the site | live |
| 2.7 | The header has the bigger logo `[( krm-demo / books )]`; the small one stays | live |
| 2.8 | The review is in Russian and in English, and the page shows one language at a time | live |
| 2.9 | Books are in the order of purchase, newest first, wherever the reader has not chosen another order. A search by words still puts the best match first (proposed) | live |
| 2.10 | Other orders to choose: year written, year published, readers' rating | live |
| 2.11 | Show the cover of the book, in several sizes | live |
| 2.12 | The covers are in S3 and have public addresses, so that any page can refer to them and CloudFront caches them. The bucket itself is read only by CloudFront (proposed). It is not the closed bucket of the book files (5.2) | live |
| 2.13 | Tell about the author in several sentences, compiled from what litres and Wikipedia say and not copied from them | live |
| 2.14 | Show that an author is known enough to have an article in Wikipedia, with a link to it (the link is proposed) | live |
| 2.15 | Show a photo of the author where a good one exists. An author without one is shown without it | live |
| 2.16 | Authors are stored in the database, apart from the books. On the site the book is primary and the author secondary | live |
| 2.17 | One press shows only the books that have the owner's own review, the last written review first, with its date; the next press brings all books back. It works together with the search and the other filters and has an address of its own. Visitors have it too, because these reviews are for everybody (5.4); a book with stars but without a review is not in it | live |
| 2.18 | The owner's own review can be read in the list, without opening the book: it is open while the switch of 2.17 is on and closed while it is off, and a press on it changes that. A closed one is a quiet line with the beginning of the text, which fades out where more is hidden; an open one stands out by a thick strip, a ground and the full size of the text. What was opened or closed by hand stays so in that browser, apart for both positions of the switch: the last 20 books, for 90 days, and never sent to the server. One press opens or closes all | live |

The years come from litres and can be wrong: the year written is sometimes that of a later edition, and the year published
often only repeats it. Known corrections are in [library/original-years.json](library/original-years.json).
They win over litres: the priority of litres in 1.12 is about the content of a book, not about its years (proposed).

## 3. Context search: place, period and names

| # | Requirement | Status |
|---|---|---|
| 3.1 | Find books by place: a city, a country, or a larger region such as Europe or South Asia. A region also finds the books set in its countries and cities | live |
| 3.2 | Find books by the period they are about. This is not the year the book was written | live |
| 3.3 | Find books by names: real people and fictional heroes | live |
| 3.4 | Combine these with each other, with the litres genre, and, for the owner, with the year bought and the reading status | live |
| 3.5 | Suggest places and names while the user types, as fast as auto-completion | live |
| 3.6 | Accept other names of the same place, in Russian and English: Бомбей, Мумбаи, Bombay (proposed) | live |
| 3.7 | Say for each found book why it matched (proposed) | live |
| 3.8 | Rivers (Volga, Lena, Amazon) and mountains (Caucasus, Carpathians, Alps) are attributes of a Book, and can be searched like cities and countries | live |
| 3.9 | Historical events are attributes of a Book, and can be searched: the Second World War, the Napoleonic Wars, the Crimean War | live |
| 3.10 | A well-known battle may be a part of a larger event: Stalingrad belongs to the Second World War. A search for the war also finds the books about the battle (the last part is proposed) | live |
| 3.11 | Find a book by a loose description of its plot, for people and for AI assistants alike: "Лыков с помощником вверх по Лене". When no book has every word, show those that have most of them (the last part is proposed) | live |
| 3.12 | The words that several litres readers used about a book help to find it. Only single words are kept, no text of a review (proposed) | live |

For fantasy and science fiction the place and the period may stay unknown. Unknown is empty, never guessed.

Search may run in the browser, in the Lambda, or in both: a quick one in the browser next to a more advanced one in the
Lambda. The search of [krm-demo.org](https://krm-demo.org) is the example to follow.

**Speed (proposed):** the service itself spends under 50 ms on a suggestion; the network comes on top.

## 4. The index behind that search

| # | Requirement | Status |
|---|---|---|
| 4.1 | An AI model fills in one record per book, in a fixed structure: places, periods, people | live |
| 4.2 | Every book also gets a short technical review: the words that people are most likely to search for, tied to a time and a place | live |
| 4.3 | The record is part of the Book and says when it was made and by which AI model | live |
| 4.4 | It also says what it was made from (the litres description or the text), so that a reader knows how far to trust it (proposed) | live |
| 4.5 | A fact that the AI inferred, and did not read in the source, is marked on the site (proposed). So far only the [index file](library/README.md) marks it | next |
| 4.6 | A record can be made again later, by a better model or from the full text, and replaces the old one (proposed) | live |

- A published book never changes, so it is indexed once. Only a new book needs new work.
- Building the index may take as long as it needs. Only the search must be fast, with whatever modern technology fits.
- No automatic indexing service is needed: an AI assistant does it on request.
- The records and the dictionary of words are kept in DynamoDB or in S3, whichever suits their size.

## 5. Privacy and rights

| # | Requirement | Status |
|---|---|---|
| 5.1 | Never give a book, or a part of its text, to anybody except the readers whom the owner names in a private list, and to them only on the closed shelf (section 7; decided on 26 Dec 2026) | live |
| 5.2 | The book files are kept in a closed S3 bucket with versions, described in their own DynamoDB table and marked as not published. The public site neither shows nor serves them; the closed shelf serves them after the sign-in. They never go into this repository (decided on 26 Dec 2026) | live |
| 5.3 | Reviews written by other litres users are shown to everybody, without names: a random number stands for the reader (decided on 25 Dec 2026) | next |
| 5.4 | Purchase dates and the owner's own stars are seen only by the owner, also when the book is public. The owner's own reviews, with their stars, are for everybody (decided on 25 Dec 2026). Visitors get the order of purchase (2.9), but never the dates (proposed) | live |
| 5.5 | Which books the owner has read, and when, is seen only by the owner, except what a review of theirs tells (proposed) | live |
| 5.6 | A single book can still be hidden. Visitors are not told that it exists, and no suggestion or count comes from it (proposed) | live |
| 5.7 | This repository is public. Of the library data only [library/](library/README.md) is in it: never purchase dates, reading status, the owner's stars and reviews, whom a book was sent to, or texts from litres. Nor the people of the closed shelf, their addresses, its heading and its secrets | live |

## 6. Cost

The service should cost about $0 a month, without paid extras such as a separate firewall.
The book files in S3 cost a few cents a month, and the covers should not cost more (proposed). The closed shelf adds about $0:
no firewall, and all files together are about 1 GB.

## 7. The closed shelf bookshelf.krm-demo.org

One page where the people on a private list take book files for a Kindle. The public site stays as it is: it does not link to
the shelf and tells nothing about it.

| # | Requirement | Status |
|---|---|---|
| 7.1 | Sign in with Google, which is asked only for the email address. The owner keeps the list of addresses in a private configuration file; an address that is taken off it loses access at once. Everybody else sees only the sign-in page | live |
| 7.2 | A list of the books that have a file, with title, author, a short review and the cover, and a search in this list | live |
| 7.3 | Download the file of a book. The link to it works for one minute, and the bucket stays closed | live |
| 7.4 | A mark at a downloaded book: when it was downloaded the last time, by whom (a name from the configuration file) and from which device. Only a download from a desktop or a laptop makes a mark, because from there the file goes to the Kindle | live |
| 7.5 | The owner can clear the history of a book: its downloads are deleted, as if there had been none | live |
| 7.6 | A book that was sent by email before (`sent`) says when, but not to whom, and counts as downloaded. A download never changes `sent` | live |
| 7.7 | The owner also sees the hidden books, and the files that match no book | live |
| 7.8 | There is one shelf with one page. Its heading, one in Russian and one in English, is in the configuration file and not in this repository | live |
| 7.9 | A book is recommended or not (`recommended`); only the owner changes it, on the shelf or through the API. At the start those bought within the last year are recommended; later a book does not lose it by age, and a new book is recommended until the owner says no | live |
| 7.10 | The whole history of every book: each download with its time, the account of Google (address and id), the IP address and the browser, also from a phone. The readers see of it only when and who; the account, the device and the IP address are for the owner | live |
| 7.11 | The loud button «Скачать» stands only at the books that are recommended and not downloaded. The quiet ones are «Скачать ещё раз» at a downloaded book and «Всё равно скачать» at one that is not recommended | live |
| 7.12 | The order is that of the public site, whatever is recommended or downloaded: the last bought book first; of those bought together the last one on sale at litres, then the last written | live |
| 7.13 | Two switches beside the search, both on at first: only recommended books, only those not downloaded. When nothing is left, the page says how many are downloaded or sent already | live |
| 7.14 | A book downloaded within the last day stays on the page, marked as downloaded recently, whatever the second switch says. So one can take many books in a row and then copy all of them to the Kindle | live |
| 7.15 | A link at every book to its page at litres, which opens in a new window, as on the public site | live |
| 7.16 | At the bottom the visits of the shelf, and a link to the tips page of krm-demo.org in a new window. The readers get these numbers without the visits of the owner; for the owner they come from the visit counter of krm-demo.org, with everything in it. The counter gets only that the list was opened, never a book, a search or a name. When the owner opens the list, it gets nothing | live |
| 7.17 | The last line says when the site was updated: the number of the build, which leads to its run in GitHub, the time of the reader and how long ago that was. The same line is on every page of the public site, and on both it leads to the API reference and to this repository | live |
| 7.18 | The skins and the languages, English and Russian, are switched in the header as on krm-demo.org, and a choice there or on the public site is the choice here. Until somebody chooses, the shelf speaks Russian | live |
| 7.19 | The menu leads from the public site to the shelf and back. It has no items for what the wordmark does: `krm-demo` leads to krm-demo.org, the name after it to the start page of the site. The public site has no sign-in. Every item has an icon beside its word, on a phone above it, so that nobody takes it for a genre or a title | live |
| 7.20 | On a narrow screen each of the last lines stays one line: it gets shorter | live |
| 7.21 | The public site speaks English and Russian too, switched in its header: everything but the texts of the books. A review and a text about an author have a switch of their own, which changes nothing else | live |
| 7.22 | «Справка» is the last item in the menu of the shelf, with the icon of a computer, a tablet or a phone. It opens a small sheet in the opposite colors of the page. On a computer the sheet says how to use the page; on a phone or a tablet it says that a download from there makes no mark, and a red dot stands at the icon until the sheet was opened once in this browser. On all of them it names the device and the browser, the model only if the browser tells it. The model is shown on the page only: it is neither sent nor kept. A download from a phone or a tablet says beside its button that it makes no mark | live |
| 7.23 | The most visible thing on the list is the number of books that are recommended and not downloaded. It does not depend on the search or the switches, and it changes at once after a download. One line below it says who downloaded last and when, and leads to the history; as long as nobody has, it says when the last book was sent by email | live |
| 7.24 | When no recommended book is left to download, and the last ones were downloaded more than a day ago, a friendly message stands there instead of the number, with the last download below it | live |
| 7.25 | «Скачивания» in the menu of the shelf: all downloads, book by book, the last downloaded book first, and how many books are on the shelf, recommended and sent by email. The history of one book opens over the list, so the place in the list stays. A download from a phone or a tablet is there too, with the remark that it made no mark. Of a hidden book only the owner sees it | live |
| 7.26 | The owner clears the history of a book there too. The others have no such button, and the server refuses them | live |
| 7.27 | The books begin as high as possible: from the width of a tablet on, the address and «Выйти» stand beside the heading and not above it. On a big screen a small drawing fills the empty corner above the search: a grandmother who reads in her armchair, with tea and a cat. All its colors belong to the skin, few and muted ones, and it fades into the page. It takes no room from the books, and screen readers pass over it. A phone does not show it | live |
| 7.28 | «Посещения полки» in the last lines leads to a page in the look of [krm-demo.org/visits.html](https://krm-demo.org/visits.html): how often the list was opened within 7, 30 or 92 days, by day and by reader, with the last visit of each. Everybody signed in sees it. The visits of the owner are in no sum, and only the owner sees them, in a line of their own; from which device somebody came is for the owner too. Names are recorded since this page exists. The visits from before it, and the places, devices and browsers, come from the visit counter and have no names; until then they hold the visits of the owner too, so only the owner sees them. For the readers the counting begins on the day of the first name, and the places and devices on the day after it. Days without a visit say so in words | live |
| 7.29 | The owner looks at the shelf with the eyes of any other reader: «Смотреть от имени…» beside the address, for the owner only. Every page is then exactly that of this reader but for the mark of 7.30, without the rights of the owner, below a bar in one loud color that says who looks and on whose behalf, with the way back. It leaves no trace of the reader: no visit, neither here nor in the visit counter, and no download. A press on «Скачать» says so and gives no file. The skin, the language and the device stay those of the owner. On a phone the lines at the top are full from edge to edge: the address with an eye («От имени…») and the way out as an icon; above the visits and the downloads the ways back share these lines with them. Where words do not fit, the icon stays, with its name for screen readers | live |
| 7.30 | Everybody sees «(я)» at their own visits and downloads, the owner also at the address. On behalf of a reader «(я от имени)» stands there instead. The other readers see neither the bar nor the choice | live |

These rules are from the owner, 27 Dec 2026.

Nobody opens the shelf on the Kindle itself. What a browser says about itself is not always true: an iPad may call itself
a Mac. Clearing the history helps in such cases.

## 8. Later

### TODO: reviews at litres

Seeing and correcting one's own reviews is very inconvenient at litres. This site should make it easy:

- The owner sees all their recent litres reviews in one place.
- The owner corrects typos in them, or adds further thoughts.
- The owner writes a new review here, and it is posted to litres.

To decide when the work starts:

- Does litres let a review be edited and posted from outside its own site? This must be checked first.
- How does it act for the owner at litres, when the service must not keep a litres password?

### TODO: the list of sent books

The field `sent` of a book says to whom the owner sent it and when, and its page shows this to the owner. The marks of earlier
books come from the emails that the owner sent; they are only in the table, never in this repository. New books are taken from
the closed shelf (section 7).

- Which books did I send, and when? A list of only those books is still a TODO.
- Which books have I read but not sent? (proposed)

## Out of scope

- Giving book files to anybody except the readers of the closed shelf (5.1)
- Sending books to a Kindle automatically, and more than one shelf
- Keeping a litres password in the service

## Open questions

1. May visitors see which books the owner has read, and when? Until this is decided, they do not (5.5).
