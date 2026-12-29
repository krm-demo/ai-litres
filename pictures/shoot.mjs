import puppeteer from 'puppeteer-core';
const b = await puppeteer.launch({executablePath: '/usr/bin/google-chrome', args: ['--no-sandbox', '--lang=en']});
const url = 'http://localhost:8090';
const sleep = ms => new Promise(r => setTimeout(r, ms));
const row = (day, n) => ({day, n});
const stats = JSON.stringify({today: '2026-12-28', rows: [row('2026-12-13', 22), row('2026-12-27', 35), row('2026-12-28', 12)]});
async function open({path = '/', w = 412, h = 800, skin = 'light', lang = 'en', before}) {
  const phone = w < 700;
  const context = await b.createBrowserContext();
  const page = await context.newPage();
  page.problems = [];
  page.on('console', m => m.type() === 'error' && page.problems.push(m.text()));
  page.on('pageerror', e => page.problems.push(String(e)));
  await page.setRequestInterception(true);
  page.on('request', r => {
    if (r.url().startsWith(url) || r.url().startsWith('data:') || r.url().startsWith('https://krm-demo.org/kit')) return r.continue();
    if (r.url().startsWith('https://visits.krm-demo.org/stats')) return r.respond({status: 200, contentType: 'application/json', headers: {'access-control-allow-origin': '*'}, body: stats});
    r.respond({status: 200, contentType: 'text/javascript', body: ''});
  });
  await page.setViewport({width: w, height: h, deviceScaleFactor: phone ? 2 : 1, isMobile: phone, hasTouch: phone});
  await context.setCookie(...Object.entries({skin, lang}).map(([name, value]) => ({name, value, domain: 'localhost', path: '/'})));
  page.context = context;
  if (before) await page.evaluateOnNewDocument(before);
  await page.goto(url + path, {waitUntil: 'load'});
  return page;
}
const state = page => page.evaluate(() => ({at: location.pathname + location.search, on: document.querySelector('[name=my_review]')?.checked, q: document.getElementById('q')?.value,
  h1: document.querySelector('#results h1')?.textContent, note: document.querySelector('#results .note')?.innerText, first: [...document.querySelectorAll('.books h2')].slice(0, 3).map(e => e.innerText), dates: [...document.querySelectorAll('.my .soft')].map(e => e.innerText).slice(0, 4),
  pages: document.querySelector('nav.pages')?.innerText.replace(/\s+/g, ' ')}));
async function picture(name, page) {
  const data = await page.screenshot({type: 'png', encoding: 'base64'});
  for (const part of data.match(/.{1,4000}/g)) console.log(`PICTURE ${name} ${part}`);
}

const say = (...a) => console.log('INFO', ...a.map(x => typeof x === 'string' ? x : JSON.stringify(x)));
const see = page => page.evaluate(() => ({at: location.pathname + location.search, mode: document.querySelector('.books')?.dataset.reviews, open: [...document.querySelectorAll('details.my')].map(d => d.dataset.id + (d.open ? '+' : '-')).join(' '),
  all: (b => b && !b.hidden ? b.getAttribute('aria-label') : null)(document.getElementById('all-reviews')), kept: (() => { try { return localStorage.getItem('my-reviews'); } catch { return 'blocked'; } })()}));
