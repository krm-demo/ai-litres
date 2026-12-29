import puppeteer from 'puppeteer-core';
const b = await puppeteer.launch({executablePath: '/usr/bin/google-chrome', args: ['--no-sandbox', '--lang=en']});
const url = 'http://localhost:8090';
const sleep = ms => new Promise(r => setTimeout(r, ms));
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
    if (r.url().startsWith('https://visits.krm-demo.org/stats')) return r.respond({status: 200, contentType: 'application/json', headers: {'access-control-allow-origin': '*'}, body: JSON.stringify({today: '2026-12-28', rows: []})});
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
await shot('phone-owner', {act: open});
await shot('phone-anna', {as: 'Anna'});
await shot('phone-anna-visits', {as: 'Anna', path: '/visits'});
await shot('phone-owner-visits', {path: '/visits', full: true});
await shot('wide-owner', {...wide, act: open});
await shot('wide-anna', {...wide, as: 'Anna'});
await shot('wide-owner-pulp-ru', {...wide, skin: 'pulp', lang: 'ru', act: open});
await shot('wide-anna-pulp-ru', {...wide, as: 'Anna', skin: 'pulp', lang: 'ru'});
await shot('wide-dina-dark', {...wide, as: 'dina', skin: 'dark', path: '/history'});
await shot('phone-anna-scientific-ru', {as: 'Anna', skin: 'scientific', lang: 'ru', w: 360});
await shot('phone-owner-pulp-ru', {skin: 'pulp', lang: 'ru', w: 360, act: open});
await shot('phone-reader', {start: 'reader', pic: false});
await shot('w320', {w: 320, h: 640, as: 'Anna', lang: 'ru', skin: 'pulp'});
await shot('w768', {w: 768, h: 700, act: open, skin: 'dark'});
// A press on Download with a script and without one; the way back; another tab
await shot('press-wide', {...wide, as: 'Anna', pic: false, act: async page => { await page.click('#b-203 .open'); await sleep(500); return page.$eval('#b-203 .take', e => e.innerText.replace(/\s+/g, ' ')); }});
await shot('press-phone', {as: 'Anna', act: async page => { await Promise.all([page.waitForNavigation({waitUntil: 'load'}), page.click('#b-203 .open')]); }});
await shot('back', {...wide, as: 'Anna', path: '/visits', pic: false, act: async page => { await Promise.all([page.waitForNavigation({waitUntil: 'load'}), page.click('.behalf a')]); await sleep(300); }});
await shot('other-tab', {...wide, pic: false, act: async page => {
  const other = await page.browserContext().newPage();
  await other.goto(url + '/');
  const href = await other.$eval('.eyes a', a => a.href);
  await other.goto(href);
  await other.close();
  await page.click('#b-203 .open');
  await sleep(500);
  return 'the old tab after a press';
}});
await shot('escape', {...wide, pic: false, act: async page => { await open(page); const before = await page.$eval('.eyes', e => e.open); await page.keyboard.press('Escape'); return [before, await page.$eval('.eyes', e => e.open), await page.evaluate(() => document.activeElement.textContent)]; }});
await b.close();
