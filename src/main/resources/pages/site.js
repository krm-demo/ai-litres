// What every page has from krm-demo.org: the switch of the skins, of the languages, the visits.
(() => {
  const root = document.documentElement;
  const cookie = name => document.cookie.match('(?:^|;\\s*)' + name + '=([^;]*)')?.[1];

  // ---- the skin: the same cookie as on krm-demo.org, so a choice here is the choice there

  const skins = {light: 'Light', dark: 'Dark', scientific: 'Scientific', pulp: 'Pulp'};
  const shared = /(^|\.)krm-demo\.org$/.test(location.hostname) ? '; Domain=krm-demo.org' : '';
  const system = matchMedia('(prefers-color-scheme: dark)');
  const box = document.createElement('div');
  box.className = 'skin-switch';
  box.setAttribute('role', 'group');
  box.setAttribute('aria-label', 'Skin');
  const mark = () => {
    const now = root.dataset.skin ?? (system.matches ? 'dark' : 'light');
    for (const b of box.children) b.setAttribute('aria-pressed', String(b.dataset.skinOption === now));
  };
  for (const [skin, name] of Object.entries(skins)) {
    const b = document.createElement('button');
    b.type = 'button';
    b.title = name;
    b.dataset.skinOption = skin;
    const swatch = document.createElement('span');
    swatch.className = 'swatch';
    const label = document.createElement('span');
    label.className = 'skin-name';
    label.textContent = name;
    b.append(swatch, label);
    b.addEventListener('click', () => {
      document.cookie = `skin=${skin}; Max-Age=31536000; Path=/; SameSite=Lax${shared}`;
      root.dataset.skin = skin;
      mark();
      document.dispatchEvent(new CustomEvent('krm:skin', {detail: skin}));
    });
    box.append(b);
  }
  system.addEventListener('change', mark);
  mark();
  document.querySelector('.krm-head-row').append(box);

  // ---- the language of the review, of the texts about authors and of the tip: the same cookie as on krm-demo.org

  const reviews = [...document.querySelectorAll('.review > [lang]')].filter(r => r.parentNode.querySelectorAll(':scope > [lang]').length > 1);
  const tip = document.querySelector('.tip-line a');
  const english = {href: tip?.href, text: tip?.textContent};
  const speak = lang => {
    for (const r of reviews) r.hidden = r.lang !== lang;
    for (const b of document.querySelectorAll('.lang-switch button')) b.setAttribute('aria-pressed', String(b.lang === lang));
    if (!tip) return;
    tip.href = lang === 'ru' ? tip.dataset.ru : english.href;
    tip.textContent = lang === 'ru' ? tip.dataset.ruText : english.text;
    tip.lang = lang;
  };
  if (reviews.length) {
    const languages = document.createElement('div');
    languages.className = 'lang-switch';
    languages.setAttribute('role', 'group');
    languages.setAttribute('aria-label', 'Language of the texts');
    for (const [lang, name] of [['en', 'English'], ['ru', 'Русский']]) {
      const b = document.createElement('button');
      b.type = 'button';
      b.lang = lang;
      b.title = name;
      b.textContent = lang.toUpperCase();
      b.addEventListener('click', () => {
        document.cookie = `lang=${lang}; Max-Age=31536000; Path=/; SameSite=Lax${shared}`;
        speak(lang);
      });
      languages.append(b);
    }
    reviews[0].before(languages);
  }
  const saved = cookie('lang');
  speak(['en', 'ru'].includes(saved) ? saved : navigator.language.toLowerCase().startsWith('ru') ? 'ru' : 'en');

  // ---- the visits of this site, from the counter that krm-demo.org uses (https://github.com/krm-demo/ai-sites-visits)

  const line = document.getElementById('visits');
  if (!line) return;
  const number = n => n.toLocaleString('en');
  const spans = [[1, 'today'], [7, 'last 7 days'], [30, 'last 30 days'], [92, 'last 92 days']];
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
  fetch('https://visits.krm-demo.org/stats?days=92', {credentials: 'omit'})
    .then(r => r.ok ? r.json() : Promise.reject(r.status))
    .then(({today, rows}) => {
      const age = r => (Date.parse(today) - Date.parse(r.day)) / 86400000;
      const sums = spans.map(([days]) => rows.reduce((sum, r) => age(r) < days ? sum + r.n : sum, 0));
      line.append(': ', ...sums.flatMap((n, i) => {
        const b = document.createElement('b');
        b.textContent = number(n);
        return [i ? ' · ' : '', b, ' ' + spans[i][1]];
      }));
      const cells = document.querySelectorAll('#visits-row td');
      if (!cells.length) return;
      cells.forEach((c, i) => { c.textContent = number(sums[i]); });
      const country = new Intl.DisplayNames(['en'], {type: 'region'});
      top('visits-countries', rows, r => /^[A-Z]{2}$/.test(r.country) ? country.of(r.country) : '');
      top('visits-pages', rows, r => r.page === '-' ? '' : r.page);
    })
    .catch(() => {}); // Not counted here (a local copy), or blocked by the browser: the line stays without numbers.
})();
