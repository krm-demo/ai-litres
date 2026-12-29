// The owner's reviews in the list: open while the switch "My reviews" is on, closed while it is off. What the reader opens
// or closes by hand is an exception, kept apart for both positions of the switch: the last few ones, and not for ever. They stay
// in this browser: a cookie would travel with every request. The script stands before the list, so that a review never flashes
// open and shut again; without it the reviews still open and close.
(() => {
  const KEY = 'my-reviews';
  const LAST = 20;
  const DAYS = 90;
  const today = () => Math.floor(Date.now() / 86400000);
  let kept = {};

  // Another tab may have changed it; where the browser keeps nothing, this page still remembers.
  const state = mode => {
    try { kept = JSON.parse(localStorage.getItem(KEY)) ?? {}; } catch { /* as it was */ }
    // all: what "open all" or "close all" chose, and on which day; taps: the exceptions, each one a book and a day.
    const {all, taps} = kept[mode] ?? {};
    const alive = day => today() - day < DAYS;
    return {all: all && alive(all[1]) ? all : [mode === 'on', today()],
      taps: Array.isArray(taps) ? taps.filter(([, day]) => alive(day)) : []};
  };
  const keep = (mode, all, taps) => {
    kept = {...kept, [mode]: {all, taps: taps.slice(-LAST)}};
    try { localStorage.setItem(KEY, JSON.stringify(kept)); } catch { /* only until the page is left */ }
  };

  const mode = e => e.closest('#results').querySelector('.books').dataset.reviews;
  const reviews = () => [...document.querySelectorAll('#results details.my')];
  const name = () => {
    const all = document.getElementById('all-reviews');
    if (!all) return;
    const close = reviews().some(d => d.open);
    all.hidden = false;
    all.title = close ? '{{Закрыть все отзывы|Close all reviews}}' : '{{Открыть все отзывы|Open all reviews}}';
    all.setAttribute('aria-label', all.title);
    all.lastElementChild.textContent = close ? '{{Закрыть все|Close all}}' : '{{Открыть все|Open all}}';
    all.classList.toggle('closes', close);
  };

  const main = document.currentScript.parentNode;
  // Called before the browser draws what was added: by the page as it loads, or by a search.
  new MutationObserver(changes => {
    const added = changes.flatMap(c => [...c.addedNodes]).filter(n => n.nodeType === 1);
    const fresh = added.flatMap(n => n.matches('details.my') ? [n] : [...n.querySelectorAll('details.my')]);
    if (fresh.length) {
      const {all, taps} = state(mode(fresh[0]));
      for (const d of fresh) d.open = all[0] !== taps.some(([id]) => id === d.dataset.id);
    }
    if (fresh.length || added.some(n => n.querySelector('#all-reviews'))) name();
  }).observe(main, {childList: true, subtree: true});

  main.addEventListener('click', e => {
    const review = e.target.closest('details.my');
    if (review && e.target.closest('summary')) {
      // The click comes before the change.
      const now = !review.open;
      const {all, taps} = state(mode(review));
      // The choice for all lives as long as its last exception, which would mean the opposite without it.
      const others = taps.filter(([id]) => id !== review.dataset.id);
      keep(mode(review), [all[0], today()], now === all[0] ? others : [...others, [review.dataset.id, today()]]);
    }
    const all = e.target.closest('#all-reviews');
    if (all) {
      // For all the pages of the list; what was done one by one is forgotten.
      const open = !reviews().some(d => d.open);
      keep(mode(all), [open, today()], []);
      for (const d of reviews()) d.open = open;
      name();
    }
  });
  main.addEventListener('toggle', name, true);
})();
