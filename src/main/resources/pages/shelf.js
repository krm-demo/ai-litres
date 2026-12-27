// The closed shelf: the search and the two switches, the number at the top, the downloads, the history of a book.
(() => {
  const {lang, local, change} = shelfPage;
  const by = id => document.getElementById(id);
  const [shelf, state, past, q, count, none, recommended, waiting] =
    ['shelf', 'state', 'past', 'q', 'count', 'none', 'only-recommended', 'only-waiting'].map(by);
  const words = text => text.toLowerCase().replaceAll('ё', 'е').split(/[^\p{L}\p{N}]+/u).filter(Boolean);
  const books = () => [...shelf.querySelectorAll('.shelf > li')];

  // ---- what is shown: every word must be the start of a word of the book, and both switches must let it through

  const known = new WeakMap();
  const wordsOf = li => {
    if (!known.has(li)) known.set(li, words([...li.querySelectorAll('h2, h2 ~ p')].map(e => e.textContent).join(' ')));
    return known.get(li);
  };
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
    count.textContent = !asked.length ? '' : !found && !behind ? '{{Ничего не нашлось|Nothing found}}'
      : `{{Найдено|Found}}: ${found}` + (behind ? ` · {{не показаны из-за отметок выше|not shown because of the switches above}}: ${behind}` : '');
    none.hidden = found > 0 || asked.length > 0;
    none.textContent = !waiting.checked || !taken ? '{{Рекомендованных книг сейчас нет.|No books are recommended now.}}'
      : `{{Скачаны или отправлены по почте|Downloaded or sent by email}}: ${taken}. `
        + '{{Чтобы увидеть их, снимите отметку «Только нескачанные».|To see them, switch off “Only not downloaded”.}}';
  };
  q.addEventListener('input', find);
  recommended.addEventListener('change', find);
  waiting.addEventListener('change', find);

  // ---- the number at the top and the marks

  /** At once after a download; everything else about it comes from the server a moment later. */
  const recount = () => {
    const left = shelf.querySelectorAll('.shelf > li[data-recommended=yes][data-downloaded=no]').length;
    const form = {one: '{{книга ждёт|book}}', few: '{{книги ждут|books}}'}[new Intl.PluralRules(lang).select(left)] ?? '{{книг ждут|books}}';
    state.classList.toggle('zero', !left);
    state.querySelector('b').textContent = left.toLocaleString(lang);
    state.querySelector('p').textContent = form + ' {{скачивания|to download}}';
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
    const top = fresh.getElementById('state');
    state.className = top.className;
    state.replaceChildren(...top.childNodes);
    local(state);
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
    a.closest('li').dataset.downloaded = 'yes';
    recount();
    refreshSoon();
  };

  shelf.addEventListener('click', event => {
    const button = event.target.closest('.change');
    const a = event.target.closest('a[href^="/download/"]');
    if (button) change(button).then(refresh);
    if (a && shelf.dataset.computer === 'false' && !a.parentNode.querySelector('.unmarked')) {
      a.insertAdjacentHTML('afterend', '<span class="soft unmarked" role="status">{{Отметки не будет: это не компьютер|No mark: this is not a computer}}</span>');
    }
    // On a phone, or with a key for another tab, the browser follows the link as usual.
    if (a && shelf.dataset.computer === 'true' && !(event.ctrlKey || event.metaKey || event.shiftKey || event.altKey)) {
      event.preventDefault();
      download(a);
    }
  });

  // ---- the history of a book in a window over the list, so the place in the list stays

  const open = async href => {
    const answer = await fetch(href).catch(() => null);
    const book = answer?.ok && new DOMParser().parseFromString(await answer.text(), 'text/html').getElementById('history');
    if (!book) return location.assign(href);
    local(book);
    past.querySelector('div > div').replaceChildren(book);
    past.showModal();
  };
  shelf.addEventListener('click', event => {
    const a = event.target.closest('a[href^="/history/"]');
    if (!a || event.ctrlKey || event.metaKey || event.shiftKey || event.altKey) return;
    event.preventDefault();
    open(a.getAttribute('href'));
  });
  past.addEventListener('click', event => {
    const button = event.target.closest('.change');
    if (button) change(button).then(done => done && past.close()).then(refresh);
    else if (event.target === past || event.target.closest('.close')) past.close();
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
  local(state);
  find(); // The browser may bring back an old search and old switches with the page.
  addEventListener('pageshow', find); // Some do it only now.
})();
