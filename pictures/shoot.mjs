import puppeteer from 'puppeteer-core';
const b = await puppeteer.launch({executablePath: '/usr/bin/google-chrome', args: ['--no-sandbox', '--lang=en']});
const url = 'http://localhost:8090';
const sleep = ms => new Promise(r => setTimeout(r, ms));
const row = (day, n, device, os, browser) => ({day, n, city: 'Springfield', region: 'Illinois', country: 'US', device, os, browser, lang: 'en', version: '-', page: '/'});
const stats = JSON.stringify({today: '2026-12-28', rows: [row('2026-12-13', 22, 'mobile', 'Android', 'Chrome'), row('2026-12-14', 6, 'desktop', 'macOS', 'Safari'), row('2026-12-20', 4, 'mobile', 'iOS', 'Safari'), row('2026-12-27', 3, 'desktop', 'Windows', 'Firefox')]});
async function shot(name, {start = 'owner', mail = 'usual', path = '/', as, w = 412, h = 800, skin = 'light', lang = 'en', pic = true, full = false, quick = false, act}) {
  const phone = w < 700;
  const context = await b.createBrowserContext();
  const page = await context.newPage();
  const errors = [], dialogs = [], asked = [];
  page.on('console', m => m.type() === 'error' && errors.push(m.text()));
  page.on('pageerror', e => errors.push(String(e)));
  page.on('dialog', d => { dialogs.push(d.message()); d.accept(); });
  await page.setRequestInterception(true);
  page.on('request', r => {
    if (r.url().startsWith(url) || r.url().startsWith('data:')) return r.continue();
    asked.push(r.url().slice(0, 60));
    if (r.url().startsWith('https://visits.krm-demo.org/stats')) return r.respond({status: 200, contentType: 'application/json', headers: {'access-control-allow-origin': '*'}, body: stats});
    if (r.url().startsWith('https://krm-demo.org/kit')) return r.continue();
    r.abort();
  });
  await page.emulateTimezone('America/New_York');
  if (phone) await page.setUserAgent('Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/143.0.0.0 Mobile Safari/537.36');
  await page.setViewport({width: w, height: h, deviceScaleFactor: phone ? 2 : 1, isMobile: phone, hasTouch: phone});
  await context.setCookie(...Object.entries({skin, lang, start, mail}).map(([name, value]) => ({name, value, domain: 'localhost', path: '/'})));
  await page.goto(url + path, {waitUntil: 'load'});
  const info = {name};
  if (as) {
    await page.click('.eyes summary');
    const link = await page.evaluateHandle(as => [...document.querySelectorAll('.eyes a')].find(a => a.textContent.startsWith(as)), as);
    await Promise.all([page.waitForNavigation({waitUntil: 'load'}), link.click()]);
  }
  await sleep(quick ? 50 : 500);
  if (act) info.act = await act(page);
  info.at = page.url();
  info.wide = await page.evaluate(() => document.documentElement.scrollWidth + '/' + innerWidth);
  info.who = await page.$eval('.who', e => e.innerText.replace(/\s+/g, ' ')).catch(() => null);
  info.bar = await page.$eval('.behalf', e => e.innerText.replace(/\s+/g, ' ') + ' h=' + e.offsetHeight).catch(() => null);
  info.table = await page.$eval('#readers', e => e.innerText.replace(/\s+/g, ' ')).catch(() => null);
  Object.assign(info, {errors, dialogs, asked});
  if (pic) {
    const data = await page.screenshot({type: 'png', encoding: 'base64', fullPage: full});
    for (const part of data.match(/.{1,4000}/g)) console.log(`PICTURE ${name} ${part}`);
  }
  console.log(JSON.stringify(info));
  await context.close();
}
const open = page => page.click('.eyes summary');
const wide = {w: 1280, h: 800};
// How the top stands: heights, what is seen of the words, whether anything is cut off, covered or sticks out
const top = page => page.evaluate(() => {
  if (!document.querySelector('.name')) return {head: document.querySelector('.krm-head').getBoundingClientRect().bottom, h1: document.querySelector('h1').getBoundingClientRect().top};
  const box = q => { const e = document.querySelector(q); if (!e) return null; const r = e.getBoundingClientRect(); return [r.left, r.top, r.right, r.bottom].map(Math.round); };
  const range = e => { const r = document.createRange(); r.selectNodeContents(e); return [...r.getClientRects()].filter(x => x.width > 1); };
  const rows = e => new Set(range(e).map(r => Math.round((r.top + r.bottom) / 2 / 5))).size;
  const bad = [];
  const out = {head: box('.krm-head')[3], bar: box('.behalf'), name: box('.name'), exit: box('.ways>a'), eye: box('.eyes summary'), h1: box('h1')[1], path: box('.path p>a'), more: box('.path p>span')};
  out.nameRows = rows(document.querySelector('.name'));
  const word = document.querySelector('.eyes summary span');
  if (word) { const r = word.getBoundingClientRect(), s = document.querySelector('.eyes summary').getBoundingClientRect(); out.word = r.top < s.bottom - 3; if (out.word && (r.bottom > s.bottom || r.left < s.left || r.right > s.right + 1)) bad.push('word cut'); }
  const solid = [...document.querySelectorAll('.name, .ways>a, .eyes summary, .path p>a, .path p>span a')].map(e => [e.className || e.textContent.trim(), e.getBoundingClientRect()]);
  for (const [n, r] of solid) if (r.left < 0 || r.right > innerWidth) bad.push('out ' + n);
  for (let i = 0; i < solid.length; i++) for (let j = i + 1; j < solid.length; j++) {
    const [a, x] = solid[i], [b, y] = solid[j];
    if (Math.min(x.right, y.right) - Math.max(x.left, y.left) > 1 && Math.min(x.bottom, y.bottom) - Math.max(x.top, y.top) > 8) bad.push(`over ${a}|${b}`);
  }
  const out2 = document.querySelector('.ways>a span'); out.exitWord = out2.getBoundingClientRect().width > 2;
  out.bad = bad;
  return out;
});
const pictures = {list: {}, history: {path: '/history'}, visits: {path: '/visits'}};
if (process.env.TAG) {
  for (const [name, o] of Object.entries(pictures)) await shot(process.env.TAG + '-' + name, {skin: 'pulp', w: 396, h: 440, act: top, ...o});
  await b.close();
  process.exit();
}
const all = [];
for (const skin of ['light', 'dark', 'scientific', 'pulp']) for (const w of [411, 396, 360, 320, 700, 768, 1280]) for (const lang of ['ru', 'en']) for (const path of ['/', '/history', '/history/201', '/visits'])
  for (const who of [{}, {mail: 'short'}, {mail: 'long'}, {as: 'Anna'}, {start: 'reader'}, {start: 'reader', mail: 'long'}])
    if (skin === 'light' || skin === 'pulp' || w < 400) all.push(() => shot(['m', w, lang, skin, path, who.start ?? 'owner', who.mail ?? '', who.as ?? ''].join(':'), {...who, w, lang, path, skin, pic: false, quick: true, act: top}));
