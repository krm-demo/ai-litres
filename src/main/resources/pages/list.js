// The page works without this script; with it the list follows the typing, and names are completed in the browser.
(() => {
  const form = document.querySelector('.find');
  const q = document.getElementById('q');
  const list = document.getElementById('suggest');
  const seen = new Map();
  let timer, asking;

  // ---- the list: the same page is asked for again, and only its results are put in place

  const address = () => {
    const p = new URLSearchParams();
    for (const [k, v] of new FormData(form)) if (v.trim()) p.set(k, v.trim());
    return p.size ? '/?' + p : '/';
  };

  async function show(url) {
    asking?.abort();
    asking = new AbortController();
    const results = document.getElementById('results');
    results.setAttribute('aria-busy', 'true');
    try {
      if (!seen.has(url)) {
        let r = await fetch(url, {signal: asking.signal});
        // Few requests are served at the same moment; one that came in a crowd is only a little early.
        for (let wait = 300; r.status === 429 && wait < 2000; wait *= 2) {
          await new Promise(done => setTimeout(done, wait));
          r = await fetch(url, {signal: asking.signal});
        }
        const page = new DOMParser().parseFromString(await r.text(), 'text/html');
        const fresh = page.getElementById('results');
        if (!fresh) throw new Error(r.status === 403 ? '{{Слишком много запросов подряд. Подождите несколько минут.|Too many searches in a short time. Please wait a few minutes.}}'
          : page.querySelector('main p')?.textContent || '{{Поиск не отвечает.|The search does not answer.}}');
        seen.set(url, fresh.innerHTML);
      }
      results.innerHTML = seen.get(url);
      history.replaceState(null, '', url);
    } catch (e) {
      if (e.name === 'AbortError') return;
      const note = document.createElement('p');
      note.className = 'note';
      note.textContent = e.message;
      results.replaceChildren(note);
    }
    results.removeAttribute('aria-busy');
  }

  const later = ms => { clearTimeout(timer); timer = setTimeout(() => show(address()), ms); };

  form.addEventListener('input', e => {
    if (e.target.type === 'checkbox') {
      history.pushState(null, '', address());
      later(0);
      return;
    }
    // One letter finds nearly everything.
    if (e.target !== q || q.value.trim().length !== 1) later(250);
  });
  form.addEventListener('submit', e => { e.preventDefault(); close(); later(0); });

  // The button "back" takes back a press of the switch.
  addEventListener('popstate', () => {
    const p = new URLSearchParams(location.search);
    for (const f of form.elements) {
      if (f.type === 'checkbox') f.checked = p.get(f.name) === f.value;
      else if (f.name) f.value = p.get(f.name) ?? '';
    }
    clearTimeout(timer);
    show(location.pathname + location.search);
  });

  // ---- completion: a small file with all titles and names, loaded once

  const plain = s => s.toLowerCase().replaceAll('ё', 'е');
  let names, loading;

  function load() {
    loading ??= fetch('/api/v1/suggestions').then(r => r.ok ? r.json() : Promise.reject(r.status)).then(d => {
      // Russian counts without an ending: книг: 12.
      const books = n => '{{ru|en}}' === 'ru' ? 'книг: ' + n : n + (n === 1 ? ' book' : ' books');
      const many = (o, kind) => Object.entries(o).sort((a, b) => b[1] - a[1])
        .map(([text, n]) => ({text, key: ' ' + plain(text), hint: kind + ', ' + books(n)}));
      names = [many(d.authors, '{{автор|author}}'), many(d.places, '{{место|place}}'), many(d.events, '{{событие|event}}'), many(d.series, '{{серия|series}}'), many(d.people, '{{герой|character}}'),
        d.books.map(([id, text, by]) => ({text, key: ' ' + plain(text), hint: by, id}))];
      for (const [i, id] of [[0, 'authors'], [1, 'places'], [2, 'events'], [3, 'series']]) {
        document.getElementById(id).append(...names[i].map(n => new Option('', n.text)));
      }
      complete();
    }).catch(() => { loading = undefined; });
  }

  function complete() {
    const typed = plain(q.value.trim());
    close();
    if (!names || typed.length < 2 || document.activeElement !== q) return;
    const found = names.flatMap((group, i) => {
      const hits = [];
      for (const n of group) {
        // The start of a word, wherever it is in the name.
        if (n.key.includes(' ' + typed) && plain(n.text) !== typed && hits.push(n) === (i === 5 ? 3 : 2)) break;
      }
      return hits;
    });
    if (!found.length) return;
    list.replaceChildren(...found.map((n, i) => {
      const li = document.createElement('li');
      li.id = 's' + i;
      li.setAttribute('role', 'option');
      const text = document.createElement('span');
      text.textContent = n.text;
      const hint = document.createElement('span');
      hint.className = 'soft';
      hint.textContent = n.hint;
      li.append(text, hint);
      // Before the field loses the focus and the list closes.
      li.addEventListener('mousedown', e => { e.preventDefault(); take(n); });
      li.take = () => take(n);
      return li;
    }));
    list.hidden = false;
    q.setAttribute('aria-expanded', 'true');
  }

  function take(n) {
    close();
    if (n.id) { location.href = '/books/' + encodeURIComponent(n.id); return; }
    q.value = n.text;
    later(0);
  }

  function close() {
    list.hidden = true;
    q.setAttribute('aria-expanded', 'false');
    q.removeAttribute('aria-activedescendant');
  }

  q.setAttribute('role', 'combobox');
  q.setAttribute('aria-controls', 'suggest');
  q.setAttribute('aria-expanded', 'false');
  form.addEventListener('focusin', load);
  q.addEventListener('input', complete);
  q.addEventListener('blur', close);
  q.addEventListener('keydown', e => {
    if (list.hidden) return;
    const items = [...list.children];
    const at = items.findIndex(i => i.getAttribute('aria-selected') === 'true');
    if (e.key === 'Escape') { e.preventDefault(); close(); }
    if (e.key === 'Enter' && at >= 0) { e.preventDefault(); items[at].take(); }
    if (e.key === 'ArrowDown' || e.key === 'ArrowUp') {
      e.preventDefault();
      const to = (at + (e.key === 'ArrowDown' ? 1 : at < 0 ? 0 : -1) + items.length) % items.length;
      items.forEach((i, n) => i.setAttribute('aria-selected', String(n === to)));
      q.setAttribute('aria-activedescendant', items[to].id);
    }
  });
})();
