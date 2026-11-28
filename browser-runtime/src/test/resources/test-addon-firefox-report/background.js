// The only part that talks to the app: the app's endpoint comes with the add-on (report.json, written at every
// start). At start it tells the app where its panel lives; a verdict clicked in the panel goes to the app.
async function config() {
  return (await fetch(browser.runtime.getURL('report.json'), {cache: 'no-store'})).json();
}

async function endpoint() {
  return (await config()).endpoint;
}

async function post(path, body) {
  await fetch((await endpoint()) + path, {method: 'POST', headers: {'Content-Type': 'text/plain'}, body: body});
}

browser.runtime.onMessage.addListener((message) => post('/verdict', message.verdict));
post('/hello', browser.runtime.getURL('panel.html'));
// A test cannot reach the sidebar (browser UI) nor script an add-on page: on request the add-on opens its panel
// document in a tab and lets it click the named button.
config().then((c) => {
  if (c.click) browser.tabs.create({url: 'panel.html?click=' + encodeURIComponent(c.click)});
});
