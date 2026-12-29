import { paint } from './theme.js';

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
    $('note').textContent = 'This browser needs the rules from Curbox.';
    $('note').hidden = false;
    $('allow').hidden = true;
    $('connect').hidden = false;
    // Tried once by itself. The browser may hold it back, and then the button does it.
    if (!sessionStorage.getItem('asked')) {
      sessionStorage.setItem('asked', '1');
      location.href = $('connect').href;
    }
    return;
  }
  paint(info.theme);
  $('connect').hidden = true;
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
  if (canAsk) {
    // A plain scheme link: Bare holds back the intent: form from this page and shows a warning.
    $('allow').href = `curbox-site://allow?${new URLSearchParams({ url, groups: info.groups.map((g) => g.id).join(','), proof: info.proof })}`;
  }
}

chrome.storage.onChanged.addListener(show);
show();
