// The public site: the language of a single text, and the numbers of the page Statistics.

// A review or a text about an author starts in the language of the page. Its own switch changes only this text, and nobody
// keeps that choice: the next page starts in the language of the site again.
for (const review of document.querySelectorAll('.review')) {
  const texts = [...review.querySelectorAll(':scope > [lang]')];
  if (texts.length > 1) {
    review.prepend(krm.languages(document.documentElement.lang === 'ru' ? 'Язык этого текста' : 'Language of this text',
      lang => { for (const t of texts) t.hidden = t.lang !== lang; }));
  }
}

// Statistics: the visits by span, country and page.
(() => {
  const cells = document.querySelectorAll('#visits-row td');
  if (!cells.length) return;
  const lang = document.documentElement.lang;
  const number = n => n.toLocaleString(lang);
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
    const country = new Intl.DisplayNames([lang], {type: 'region'});
    top('visits-countries', rows, r => /^[A-Z]{2}$/.test(r.country) ? country.of(r.country) : '');
    top('visits-pages', rows, r => r.page === '-' ? '' : r.page);
  });
})();