const some = async () => { while (all.length) await all.shift()(); };
await Promise.all(Array.from({length: 12}, some));
for (const [name, o] of Object.entries(pictures)) {
  await shot('after-' + name, {skin: 'pulp', w: 396, h: 440, act: top, ...o});
  await shot('ru320-' + name, {w: 320, h: 440, lang: 'ru', ...o});
  await shot('anna-' + name, {skin: 'dark', w: 360, h: 440, as: 'Anna', ...o});
  await shot('wide-' + name, {...wide, h: 420, ...o});
  await shot('tablet-' + name, {skin: 'scientific', w: 768, h: 420, lang: 'ru', ...o});
}
await shot('ru-list', {w: 360, h: 440, lang: 'ru'});
await shot('reader-list', {start: 'reader', w: 360, h: 440, lang: 'ru'});
await shot('open-list', {w: 360, h: 440, lang: 'ru', act: open});
await shot('open', {skin: 'pulp', w: 396, h: 440, path: '/visits', act: open});
await shot('one', {w: 360, h: 440, lang: 'ru', path: '/history/201'});
await shot('reader', {start: 'reader', w: 360, h: 440, path: '/visits'});
await shot('long', {start: 'reader', mail: 'long', w: 320, h: 440, path: '/visits'});
await b.close();
