import puppeteer from 'puppeteer-core';
const b = await puppeteer.launch({executablePath: '/usr/bin/google-chrome', args: ['--no-sandbox']});
const url = 'http://localhost:8090/';
const android = m => `Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/143.0.0.0 ${m ? 'Mobile ' : ''}Safari/537.36`;
const meta = (model, mobile) => ({brands: [{brand: 'Chromium', version: '143'}], platform: 'Android', platformVersion: '16.0.0', architecture: '', model, mobile});
const look = {phone: [android(true), meta('SM-S928U', true)], tablet: [android(false), meta('SM-X710', false)], computer: []};
const box = (page, s) => page.$eval(s, e => { const r = e.getBoundingClientRect(); return [r.left, r.top, r.right, r.bottom].map(Math.round); }).catch(() => null);
const sleep = ms => new Promise(r => setTimeout(r, ms));
async function picture(page, name) {
  const data = await page.screenshot({type: 'webp', quality: 60, encoding: 'base64'});
  for (const part of data.match(/.{1,4000}/g)) console.log(`PICTURE ${name} ${part}`);
}
async function shot(name, who, w, h, skin, lang, {closed = false, open = true, path = ''} = {}) {
  const context = await b.createBrowserContext();
  const page = await context.newPage();
  const errors = [];
  page.on('console', m => m.type() === 'error' && !/CORS|ERR_FAILED/.test(m.text()) && errors.push(m.text()));
  page.on('pageerror', e => errors.push(String(e)));
  if (look[who].length) await page.setUserAgent(...look[who]);
  const touch = who !== 'computer';
  await page.setViewport({width: w, height: h, deviceScaleFactor: w < 500 ? 1.5 : 1, isMobile: touch, hasTouch: touch});
  await page.setCookie({name: 'skin', value: skin, url}, {name: 'lang', value: lang, url});
  await page.goto(url + path, {waitUntil: 'load'});
  await sleep(500);
  const press = s => touch ? page.tap(s) : page.click(s);
  const dot = () => page.$eval('#unread', e => !e.hidden && e.getBoundingClientRect().width > 0);
  const info = {name, brand: await page.$eval('.krm-page', e => e.scrollWidth <= e.clientWidth), menu: await box(page, 'nav.top'), icon: await box(page, '#help summary'), langs: await box(page, '.lang-switch'), head: await box(page, '.krm-head'), dot: [await dot()]};
  info.items = await page.$$eval('nav.top > *', es => es.map(e => { const r = (e.querySelector('summary') ?? e).getBoundingClientRect(); return [Math.round(r.left), Math.round(r.right)]; }));
  info.wide = await page.evaluate(() => document.documentElement.scrollWidth + '/' + innerWidth);
  if (closed) await picture(page, name + '-closed');
  if (open) {
    await press('#help summary');
    await sleep(150);
    info.sheet = await box(page, '.sheet');
    info.text = await page.$eval('.sheet p:last-child', e => e.textContent);
    info.dot.push(await dot());
    await picture(page, name);
    const state = () => page.$eval('#help', e => e.open);
    if (touch) await page.touchscreen.tap(w - 4, h - 100); else await page.mouse.click(w - 10, h - 100);
    info.open = [await state()];
    await page.focus('#help summary');
    await page.keyboard.press('Enter');
    info.open.push(await state());
    await page.keyboard.press('Escape');
    info.open.push(await state());
    await page.reload({waitUntil: 'load'});
    await sleep(200);
    info.dot.push(await dot());
  }
  info.errors = errors;
  console.log(JSON.stringify(info));
  await context.close();
}
for (const skin of ['light', 'dark', 'scientific', 'pulp']) for (const lang of ['ru', 'en']) {
  await shot(`phone360-${skin}-${lang}`, 'phone', 360, 740, skin, lang, {closed: skin === 'pulp' || skin === 'light'});
  await shot(`computer1280-${skin}-${lang}`, 'computer', 1280, 620, skin, lang);
}
for (const lang of ['ru', 'en']) {
  await shot(`phone320-${lang}`, 'phone', 320, 640, 'light', lang, {closed: true});
  await shot(`phone344-${lang}`, 'phone', 344, 700, 'light', lang, {closed: true});
  await shot(`phone412-${lang}`, 'phone', 412, 860, 'pulp', lang, {closed: true});
  await shot(`tablet800-${lang}`, 'tablet', 800, 700, 'pulp', lang);
  await shot(`tablet1000-${lang}`, 'tablet', 1000, 700, 'light', lang);
}
await shot('computer1280-closed', 'computer', 1280, 620, 'pulp', 'ru', {closed: true, open: false});
await shot('computer1190', 'computer', 1190, 620, 'dark', 'ru', {closed: true});
await shot('computer1100', 'computer', 1100, 620, 'dark', 'ru', {closed: true});
await shot('computer700', 'computer', 700, 620, 'scientific', 'ru');
await shot('history360', 'phone', 360, 740, 'dark', 'ru', {path: 'history'});
await b.close();
