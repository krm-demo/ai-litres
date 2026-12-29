import puppeteer from 'puppeteer-core';
const b = await puppeteer.launch({executablePath: '/usr/bin/google-chrome', args: ['--no-sandbox', '--lang=en']});
const url = 'http://localhost:8090';
const sleep = ms => new Promise(r => setTimeout(r, ms));
const row = (day, n, device, os, browser) => ({day, n, city: 'Springfield', region: 'Illinois', country: 'US', device, os, browser, lang: 'en', version: '-', page: '/'});
const stats = JSON.stringify({today: '2026-12-28', rows: [row('2026-12-13', 22, 'mobile', 'Android', 'Chrome'), row('2026-12-14', 6, 'desktop', 'macOS', 'Safari'), row('2026-12-20', 4, 'mobile', 'iOS', 'Safari'), row('2026-12-27', 3, 'desktop', 'Windows', 'Firefox')]});
async function shot(name, {start = 'owner', path = '/', as, w = 412, h = 800, skin = 'light', lang = 'en', pic = true, full = false, act}) {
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
  await context.setCookie(...Object.entries({skin, lang, start}).map(([name, value]) => ({name, value, domain: 'localhost', path: '/'})));
  await page.goto(url + path, {waitUntil: 'load'});
  const info = {name};
  if (as) {
    await page.click('.eyes summary');
    const link = await page.evaluateHandle(as => [...document.querySelectorAll('.eyes a')].find(a => a.textContent.startsWith(as)), as);
    await Promise.all([page.waitForNavigation({waitUntil: 'load'}), link.click()]);
  }
  await sleep(500);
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
const text = page => page.evaluate(() => ['.soft', '#cards', '.legend', '#nameless', '.note', '#visits', '#state'].map(q => document.querySelector(q === '.soft' ? 'h1 + .soft' : q)).filter(e => e && !e.hidden).map(e => e.innerText.replace(/\s+/g, ' ')).join(' | '));
await Promise.all([
  shot('v-phone-owner', {path: '/visits', full: true, act: text}),
  shot('v-phone-anna', {path: '/visits', as: 'Anna', full: true, act: text}),
  shot('v-phone-reader', {start: 'reader', path: '/visits', full: true, act: text, pic: false}),
  shot('v-phone-anna-ru', {path: '/visits', as: 'Anna', lang: 'ru', skin: 'pulp', w: 360, full: true, act: text}),
  shot('v-dina', {path: '/visits', as: 'dina', w: 320, full: true, act: text}),
  shot('v-wide-anna', {...wide, path: '/visits', as: 'Anna', full: true, skin: 'dark', act: text}),
  shot('l-anna', {as: 'Anna', act: text, full: true}),
  shot('l-owner', {act: text, pic: false}),
  shot('l-reader', {start: 'reader', act: text, pic: false}),
]);
await fetch(url + '/empty');
await Promise.all([
  shot('e-anna', {path: '/visits', as: 'Anna', skin: 'pulp', full: true, act: text}),
  shot('e-anna-ru', {path: '/visits', as: 'Anna', lang: 'ru', skin: 'pulp', full: true, act: text, pic: false}),
  shot('e-list', {as: 'Anna', act: text, pic: false}),
]);
await b.close();
