#!/usr/bin/env python3
"""Turns the downloaded litres reviews of other readers into batches for scripts/import-reviews.sh.

  scripts/reader-reviews.py <reviews.jsonl.gz> <readers.json> <directory>

  reviews.jsonl.gz  one review a line: {book_id, reader, created_at, stars, likes, dislikes, source, text, owner?}
  readers.json      litres number of a reader -> number on the site. Made by the first run and extended by later ones,
                    so a reader keeps the number. It leads back to litres: keep it private, like the reviews.
  directory         a new or empty one; gets 001.json, 002.json ...

The site gets a random number instead of the litres one, no review ids, and only the day of a review. The owner's own
reviews are left out: scripts/my-reviews.sh has them. Of a text that a reader posted several times one stays. None of these files may go into this repository.

Order of the reviews of a book: first readers who wrote about many books of this library, last those who wrote many
reviews in one day. LiveLib reviews come without a reader and with the date of their import, so they have neither.
"""
import gzip
import html
import json
import os
import re
import secrets
import sys
from collections import defaultdict

HASTY = 5  # books reviewed in one day; the same number as in Pages.java
BATCH = 1_500_000  # bytes; the Lambda takes requests up to 6 MB


def plain(text):
    text = re.sub(r"<br\s*/?>|</p>", "\n", text or "")
    text = html.unescape(re.sub(r"<[^>]+>", "", text)).replace("\u00a0", " ")
    return re.sub(r"\s*\n\s*", "\n", text).strip()


def main(source, numbers_file, directory):
    os.makedirs(directory, exist_ok=True)
    if os.listdir(directory):
        sys.exit(f"{directory} is not empty")
    numbers = {}
    if os.path.exists(numbers_file):
        with open(numbers_file, encoding="utf-8") as f:
            numbers = json.load(f)

    reviews = {}  # The newest of the same text by the same reader about the same book.
    with gzip.open(source, "rt", encoding="utf-8") as f:
        for line in f:
            r = json.loads(line)
            r["text"] = plain(r["text"])
            if r["text"] and not r.get("owner"):
                same = (r["book_id"], r["reader"], r["text"])
                if same not in reviews or reviews[same]["created_at"] < r["created_at"]:
                    reviews[same] = r
    reviews = list(reviews.values())

    days = defaultdict(lambda: defaultdict(set))
    books = defaultdict(set)
    for r in reviews:
        if r["source"] == "litres":
            days[r["reader"]][r["created_at"][:10]].add(r["book_id"])
            books[r["reader"]].add(r["book_id"])

    new = [reader for reader in days if str(reader) not in numbers]
    secrets.SystemRandom().shuffle(new)
    free = max(numbers.values(), default=0)
    # A later run mixes only its new readers, after the numbers that are taken.
    numbers.update({str(reader): free + i for i, reader in enumerate(new, 1)})
    with open(numbers_file, "w", encoding="utf-8") as f:
        json.dump(numbers, f)

    by_book = defaultdict(list)
    for r in reviews:
        out = {"source": r["source"], "text": r["text"], "likes": r["likes"] or 0, "dislikes": r["dislikes"] or 0}
        if r["stars"] in (1, 2, 3, 4, 5):
            out["stars"] = r["stars"]
        if r["source"] == "litres":
            reader = r["reader"]
            out |= {"reader": numbers[str(reader)], "date": r["created_at"][:10], "written": len(books[reader]),
                    "per_day": max(map(len, days[reader].values()))}
        by_book[r["book_id"]].append(out)

    batches, size = [[]], 0
    for book, found in sorted(by_book.items()):
        found.sort(key=lambda r: (r.get("per_day", 0) >= HASTY, -(r.get("written", 0) >= 10),
                                  -(r.get("written", 0) >= 2), -r["likes"], r["text"]))
        entry = json.dumps({"id": str(book), "reviews": found}, ensure_ascii=False, separators=(",", ":"))
        if batches[-1] and size + len(entry.encode()) > BATCH:
            batches.append([])
            size = 0
        batches[-1].append(entry)
        size += len(entry.encode())
    for i, batch in enumerate(batches, 1):
        with open(os.path.join(directory, f"{i:03}.json"), "w", encoding="utf-8") as f:
            f.write("[" + ",\n".join(batch) + "]")
    print(f"{len(reviews)} reviews of {len(by_book)} books by {len(days)} readers in {len(batches)} files")


if __name__ == "__main__":
    if len(sys.argv) != 4:
        sys.exit(__doc__)
    main(*sys.argv[1:])
