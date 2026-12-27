// The closed shelf: the search and the two switches, the time of the reader, the downloads, the buttons of the owner.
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
    count.textContent = !asked.length ? all : !found && !behind ? '{{Ничего не нашлось|Nothing found}}'
      : `{{Найдено|Found}}: ${found}` + (behind ? ` · {{не показаны из-за отметок выше|not shown because of the switches above}}: ${behind}` : '');
    none.hidden = found > 0 || asked.length > 0;
    none.textContent = !waiting.checked ? '{{Рекомендованных книг сейчас нет.|No books are recommended now.}}'
      : `{{Нескачанных книг нет.|Everything is downloaded.}} ${recommended.checked ? '{{Рекомендованные книги|Recommended books}}' : '{{Книги|Books}}'}`
        + `{{, которые уже скачаны или отправлены по почте| already downloaded or sent by email}}: ${taken}. `
        + '{{Чтобы увидеть их, снимите отметку «Только нескачанные».|To see them, switch off “Only not downloaded”.}}';
  };
  q.addEventListener('input', find);
  recommended.addEventListener('change', find);
  waiting.addEventListener('change', find);

  // ---- the marks: the server says UTC, the page shows the time of the reader

  const lang = document.documentElement.lang;
  const form = lang === 'ru' ? {day: '2-digit', month: '2-digit', year: 'numeric', hour: '2-digit', minute: '2-digit'}
    : {day: 'numeric', month: 'short', year: 'numeric', hour: 'numeric', minute: '2-digit'};
  const local = root => {
    for (const t of root.querySelectorAll('time')) {
      t.textContent = new Date(t.dateTime).toLocaleString(lang, form);
    }
  };

  /** Asks the server how the shelf is now. A book keeps its element with the cover, so nothing blinks. */
  const refresh = async () => {
    const answer = await fetch('/').catch(() => null);
    if (!answer?.ok) return;
    const fresh = new DOMParser().parseFromString(await answer.text(), 'text/html');
    const old = new Map(books().map(li => [li.id, li]));
    const list = shelf.querySelector('.shelf');
    [...fresh.querySelectorAll('.shelf > li')].forEach((now, place) => {
      const li = old.get(now.id) ?? document.importNode(now, true);
      old.delete(now.id);
      if (li.parentNode) {
        Object.assign(li.dataset, now.dataset);
        li.querySelectorAll('.take').forEach(line => line.remove());
        li.lastElementChild.append(...now.querySelectorAll('.take'));
      }
      if (list.children[place] !== li) list.insertBefore(li, list.children[place] ?? null);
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
    if (!answer?.ok) return alert('{{Не получилось скачать книгу. Попробуйте ещё раз.|The download did not work. Please try again.}}');
    const frame = document.createElement('iframe');
    frame.hidden = true;
    frame.src = (await answer.json()).link;
    document.body.append(frame);
    setTimeout(() => frame.remove(), 10 * 60 * 1000);
    // The button changes at once; when, who and from where comes from the server a moment later.
    a.className = 'again';
    a.textContent = '{{Скачать ещё раз|Download again}}';
    if (!a.parentNode.querySelector('.done')) {
      a.insertAdjacentHTML('afterend', '<span class="done">✓ {{Недавно скачана|Downloaded recently}}</span>');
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
    if (!answer?.ok) alert('{{Не получилось. Попробуйте ещё раз.|This did not work. Please try again.}}');
    await refresh();
  };

  shelf.addEventListener('click', event => {
    const button = event.target.closest('.change');
    const a = event.target.closest('a[href^="/download/"]');
    if (button) change(button);
    if (a && shelf.dataset.computer === 'false' && !a.parentNode.querySelector('.unmarked')) {
      a.insertAdjacentHTML('afterend', '<span class="soft unmarked" role="status">{{Отметки не будет: это не компьютер|No mark: this is not a computer}}</span>');
    }
    // On a phone, or with a key for another tab, the browser follows the link as usual.
    if (a && shelf.dataset.computer === 'true' && !(event.ctrlKey || event.metaKey || event.shiftKey || event.altKey)) {
      event.preventDefault();
      download(a);
    }
  });

  // ---- the icon of a phone or a tablet: a touch elsewhere or Escape closes its window

  const device = by('device');
  if (device) {
    document.addEventListener('click', event => {
      if (!device.contains(event.target)) device.open = false;
    });
    document.addEventListener('keydown', event => {
      if (event.key !== 'Escape' || !device.open) return;
      device.open = false;
      device.querySelector('summary').focus();
    });
    // Chrome on Android tells the model only when asked, Safari and Firefox never do. It is shown here and sent nowhere.
    navigator.userAgentData?.getHighEntropyValues(['model']).then(({model}) => {
      if (model) by('model')?.prepend(model.replace(/^SM-/, 'Samsung $&') + ', ');
    }).catch(() => {});
  }

  local(shelf);
  find(); // The browser may bring back an old search and old switches with the page.
  addEventListener('pageshow', find); // Some do it only now.
})();
