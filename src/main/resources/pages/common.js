// What the pages of both sites have from krm-demo.org: the switches of the skins and of the languages, and the last lines.
const krm = (() => {
  const root = document.documentElement;
  const lang = root.lang;

  // ---- the choice of the reader: the same cookies as on krm-demo.org, so a choice here is the choice there

  const shared = /(^|\.)krm-demo\.org$/.test(location.hostname) ? '; Domain=krm-demo.org' : '';
  const keep = (name, value) => { document.cookie = `${name}=${value}; Max-Age=31536000; Path=/; SameSite=Lax${shared}`; };
  const group = (name, label) => {
    const box = document.createElement('div');
    box.className = name;
    box.setAttribute('role', 'group');
    box.setAttribute('aria-label', label);
    return box;
  };

  const skins = lang === 'ru' ? {light: 'Светлая', dark: 'Тёмная', scientific: 'Научная', pulp: 'Pulp'}
    : {light: 'Light', dark: 'Dark', scientific: 'Scientific', pulp: 'Pulp'};
  const system = matchMedia('(prefers-color-scheme: dark)');
  const box = group('skin-switch', lang === 'ru' ? 'Оформление' : 'Skin');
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
      keep('skin', skin);
      root.dataset.skin = skin;
      mark();
      document.dispatchEvent(new CustomEvent('krm:skin', {detail: skin}));
    });
    box.append(b);
  }
  system.addEventListener('change', mark);
  mark();
  document.querySelector('.krm-head-row').append(box);

  /** The buttons EN and RU: a press marks the language and hands it to choose(). */
  const languages = (label, choose) => {
    const box = group('lang-switch', label);
    for (const [code, name] of [['en', 'English'], ['ru', 'Русский']]) {
      const b = document.createElement('button');
      b.type = 'button';
      b.lang = code;
      b.title = name;
      b.textContent = code.toUpperCase();
      b.setAttribute('aria-pressed', String(code === lang));
      b.addEventListener('click', () => {
        for (const other of box.children) other.setAttribute('aria-pressed', String(other === b));
        choose(code);
      });
      box.append(b);
    }
    return box;
  };

  // The server writes a page in the language of the cookie, so the page is loaded again.
  box.before(languages('Язык / Language', code => {
    keep('lang', code);
    // The answer to the sign-in of the shelf works only once.
    if (location.pathname === '/callback') location.replace('/');
    else location.reload();
  }));

  // ---- the last lines: each one is shown in the longest form that fits into one line, as on krm-demo.org

  const visitsLine = document.getElementById('visits');
  const buildLine = document.getElementById('build');
  const visitsLink = visitsLine?.firstElementChild;
  const [api, github, run] = buildLine?.querySelectorAll('a') ?? [];
  const time = buildLine?.querySelector('time');
  const at = new Date(time?.dateTime);
  // From the counter that krm-demo.org uses (https://github.com/krm-demo/ai-sites-visits). Not counted here (a local copy),
  // or blocked by the browser: the line stays without numbers. A page that has numbers of its own brings them along.
  const own = visitsLine?.dataset.counted;
  const visits = own || !visitsLine ? Promise.resolve(JSON.parse(own ?? 'null'))
    : fetch('https://visits.krm-demo.org/stats?days=92', {credentials: 'omit'})
      .then(r => r.ok ? r.json() : Promise.reject(r.status)).catch(() => null);
  let counted;

  const fit = (line, forms) => {
    line.classList.add('one-line');
    for (const parts of forms) {
      line.replaceChildren(...parts.flatMap((p, i) => [i ? ' · ' : '', p].flat()));
      if (line.scrollWidth <= line.clientWidth) return;
    }
    line.classList.remove('one-line');
  };

  const part = (type, language, options) =>
    new Intl.DateTimeFormat(language, options).formatToParts(at).find(p => p.type === type).value.replace('.', '');
  const two = n => String(n).padStart(2, '0');
  const midnight = d => new Date(d.getFullYear(), d.getMonth(), d.getDate());
  const ago = () => {
    const words = new Intl.RelativeTimeFormat(lang, {numeric: 'auto'});
    const seconds = (Date.now() - at) / 1000;
    const days = Math.round((midnight(new Date()) - midnight(at)) / 86400000);
    if (seconds < 60) return lang === 'ru' ? 'только что' : 'just now';
    if (seconds < 3600) return words.format(-Math.floor(seconds / 60), 'minute');
    if (days === 0 || seconds < 6 * 3600) return words.format(-Math.floor(seconds / 3600), 'hour');
    if (days < 7) return words.format(-days, 'day');
    if (days < 31) return words.format(-Math.floor(days / 7), 'week');
    if (days < 365) return words.format(-Math.floor(days / 30.5), 'month');
    return words.format(-Math.floor(days / 365), 'year');
  };

  /** The number of the build leads to its run in GitHub; the time is that of the reader, 2026-Dec-27 (Sun) 02:50 EST. */
  const build = () => {
    if (!time) return fit(buildLine, [[api, github]]);
    const ru = lang === 'ru';
    const number = '#' + run.textContent.match(/\d+/);
    const month = part('month', lang, {month: 'short'});
    const day = `${month}-${two(at.getDate())}`;
    const week = `(${part('weekday', lang, {weekday: 'short'})})`;
    const clock = `${two(at.getHours())}:${two(at.getMinutes())}`;
    const full = `${at.getFullYear()}-${day} ${week} ${clock} ${part('timeZoneName', 'en', {timeZoneName: 'short'})}`;
    const long = `${ru ? 'Сборка' : 'Build'} ${number}`;
    const form = (name, before, when) => {
      const r = run.cloneNode();
      r.textContent = name;
      const t = time.cloneNode();
      t.textContent = when;
      t.title = full;
      return [api, github, r, [before, t]];
    };
    fit(buildLine, [
      form(long, ru ? 'обновлено ' : 'updated ', `${full}, ${ago()}`),
      form(long, '', `${day} ${week} ${clock}, ${ago()}`),
      form(number, '', `${day} ${clock}, ${ago()}`),
      form(number, '', ago())]);
  };

  const count = () => {
    if (!counted) return;
    const {today, rows} = counted;
    const names = lang === 'ru' ? ['сегодня', 'за 7 дней', 'за 30 дней', 'за 92 дня'] : ['today', 'last 7 days', 'last 30 days', 'last 92 days'];
    const spans = [1, 7, 30, 92].map((days, i) => {
      const b = document.createElement('b');
      b.textContent = rows.filter(r => (Date.parse(today) - Date.parse(r.day)) / 86400000 < days)
        .reduce((sum, r) => sum + r.n, 0).toLocaleString(lang);
      return [b, ' ' + names[i]];
    });
    // The longest time falls away first.
    fit(visitsLine, [4, 3, 2, 1].map(n => spans.slice(0, n).map((s, i) => i ? s : [visitsLink, ': ', ...s])));
  };

  /** Writes the last lines, and again when the width or the time changes. */
  const lastLines = () => {
    if (buildLine) build();
    if (visitsLine) count();
  };
  visits.then(answer => { counted = answer; lastLines(); });
  lastLines();
  if (buildLine) {
    let width = buildLine.clientWidth;
    addEventListener('resize', () => {
      if (width !== buildLine.clientWidth) lastLines();
      width = buildLine.clientWidth;
    });
    // Another skin has other letters.
    document.addEventListener('krm:skin', lastLines);
    setInterval(lastLines, 60000);
  }

  return {languages, visits};
})();
