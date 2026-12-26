#!/usr/bin/env python3
"""Puts rivers, mountains, seas, lakes and historical events on the books of library/index.json.

    scripts/tag-names.py counts.json      # from scripts/count-names.py; safe to repeat

A name counts for a book by how often it stands in the text, for a book of usual length: "main", "episode", or only
"mentioned" (found by a search, not shown). An event also needs a book that describes its years, unless the text names
it very often; an event that the review of the book has among its keywords is always "main". What is not named often
enough is not written: nothing is guessed. Tags that an earlier run made (basis "text_count" or "review") are made again.
"""
import collections, importlib.util, json, os, re, sys

HERE = os.path.dirname(os.path.abspath(__file__))
spec = importlib.util.spec_from_file_location('names', os.path.join(HERE, 'count-names.py'))
names = importlib.util.module_from_spec(spec)
spec.loader.exec_module(names)

LIBRARY = os.path.join(HERE, '..', 'library')
USUAL, SHORT = 500_000, 250_000     # letters
MAIN_PLACE, MAIN_EVENT, EPISODE, EVER, OTHER_YEARS = 25, 12, 4, 3, 8


def load(name):
    with open(os.path.join(LIBRARY, name), encoding='utf-8') as f:
        return json.load(f)


def role(count, length, main):
    score = count * USUAL / max(length, SHORT)
    return 'main' if score >= main and count >= EPISODE else 'episode' if score >= EPISODE + 1 and count >= EPISODE \
        else 'mentioned' if count >= EVER else None


def main():
    with open(sys.argv[1], encoding='utf-8') as f:
        counts = json.load(f)
    index, reviews = load('index.json'), {str(r['litres_id']): r for r in load('reviews.json')}
    fixes = load('names/fixes.json')
    features = names.read('features.txt')
    events = {a[0]: dict(id=a[0], kind=a[1], years=(int(a[2]), int(a[3])), within=[x for x in a[4].split(',') if x],
                         where={x for x in a[5].split(',') if x}, names=a[6].split(';')) for a in names.read('events.txt')}

    places = {p['id']: p for p in index['places']}
    for i, kind, within, given, *_ in features:
        if i not in places:
            places[i] = {'id': i, 'kind': kind, 'within': within.split(','), 'names': given.split(';')}
            index['places'].append(places[i])
        places[i]['kind'] = kind
        if given:
            places[i]['names'] = given.split(';')
    index['events'] = [{'id': e['id'], 'kind': e['kind'], 'from': e['years'][0], 'to': e['years'][1],
                        'within': e['within'], 'names': e['names']} for e in events.values()]

    def around(ids):
        out, todo = set(), list(ids)
        while todo:
            i = todo.pop()
            if i not in out:
                out.add(i)
                todo += places[i]['within']
        return out

    by_name = {n.lower().replace('ё', 'е'): i for i, e in events.items() for n in e['names']}
    stats, unknown = collections.Counter(), collections.Counter()
    for b in index['books']:
        i, c = b['book_id'], counts.get(b['book_id'], {'length': 0, 'features': {}, 'events': {}})
        no = set(fixes['not'].get(i, []))
        b['places'] = [p for p in b['places'] if p['basis'] != 'text_count']
        own = {p['place'] for p in b['places']}
        for f, n in sorted(c['features'].items(), key=lambda x: -x[1]):
            r = role(n, c['length'], MAIN_PLACE)
            if r and f not in own and f not in no:
                b['places'].append({'place': f, 'role': r, 'basis': 'text_count', 'mentions': n})
                stats['place ' + r] += 1

        there = around(own)
        periods = [(p['from'], p['to']) for p in b['periods']]
        found = {}
        for e, (sure, more) in c['events'].items():
            first, last = events[e]['years']
            fits = [(x, y) for x, y in periods if x <= last and y >= first]
            close = any(y - x <= 40 for x, y in fits) and (not events[e]['where'] or events[e]['where'] & there)
            n = sure + (more if close else 0)
            r = role(n, c['length'], MAIN_EVENT)
            if not fits:
                r = 'mentioned' if r in ('main', 'episode') and n >= OTHER_YEARS else None
            if r and e not in no:
                found[e] = {'event': e, 'role': r, 'basis': 'text_count', 'mentions': n}
        for k in reviews[i]['keywords']:
            if k.get('kind') not in ('event', 'epoch'):
                continue
            text = k['text'].lower().replace('ё', 'е')
            meant = fixes['keywords'].get(k['text'], by_name.get(text))
            said = {meant} - {None}
            first, last = k.get('from'), k.get('to')
            if not said and k['text'] not in fixes['keywords']:
                for e, (sure, more) in names.EVENTS.items():
                    x, y = events[e]['years']
                    if (sure.count(k['text']) or more.count(k['text'])) and first is not None and first <= y and last >= x \
                            and (sure.count(k['text']) or not events[e]['where'] or events[e]['where'] & there):
                        said.add(e)
                # The part tells it, the whole follows from it.
                said -= {w for e in said for w in events[e]['within']}
            for e in said - no:
                found[e] = {'event': e, 'role': 'main', 'basis': 'review'} | {
                    k: v for k, v in found.get(e, {}).items() if k == 'mentions'}
            if not said and k['kind'] == 'event':
                unknown[(k['text'], first, last)] += 1
        order = {'main': 0, 'episode': 1, 'mentioned': 2}
        b['events'] = sorted(found.values(), key=lambda e: (order[e['role']], -e.get('mentions', 0), e['event']))
        for e in b['events']:
            stats['event ' + e['role']] += 1
        # The facts about the making of a record stay last.
        b['processed'] = b.pop('processed')

    # One book per line, so a change of one book is a change of one line.
    line = lambda x: json.dumps(x, ensure_ascii=False)
    with open(os.path.join(LIBRARY, 'index.json'), 'w', encoding='utf-8') as f:
        lists = {k: index[k] for k in ('places', 'events', 'books')}
        f.write('{\n"about": ' + line(index['about']))
        for k, v in lists.items():
            f.write(f',\n"{k}": [\n' + ',\n'.join(map(line, v)) + '\n]')
        f.write('\n}\n')
    print(dict(stats), 'books with an event', sum(bool(b['events']) for b in index['books']))
    if '-v' in sys.argv:
        for (t, a, z), n in sorted(unknown.items(), key=str):
            print('no event for the keyword:', t, a, z, n)


main()
