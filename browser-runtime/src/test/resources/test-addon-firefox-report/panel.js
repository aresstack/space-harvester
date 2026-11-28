// The add-on's own surface (sidebar and toolbar popup): the visited page is never touched.
for (const button of document.querySelectorAll('button')) {
  button.addEventListener('click', () => browser.runtime.sendMessage({verdict: button.textContent}));
}
