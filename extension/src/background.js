import { SYNC_HOST, CATEGORIES, searchPages, normalize, hostOf, isActive, nextChange, evaluate, isUnlocked, inDomains } from './match.js';
import { verify } from './verify.js';

const BLOCK_PAGE = chrome.runtime.getURL('block.html');
const lists = new Map();

async function loadList(name) {
  if (!lists.has(name)) {
    const text = await (await fetch(chrome.runtime.getURL(`lists/${name}.txt`))).text();
    lists.set(name, new Set(text.split('\n').map((line) => line.trim()).filter(Boolean)));
  }
  return lists.get(name);
}

async function loadState() {
  const { state = null } = await chrome.storage.local.get('state');
  if (state) {
    const names = new Set(state.groups.flatMap((group) => group.categories || []));
    await Promise.all([...names].filter((name) => CATEGORIES.includes(name)).map(loadList));
  }
  return state;
}

const domains = (name) => lists.get(name) || new Set();

async function treatment(url, topUrl) {
  const state = await loadState();
  if (!state) return { page: [], images: false, videos: false };
  const now = Date.now();
  const own = evaluate(state.groups, url, now, domains);
  // A frame inside a page gets what either of the two addresses gets.
  if (topUrl && topUrl !== url) {
    const top = evaluate(state.groups, topUrl, now, domains);
    own.images ||= top.images;
    own.videos ||= top.videos;
  }
  return own;
}

/** A website entry such as "site.com" or "*.site.com", which the browser can match by itself. */
function plainDomain(entry) {
  const text = normalize(String(entry));
  const wide = text.startsWith('*.');
  const domain = wide ? text.slice(2) : text;
  return /^[a-z0-9-]+(\.[a-z0-9-]+)+$/.test(domain) ? { domain, wide } : null;
}

const redirect = { type: 'redirect', redirect: { regexSubstitution: `${BLOCK_PAGE}#\\0` } };
/** Icons of websites, which home screen shortcuts need. Told apart by their usual file names. */
const ICON_FILES = '^[^?#]*(favicon|apple-touch-icon|android-chrome|mstile|icon[-_]?[0-9]{2,4})[^/?#]*\\.(png|ico|svg|webp)([?#].*)?$';

/** Listed domains that no other group's unlock holds open, unless this group has priority. */
function stillBlocked(state, group, items, now) {
  if (group.isPriority || group.fixed) return items;
  return items.filter((item) => !isUnlocked(state.groups, `https://${item.domain}/`, now, domains));
}

/** Network rules that open the listed websites of unlocked groups, above the groups without priority. */
function unlockRules(state, now, add) {
  const priority = state.groups
    .filter((group) => (group.isPriority || group.fixed) && isActive(group, now))
    .flatMap((group) => (group.categories || []).filter((name) => CATEGORIES.includes(name)));
  for (const group of state.groups) {
    if (!(group.sharedUntil > now) || group.mode === 'allow') continue;
    for (const entry of group.entries || []) {
      const item = plainDomain(entry);
      // The ready made lists of a priority group stay blocked.
      if (item && priority.some((name) => inDomains(domains(name), item.domain))) continue;
      if (item?.wide) {
        add(4, { type: 'allow' }, { requestDomains: [item.domain], resourceTypes: ['main_frame'] });
      } else {
        const text = normalize(String(entry));
        if (!/^[a-z0-9-]+(\.[a-z0-9-]+)+(\/[^*?]*)?$/.test(text)) continue;
        const end = text.includes('/') ? '([/?#].*)?' : '([:/?#].*)?';
        add(4, { type: 'allow' }, { regexFilter: `^https?://(www\\.)?${escapeRegex(text)}${end}$`, resourceTypes: ['main_frame'] });
      }
      const domain = item?.domain || normalize(String(entry)).split('/')[0];
      add(4, { type: 'allow' }, { initiatorDomains: [domain], resourceTypes: ['media', 'image'] });
    }
  }
}

