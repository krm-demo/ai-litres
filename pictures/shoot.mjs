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
// The lines of an element as they stand on the screen
const lines = page => page.evaluate(() => Object.fromEntries(['.who', '.behalf b', '#state a'].map(q => {
  const root = document.querySelector(q);
  if (!root) return [q, null];
  const rows = [];
  const walk = document.createTreeWalker(root, NodeFilter.SHOW_TEXT, n => n.parentElement.closest('.eyes ul') ? NodeFilter.FILTER_REJECT : NodeFilter.FILTER_ACCEPT);
  while (walk.nextNode()) for (let i = 0; i < walk.currentNode.length; i++) {
    const range = document.createRange();
    range.setStart(walk.currentNode, i);
    range.setEnd(walk.currentNode, i + 1);
    const r = range.getClientRects()[0];
    if (!r || !r.width) continue;
    const row = rows.find(x => Math.abs(x.y - (r.top + r.bottom) / 2) < 6) ?? rows[rows.push({y: (r.top + r.bottom) / 2, text: ''}) - 1];
    row.text += walk.currentNode.data[i];
  }
  return [q, rows.map(x => x.text.trim()).filter(Boolean)];
})));
const all = [];
for (const w of [411, 360, 320, 768, 1280]) for (const lang of ['ru', 'en']) for (const path of ['/', '/history', '/visits'])
  for (const who of [{}, {mail: 'short'}, {as: 'Anna'}, {start: 'reader'}, {start: 'reader', mail: 'long'}])
    all.push(() => shot(['m', w, lang, path, who.start ?? 'owner', who.mail ?? '', who.as ?? ''].join(':'), {...who, w, lang, path, skin: 'pulp', pic: false, quick: true, act: lines}));
const some = async () => { while (all.length) await all.shift()(); };
await Promise.all(Array.from({length: 10}, some));
for (const [name, o] of Object.entries({list: {}, visits: {path: '/visits'}, 'list-ru': {lang: 'ru'}, 'open-ru': {lang: 'ru', act: page => page.click('.eyes summary')}}))
  await shot('p-' + name, {skin: 'pulp', w: 396, h: 560, ...o});
await shot('p-wide', {...wide, act: page => page.click('.eyes summary')});
await shot('p-tablet', {w: 768, h: 500, lang: 'ru'});
await shot('p-wide-anna', {...wide, as: 'Anna', h: 500});
await shot('p-reader-long', {start: 'reader', mail: 'long', w: 320, h: 500});
await b.close();
