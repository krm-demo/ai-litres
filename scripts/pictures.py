#!/usr/bin/env python3
"""Downloads pictures and makes each one in several widths, named as the site shows them.

    scripts/pictures.py KIND SOURCES.json FOLDER

KIND is "covers" or "authors". SOURCES.json is {"<id>": "https://..."}. FOLDER gets
    originals/KIND/<id>                                  what was downloaded; a second run does not ask for it again
    pictures/KIND/<id>/<hash>-<width>.webp               for S3; <hash> is the start of the SHA-256 of the original
    KIND.json                                            {"<id>": {path, widths, width, height}} for the library
A picture is never enlarged: a smaller original has fewer widths, and its own width is the last one.
A changed picture gets a new name, so browsers and CloudFront may keep a file forever.
Needs: python3 with Pillow (pip install Pillow).
"""
import concurrent.futures, hashlib, io, json, pathlib, re, sys, time, urllib.error, urllib.request

from PIL import Image, ImageCms, ImageOps

WIDTHS = (160, 320, 640, 1280)
QUALITY = 82
DOWNLOADS = 4  # at the same time: we are a guest there


def download(url, file):
    if file.exists():
        return file.read_bytes()
    for wait in (1, 4, 0):
        try:
            with urllib.request.urlopen(urllib.request.Request(url, headers={'User-Agent': 'Mozilla/5.0'}), timeout=60) as r:
                data = r.read()
            break
        except urllib.error.HTTPError as e:
            if e.code < 500 and e.code != 429 or not wait:
                raise
        except OSError:
            if not wait:
                raise
        time.sleep(wait)
    part = file.with_name(file.name + '.part')
    part.write_bytes(data)
    part.rename(file)
    return data


def srgb(image):
    """Upright, and in the colors that a browser assumes when a file does not name any."""
    profile = image.info.get('icc_profile')
    image = ImageOps.exif_transpose(image)
    if profile and image.mode in ('RGB', 'CMYK', 'L'):
        try:
            return ImageCms.profileToProfile(image, ImageCms.ImageCmsProfile(io.BytesIO(profile)),
                                             ImageCms.createProfile('sRGB'), outputMode='RGB')
        except ImageCms.PyCMSError:
            pass  # a broken profile: the colors as they are
    return image.convert('RGBA' if 'A' in image.getbands() or 'transparency' in image.info else 'RGB')


def make(kind, name, url, folder):
    if not re.fullmatch(r'[A-Za-z0-9][A-Za-z0-9._-]{0,63}', name):
        raise ValueError('not an id')
    data = download(url, folder / 'originals' / kind / name)
    path = f'pictures/{kind}/{name}/{hashlib.sha256(data).hexdigest()[:12]}'
    image = srgb(Image.open(io.BytesIO(data)))
    widths = [w for w in WIDTHS if w < image.width] + ([image.width] if image.width <= WIDTHS[-1] else [])
    (folder / path).parent.mkdir(parents=True, exist_ok=True)
    for w in widths:
        file = folder / f'{path}-{w}.webp'
        if not file.exists():
            size = (w, max(1, round(image.height * w / image.width)))
            image.resize(size, Image.Resampling.LANCZOS).save(file, 'WEBP', quality=QUALITY, method=6)
    return dict(path='/' + path, widths=widths, width=image.width, height=image.height)


def main():
    if len(sys.argv) != 4 or sys.argv[1] not in ('covers', 'authors'):
        sys.exit(__doc__)
    kind, folder = sys.argv[1], pathlib.Path(sys.argv[3])
    sources = json.loads(pathlib.Path(sys.argv[2]).read_text(encoding='utf-8'))
    (folder / 'originals' / kind).mkdir(parents=True, exist_ok=True)
    done, failed = {}, 0
    with concurrent.futures.ThreadPoolExecutor(DOWNLOADS) as pool:
        jobs = {pool.submit(make, kind, name, url, folder): name for name, url in sources.items()}
        for n, job in enumerate(concurrent.futures.as_completed(jobs), 1):
            try:
                done[jobs[job]] = job.result()
            except Exception as e:  # one bad picture must not stop the others
                failed += 1
                print(f'{jobs[job]}: {e}', file=sys.stderr)
            if n % 100 == 0 or n == len(jobs):
                print(f'{n} of {len(jobs)}, failed {failed}', flush=True)
    (folder / f'{kind}.json').write_text(json.dumps({k: done[k] for k in sorted(done)}, indent=1), encoding='utf-8')
    return 1 if failed else 0


if __name__ == '__main__':
    sys.exit(main())