const box = async page => { await page.click('.toggles label'); await sleep(500); };
const tap = async (page, n) => { await page.evaluate(n => document.querySelectorAll('details.my summary')[n].scrollIntoView({block: 'center'}), n); await (await page.$$('details.my summary'))[n].click(); await sleep(100); };
async function flow() {
  const page = await open({});
  say('full list', await see(page));
  await tap(page, 0); say('opened one', await see(page));
  await box(page); say('switch on', await see(page));
  await tap(page, 1); say('closed one', await see(page));
  await box(page); say('switch off', await see(page));
  await box(page); say('switch on again', await see(page));
  await page.reload({waitUntil: 'load'}); say('loaded again', await see(page));
  await page.type('#q', 'winters'); await sleep(900); say('searched', await see(page));
  await page.goto(url + '/?my_review=true&offset=10', {waitUntil: 'load'}); say('second page', await see(page));
  await page.goto(url + '/?my_review=true', {waitUntil: 'load'});
  await page.click('#all-reviews'); await sleep(100); say('close all', await see(page));
  await page.goto(url + '/?my_review=true&offset=10', {waitUntil: 'load'}); say('second page', await see(page));
  await tap(page, 0); say('opened one', await see(page));
  await page.click('#all-reviews'); await sleep(100); say('close all', await see(page));
  await page.click('#all-reviews'); await sleep(100); say('open all', await see(page));
  await page.goto(url + '/', {waitUntil: 'load'}); say('full list', await see(page));
  await page.focus('details.my summary'); await page.keyboard.press('Enter'); await sleep(100); say('keyboard', await see(page));
  await page.keyboard.press('Space'); await sleep(100); say('keyboard', await see(page));
  say('problems', page.problems.filter(p => !/font|ERR_FAILED/.test(p)));
}
async function others() {
  // Nothing may be drawn open and shut again: every frame that the browser draws while the page comes in is looked at.
  const seen = await open({path: '/?my_review=true', before: `localStorage.setItem('my-reviews', JSON.stringify({on: {taps: [["b31", Math.floor(Date.now() / 864e5)], ["b43", Math.floor(Date.now() / 864e5)]]}})); window.wrong = 0; window.frames_ = 0;
    const look = () => { frames_++; for (const id of ['b31', 'b43']) if (document.querySelector('details.my[data-id=' + id + ']')?.open) wrong++; requestAnimationFrame(look); }; requestAnimationFrame(look);`});
  await sleep(300);
  say('first drawing', await seen.evaluate(() => ({frames_, wrong})), await see(seen));
  // The oldest of 20 falls out when one more comes; what is 90 days old is forgotten, one day younger is not.
  const full = await open({path: '/?my_review=true', before: `if (!localStorage.getItem('my-reviews')) { const d = Math.floor(Date.now() / 864e5); localStorage.setItem('my-reviews', JSON.stringify({on: {taps: [['b10', d], ...Array.from({length: 19}, (_, i) => ['x' + i, d])]}})); }`});
  say('20 kept', await see(full)); await tap(full, 1); await full.reload({waitUntil: 'load'}); say('one more', await see(full), await full.evaluate(() => JSON.parse(localStorage.getItem('my-reviews')).on.taps.length + ' kept, bytes ' + localStorage.getItem('my-reviews').length));
  const old = await open({path: '/?my_review=true', before: `if (!localStorage.getItem('my-reviews')) { const d = Math.floor(Date.now() / 864e5); localStorage.setItem('my-reviews', JSON.stringify({on: {all: [true, d - 200], taps: [['b10', d - 90], ['b25', d - 89]]}, off: {taps: [['b1', d - 90], ['b4', d - 89]]}})); }`});
  say('old and younger, on', await see(old)); await old.goto(url + '/', {waitUntil: 'load'}); say('old and younger, off', await see(old));
  const shut = await open({path: '/?my_review=true', before: `localStorage.setItem('my-reviews', JSON.stringify({on: {all: [false, Math.floor(Date.now() / 864e5) - 90]}}))`}); say('old close all', await see(shut));
  const sent = []; shut.on('request', q => sent.push(JSON.stringify(q.headers()) + q.url())); await tap(shut, 0); await box(shut); await shut.reload(); say('sent to the server', sent.length, sent.some(q => /b10|my-reviews/.test(q)));
  const long = await open({path: '/?my_review=true', before: `if (!localStorage.getItem('my-reviews')) localStorage.setItem('my-reviews', JSON.stringify({on: {all: [false, Math.floor(Date.now() / 864e5) - 80], taps: []}}))`});
  await tap(long, 0); await long.reload(); say('close all 80 days ago, one opened now', await see(long));
  const blocked = await open({path: '/?my_review=true', before: "Object.defineProperty(window, 'localStorage', {get() { throw new DOMException('no', 'SecurityError'); }});"});
  await tap(blocked, 0); await box(blocked); await box(blocked); say('blocked storage', await see(blocked), blocked.problems.filter(p => !/font|ERR_FAILED/.test(p)));
  const broken = await open({path: '/?my_review=true', before: "localStorage.setItem('my-reviews', '{nonsense');"}); say('broken storage', await see(broken));
  const c = await b.createBrowserContext(), plain = await c.newPage(); await plain.setJavaScriptEnabled(false);
  await plain.goto(url + '/?my_review=true', {waitUntil: 'load'});
  const html = await plain.content(); say('no scripts', (html.match(/<details class="my"[^>]*open/g) ?? []).length, /id="all-reviews" hidden/.test(html));
}
async function pictures() {
  await Promise.all(Object.entries({phone: {w: 396, h: 900, skin: 'pulp'}, wide: {w: 1280, h: 860, skin: 'pulp'}, ru: {w: 360, h: 860, lang: 'ru'}, dark: {w: 412, h: 860, skin: 'dark'}, sci: {w: 320, h: 860, skin: 'scientific', lang: 'ru'}, darkwide: {w: 1000, h: 700, skin: 'dark'}, sciwide: {w: 1000, h: 700, skin: 'scientific'}, light: {w: 1000, h: 700}}).map(async ([name, o]) => {
    // Without the switch: books with reviews next to each other
    const page = await open({...o, path: '/?q=invented'});
    await tap(page, 0); await page.evaluate(() => { document.activeElement.blur(); scrollTo(0, 0); }); await sleep(300);
    await picture(name + '-off', page);
    await page.goto(url + '/?my_review=true', {waitUntil: 'load'});
    await tap(page, 0); await tap(page, 2); await page.evaluate(() => { document.activeElement.blur(); scrollTo(0, 0); }); await sleep(300);
    await picture(name + '-on', page);
  }));
}
let n = 0, bad = 0;
const all = [];
for (const skin of ['light', 'dark', 'scientific', 'pulp']) for (const lang of ['ru', 'en']) for (const w of [320, 344, 360, 396, 412, 480, 768, 1280]) for (const path of ['/?my_review=true', '/?q=invented']) all.push(async () => {
  const page = await open({path, w, skin, lang});
  const r = await page.evaluate(async () => {
    const at = e => { const r = e.getBoundingClientRect(); return [r.left, r.top, r.right, r.bottom].map(Math.round); };
    const next = () => new Promise(d => requestAnimationFrame(() => setTimeout(d)));
    const all = [...document.querySelectorAll('details.my')];
    const lum = c => { const [r, g, b] = c.match(/[\d.]+/g).map(x => x / 255).map(x => x <= .03928 ? x / 12.92 : ((x + .055) / 1.055) ** 2.4); return .2126 * r + .7152 * g + .0722 * b; };
    const contrast = (a, b) => { const [x, y] = [lum(a), lum(b)].sort((p, q) => q - p); return +((x + .05) / (y + .05)).toFixed(1); };
    const out = {bad: [], shut: 0, peek: [], fades: []};
    for (const d of all) {
      d.open = true; await next();
      const s = d.querySelector('summary'), parts = [...s.children].filter(e => !e.matches('.peek'));
      const a = [at(parts[0]), at(parts[1])], top = at(s)[1];
      const date = parts[2]; if (date) out.date = at(date)[1] < at(s)[3] - 5; if (parts.slice(0, 2).some(e => at(e)[3] > at(s)[3] + 1 || at(e)[2] > innerWidth)) out.bad.push('open cut');
      out.openLine = Math.max(out.openLine ?? 0, s.offsetHeight);
      d.open = false; await next();
      const b = [at(parts[0]), at(parts[1])];
      if (JSON.stringify(a.map(x => x.slice(0, 2))) !== JSON.stringify(b.map(x => x.slice(0, 2))) || at(s)[1] !== top) out.bad.push('moved ' + a + ' ' + b);
      out.shut = Math.max(out.shut, d.offsetHeight);
      if (parts.slice(0, 2).some(e => at(e)[1] > at(s)[3] - 5)) out.bad.push('words or stars cut');
      const p = d.querySelector('.peek'), i = p.firstElementChild, seen = at(p)[1] < at(s)[3] - 5;
      const fade = parseFloat(getComputedStyle(i, '::after').height) > 0, more = i.offsetHeight > p.offsetHeight + 1;
      out.peek.push(seen ? p.offsetWidth : 0); out.fades.push(+fade); if (fade !== more) out.bad.push('fade');
      if (!seen && innerWidth >= 360) out.bad.push('no beginning');
    }
    const c = getComputedStyle(all[0].querySelector('.peek')).color, bg = getComputedStyle(document.body).backgroundColor;
    out.contrast = contrast(c, bg); if (out.contrast < 4.5) out.bad.push('contrast');
    if (document.documentElement.scrollWidth > innerWidth) out.bad.push('wide');
    out.peek = [Math.min(...out.peek), Math.max(...out.peek)]; out.fades = out.fades.join('');
    return out;
  });
  n++;
  if (r.bad.length) bad++;
  if (r.bad.length || lang === 'en' && (w === 360 || w === 396)) say(r.bad.length ? 'BAD' : 'ok', [skin, lang, w, path].join(':'), {...r, bad: [...new Set(r.bad)]});
  await page.context.close();
});
const some = async () => { while (all.length) await all.shift()(); };
const tree = async () => { const page = await open({path: '/?q=invented'}); const t = []; const walk = x => { if (/review|kettle/i.test(x.name ?? '')) t.push(x.role + ': ' + x.name.slice(0, 80)); (x.children ?? []).forEach(walk); }; walk(await page.accessibility.snapshot({interestingOnly: false})); say('tree', t.slice(0, 8)); };
await Promise.all([flow(), others(), pictures(), tree(), ...Array.from({length: 6}, some)]);
say('checked', n, 'bad', bad);
await b.close();