const escapeRegex = (text) => text.replace(/[.\\+*?^$()[\]{}|]/g, '\\$&');

/**
 * Rules the browser applies before anything loads. Words, paths and expressions can't all be
 * written as rules, so the address is checked again in the script below.
 */
function buildRules(state, now) {
  const rules = [];
  const add = (priority, action, condition) =>
    rules.push({ id: rules.length + 1, priority, action, condition });
  const mainFrame = ['main_frame'];

  if (!state) {
    // Nothing is open until Curbox has sent its rules.
    add(1, redirect, { regexFilter: '^https?://.*', excludedRequestDomains: [SYNC_HOST], resourceTypes: mainFrame });
    return rules;
  }
  add(6, { type: 'allow' }, { regexFilter: ICON_FILES, resourceTypes: ['image'] });
  unlockRules(state, now, add);
  for (const group of state.groups) {
    if (!isActive(group, now)) continue;
    // Priority groups stand above what unlocks allow.
    const level = group.isPriority || group.fixed ? 5 : 3;
    const found = stillBlocked(state, group, (group.entries || []).map(plainDomain).filter(Boolean), now);
    const wide = found.filter((item) => item.wide).map((item) => item.domain);
    const exact = found.filter((item) => !item.wide).map((item) => item.domain);
    const types = group.content === 'videos' ? ['media'] : ['media', 'image'];

    if (group.mode === 'allow') {
      const open = [...new Set([...wide, ...exact, ...(group.entries || []).map((e) => normalize(String(e)).replace(/^\*\./, '').split('/')[0]).filter((d) => d.includes('.') && !/[*?]/.test(d))])];
      if (group.content === 'page') {
        add(level, redirect, {
          regexFilter: '^https?://.*',
          excludedRequestDomains: [...open, ...Object.keys(searchPages), 'google.com', 'google.fr', SYNC_HOST],
          resourceTypes: mainFrame
        });
      } else {
        const condition = { resourceTypes: types };
        if (open.length) condition.excludedInitiatorDomains = open;
        add(level, { type: 'block' }, condition);
      }
      continue;
    }

    if (group.content === 'page') {
      if (wide.length) add(level, redirect, { regexFilter: '^https?://.*', requestDomains: wide, resourceTypes: mainFrame });
      for (const domain of exact.slice(0, 500)) {
        add(level, redirect, { regexFilter: `^https?://(www\\.)?${escapeRegex(domain)}([:/?#].*)?$`, resourceTypes: mainFrame });
      }
    } else if (wide.length || exact.length) {
      add(level, { type: 'block' }, { initiatorDomains: [...wide, ...exact], resourceTypes: types });
    }
    const excepted = (group.exceptions || []).map(plainDomain).filter(Boolean).map((item) => item.domain);
    if (excepted.length && (group.categories || []).length) {
      // Above the ready made lists, below the websites the user listed.
      add(2, { type: 'allow' }, { requestDomains: excepted, resourceTypes: mainFrame });
      add(2, { type: 'allow' }, { initiatorDomains: excepted, resourceTypes: ['media', 'image'] });
    }
  }
  return rules;
}

/**
 * Style sheets the browser puts on the listed websites by itself, so hiding does not depend on
 * a script running on the page. Paths, words and the ready made lists are left to content.js.
 */
