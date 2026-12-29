// The visits of the closed shelf, in the look of https://krm-demo.org/visits.html. The visits with names come with the page.
// The places and the devices, and for the owner the visits from before the names, come from the shared counter, https://github.com/krm-demo/ai-sites-visits.
(() => {
  const by = id => document.getElementById(id);
  const {today, since, before, readers} = JSON.parse(by('who').dataset.visits);
  const {lang} = shelfPage;
  const DAY = 86400000;
  const others = readers.filter(r => !r.own); // The owner's own line is in no sum.
  let days = 30;
  let only = null;
  let nameless = [];

  const number = n => n.toLocaleString(lang);
  const el = (tag, className, ...inside) => {
    const e = document.createElement(tag);
    if (className) e.className = className;
    e.append(...inside);
    return e;
  };
  const date = day => new Date(day).toLocaleDateString(lang, {day: 'numeric', month: 'short', timeZone: 'UTC'});
  const within = day => (Date.parse(today) - Date.parse(day)) / DAY < days;
  const total = list => list.reduce((sum, n) => sum + n, 0);
  const visits = reader => total(Object.entries(reader.days).filter(([day]) => within(day)).map(([, n]) => n));
  const on = (day, list) => total(list.map(r => r.days[day] ?? 0));
  const name = r => r.name ?? (r.former ? '{{Больше не в списке|Not on the list any more}}' : '{{Без имени|No name}}');

  /** What the shared counter saw on a day and nobody's name stands at; after the first day with names, nothing is missing. */
  const unknown = day => since && day > since ? 0
    : Math.max(0, total(nameless.filter(r => r.day === day).map(r => r.n)) - on(day, others));

  const bar = (n, max) => {
    const inner = el('i');
    inner.style.width = `${n ? Math.max(2, Math.round(100 * n / max)) : 0}%`;
    return el('span', 'bar', inner);
  };

  const chart = () => {
    const shown = only ? [only] : others;
    const list = Array.from({length: days}, (_, i) => new Date(Date.parse(today) - (days - 1 - i) * DAY).toISOString().slice(0, 10))
      .map(day => ({day, named: on(day, shown), rest: only ? 0 : unknown(day)}));
    const max = Math.max(...list.map(d => d.named + d.rest));
    if (!max) {
      by('chart').replaceChildren(el('p', 'note', '{{За эти дни посещений ещё нет.|No visits in these days yet.}}'));
      return 0;
    }
    const w = 100 / days;
    const rect = (i, from, n, kind) => n ? `<rect class="${kind}" x="${(i * w + w * .15).toFixed(2)}" y="${(38 - 36 * (from + n) / max).toFixed(2)}"`
      + ` width="${(w * .7).toFixed(2)}" height="${(36 * n / max).toFixed(2)}"/>` : '';
    by('chart').innerHTML = `<svg viewBox="0 0 100 40" preserveAspectRatio="none" role="img" aria-label="{{Посещения по дням|Visits by day}}">`
      + list.map((d, i) => `<g><title>${date(d.day)}: ${number(d.named + d.rest)}</title>${rect(i, 0, d.named, 'named')}${rect(i, d.named, d.rest, 'rest')}</g>`).join('')
      + '<line x1="0" y1="38" x2="100" y2="38"/></svg>';
    by('chart').append(el('div', 'axis soft', el('span', '', date(list[0].day)), el('span', '', `{{больше всего за день|most in a day}}: ${number(max)}`),
      el('span', '', date(today))));
    const rest = total(list.map(d => d.rest));
    if (rest) {
      by('chart').append(el('p', 'legend soft', el('span', '', el('i', 'named'), '{{с именами, без владельца|with names, without the owner}}'),
        el('span', '', el('i', 'rest'), '{{до учёта имён, вместе с владельцем|before the names, with the owner}}')));
    }
    return rest;
  };

  const table = () => {
    const rows = readers.map(r => ({r, n: visits(r)})).sort((a, b) => a.r.own - b.r.own || b.n - a.n || name(a.r).localeCompare(name(b.r), lang));
    const max = Math.max(1, ...rows.map(row => row.n));
    by('readers').replaceChildren(...rows.map(({r, n}) => {
      const button = el('button', '', name(r));
      button.type = 'button';
      button.setAttribute('aria-pressed', String(r === only));
      const first = el('td', '', button);
      if (r.own) first.append(el('small', 'soft', '{{видно только вам, в суммы не входит|only you see it, not in the sums}}'));
      const last = el('small', 'soft');
      if (r.last) {
        const time = el('time');
        time.dateTime = r.last;
        last.append('{{последний раз|last visit}}: ', time, r.device ? ` · ${r.device}` : '');
      } else {
        last.append('{{посещений пока нет|no visits yet}}');
      }
      first.append(last);
      const row = el('tr', r.own ? 'own' : '', first, el('td', '', bar(n, max)), el('td', '', number(n)));
      row.addEventListener('click', () => {
        const back = document.activeElement === button;
        only = r === only ? null : r;
        draw();
        if (back) [...by('readers').querySelectorAll('button')].find(b => b.textContent === name(r))?.focus();
      });
      return row;
    }));
    shelfPage.local(by('readers'));
  };

  const country = code => {
    if (!/^[A-Z]{2}$/.test(code)) return '';
    const flag = String.fromCodePoint(...[...code].map(c => 0x1F1A5 + c.charCodeAt(0)));
    return `${flag} ${new Intl.DisplayNames([lang], {type: 'region'}).of(code)}`;
  };
  const known = text => text && text !== '-' ? text : '';
  const devices = {desktop: '{{компьютер|computer}}', mobile: '{{телефон|phone}}', tablet: '{{планшет|tablet}}', tv: '{{телевизор|TV}}'};
  const parts = {country: r => country(r.country), city: r => known(r.city), device: r => devices[r.device] ?? known(r.device),
    os: r => known(r.os), browser: r => known(r.browser), lang: r => known(r.lang).toUpperCase()};

  /** The part without names: one list for each thing that the shared counter knows. */
  const places = () => {
    const rows = nameless.filter(r => within(r.day));
    by('nameless').hidden = !rows.length || only !== null;
    for (const [id, part] of Object.entries(parts)) {
      const sums = new Map();
      for (const r of rows) sums.set(part(r) || '?', (sums.get(part(r) || '?') ?? 0) + r.n);
      const list = [...sums].sort((a, b) => b[1] - a[1]).slice(0, 12);
      by(id).replaceChildren(el('ul', 'bar-list', ...list.map(([text, n]) => el('li', '', el('span', '', text), bar(n, list[0][1]), el('b', '', number(n))))));
    }
  };

  const draw = () => {
    for (const b of document.querySelectorAll('[data-days]')) b.setAttribute('aria-pressed', String(Number(b.dataset.days) === days));
    const rest = chart();
    const shown = only ? [only] : others;
    const card = (n, text) => el('div', '', el('b', '', n), el('span', 'soft', text));
    const cards = [card(number(total(shown.map(visits))), '{{посещения|visits}}'), card(number(on(today, shown)), '{{сегодня|today}}')];
    if (!only) cards.push(card(`${others.filter(r => !r.former && visits(r)).length} {{из|of}} ${others.filter(r => !r.former).length}`, '{{читатели|readers}}'));
    if (rest) cards.push(card(number(rest), '{{до учёта имён|before the names}}'));
    by('cards').replaceChildren(...cards);
    by('only').replaceChildren();
    if (only) {
      const all = el('button', 'change', '{{показать всех|show everyone}}');
      all.type = 'button';
      all.addEventListener('click', () => {
        only = null;
        draw();
      });
      by('only').append('{{Только|Only}}: ', el('b', '', name(only)), ' ', all);
    }
    table();
    places();
  };

  document.querySelector('.chips').addEventListener('click', event => {
    const chip = event.target.closest('[data-days]');
    if (!chip) return;
    days = Number(chip.dataset.days);
    draw();
  });
  draw();
  // Blocked by the browser or out of reach: then the page has only the visits with names.
  fetch('https://visits.krm-demo.org/stats?days=92', {credentials: 'omit'}).then(r => r.ok ? r.json() : null).then(answer => {
    // Until the day when the names began, that day included, the counter also saw the owner: only the owner sees those numbers.
    nameless = (answer?.rows ?? []).filter(r => before || (since && r.day > since));
    draw();
  }).catch(() => {});
})();
