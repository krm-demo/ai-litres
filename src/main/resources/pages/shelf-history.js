// The history of the closed shelf, or of one book.
(() => {
  const history = document.getElementById('history');
  shelfPage.local(history);
  history.addEventListener('click', event => {
    const button = event.target.closest('.change');
    if (button) shelfPage.change(button).then(done => done && location.reload());
  });
})();
