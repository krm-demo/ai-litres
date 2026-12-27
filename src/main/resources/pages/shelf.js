// The closed shelf: the search in the list, the time of the reader, and a fresh mark after a download or a reset.
(() => {
  const shelf = document.getElementById('shelf');
  const q = document.getElementById('q');
  const count = document.getElementById('count');
  const words = text => text.toLowerCase().replaceAll('ё', 'е').split(/[^\p{L}\p{N}]+/u).filter(Boolean);

  // ---- the search: every word must be the start of a word of the book

  const books = [...shelf.querySelectorAll('.shelf > li')].map(li => ({
    li, words: words([...li.querySelectorAll('h2, h2 ~ p')].map(e => e.textContent).join(' ')),
  }));
  let all = count.textContent;
  const find = () => {
    const asked = words(q.value);
    let found = 0;
    for (const b of books) {
      const fits = asked.every(a => b.words.some(w => w.startsWith(a)));
      b.li.hidden = !fits;
      if (fits) found++;
    }
    for (const part of shelf.querySelectorAll('section')) part.hidden = !part.querySelector('li:not([hidden])');
    count.textContent = !asked.length ? all : found ? `Найдено: ${found}` : 'Ничего не нашлось';
  };
  q.addEventListener('input', find);
  find(); // The browser may bring back an old search with the page.

  // ---- the marks: the server says UTC, the page shows the time of the reader

  const local = root => {
    for (const t of root.querySelectorAll('time')) {
      t.textContent = new Date(t.dateTime).toLocaleString('ru',
        {day: '2-digit', month: '2-digit', year: 'numeric', hour: '2-digit', minute: '2-digit'});
    }
  };
  local(shelf);

  const refresh = async () => {
    const answer = await fetch('/');
    if (!answer.ok) return;
    const fresh = new DOMParser().parseFromString(await answer.text(), 'text/html');
    for (const b of books) {
      const line = fresh.getElementById(b.li.id)?.querySelector('.take');
      if (!line) continue;
      local(line);
      b.li.querySelector('.take').replaceWith(line);
    }
    all = fresh.getElementById('count').textContent;
    find();
  };

  // A downloaded book keeps its place until the page is opened again, so nothing jumps under the pointer.
  shelf.addEventListener('click', async event => {
    const reset = event.target.closest('.reset');
    if (reset) {
      if (!confirm('Убрать отметку о скачивании?')) return;
      reset.disabled = true;
      // CloudFront signs the request and needs the SHA-256 of its body, here of an empty one.
      const answer = await fetch('/reset/' + reset.dataset.id, {method: 'POST', headers:
        {'x-amz-content-sha256': 'e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855'}});
      if (!answer.ok) alert('Не получилось сбросить отметку. Попробуйте ещё раз.');
      await refresh();
    } else if (event.target.closest('a[href^="/download/"]') && shelf.dataset.computer === 'true') {
      // The download goes on beside the page. After a long pause the server needs some seconds to wake up and to mark it.
      const li = event.target.closest('li');
      const mark = () => li.querySelector('time')?.dateTime;
      const before = mark();
      for (const seconds of [2, 3, 5, 10]) {
        await new Promise(done => setTimeout(done, seconds * 1000));
        await refresh();
        if (mark() !== before) break;
      }
    }
  });
})();
