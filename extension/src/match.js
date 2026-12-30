// Decides what the rules sent by Curbox say about an address. It follows KeywordMatcher and
// AppTimeConfig.activeWindow in the Android app, so both read a list the same way.

export const SYNC_HOST = 'curbox.invalid';
export const CATEGORIES = ['ads', 'adult', 'gambling', 'social', 'fakenews'];

const googleHost = /^(www\.)?google(\.[a-z]{2,3}){1,2}$/;
/** Pages of search results, which stay open so allowed websites can still be found. */
export const searchPages = {
  'bing.com': '/search', 'duckduckgo.com': '', 'qwant.com': '', 'ecosia.org': '/search',
  'search.brave.com': '/search', 'startpage.com': '', 'search.yahoo.com': '/search'
};

export function normalize(value) {
  return value.trim().toLowerCase()
    .replace(/^https?:\/\//, '').replace(/^www\./, '').replace(/\/+$/, '');
}

const escapeRegex = (text) => text.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');

function wildcardToRegex(pattern) {
  const optionalSubdomain = pattern.startsWith('*.');
  const glob = optionalSubdomain ? pattern.slice(2) : pattern;
  const escaped = [...glob].map((c) => c === '*' ? '.*' : c === '?' ? '.' : escapeRegex(c)).join('');
  let prefix = '';
  if (optionalSubdomain) prefix = '^(?:[^/?#]+\\.)?';
  else if (pattern.startsWith('/')) prefix = '^[^/]+';
  else if (pattern.split('/')[0].includes('.')) prefix = '^';
  const suffix = optionalSubdomain && !pattern.includes('/') ? '(?=$|[/?#])' : '';
  return new RegExp(prefix + escaped + suffix, 'i');
}

export function compile(entries) {
  const out = { regexes: [], prefixes: new Set(), paths: new Set(), words: [] };
  for (const input of entries || []) {
    const entry = String(input).trim();
    if (!entry) continue;
    try {
      if (/^r:/i.test(entry)) out.regexes.push(new RegExp(entry.slice(2), 'i'));
      else if (entry.includes('*') || entry.includes('?')) out.regexes.push(wildcardToRegex(normalize(entry)));
      else {
        const literal = normalize(entry);
        if (literal.startsWith('/')) out.paths.add(literal);
        else {
          out.prefixes.add(literal);
          if (!literal.includes('.') && !literal.includes('/')) out.words.push(literal);
        }
      }
    } catch (e) { /* An entry that is not a valid pattern matches nothing, as in the app. */ }
  }
  return out;
}

function hasPrefixOf(set, text) {
  if (!set.size) return false;
  for (let end = 0; end <= text.length; end++) {
    if (end < text.length && !'/?#'.includes(text[end])) continue;
    if (set.has(text.slice(0, end))) return true;
  }
  return false;
}

function decode(url) {
  try { return decodeURIComponent(url.replace(/\+/g, ' ')); } catch (e) { return url; }
}

export function matches(patterns, url, wordsAnywhere) {
  if (patterns.regexes.some((r) => r.test(url))) return true;
  if (hasPrefixOf(patterns.prefixes, url)) return true;
  const slash = url.indexOf('/');
  if (slash >= 0 && hasPrefixOf(patterns.paths, url.slice(slash))) return true;
  if (!patterns.words.length) return false;
  if (wordsAnywhere) {
    const decoded = decode(url);
    return patterns.words.some((word) => decoded.includes(word));
  }
  const labels = url.split(/[/?#]/)[0].split('.');
  return patterns.words.some((word) => labels.includes(word));
}

export function hostOf(url) {
  try {
    const parsed = new URL(url);
    if (parsed.protocol !== 'http:' && parsed.protocol !== 'https:') return '';
    return parsed.hostname.toLowerCase().replace(/\.$/, '');
  } catch (e) { return ''; }
}

/** True when the set holds the host or a domain above it. */
export function inDomains(set, host) {
  let part = host;
  while (part.includes('.')) {
    if (set.has(part)) return true;
    part = part.slice(part.indexOf('.') + 1);
  }
  return false;
}

function isSearchPage(host, rest) {
  const isHome = rest === '' || rest.startsWith('/?') || rest.startsWith('?');
  if (googleHost.test(host)) return isHome || rest.startsWith('/search');
  const path = searchPages[host];
  if (path === undefined) return false;
  return isHome || path === '' || rest.startsWith(path);
}

function minutesOfDay(date) { return date.getHours() * 60 + date.getMinutes(); }

/** schedule is { everyday, days: [[[start, end]...] per day, 0 is Sunday] } in minutes of the day. */
export function isScheduled(schedule, nowMs) {
  if (!schedule) return true;
  const now = new Date(nowMs);
  const minute = minutesOfDay(now);
  const day = now.getDay();
  const of = (d) => (schedule.everyday ? schedule.days[0] : schedule.days[d]) || [];
  return of(day).some(([start, end]) => start <= end ? minute >= start && minute < end : minute >= start)
    || of((day + 6) % 7).some(([start, end]) => start > end && minute < end);
}

/** The next moment a schedule, an unlock or a focus session changes something, or 0. */
export function nextChange(groups, nowMs) {
  const times = [];
  for (const group of groups) {
    if (group.openUntil > nowMs) times.push(group.openUntil);
    if (group.until > nowMs) times.push(group.until);
    if (!group.schedule) continue;
    for (const day of group.schedule.days) {
      for (const [start, end] of day || []) {
        for (const minute of [start, end]) {
          for (let offset = 0; offset <= 1; offset++) {
            const at = new Date(nowMs);
            at.setDate(at.getDate() + offset);
            at.setHours(0, minute, 0, 0);
            if (at.getTime() > nowMs) times.push(at.getTime());
          }
        }
      }
    }
  }
  return times.length ? Math.min(...times) : 0;
}

export function isActive(group, nowMs) {
  if (group.openUntil > nowMs) return false;
  if (group.until && group.until <= nowMs) return false;
  return isScheduled(group.schedule, nowMs);
}

/** Whether a list of blocked websites holds this address. */
function isListed(group, url, host, domains) {
  return matches(compile(group.entries), url, true)
    || (group.categories || []).some((name) => inDomains(domains(name), host))
      && !matches(compile(group.exceptions), url, false);
}

/** Whether the unlock of a group opens this address for the others without priority. */
export function isUnlocked(groups, rawUrl, nowMs, domains) {
  const host = hostOf(rawUrl);
  const url = normalize(rawUrl);
  return groups.some((group) => group.sharedUntil > nowMs && group.mode !== 'allow'
    && isListed(group, url, host, domains));
}

/**
 * What the groups do to this address. domains(name) gives the set of a ready made list.
 * page lists the groups that block the whole page.
 */
export function evaluate(groups, rawUrl, nowMs, domains) {
  const result = { page: [], images: false, videos: false };
  const host = hostOf(rawUrl);
  if (!host || !host.includes('.') || host === SYNC_HOST) return result;
  const url = normalize(rawUrl);
  const rest = url.slice(url.split(/[/?#]/)[0].length);
  const unlocked = isUnlocked(groups, rawUrl, nowMs, domains);
  for (const group of groups) {
    if (!isActive(group, nowMs)) continue;
    // A focus session can't be opened by an unlock either.
    if (unlocked && !group.isPriority && !group.fixed) continue;
    let hit;
    if (group.mode === 'allow') {
      hit = !isSearchPage(host.replace(/^www\./, ''), rest) && !matches(compile(group.entries), url, false);
    } else {
      hit = isListed(group, url, host, domains);
    }
    if (!hit) continue;
    if (group.content === 'page') result.page.push(group);
    else {
      result.videos = true;
      if (group.content === 'media') result.images = true;
    }
  }
  return result;
}
