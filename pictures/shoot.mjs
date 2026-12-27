import puppeteer from 'puppeteer-core';
const b = await puppeteer.launch({executablePath: '/usr/bin/google-chrome', args: ['--no-sandbox', '--lang=ru']});
const url = 'http://localhost:8090/';
const android = 'Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/143.0.0.0 Mobile Safari/537.36';
const mac = 'Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/143.0.0.0 Safari/537.36';
const sleep = ms => new Promise(r => setTimeout(r, ms));
const box = (page, s) => page.$eval(s, e => { const r = e.getBoundingClientRect(); return [r.left, r.top, r.right, r.bottom].map(Math.round); }).catch(() => null);

async function picture(page, name) {
  const data = await page.screenshot({type: 'webp', quality: 60, encoding: 'base64'});
  for (const part of data.match(/.{1,4000}/g)) console.log(`PICTURE ${name} ${part}`);
}
async function shot(name, {what = 'nine', as = 'reader', path = '', w = 360, h = 740, skin = 'pulp', lang = 'ru', pic = true, act, site = url}) {
  const phone = w < 700;
  const page = await b.newPage();
  const errors = [];
  page.on('console', m => m.type() === 'error' && !/CORS|ERR_FAILED|404|bucket\.example/.test(m.text()) && errors.push(m.text()));
  page.on('pageerror', e => errors.push(String(e)));
  page.on('dialog', d => { errors.push('dialog: ' + d.message()); d.accept(); });
  await page.setUserAgent(phone && !act?.computer ? android : mac);
  await page.emulateTimezone('America/New_York');
  await page.setViewport({width: w, height: h, deviceScaleFactor: phone ? 1.5 : 1, isMobile: phone, hasTouch: phone});
  await page.setCookie(...Object.entries({skin, lang, case: what, as}).map(([name, value]) => ({name, value, url})));
  await page.goto(site + path, {waitUntil: 'load'});
  await sleep(500);
  const state = () => page.$eval('#state', e => `[${e.className}] ` + e.innerText.replace(/\s+/g, ' ')).catch(() => null);
  const info = {name, state: await state(), number: await box(page, '#state b'), text: await box(page, '#state p'), q: await box(page, '#q'),
    header: await box(page, '.krm-head'), menu: await box(page, '.krm-head .top a:last-child'), langs: await box(page, '.krm-head .lang-switch'), fits: await page.evaluate(() => document.querySelector('.krm-head .top a:last-child').getBoundingClientRect().right + 4 < document.querySelector('.lang-switch').getBoundingClientRect().left),
    wide: await page.evaluate(() => document.documentElement.scrollWidth + '/' + innerWidth)};
  if (act) info.act = await act(page, state, name);
  info.none = await page.$eval('#none', e => e.hidden ? null : e.textContent).catch(() => null);
  info.errors = errors;
  if (pic) await picture(page, name);
  console.log(JSON.stringify(info));
  await page.close();
}

// every skin and language, the number and the menu
for (const skin of ['light', 'dark', 'scientific', 'pulp']) for (const lang of ['ru', 'en']) {
  await shot(`phone-nine-${skin}-${lang}`, {skin, lang, what: 'ninehistory', pic: lang === 'ru' || skin === 'pulp'});
}
await shot('phone320', {w: 320, what: 'ninehistory'});
await shot('phone320-en', {w: 320, what: 'ninehistory', lang: 'en', pic: false});
for (const what of ['nine', 'one', 'zero', 'calm', 'nothing']) for (const lang of ['ru', 'en']) {
  await shot(`phone-${what}-${lang}`, {what, lang, pic: lang === 'ru'});
}
await shot('phone-calm-dark', {what: 'calm', skin: 'dark'});
await shot('wide-nine', {what: 'ninehistory', w: 1280, h: 700});
await shot('wide-calm-light', {what: 'calm', w: 1280, h: 700, skin: 'light', lang: 'en'});
for (const skin of ['light', 'pulp']) for (const lang of ['ru', 'en']) for (const w of [320, 360, 700, 1280]) {
  await shot(`menu${w}-${skin}-${lang}`, {w, skin, lang, what: 'ninehistory', pic: w === 700 && skin === 'light' && lang === 'ru'});
  await shot(`books${w}-${skin}-${lang}`, {w, skin, lang, site: 'http://localhost:8080/', path: 'stats', pic: lang === 'ru' && skin === 'pulp' && w !== 320});
}
// the history
await shot('phone-history-reader', {what: 'ninehistory', path: 'history'});
await shot('phone-history-owner', {what: 'ninehistory', path: 'history', as: 'owner'});
await shot('phone-history-empty', {what: 'nine', path: 'history', skin: 'light'});
await shot('phone-history-one-owner', {what: 'ninehistory', path: 'history/101', as: 'owner', skin: 'scientific'});
await shot('wide-history-owner', {what: 'ninehistory', path: 'history', as: 'owner', w: 1280, h: 700, skin: 'dark'});
// the window over the list
const windowOf = async (page, state) => {
  await page.click('#only-waiting');
  await page.click('.take a[href="/history/101"]');
  await page.waitForSelector('#past[open] h1');
  await sleep(200);
  return {window: await box(page, '#past'), text: await page.$eval('#past', e => e.innerText)};
};
await shot('phone-window-reader', {what: 'ninehistory', act: windowOf});
await shot('phone-window-owner', {what: 'ninehistory', as: 'owner', act: windowOf});
await shot('window-closes', {what: 'ninehistory', pic: false, act: async page => {
  const open = () => page.$eval('#past', e => e.open);
  const out = {};
  await windowOf(page); await page.keyboard.press('Escape'); await sleep(100); out.escape = await open();
  await page.click('.take a[href="/history/101"]'); await sleep(400); out.again = await open();
  await page.click('#past .close'); await sleep(100); out.cross = await open();
  await page.click('.take a[href="/history/101"]'); await sleep(400);
  await page.mouse.click(5, 5); await sleep(100); out.outside = await open();
  return out;
}});
// downloads from a computer: the number changes at once, then the server says who and when
await shot('wide-download', {what: 'fivesix', w: 1280, h: 700, act: async (page, state) => {
  const out = [];
  for (let i = 0; i < 3; i++) {
    await page.click('.shelf > li:not([hidden]) .open');
    await sleep(250);
    out.push(await state());
  }
  await page.type('#q', '201');
  out.push('search: ' + await state() + ' / ' + await page.$eval('#count', e => e.textContent));
  await sleep(2500);
  out.push(await state());
  return out;
}});
await shot('wide-last-download', {what: 'one', w: 1280, h: 700, act: async (page, state) => {
  const out = [];
  await page.click('.shelf > li:not([hidden]) .open');
  await sleep(250);
  out.push(await state());
  await sleep(2500);
  out.push(await state());
  return out;
}});
// the owner clears a history: in the window and on the page
await shot('owner-clears-in-window', {what: 'one', as: 'owner', w: 1280, h: 700, pic: false, act: async (page, state) => {
  await page.click('#only-waiting');
  await page.click('.take a[href="/history/203"]');
  await page.waitForSelector('#past[open] .change');
  await page.click('#past .change');
  await sleep(1500);
  return [await state(), await page.$eval('#past', e => e.open)];
}});
await shot('owner-clears-on-page', {what: 'one', as: 'owner', w: 1280, h: 700, pic: false, path: 'history', act: async page => {
  const n = () => page.$$eval('.past > li', e => e.length);
  const before = await n();
  await Promise.all([page.waitForNavigation(), page.click('.past .change')]);
  return [before, await n()];
}});
await b.close();
