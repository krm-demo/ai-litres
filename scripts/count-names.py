#!/usr/bin/env python3
"""Counts the names of rivers, mountains, seas, lakes and historical events in the texts of the books.

    scripts/count-names.py FOLDER > counts.json

FOLDER has the texts as litres gives them, <litres id>_....txt.zip. The lists of names are library/names/features.txt
and events.txt. The answer has only counts, no text of a book: {book id: {"length", "features": {id: count},
"events": {id: [count, count of the words that need the right years]}}}. scripts/tag-names.py makes tags of them.
"""
import glob, json, multiprocessing, os, re, sys, warnings, zipfile

warnings.filterwarnings('ignore', category=DeprecationWarning)
import sre_parse

NAMES = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', 'library', 'names')
# A noun of nature or a preposition of place before a name that is also a person, a car or a state.
NOUN = (r'(?:рек[аиуеой]{1,2}|речк[аиуеой]{1,2}|берег\w*|побережь\w+|набережн\w+|усть\w+|низовь\w+|верховь\w+|излучин\w+|'
        r'дельт\w+|долин\w+|приток\w*|русл\w+|вод[аыеуой]{1,2}|г[оу]р[аыеуой]{1,2}|хреб\w+|вершин\w+|склон\w*|вулкан\w*|пик\w*|'
        r'подножи\w+|предгорь\w+|отрог\w*|оз[её]р\w+|остров\w* на)\s+')
PLACE = r'(?:' + NOUN + r'|\b(?:на|за|через|по|вдоль|над|[Нн]а|[Зз]а|[Чч]ерез|[Пп]о|[Вв]доль|[Нн]ад)\s+)'


def split(line):
    """Splits at every | that is outside of brackets."""
    out, depth, last = [], 0, 0
    for i, c in enumerate(line):
        depth += (c in '([') - (c in ')]')
        if c == '|' and depth == 0:
            out.append(line[last:i])
            last = i + 1
    return out + [line[last:]]


def read(name):
    with open(os.path.join(NAMES, name), encoding='utf-8') as f:
        return [split(l.rstrip('\n')) for l in f if l.strip() and l[0] != '#']


class Names:
    """Patterns searched together. Each is tried only around its longest fixed part, which is found many times faster."""

    def __init__(self, parts):
        self.parts = [(fixed(p), re.compile(p)) for p in parts if p]

    def count(self, text):
        found = set()
        for part, pattern in self.parts:
            at = text.find(part) if part else -1
            if not part:
                found.update(m.span() for m in pattern.finditer(text))
            while at >= 0:
                start = max(0, at - 80)
                for m in pattern.finditer(text, start, at + 80):
                    if m.start() <= at < m.end():
                        found.add(m.span())
                at = text.find(part, at + 1)
        end = n = 0
        for a, b in sorted(found):
            n += a >= end
            end = max(end, b)
        return n


def fixed(pattern):
    """The longest text that every match has."""
    best = run = ''
    for op, value in sre_parse.parse(pattern):
        run = run + chr(value) if op is sre_parse.LITERAL else ''
        best = max(best, run, key=len)
    return best if len(best.strip()) > 1 else ''


def one_group(pattern):
    return pattern.startswith('(?:') and pattern.endswith(')') and split(pattern[3:-1]) != [pattern[3:-1]]


def features():
    out = {}
    for i, kind, within, names, forms, mode, *more in read('features.txt'):
        before = {'': r'\b', 'B': PLACE, 'G': NOUN}[mode]
        out[i] = Names([before + f + r'\b' for f in split(forms[3:-1] if one_group(forms) else forms)] + more)
    return out


def events():
    return {a[0]: (Names(a[7:8]), Names(a[8:])) for a in read('events.txt')}


def count(path):
    with zipfile.ZipFile(path) as z:
        data = b''.join(z.read(n) for n in z.namelist() if n.endswith('.txt'))
    try:
        text = data.decode('utf-8-sig')
    except UnicodeDecodeError:
        text = data.decode('cp1251', 'replace')
    f = {i: c for i, p in FEATURES.items() if (c := p.count(text))}
    e = {i: c for i, (a, b) in EVENTS.items() if any(c := [a.count(text), b.count(text)])}
    return os.path.basename(path).split('_')[0], {'length': len(text), 'features': f, 'events': e}


FEATURES, EVENTS = features(), events()

if __name__ == '__main__':
    files = sorted(glob.glob(os.path.join(sys.argv[1], '*.txt.zip')))
    # For a slow computer: only the part A of B.
    if len(sys.argv) > 3:
        files = files[int(sys.argv[2])::int(sys.argv[3])]
    with multiprocessing.Pool() as pool:
        json.dump(dict(pool.imap_unordered(count, files, 4)), sys.stdout, ensure_ascii=False)
