#!/usr/bin/env python3
"""Counts which words the readers at litres use about a book and seldom about others: heroes, places, things of the plot.

    pip install snowballstemmer
    scripts/reader-words.py reviews.jsonl.gz > reader-words.json
    scripts/import.sh <url> reader-words.json

The search finds a book by them when its record in library/ does not name a hero or a place. A word counts when at least two
readers wrote it, in any grammatical form, and in the reviews of at most 15% of the books. The names of the authors of this library
are left out: a reader who compares a book with those of another author does not make it one of theirs. The answer has single
words only, no text of a review; still it belongs with the private data, not into this repository.

reviews.jsonl.gz has one review per line: {book_id, reader, text}.
"""
import collections, gzip, html, json, math, os, re, sys

import snowballstemmer

WORDS, READERS, COMMON = 40, 2, 0.15
LIBRARY = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', 'library')
# What nobody should see beside a book.
RUDE = re.compile(r'(?:ху[йеияё]|хер|пизд|[её]б|бля|муд[аио]|говн|дерьм|жоп|сук[аиу]|срат|сран|пид[оа]р)')

russian = snowballstemmer.stemmer('russian')
stems = {}


def stem(word):
    if word not in stems:
        stems[word] = russian.stemWord(word)
    return stems[word]


def words(text):
    text = html.unescape(re.sub(r'<[^>]+>', ' ', text or '')).lower().replace('ё', 'е')
    return set(re.findall(r'(?<![^\W_])(?:[а-я]{3,}|[a-z]{3,})(?![^\W_])', text))


def main():
    with open(os.path.join(LIBRARY, 'index.json'), encoding='utf-8') as f:
        books = {int(b['book_id']): b for b in json.load(f)['books']}
    authors = {stem(w) for b in books.values() for a in b['authors'] for w in words(a.split()[-1])}

    readers = collections.defaultdict(lambda: collections.defaultdict(set))
    forms = collections.defaultdict(collections.Counter)
    with gzip.open(sys.argv[1], 'rt', encoding='utf-8') as f:
        for line in f:
            r = json.loads(line)
            for w in words(r['text']):
                readers[r['book_id']][stem(w)].add(r['reader'])
                forms[r['book_id'], stem(w)][w] += 1
    used = collections.Counter(s for b in readers.values() for s in b)

    out = []
    for book, said in sorted(readers.items()):
        if book not in books:
            continue
        telling = sorted((-len(who) * math.log(len(readers) / used[s]), s) for s, who in said.items()
                         if len(who) >= READERS and used[s] <= COMMON * len(readers) and s not in authors and not RUDE.match(s))
        found = [min(forms[book, s].items(), key=lambda x: (-x[1], x[0]))[0] for _, s in telling[:WORDS]]
        if found:
            out.append({'litres_id': book, 'title': books[book]['title'], 'reader_words': found})
    json.dump(out, sys.stdout, ensure_ascii=False, separators=(',', ':'))


main()
