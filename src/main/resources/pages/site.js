// The public site: the language of the reader, and the numbers of the page Totals.
(() => {
  // ---- the language of the reviews, of the texts about authors and of the last lines: the rest of a page is in English

  const reviews = [...document.querySelectorAll('.review > [lang]')].filter(r => r.parentNode.querySelectorAll(':scope > [lang]').length > 1);
  const footer = document.querySelector('footer');
  const links = [...document.querySelectorAll('footer [data-ru-text]')].map(a => ({a, text: a.textContent, href: a.getAttribute('href')}));
  const speak = lang => {
    for (const r of reviews) r.hidden = r.lang !== lang;
    for (const b of document.querySelectorAll('.lang-switch button')) b.setAttribute('aria-pressed', String(b.lang === lang));
    if (!footer) return;
    footer.lang = lang;
    for (const {a, text, href} of links) {
      a.textContent = lang === 'ru' ? a.dataset.ruText : text;
      a.href = lang === 'ru' ? a.dataset.ru ?? href : href;
    }
    krm.lastLines(lang);
  };
  if (reviews.length) reviews[0].before(krm.languages('Language of the texts', speak));
  const saved = krm.cookie('lang');
  speak(['en', 'ru'].includes(saved) ? saved : navigator.language.toLowerCase().startsWith('ru') ? 'ru' : 'en');

  // ---- Totals: the visits by span, country and page

  const cells = document.querySelectorAll('#visits-row td');
  if (!cells.length) return;
  const number = n => n.toLocaleString('en');
  const top = (id, rows, name) => {
    const table = document.getElementById(id);
    const sums = new Map();
    for (const r of rows) if (name(r)) sums.set(name(r), (sums.get(name(r)) ?? 0) + r.n);
    table.replaceChildren(...[...sums].sort((a, b) => b[1] - a[1]).slice(0, 10).map(([k, n]) => {
      const tr = document.createElement('tr');
      tr.insertCell().textContent = k;
      tr.insertCell().textContent = number(n);
      return tr;
    }));
    table.closest('section').hidden = !sums.size;
  };
  krm.visits.then(answer => {
    if (!answer) return;
    const {today, rows} = answer;
    const age = r => (Date.parse(today) - Date.parse(r.day)) / 86400000;
    [1, 7, 30, 92].forEach((days, i) => { cells[i].textContent = number(rows.reduce((sum, r) => age(r) < days ? sum + r.n : sum, 0)); });
    const country = new Intl.DisplayNames(['en'], {type: 'region'});
    top('visits-countries', rows, r => /^[A-Z]{2}$/.test(r.country) ? country.of(r.country) : '');
    top('visits-pages', rows, r => r.page === '-' ? '' : r.page);
  });
})();
