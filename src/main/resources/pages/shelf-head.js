// Every page of the closed shelf: the switch of the languages in the header. The server writes the page in the chosen one.
(() => {
  const box = krm.languages('Язык / Language', () => {
    // The answer to the sign-in works only once.
    if (location.pathname === '/callback') location.replace('/');
    else location.reload();
  });
  for (const b of box.children) b.setAttribute('aria-pressed', String(b.lang === document.documentElement.lang));
  document.querySelector('.skin-switch').before(box);
})();
