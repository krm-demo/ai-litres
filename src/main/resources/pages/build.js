// The line at the bottom says when this build was made: in the time zone of the reader, and how long ago that was.
(() => {
  const time = document.querySelector('.build time');
  if (!time) return;
  const lang = document.documentElement.lang;
  const at = new Date(time.dateTime);
  const part = (type, language, options) =>
    new Intl.DateTimeFormat(language, options).formatToParts(at).find(p => p.type === type).value.replace('.', '');
  const two = n => String(n).padStart(2, '0');
  // As on krm-demo.org: 2026-Dec-27 (Sun) 02:50 EST
  const date = `${at.getFullYear()}-${part('month', lang, {month: 'short'})}-${two(at.getDate())} `
    + `(${part('weekday', lang, {weekday: 'short'})}) ${two(at.getHours())}:${two(at.getMinutes())} `
    + part('timeZoneName', 'en', {timeZoneName: 'short'});
  const midnight = d => new Date(d.getFullYear(), d.getMonth(), d.getDate());
  const words = new Intl.RelativeTimeFormat(lang, {numeric: 'auto'});
  const ago = () => {
    const seconds = (Date.now() - at) / 1000;
    const days = Math.round((midnight(new Date()) - midnight(at)) / 86400000);
    if (seconds < 60) return lang === 'ru' ? 'только что' : 'just now';
    if (seconds < 3600) return words.format(-Math.floor(seconds / 60), 'minute');
    if (days === 0 || seconds < 6 * 3600) return words.format(-Math.floor(seconds / 3600), 'hour');
    if (days < 7) return words.format(-days, 'day');
    if (days < 31) return words.format(-Math.floor(days / 7), 'week');
    if (days < 365) return words.format(-Math.floor(days / 30.5), 'month');
    return words.format(-Math.floor(days / 365), 'year');
  };
  const show = () => { time.textContent = `${date}, ${ago()}`; };
  show();
  setInterval(show, 60000);
})();