function buildStyles(state, now) {
  const scripts = [];
  const patterns = (item) => item.wide
    ? [`*://*.${item.domain}/*`]
    : [`*://${item.domain}/*`, `*://www.${item.domain}/*`];
  for (const group of state?.groups || []) {
    if (!isActive(group, now) || group.content === 'page') continue;
    const listed = stillBlocked(state, group, (group.entries || []).map(plainDomain).filter(Boolean), now);
    const script = {
      id: `hide-${scripts.length}`,
      css: group.content === 'media' ? ['hide-images.css', 'hide-videos.css'] : ['hide-videos.css'],
      runAt: 'document_start',
      allFrames: true
    };
    if (group.mode === 'allow') {
      const open = listed.flatMap(patterns).concat(Object.keys(searchPages).map((d) => `*://*.${d}/*`));
      const unlocked = group.isPriority || group.fixed ? [] : state.groups
        .filter((other) => other.sharedUntil > now && other.mode !== 'allow')
        .flatMap((other) => (other.entries || []).map(plainDomain).filter(Boolean)).flatMap(patterns);
      scripts.push({ ...script, matches: ['http://*/*', 'https://*/*'], excludeMatches: open.concat(unlocked) });
    } else if (listed.length) {
      const open = (group.exceptions || []).map(plainDomain).filter(Boolean).flatMap(patterns);
      scripts.push({ ...script, matches: listed.flatMap(patterns), ...(open.length && { excludeMatches: open }) });
    }
  }
  return scripts;
}

function categoryRulesets(state, now) {
  const wanted = new Set();
  for (const group of state?.groups || []) {
    if (!isActive(group, now) || group.mode === 'allow') continue;
    for (const name of group.categories || []) {
      if (!CATEGORIES.includes(name)) continue;
      if (group.content === 'page') wanted.add(`${name}-page`);
      else {
        wanted.add(`${name}-videos`);
        if (group.content === 'media') wanted.add(`${name}-images`);
      }
    }
  }
  return wanted;
}

async function apply() {
  const state = await loadState();
  const now = Date.now();
  const old = await chrome.declarativeNetRequest.getDynamicRules();
  const removeRuleIds = old.map((rule) => rule.id);
  const errors = [];
  try {
    await chrome.declarativeNetRequest.updateDynamicRules({ removeRuleIds, addRules: buildRules(state, now) });
  } catch (e) {
    errors.push(`Network rules: ${e.message}`);
    // The script still checks every address, so a rule the browser refuses is only slower.
    console.error('Rules refused', e);
  }

  if (chrome.runtime.getManifest().declarative_net_request) {
    const wanted = categoryRulesets(state, now);
    const enabled = new Set(await chrome.declarativeNetRequest.getEnabledRulesets());
    try {
      await chrome.declarativeNetRequest.updateEnabledRulesets({
        enableRulesetIds: [...wanted].filter((id) => !enabled.has(id)),
        disableRulesetIds: [...enabled].filter((id) => !wanted.has(id))
      });
    } catch (e) {
      errors.push(`Ready lists: ${e.message}`);
      console.error('Lists refused', e);
    }
  }

  try {
    await chrome.scripting.unregisterContentScripts();
    const styles = buildStyles(state, now);
    if (styles.length) await chrome.scripting.registerContentScripts(styles);
  } catch (e) {
    errors.push(`Style sheets: ${e.message}`);
    console.error('Styles refused', e);
  }
  await chrome.storage.local.set({ errors, appliedAt: now });

  const next = state ? nextChange(state.groups, now) : 0;
  await chrome.alarms.clear('change');
  if (next) chrome.alarms.create('change', { when: next + 500 });

  for (const tab of await chrome.tabs.query({})) {
    chrome.tabs.sendMessage(tab.id, { type: 'changed' }).catch(() => {});
    if (tab.url?.startsWith('http')) check(tab.id, tab.url);
  }
}

// One at a time, so two changes can't leave the older rules in place.
let queue = Promise.resolve();
const refresh = () => (queue = queue.then(apply).catch((e) => console.error(e)));

async function check(tabId, url) {
  const host = hostOf(url);
  if (!host) return;
  if (host === SYNC_HOST) {
    const hash = url.indexOf('#');
    if (hash >= 0) chrome.tabs.update(tabId, { url: chrome.runtime.getURL('sync.html') + url.slice(hash) });
    return;
  }
  const state = await loadState();
  const blocked = !state || (await treatment(url)).page.length > 0;
  if (blocked) chrome.tabs.update(tabId, { url: `${BLOCK_PAGE}#${url}` }).catch(() => {});
}

