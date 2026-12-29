import puppeteer from 'puppeteer-core';
const b = await puppeteer.launch({executablePath: '/usr/bin/google-chrome', args: ['--no-sandbox', '--lang=ru']});
const url = 'http://localhost:8090/';
const sleep = ms => new Promise(r => setTimeout(r, ms));
const rows = [];
const add = (day, n, city, region, country, device, os, browser, lang = 'ru') => rows.push({day, n, city, region, country, device, os, browser, lang, version: '-', page: '/', lat: 1, lon: 1});
add('2026-12-27', 14, 'Springfield', 'Illinois', 'US', 'mobile', 'Android', 'Chrome');
add('2026-12-27', 6, 'Springfield', 'Illinois', 'US', 'desktop', 'macOS', 'Safari', 'en');
add('2026-12-28', 5, 'Springfield', 'Illinois', 'US', 'desktop', 'macOS', 'Safari');
add('2026-12-29', 9, 'Riga', 'Riga', 'LV', 'desktop', 'Windows', 'Firefox');
for (let d = 1; d < 15; d++) add(`2027-01-${String(d).padStart(2, '0')}`, 1 + d % 3, d % 2 ? 'Riga' : 'Santa Cruz de Tenerife Norte', '-', d % 2 ? 'LV' : 'ES', d % 2 ? 'mobile' : 'tablet', d % 2 ? 'iOS' : 'Android', d % 2 ? 'Safari' : 'Chrome');
const stats = JSON.stringify({site: 'x', zone: 'America/New_York', today: '2027-01-14', days: 92, rows});
async function shot(name, {as = 'reader', path = 'visits', w = 360, h = 800, skin = 'pulp', lang = 'ru', pic = true, full = true, counter = true, act}) {
  const phone = w < 700;
  const page = await b.newPage();
  const errors = [];
  page.on('console', m => m.type() === 'error' && errors.push(m.text()));
  page.on('pageerror', e => errors.push(String(e)));
  await page.setRequestInterception(true);
  page.on('request', r => {
    if (r.url().startsWith('https://visits.krm-demo.org/stats')) return counter ? r.respond({status: 200, contentType: 'application/json', headers: {'access-control-allow-origin': '*'}, body: stats}) : r.abort();
    if (r.url().startsWith('https://visits.')) return r.abort();
    r.continue();
  });
  await page.emulateTimezone('America/New_York');
  await page.setViewport({width: w, height: h, deviceScaleFactor: phone ? 1.5 : 1, isMobile: phone, hasTouch: phone});
  await page.setCookie(...Object.entries({skin, lang, as}).map(([name, value]) => ({name, value, url})));
  await page.goto(url + path, {waitUntil: 'load'});
  await sleep(600);
  const info = {name};
  if (act) info.act = await act(page);
  info.wide = await page.evaluate(() => document.documentElement.scrollWidth + '/' + innerWidth);
  info.cards = await page.$eval('#cards', e => e.innerText.replace(/\s+/g, ' ')).catch(() => null);
  info.table = await page.$eval('#readers', e => e.innerText.replace(/\s+/g, ' ')).catch(() => null);
  info.line = await page.$eval('#visits', e => e.innerText + ' ' + e.innerHTML.slice(0, 80)).catch(() => null);
  info.errors = errors;
  if (pic) {
    const data = await page.screenshot({type: 'png', encoding: 'base64', fullPage: full});
    for (const part of data.match(/.{1,4000}/g)) console.log(`PICTURE ${name} ${part}`);
  }
  console.log(JSON.stringify(info));
  await page.close();
}
await shot('phone-reader-ru', {});
await shot('phone-owner-en', {as: 'owner', lang: 'en', skin: 'light'});
await shot('wide-reader-ru', {w: 1280, h: 900});
await shot('wide-owner-en', {w: 1280, h: 900, as: 'owner', lang: 'en', skin: 'dark'});
await shot('wide-owner-ru-scientific', {w: 1280, h: 900, as: 'owner', skin: 'scientific'});
for (const w of [320, 411, 768]) await shot(`w${w}`, {w, as: 'owner', pic: w === 320});
await shot('no-counter', {counter: false, pic: false});
const press = async page => {
  await page.click('[data-days="7"]');
  const seven = await page.$eval('#cards', e => e.innerText.replace(/\s+/g, ' '));
  await page.click('#readers tr:nth-child(1) button');
  const one = await page.$eval('#only', e => e.innerText);
  const focus = await page.evaluate(() => document.activeElement.textContent);
  return {seven, one, focus};
};
await shot('phone-one', {act: press});
await shot('phone-back', {pic: false, act: async page => { await press(page); await page.click('#only button'); return page.$eval('#only', e => e.innerText); }});
await shot('days92', {w: 1280, h: 900, skin: 'light', pic: true, full: false, act: page => page.click('[data-days="92"]')});
await shot('list-reader', {path: '', w: 1280, h: 900, pic: false});
await shot('downloads', {path: 'history', pic: false});
await b.close();
