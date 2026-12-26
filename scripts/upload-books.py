#!/usr/bin/env python3
"""Uploads MOBI files to the closed bucket of the stack ai-litres-files and describes each one in its table.

    scripts/upload-books.py [--dry-run] [--report FILE] FOLDER...

Only the top level of each folder is read. Files with the same SHA-256 are uploaded once. Each file goes to S3 first
(S3 itself checks the SHA-256) and gets its item right after that, with published = false. Run it again after an
interruption: what is already there is skipped. At the end every item and object is compared with the files.
Nothing on this computer is changed or deleted. Uses the current AWS CLI profile. Needs: python3, aws.
"""
import argparse, base64, collections, concurrent.futures, datetime, hashlib, json, os, re, struct, subprocess, sys

REGION, STACK, BOOKS = 'us-east-1', 'ai-litres-files', 'ai-litres-books'


def aws(*args, ok=()):
    r = subprocess.run(['aws', *args, '--region', REGION, '--output', 'json'], capture_output=True, text=True)
    if r.returncode:
        if any(code in r.stderr for code in ok):
            return None
        raise RuntimeError(r.stderr.strip())
    return json.loads(r.stdout) if r.stdout.strip() else {}


def mobi(data):
    """Title and authors that are written inside a MOBI file."""
    if data[60:68] != b'BOOKMOBI':
        raise ValueError('not a MOBI file')
    start, end = struct.unpack('>I', data[78:82])[0], struct.unpack('>I', data[86:90])[0]
    r = data[start:end]
    enc = 'utf-8' if struct.unpack('>I', r[28:32])[0] == 65001 else 'cp1252'
    at, size = struct.unpack('>II', r[84:92])
    title, authors = r[at:at + size].decode(enc, 'replace').strip(), []
    x = 16 + struct.unpack('>I', r[20:24])[0]
    if r[x:x + 4] == b'EXTH':
        n, p = struct.unpack('>I', r[x + 8:x + 12])[0], x + 12
        for _ in range(n):
            kind, length = struct.unpack('>II', r[p:p + 8])
            value = r[p + 8:p + length]
            if kind == 100:
                authors.append(value.decode(enc, 'replace').strip())
            elif kind == 503:
                title = value.decode(enc, 'replace').strip() or title
            p += max(length, 8)
    return title, [a for a in authors if a]


def words(s):
    return re.findall(r'\w+', s.lower().replace('ё', 'е'))


def litres_ids(files):
    """Finds the book of the library by title, and by author when several books have that title."""
    books = collections.defaultdict(list)
    page = aws('dynamodb', 'scan', '--table-name', BOOKS, '--projection-expression', 'id,title,authors')
    for b in page['Items']:
        if 'title' not in b:  # the counter of changes
            continue
        names = {w for a in b.get('authors', {}).get('L', []) for w in words(a.get('S', ''))}
        books[' '.join(words(b['title']['S']))].append((b['id']['S'], names))
    for f in files:
        found = books[' '.join(words(f['title']))]
        mine = {w for a in f['authors'] for w in words(a)}
        same = [i for i, names in found if mine & names]
        f['litresId'] = same[0] if len(same) == 1 else None


def read(folders):
    files, count = {}, 0
    for folder in folders:
        for e in sorted(os.scandir(folder), key=lambda e: e.name):
            if not e.is_file(follow_symlinks=False) or not e.name.lower().endswith(('.mobi', '.prc')):
                continue
            data = open(e.path, 'rb').read()
            count += 1
            sha, s = hashlib.sha256(data).hexdigest(), e.stat()
            date = datetime.datetime.fromtimestamp(s.st_mtime, datetime.timezone.utc).strftime('%Y-%m-%dT%H:%M:%SZ')
            f = files.get(sha)
            if not f:
                title, authors = mobi(data)
                f = files[sha] = dict(sha256=sha, title=title, authors=authors, size=len(data), fileDate=date, copies=[],
                                      s3Key=f'books/{sha}.mobi')
            f['fileDate'] = min(f['fileDate'], date)
            f['copies'].append(e.path)
    return count, files


