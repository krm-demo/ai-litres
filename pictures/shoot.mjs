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
  await Promise.all(Object.entries({phone: {w: 396, h: 860, skin: 'pulp'}, wide: {w: 1280, h: 800, skin: 'pulp'}, ru: {w: 360, h: 860, lang: 'ru'}, dark: {w: 412, h: 860, skin: 'dark'}, sci: {w: 320, h: 860, skin: 'scientific', lang: 'ru'}}).map(async ([name, o]) => {
    const page = await open(o);
    await tap(page, 0); await page.evaluate(() => { document.activeElement.blur(); scrollTo(0, 0); }); await sleep(300);
    await picture(name + '-off', page);
    await box(page); await tap(page, 1); await page.evaluate(() => { document.activeElement.blur(); scrollTo(0, 0); }); await sleep(300);
    await picture(name + '-on', page);
  }));
}
let n = 0, bad = 0;
const all = [];
for (const skin of ['light', 'dark', 'scientific', 'pulp']) for (const lang of ['ru', 'en']) for (const w of [320, 344, 360, 396, 412, 480, 768, 1280]) for (const path of ['/?my_review=true', '/?my_review=true&q=winters']) all.push(async () => {
  const page = await open({path, w, skin, lang});
  const r = await page.evaluate(() => {
    const parts = [...document.querySelectorAll('.head h1, #all-reviews, .head a')].map(e => e.getBoundingClientRect());
    return {head: document.querySelector('.head').offsetHeight, sum: Math.max(...[...document.querySelectorAll('.my summary')].map(e => e.offsetHeight)), out: [...document.querySelectorAll('.my')].some(e => e.getBoundingClientRect().right > innerWidth), wide: document.documentElement.scrollWidth > innerWidth,
      gap: Math.round(parts[1].left - parts[0].right), tap: [parts[1].width, parts[1].height].map(Math.round)};
  });
  n++;
  const wrong = r.head > 42 || r.sum > 32 || r.out || r.wide || r.gap < 6;
  if (wrong) bad++;
  if (wrong || w === 320 && skin === 'pulp') say(wrong ? 'BAD' : 'ok', [skin, lang, w, path].join(':'), r);
  await page.context.close();
});
const some = async () => { while (all.length) await all.shift()(); };
await Promise.all([flow(), others(), pictures(), ...Array.from({length: 6}, some)]);
say('checked', n, 'bad', bad);
await b.close();
