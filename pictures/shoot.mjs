import puppeteer from 'puppeteer-core';
import fs from 'node:fs';
fs.mkdirSync('out', {recursive: true});
const b = await puppeteer.launch({executablePath: '/usr/bin/google-chrome', args: ['--no-sandbox']});
const url = 'http://localhost:8090/';
const android = m => `Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/143.0.0.0 ${m ? 'Mobile ' : ''}Safari/537.36`;
const meta = (model, mobile) => ({brands: [{brand: 'Chromium', version: '143'}], platform: 'Android', platformVersion: '16.0.0', architecture: '', model, mobile});
const iphone = 'Mozilla/5.0 (iPhone; CPU iPhone OS 18_1 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.1 Mobile/15E148 Safari/604.1';
const look = {phone: [android(true), meta('SM-S928U', true)], pixel: [android(true), meta('Pixel 9', true)], tablet: [android(false), meta('SM-X710', false)], iphone: [iphone], computer: []};
const box = (page, s) => page.$eval(s, e => { const r = e.getBoundingClientRect(); return [r.left, r.top, r.right, r.bottom].map(Math.round); }).catch(() => null);
const sleep = ms => new Promise(r => setTimeout(r, ms));

async function picture(page, name) {
  const data = await page.screenshot({type: 'webp', quality: 60, encoding: 'base64'});
  for (const part of data.match(/.{1,4000}/g)) console.log(`PICTURE ${name} ${part}`);
}

async function shot(name, who, w, h, skin, lang, {open = true, long = false, tap = false} = {}) {
  const page = await b.newPage();
  const errors = [];
  page.on('console', m => m.type() === 'error' && !/CORS|ERR_FAILED/.test(m.text()) && errors.push(m.text()));
  page.on('pageerror', e => errors.push(String(e)));
  if (look[who].length) await page.setUserAgent(...look[who]);
  await page.setViewport({width: w, height: h, deviceScaleFactor: w < 500 ? 1.5 : 1, isMobile: who !== 'computer', hasTouch: who !== 'computer'});
  await page.setCookie({name: 'skin', value: skin, url}, {name: 'lang', value: lang, url}, {name: 'long', value: long ? '1' : '0', url});
  await page.goto(url, {waitUntil: 'load'});
  await sleep(700);
  const info = {name, icon: await box(page, '#device summary'), who: await box(page, '.who'), h1: await box(page, 'h1'), q: await box(page, '#q')};
  if (who !== 'computer' && open) {
    await page.tap('#device summary');
    info.window = await box(page, '#device .note');
    info.model = await page.$eval('#device .note p:last-child', e => e.textContent);
  }
  info.wide = await page.evaluate(() => document.documentElement.scrollWidth + '/' + innerWidth);
  info.hint = await page.$eval('#q', e => {
    const c = document.createElement('canvas').getContext('2d'), s = getComputedStyle(e);
    c.font = s.font;
    return [Math.round(c.measureText(e.placeholder).width), Math.round(e.clientWidth - parseFloat(s.paddingLeft) * 2)];
  });
  await picture(page, name);
  if (open && who === 'phone') {
    const state = () => page.$eval('#device', e => e.open);
    await page.tap('#count');
    info.afterTapElsewhere = await state();
    await page.focus('#device summary');
    await page.keyboard.press('Enter');
    info.afterEnter = await state();
    if (skin === 'dark' || skin === 'pulp') await picture(page, name + '-key');
    await page.keyboard.press('Escape');
    info.afterEscape = await state();
    info.focus = await page.evaluate(() => document.activeElement.tagName);
  }
  if (tap) {
    await page.setRequestInterception(true);
    page.on('request', r => r.url().includes('/download/') ? r.respond({status: 204}) : r.continue());
    const a = (await page.$$('.shelf > li:not([hidden]) .take a[href^="/download/"]'))[0];
    await a.tap();
    await sleep(200);
    await a.tap();
    await sleep(300);
    info.unmarked = await page.$$eval('.unmarked', e => e.map(x => x.textContent));
    await picture(page, name + '-tap');
  }
  info.errors = errors;
  console.log(JSON.stringify(info));
  await page.close();
}

for (const skin of ['light', 'dark', 'scientific', 'pulp']) for (const lang of ['ru', 'en']) {
  await shot(`phone360-${skin}-${lang}`, 'phone', 360, 740, skin, lang, {tap: skin === 'pulp'});
}
await shot('phone360-closed', 'phone', 360, 740, 'pulp', 'ru', {open: false});
await shot('phone412-closed', 'phone', 412, 860, 'pulp', 'ru', {open: false});
await shot('phone320-long', 'phone', 320, 640, 'pulp', 'ru', {long: true});
await shot('pixel360', 'pixel', 360, 740, 'light', 'ru');
await shot('iphone390', 'iphone', 390, 760, 'dark', 'ru');
await shot('tablet800', 'tablet', 800, 1100, 'pulp', 'ru');
await shot('tablet1280', 'tablet', 1280, 800, 'light', 'en');
await shot('computer1280', 'computer', 1280, 800, 'pulp', 'ru', {open: false});
await b.close();
