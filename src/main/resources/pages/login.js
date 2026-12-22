
// The field has no name, so the key can never end up in an address; it goes only into the Authorization header.
document.getElementById('login').addEventListener('submit', async event => {
  event.preventDefault();
  const message = document.getElementById('message');
  message.textContent = 'Signing in…';
  try {
    const answer = await fetch('/session', {headers: {authorization: 'Bearer ' + document.getElementById('key').value.trim()}});
    if (answer.ok) {
      location.replace('/');
    } else {
      message.textContent = answer.status === 401 ? 'This key is wrong.' : 'Signing in did not work, please try again.';
    }
  } catch (e) {
    message.textContent = 'Signing in did not work, please try again.';
  }
});
