// The only part that talks to the app: the address of the app's endpoint comes with the add-on (report.json, written
// at every start), the verdict of a click in a page goes there.
browser.runtime.onMessage.addListener(async (message) => {
  const config = await (await fetch(browser.runtime.getURL('report.json'), {cache: 'no-store'})).json();
  await fetch(config.endpoint, {method: 'POST', headers: {'Content-Type': 'text/plain'}, body: message.verdict});
});
