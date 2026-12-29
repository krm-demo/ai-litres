// What the pages of the closed shelf share: the time of the reader, the buttons of the owner, and the help.
const shelfPage = (() => {
  const lang = document.documentElement.lang;
  const form = lang === 'ru' ? {day: '2-digit', month: '2-digit', year: 'numeric', hour: '2-digit', minute: '2-digit'}
    : {day: 'numeric', month: 'short', year: 'numeric', hour: 'numeric', minute: '2-digit'};

  /** The server says UTC, the page shows the time of the reader. */
  const local = root => {
    for (const t of root.querySelectorAll('time')) t.textContent = new Date(t.dateTime).toLocaleString(lang, form);
  };

  /** Sends what a button asks for; answers whether it was done. */
  const change = async button => {
    if (button.dataset.ask && !confirm(button.dataset.ask)) return false;
    button.disabled = true;
    // CloudFront signs the request and needs the SHA-256 of its body, here of an empty one.
    const answer = await fetch(button.dataset.path, {method: 'POST', headers:
      {'x-amz-content-sha256': 'e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855'}}).catch(() => null);
    button.disabled = false;
    if (!answer?.ok) alert('{{Не получилось. Попробуйте ещё раз.|This did not work. Please try again.}}');
    return Boolean(answer?.ok);
  };

  // ---- the help in the menu, and the readers for the owner to choose from: a touch elsewhere or Escape closes them

  const by = id => document.getElementById(id);
  const help = by('help');
  const sheets = document.querySelectorAll('#help, .eyes');
  document.addEventListener('click', event => {
    for (const sheet of sheets) if (!sheet.contains(event.target)) sheet.open = false;
  });
  document.addEventListener('keydown', event => {
    if (event.key !== 'Escape') return;
    for (const sheet of sheets) {
      if (!sheet.open) continue;
      sheet.open = false;
      sheet.querySelector('summary').focus();
    }
  });

  // On a phone or a tablet a dot stands at the icon until the help was opened once in this browser.
  const read = 'shelf-help-read';
  const kept = work => {
    try {
      return work();
    } catch {
      return null; // The browser keeps nothing.
    }
  };
  by('unread').hidden = help.querySelector('.sheet').dataset.computer === 'true' || kept(() => localStorage.getItem(read)) !== null;
  help.addEventListener('toggle', () => {
    if (!help.open) return;
    by('unread').hidden = true;
    kept(() => localStorage.setItem(read, 'yes'));
  });

  // Chrome on Android tells the model only when asked, Safari and Firefox never do. It is shown here and sent nowhere.
  navigator.userAgentData?.getHighEntropyValues(['model']).then(({model}) => {
    if (model) by('model')?.prepend(model.replace(/^SM-/, 'Samsung $&') + ', ');
  }).catch(() => {});

  return {lang, local, change};
})();