def item(f):
    i = {k: {'S': f[k]} for k in ('sha256', 'title', 'fileDate', 's3Key')}
    i['authors'] = {'L': [{'S': a} for a in f['authors']]}
    i['fileNames'] = {'L': [{'S': n} for n in sorted({os.path.basename(p) for p in f['copies']})]}
    i['size'] = {'N': str(f['size'])}
    i['published'] = {'BOOL': False}
    if f['litresId']:
        i['litresId'] = {'S': f['litresId']}
    return i


def upload(bucket, table, f):
    checksum = base64.b64encode(bytes.fromhex(f['sha256'])).decode()
    # If-None-Match: an object that is already there is not written again, so no second version appears.
    aws('s3api', 'put-object', '--bucket', bucket, '--key', f['s3Key'], '--body', f['copies'][0], '--if-none-match', '*',
        '--checksum-sha256', checksum, '--content-type', 'application/x-mobipocket-ebook', ok=['PreconditionFailed'])
    aws('dynamodb', 'put-item', '--table-name', table, '--item', json.dumps(item(f), ensure_ascii=False),
        '--condition-expression', 'attribute_not_exists(sha256)', ok=['ConditionalCheckFailed'])


def check(bucket, table, f):
    h = aws('s3api', 'head-object', '--bucket', bucket, '--key', f['s3Key'], '--checksum-mode', 'ENABLED', ok=['Not Found'])
    i = aws('dynamodb', 'get-item', '--table-name', table, '--consistent-read', '--key',
            json.dumps({'sha256': {'S': f['sha256']}})).get('Item')
    if not h or base64.b64decode(h.get('ChecksumSHA256', '')).hex() != f['sha256'] or h['ContentLength'] != f['size']:
        return 'S3 differs'
    if not i or i['s3Key']['S'] != f['s3Key'] or int(i['size']['N']) != f['size']:
        return 'the item differs'
    return None if i['published'] == {'BOOL': False} else 'published'


def main():
    a = argparse.ArgumentParser()
    a.add_argument('--dry-run', action='store_true')
    a.add_argument('--report')
    a.add_argument('folders', nargs='+')
    a = a.parse_args()
    count, files = read(a.folders)
    fs = list(files.values())
    litres_ids(fs)
    print(f"files {count}, different {len(fs)}, bytes {sum(f['size'] for f in fs)}, "
          f"found in the library {sum(bool(f['litresId']) for f in fs)}, without author {sum(not f['authors'] for f in fs)}")
    bad = {}
    if not a.dry_run:
        outputs = aws('cloudformation', 'describe-stacks', '--stack-name', STACK)['Stacks'][0]['Outputs']
        out = {o['OutputKey']: o['OutputValue'] for o in outputs}
        with concurrent.futures.ThreadPoolExecutor(8) as pool:
            for step in (upload, check):
                jobs = {pool.submit(step, out['Bucket'], out['Table'], f): f for f in fs}
                for n, j in enumerate(concurrent.futures.as_completed(jobs), 1):
                    f = jobs[j]
                    problem = str(j.exception()) if j.exception() else j.result()
                    if problem:
                        bad[f['sha256']] = problem
                    if n % 50 == 0 or n == len(jobs):
                        print(step.__name__, n, 'of', len(jobs), 'problems', len(bad), flush=True)
    for f in fs:
        f['problem'] = 'not uploaded' if a.dry_run else bad.get(f['sha256'])
        if f['problem'] and not a.dry_run:
            print(f['copies'][0], f['problem'], file=sys.stderr)
    if a.report:
        with open(a.report, 'w') as o:
            json.dump(fs, o, ensure_ascii=False, indent=1)
    return 1 if bad else 0


if __name__ == '__main__':
    sys.exit(main())
