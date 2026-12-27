import puppeteer from 'puppeteer-core';
const b = await puppeteer.launch({executablePath: '/usr/bin/google-chrome', args: ['--no-sandbox']});
const url = 'http://localhost:8090/';
const ua = 'Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/143.0.0.0 Mobile Safari/537.36';
const fonts = {pulp: ['PT Serif', 'Roboto Condensed'], scientific: ['PT Serif', 'PT Serif'], light: ['Open Sans', 'Open Sans'], dark: ['Open Sans', 'Open Sans']};
const colors = ['#1f4e6b', '#7b3b4a', '#c46a2b', '#3d6b4f', '#5a4a86'];
const cover = n => `<svg xmlns="http://www.w3.org/2000/svg" width="320" height="450"><rect width="320" height="450" fill="${colors[n % 5]}"/><rect x="24" y="24" width="272" height="402" fill="none" stroke="#fff" stroke-opacity=".6" stroke-width="4"/><circle cx="160" cy="${170 + n * 12}" r="${50 + n * 5}" fill="#f4d58a"/><path d="M28 330q66-60 132 0t132 0v92H28z" fill="#0004"/></svg>`;
async function shot(name, w, h, skin, lang, {cookie = null, path = '', picture = true, scale = 1, q = 60, mode = 'light'} = {}) {
  const context = await b.createBrowserContext();
  const page = await context.newPage();
  const errors = [];
  page.on('console', m => m.type() === 'error' && !/CORS|ERR_FAILED/.test(m.text()) && errors.push(m.text()));
  page.on('pageerror', e => errors.push(String(e)));
  await page.setRequestInterception(true);
  page.on('request', r => {
    const c = r.url().match(/pictures\/covers\/(\d+)/);
    if (c) r.respond({contentType: 'image/svg+xml', body: cover(Number(c[1]) % 100)}); else r.continue();
  });
  await page.emulateMediaFeatures([{name: 'prefers-color-scheme', value: mode}]);
  const touch = w < 600;
  if (touch) await page.setUserAgent(ua);
  await page.setViewport({width: w, height: h, deviceScaleFactor: scale, isMobile: touch, hasTouch: touch});
  await page.setCookie({name: 'skin', value: skin, url}, {name: 'lang', value: lang, url}, ...(cookie ? cookie.split(' ').map(name => ({name, value: '1', url})) : []));
  await page.goto(url + path, {waitUntil: 'load'});
  const [text, head] = fonts[skin] ?? fonts.light;
  await page.addStyleTag({content: `html:root[data-skin]{--text:"${text}";--head:"${head}"}${skin === 'pulp' ? 'h1,h2,#state b,#state p{font-weight:900!important}' : ''}`});
  await new Promise(r => setTimeout(r, 400));
  const boxes = () => page.evaluate(() => Object.fromEntries(['h1', '.who', '#state', '#state p', '#state a', '.reader', '#q', '.books>li:not([hidden])'].map(s => {
    const e = document.querySelector(s); if (!e) return [s, null];
    const r = e.getBoundingClientRect(); return [s, [r.left, r.top, r.right, r.bottom].map(Math.round)]; })));
  const info = {name, fills: await page.$$eval('.reader .chair, .reader .dress, .reader .sleeve, .reader .slippers', es => [...new Set(es.map(e => e.getAttribute('class') + ' ' + getComputedStyle(e).fill))]), now: await boxes(), wide: await page.evaluate(() => document.documentElement.scrollWidth + '/' + innerWidth), errors};
  if (picture) {
    const data = await page.screenshot({type: 'webp', quality: q, encoding: 'base64'});
    for (const part of data.match(/.{1,4000}/g)) console.log(`PICTURE ${name} ${part}`);
  }
  // The same page as it was before: without the new wrapper no new rule applies.
  await page.$eval('.welcome', e => { e.className = ''; }).catch(() => {});
  info.before = await boxes();
  console.log(JSON.stringify(info));
  await context.close();
}
const all = [];
const add = (...a) => all.push(a);
for (const skin of ['light', 'dark', 'scientific', 'pulp']) add(`laptop1440-${skin}-en`, 1440, 620, skin, 'en', {scale: 2, q: 85});
for (const skin of ['light', 'dark', 'scientific', 'pulp']) add(`top1440-${skin}-ru`, 1440, 330, skin, 'ru', {scale: 2, q: 88});
for (const [mode, name] of [['dark', 'auto-dark'], ['light', 'auto-light']]) add(name, 1280, 420, 'none', 'ru', {mode});
for (const skin of ['light', 'dark', 'scientific', 'pulp']) add(`laptop1280-${skin}-ru`, 1280, 420, skin, 'ru');
for (const s of ['pulp', 'dark']) add(`phone390-${s}-en`, 390, 780, s, 'en', {scale: 2, q: 85});
for (const w of [320, 640, 767, 768, 900, 1024, 1183, 1184, 1200, 1920]) for (const lang of ['ru', 'en']) add(`w${w}-${lang}`, w, 420, 'light', lang, {cookie: 'long', picture: lang === 'ru'});
for (const c of ['calm', 'zero']) for (const lang of ['ru', 'en']) add(`${c}1280-${lang}`, 1280, 420, lang === 'ru' ? 'pulp' : 'light', lang, {cookie: c + ' long'});
add('calm390-ru', 390, 500, 'light', 'ru', {cookie: 'calm long'});
add('history1280', 1280, 420, 'pulp', 'en', {path: 'history'});
await Promise.all([0, 1, 2, 3].map(async () => { while (all.length) await shot(...all.shift()); }));
await b.close();
