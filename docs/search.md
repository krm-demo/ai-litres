# The search: how it finds a book while you type

[← README](../README.md)

Type a place, a river, a battle, a century or a hero on https://books.krm-demo.org, and the list changes with every pause in the typing.
`Крым 1941-1945`, `Japan 17th century` and `Волга` all work, and none of these words has to be in a title.

## What is searched

Every word that describes a book, each with a weight: a word in the title tells more than one in a review.

| Most telling first | Where it comes from |
|---|---|
| Title, author, series | the book |
| Places, people, historical events | the [index](../library/README.md), made once per book by an AI model. A book set in Yalta is found by "Crimea" and by "Europe" |
| Topics, the years described, the genre, one sentence about the book | the same |
| The two reviews, words that several readers used, the publisher's text | the same, and counted by a program |

Years are compared as years: `1941-1945`, `1970-е`, `XIX век` and `19th century` find the books about that time, whatever words they use.
Russian words are compared by their stems, so `в Крыму` finds `Крым`, and a word may be only started.

It doesn't search the text of the books.

## How it works

1. **The index is built in memory.** When a version of the Lambda is published, it reads the table once and builds an inverted index: for each word, the
   books that have it and where ([ContextIndex](../src/main/java/org/krmdemo/litres/ContextIndex.java)). The index travels in the SnapStart
   snapshot of the Lambda, so a new copy starts with it.
2. **A search never asks DynamoDB for the books.** At most once in 30 seconds it asks for one small item, the number of the last change.
3. **Names are completed in the browser.** All titles and names are one file, loaded once; the suggestions under the field need no request.
4. **The list waits for a pause of a quarter of a second** and then asks for its results only.

When nothing has every word, a second look follows: a misspelt word is forgiven, and of a longer description the books with most of it are shown.

## How fast it is

| What | Time |
|---|---|
| One to three words, in the index | 0.06 to 0.22 ms |
| A misspelt word, or a longer description that no book has completely | 23 to 42 ms |
| A whole call of the Lambda, pages and searches together | 68 ms (the median of a week) |
| Building the index | about 1 second, only when a version is published or the books have changed |

The network comes on top.

<details>
<summary>How this was measured</summary>

On January 2, 2027. The index: the public part of the data ([library/](../library/README.md): 1,542 books, 33,370 different words), on a virtual machine with
Java 21 stopped at the C1 compiler, as in the Lambda; the median of 301 runs of a query, of 61 for the slow ones. The real index also has the words of the readers and the
publisher's texts, which are not in this repository, and the Lambda has less processor than that machine, so there it takes longer.
The call of the Lambda: the metric `Duration` of CloudWatch, from December 26 to January 2.

</details>

## Why it is worth copying

A company's knowledge base is usually closed to Google, and rightly so. When its own search is poor, people stop searching: they keep hundreds of bookmarks
or ask a colleague who remembers where the page is. What nobody can find might as well not be written.

The size of such a base is often no obstacle. Here the whole index fits in the memory of one small function, and this is what
made it good, more than any engine:

- **Somebody describes every page once, by what it is about.** An AI model can do that: what it is about, which systems, which people, which time.
- **Everything known about a page is searched together**, with weights, and not only its title.
- **The answer comes while the question is being typed**, so a wrong word costs nothing.

<details>
<summary>What a real knowledge base would need besides</summary>

- The rights of the reader in every answer. Here this is simple, a book is either public or hidden; the rule is checked before anything is counted or suggested.
- Describing a page again when it changes. A published book never does.
- A search engine with an index on disk, when the pages no longer fit in memory.

</details>

The home page of krm-demo.org has a simpler search that needs no server at all:
[how it works](https://github.com/krm-demo/krm-demo-org-site/blob/main/FEATURES.md#search-without-a-server).
