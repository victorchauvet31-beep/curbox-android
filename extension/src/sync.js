import { paint, appLink } from './theme.js';

const $ = (id) => document.getElementById(id);

async function close() {
  const tab = await chrome.tabs.getCurrent();
  const others = await chrome.tabs.query({ currentWindow: true });
  if (others.length > 1) chrome.tabs.remove(tab.id);
  else chrome.tabs.update(tab.id, { url: 'chrome://newtab' });
}

const result = await chrome.runtime.sendMessage({ type: 'sync', data: location.hash.slice(1) });
paint(result.theme);
if (!result.ok) {
  $('title').textContent = 'Rules not accepted';
  $('note').textContent = result.reason === 'old'
    ? 'Newer rules are already in place.'
    : 'These rules did not come from the Curbox this browser knows.';
  if (result.reason === 'old') setTimeout(close, 800);
} else if (result.first) {
  $('title').textContent = 'Curbox is connected';
  $('note').textContent = 'Tap Done so Curbox leaves website blocking to this browser.';
  $('done').hidden = false;
  $('done').href = appLink(result.app, 'paired', { proof: result.proof });
  $('done').addEventListener('click', () => setTimeout(close, 800));
} else {
  $('title').textContent = 'Rules updated';
  close();
}
