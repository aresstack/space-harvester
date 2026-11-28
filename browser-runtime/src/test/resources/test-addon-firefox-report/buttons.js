// Draws "Bestanden" / "Nicht bestanden" into the page; a click goes to the background page, which tells the app.
for (const verdict of ['Bestanden', 'Nicht bestanden']) {
  const button = document.createElement('button');
  button.textContent = verdict;
  button.addEventListener('click', () => browser.runtime.sendMessage({verdict: verdict}));
  document.body.appendChild(button);
}
