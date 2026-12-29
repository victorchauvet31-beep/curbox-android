import { paint } from './theme.js';

const $ = (id) => document.getElementById(id);
const what = { page: 'Blocks the page', videos: 'Hides videos, keeps images', media: 'Hides images and videos' };

function line(parent, text, style) {
  const p = document.createElement('p');
  p.textContent = text;
  if (style) p.className = style;
  parent.append(p);
}

const status = await chrome.runtime.sendMessage({ type: 'status' });
paint(status.theme);
$('summary').textContent = status.received
  ? `Version ${status.version}. Rules received ${new Date(status.received).toLocaleString()}.`
  : `Version ${status.version}. No rules received from Curbox yet.`;
for (const error of status.errors) line($('groups'), error, 'site');
for (const group of status.groups) {
  line($('groups'), `${group.name}${group.active ? '' : ' (not active now)'}`, 'site');
  line($('groups'), `${what[group.content]}. ${group.mode === 'allow' ? 'On every website except' : 'On'}: ${[...group.sites, ...group.lists].slice(0, 30).join(', ') || 'none'}`);
}
