// The add-on's own surface (sidebar and toolbar popup): the visited page is never touched.
for (const button of document.querySelectorAll('button')) {
  button.addEventListener('click', () => browser.runtime.sendMessage({verdict: button.textContent}));
}
// Playwright cannot script an add-on's documents; a test names the button the panel clicks itself (?click=...),
// through the same handler a person's click in the sidebar runs.
const asked = new URLSearchParams(location.search).get('click');
for (const button of document.querySelectorAll('button')) {
  if (asked !== null && button.textContent === asked) button.click();
}
