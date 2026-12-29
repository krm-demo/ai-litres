import puppeteer from 'puppeteer-core';
const b = await puppeteer.launch({executablePath: '/usr/bin/google-chrome', args: ['--no-sandbox', '--lang=en']});
const url = 'http://localhost:8090';
const sleep = ms => new Promise(r => setTimeout(r, ms));
const row = (day, n) => ({day, n});
const stats = JSON.stringify({today: '2026-12-28', rows: [row('2026-12-13', 22), row('2026-12-27', 35), row('2026-12-28', 12)]});
async function open({path = '/', w = 412, h = 800, skin = 'light', lang = 'en'}) {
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
const press = async page => { await page.click('.toggles label'); await sleep(600); };

// ---- how it works
async function flow() {
  const page = await open({});
  say('start', await state(page));
  await press(page); say('on', await state(page));
  await press(page); say('off', await state(page));
  await page.goBack(); await sleep(500); say('back', await state(page));
  await page.type('#q', 'teapots'); await sleep(900); say('and words', await state(page));
  await page.keyboard.press('Escape');
  await press(page); say('words without the switch', await state(page));
  await page.goBack(); await sleep(500); say('back', await state(page));
  await page.goto(url + '/?my_review=true', {waitUntil: 'load'});
  await page.click('nav.pages a'); await sleep(700); say('next', await state(page));
  await page.click('.books h2 a'); await sleep(700); say('book', page.url());
  await page.goBack(); await sleep(700); say('back to the list', await state(page));
  await press(page); say('off', await state(page));
  await page.goBack(); await sleep(700); say('back', await state(page));
  await page.type('#q', 'zzzzqqq'); await sleep(900); say('nothing', await state(page));
  await page.click('.note a'); await sleep(700); say('clear', await state(page));
  await page.focus('[name=my_review]'); await page.keyboard.press('Space'); await sleep(600); say('keyboard', await state(page));
  say('problems', page.problems);
}
// ---- pictures
async function pictures() {
for (const [name, o] of Object.entries({phone: {w: 396, h: 780, skin: 'pulp'}, wide: {w: 1280, h: 760, skin: 'pulp'}, ru: {w: 360, h: 780, lang: 'ru'}, dark: {w: 360, h: 780, skin: 'dark'}, sci: {w: 320, h: 700, skin: 'scientific', lang: 'ru'}})) {
  const page = await open(o);
  await sleep(500);
  await picture(name + '-off', page);
  await press(page);
  await page.evaluate(() => document.activeElement.blur());
  await picture(name + '-on', page);
  if (name === 'phone') { await page.click('.tools summary'); await sleep(300); await picture(name + '-open', page); }
  say(name, page.problems);
}
}
// ---- how it stands
let n = 0, bad = 0;
const all = [];
for (const skin of ['light', 'dark', 'scientific', 'pulp']) for (const lang of ['ru', 'en']) for (const w of [320, 344, 360, 396, 412, 768, 1280]) all.push(async () => {
  const page = await open({path: '/?my_review=true', w, skin, lang});
  for (const unfolded of [false, true]) {
    if (unfolded) await page.click('.tools summary');
    const r = await page.evaluate(() => {
      const range = document.createRange(); range.selectNodeContents(document.querySelector('.tools summary'));
      const s = range.getBoundingClientRect(), t = document.querySelector('.toggles label').getBoundingClientRect(), f = document.querySelector('.fields').getBoundingClientRect();
      const lines = e => { const x = document.createRange(); x.selectNodeContents(e); return new Set([...x.getClientRects()].filter(y => y.width > 1).map(y => Math.round(y.bottom / 9))).size; };
      return {gap: Math.round(t.left - s.right), h: Math.round(t.height), sum: Math.round(s.height), right: Math.round(innerWidth - t.right), under: f.height ? Math.round(f.top - t.bottom) : null, wide: document.documentElement.scrollWidth > innerWidth,
        head: document.querySelector('.head').offsetHeight, my: Math.max(...[...document.querySelectorAll('.my')].map(e => e.offsetHeight)), y: Math.round(t.top)};
    });
    n++;
    const wrong = r.gap < 6 || r.wide || r.sum > 40 || r.under !== null && r.under < 2;
    if (wrong) bad++;
    if (wrong || skin === 'pulp' || w === 320) say(wrong ? 'BAD' : 'ok', [skin, lang, w, unfolded].join(':'), r);
  }
  await page.browserContext().close();
});
const some = async () => { while (all.length) await all.shift()(); };
await Promise.all([flow(), pictures(), ...Array.from({length: 6}, some)]);
say('checked', n, 'bad', bad);
await b.close();
