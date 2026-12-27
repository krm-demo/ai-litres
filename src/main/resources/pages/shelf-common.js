// What the list and the history of the closed shelf share: the time of the reader, and the buttons of the owner.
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

  return {lang, local, change};
})();
