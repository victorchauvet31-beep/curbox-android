import { paint, appLink } from './theme.js';

const url = location.hash.slice(1);
const $ = (id) => document.getElementById(id);

try { $('site').textContent = new URL(url).hostname.replace(/^www\./, ''); } catch (e) { /* typed by hand */ }

$('back').addEventListener('click', async () => {
  const previous = await chrome.runtime.sendMessage({ type: 'previous' });
  location.replace(previous || 'chrome://newtab');
});

async function show() {
  const info = await chrome.runtime.sendMessage({ type: 'info', url });
  if (info.waiting) {
    $('title').textContent = 'Waiting for Curbox';
    $('note').textContent = 'Websites open once Curbox has sent its rules. Leave this browser open for a moment.';
    $('note').hidden = false;
    $('allow').hidden = true;
    return;
  }
  paint(info.theme);
  // Unlocked, allowed or out of its hours: show the page again.
  if (!info.blocked) {
    if (/^https?:/.test(url)) location.replace(url);
    return;
  }
  $('title').textContent = 'This website is blocked';
  $('note').textContent = `Blocked by ${info.groups.map((group) => group.name).join(', ')}`;
  $('note').hidden = false;
  const canAsk = info.groups.every((group) => !group.fixed);
  $('allow').hidden = !canAsk;
  if (canAsk) $('allow').href = appLink(info.app, 'allow', { url, groups: info.groups.map((g) => g.id).join(',') });
}

chrome.storage.onChanged.addListener(show);
show();