// The last page each tab showed that the rules let through, to go back to. The browser's own
// history can't be counted on: a blocked page is in it or not depending on when it was stopped.
async function remember(tabId, url) {
  const host = hostOf(url);
  if (!host || host === SYNC_HOST || (await treatment(url)).page.length) return;
  await chrome.storage.session.set({ [`tab${tabId}`]: url });
}

async function previous(tabId) {
  const key = `tab${tabId}`;
  const url = (await chrome.storage.session.get(key))[key];
  return url && !(await treatment(url)).page.length ? url : null;
}

// From here rather than from the block page, which may not open the new tab page itself.
async function back(tabId) {
  if (tabId === undefined) return;
  const url = (await previous(tabId)) || 'chrome://newtab';
  // Should the browser refuse that too, closing the tab still leaves the blocked page.
  await chrome.tabs.update(tabId, { url }).catch(() => chrome.tabs.remove(tabId));
}

chrome.webNavigation.onCommitted.addListener((details) => {
  if (details.frameId === 0) remember(details.tabId, details.url);
});

chrome.webNavigation.onBeforeNavigate.addListener((details) => {
  if (details.frameId === 0) check(details.tabId, details.url);
});
chrome.webNavigation.onHistoryStateUpdated.addListener((details) => {
  if (details.frameId !== 0) return;
  check(details.tabId, details.url);
  remember(details.tabId, details.url);
  chrome.tabs.sendMessage(details.tabId, { type: 'changed' }).catch(() => {});
});
chrome.webNavigation.onReferenceFragmentUpdated.addListener((details) => {
  if (details.frameId === 0) check(details.tabId, details.url);
});

chrome.runtime.onMessage.addListener((message, sender, reply) => {
  if (message.type === 'treatment') {
    treatment(message.url, sender.tab?.url).then(reply);
    return true;
  }
  // Only the extension's own pages may hand over rules or read them.
  if (!sender.url?.startsWith(chrome.runtime.getURL(''))) return false;
  if (message.type === 'sync') {
    receive(message.data).then(reply);
    return true;
  }
  if (message.type === 'back') {
    back(sender.tab?.id);
    return false;
  }
  if (message.type === 'status') {
    status().then(reply);
    return true;
  }
  if (message.type === 'info') {
    info(message.url).then(reply);
    return true;
  }
  return false;
});

/** Takes rules from Curbox: signed with the key first seen, and newer than the ones in place. */
async function receive(data) {
  const { key = null, state = null } = await chrome.storage.local.get(['key', 'state']);
  const result = await verify(data, key);
  if (!result.ok) return result;
  const next = result.state;
  if (state && next.version < state.version) return { ok: false, reason: 'old' };
  await chrome.storage.local.set({ key: result.key, state: next });
  await refresh();
  return { ok: true, first: !key, app: next.app, proof: next.proof, theme: next.theme };
}

/** What the browser holds, to find out why something is or isn't blocked. */
async function status() {
  const state = await loadState();
  const { errors = [], appliedAt = 0 } = await chrome.storage.local.get(['errors', 'appliedAt']);
  const now = Date.now();
  return {
    version: chrome.runtime.getManifest().version,
    theme: state?.theme,
    received: state?.version || 0,
    appliedAt,
    errors,
    groups: (state?.groups || []).map((group) => ({
      name: group.name,
      mode: group.mode,
      content: group.content,
      active: isActive(group, now),
      sites: group.entries || [],
      lists: group.categories || []
    }))
  };
}

async function info(url) {
  const state = await loadState();
  if (!state) return { waiting: true };
  const blocking = (await treatment(url)).page;
  return {
    theme: state.theme,
    app: state.app,
    proof: state.proof,
    blocked: blocking.length > 0,
    groups: blocking.map((group) => ({ id: group.id, name: group.name, fixed: !!group.fixed }))
  };
}

chrome.alarms.onAlarm.addListener(refresh);
chrome.runtime.onInstalled.addListener(refresh);
chrome.runtime.onStartup.addListener(refresh);
