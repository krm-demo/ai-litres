// The closed shelf: the search and the two switches, the time of the reader, the downloads, the buttons of the owner, the visits.
(() => {
  const by = id => document.getElementById(id);
  const [shelf, q, count, none, recommended, waiting] =
    ['shelf', 'q', 'count', 'none', 'only-recommended', 'only-waiting'].map(by);
  const words = text => text.toLowerCase().replaceAll('ё', 'е').split(/[^\p{L}\p{N}]+/u).filter(Boolean);
  const books = () => [...shelf.querySelectorAll('.shelf > li')];

  // ---- what is shown: every word must be the start of a word of the book, and both switches must let it through

  const known = new WeakMap();
  const wordsOf = li => {
    if (!known.has(li)) known.set(li, words([...li.querySelectorAll('h2, h2 ~ p')].map(e => e.textContent).join(' ')));
    return known.get(li);
  };
  let all = count.textContent;
  const find = () => {
    const asked = words(q.value);
    let found = 0, behind = 0, taken = 0;
    for (const li of books()) {
      const fits = asked.every(a => wordsOf(li).some(w => w.startsWith(a)));
      const may = !recommended.checked || li.dataset.recommended === 'yes';
      const shown = fits && may && (!waiting.checked || li.dataset.waiting === 'yes');
      li.hidden = !shown;
      if (shown) found++;
      else if (fits) behind++;
      if (may && li.dataset.downloaded === 'yes') taken++;
    }
    for (const part of shelf.querySelectorAll('section')) part.hidden = !part.querySelector('li:not([hidden])');
    count.textContent = !asked.length ? all : !found && !behind ? 'Ничего не нашлось'
      : `Найдено: ${found}` + (behind ? ` · не показаны из-за отметок выше: ${behind}` : '');
    none.hidden = found > 0 || asked.length > 0;
    none.textContent = !waiting.checked ? 'Рекомендованных книг сейчас нет.'
      : `Нескачанных книг нет. ${recommended.checked ? 'Рекомендованные книги' : 'Книги'}, которые уже скачаны или отправлены `
        + `по почте: ${taken}. Чтобы увидеть их, снимите отметку «Только нескачанные».`;
  };
  q.addEventListener('input', find);
  recommended.addEventListener('change', find);
  waiting.addEventListener('change', find);

  // ---- the marks: the server says UTC, the page shows the time of the reader

  const local = root => {
    for (const t of root.querySelectorAll('time')) {
      t.textContent = new Date(t.dateTime).toLocaleString('ru',
        {day: '2-digit', month: '2-digit', year: 'numeric', hour: '2-digit', minute: '2-digit'});
    }
  };

  /** Asks the server how the shelf is now. A book keeps its element with the cover, so nothing blinks. */
  const refresh = async () => {
    const answer = await fetch('/').catch(() => null);
    if (!answer?.ok) return;
    const fresh = new DOMParser().parseFromString(await answer.text(), 'text/html');
    const old = new Map(books().map(li => [li.id, li]));
    const lists = shelf.querySelectorAll('.shelf');
    fresh.querySelectorAll('.shelf').forEach((from, part) => {
      [...from.children].forEach((now, place) => {
        const li = old.get(now.id) ?? document.importNode(now, true);
        old.delete(now.id);
        if (li.parentNode) {
          Object.assign(li.dataset, now.dataset);
          li.querySelectorAll('.take').forEach(line => line.remove());
          li.lastElementChild.append(...now.querySelectorAll('.take'));
        }
        if (lists[part].children[place] !== li) lists[part].insertBefore(li, lists[part].children[place] ?? null);
      });
    });
    old.forEach(li => li.remove());
    local(shelf);
    all = fresh.getElementById('count').textContent;
    find();
  };
  let later;
  const refreshSoon = () => {
    clearTimeout(later);
    later = setTimeout(refresh, 1500);
  };

  // ---- the downloads: each one in a frame of its own, so many books can be taken one after another

  const download = async a => {
    a.setAttribute('aria-busy', 'true');
    const answer = await fetch(a.href, {headers: {accept: 'application/json'}}).catch(() => null);
    a.removeAttribute('aria-busy');
    if (answer?.status === 401) return location.reload();
    if (!answer?.ok) return alert('Не получилось скачать книгу. Попробуйте ещё раз.');
    const frame = document.createElement('iframe');
    frame.hidden = true;
    frame.src = (await answer.json()).link;
    document.body.append(frame);
    setTimeout(() => frame.remove(), 10 * 60 * 1000);
    // The button changes at once; when, who and from where comes from the server a moment later.
    a.className = 'again';
    a.textContent = 'Скачать ещё раз';
    if (!a.parentNode.querySelector('.done')) {
      a.insertAdjacentHTML('afterend', '<span class="done">✓ Недавно скачана</span>');
    }
    refreshSoon();
  };

  const change = async button => {
    if (button.dataset.ask && !confirm(button.dataset.ask)) return;
    button.disabled = true;
    // CloudFront signs the request and needs the SHA-256 of its body, here of an empty one.
    const answer = await fetch(button.dataset.path, {method: 'POST', headers:
      {'x-amz-content-sha256': 'e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855'}}).catch(() => null);
    button.disabled = false;
    if (!answer?.ok) alert('Не получилось. Попробуйте ещё раз.');
    await refresh();
  };

  shelf.addEventListener('click', event => {
    const button = event.target.closest('.change');
    const a = event.target.closest('a[href^="/download/"]');
    if (button) change(button);
    // On a phone, or with a key for another tab, the browser follows the link as usual.
    if (a && shelf.dataset.computer === 'true' && !(event.ctrlKey || event.metaKey || event.shiftKey || event.altKey)) {
      event.preventDefault();
      download(a);
    }
  });

  // ---- the visits of the shelf, from the counter that krm-demo.org uses (https://github.com/krm-demo/ai-sites-visits)

  fetch('https://visits.krm-demo.org/stats?days=92', {credentials: 'omit'})
    .then(r => r.ok ? r.json() : Promise.reject(r.status))
    .then(({today, rows}) => {
      const spans = [[1, 'сегодня'], [7, 'за 7 дней'], [30, 'за 30 дней'], [92, 'за 92 дня']];
      by('visits').append(': ', ...spans.flatMap(([days, name], i) => {
        const b = document.createElement('b');
        b.textContent = rows.filter(r => (Date.parse(today) - Date.parse(r.day)) / 86400000 < days)
          .reduce((sum, r) => sum + r.n, 0).toLocaleString('ru');
        return [i ? ' · ' : '', b, ' ' + name];
      }));
    })
    .catch(() => {}); // Blocked by the browser, for example: the line stays without numbers.

  local(shelf);
  find(); // The browser may bring back an old search and old switches with the page.
})();
