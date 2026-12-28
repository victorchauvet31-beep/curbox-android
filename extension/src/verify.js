// The rules arrive as "rules.signature.key", each in base64url. The rules are gzipped JSON.

function bytes(text) {
  const base64 = text.replace(/-/g, '+').replace(/_/g, '/');
  return Uint8Array.from(atob(base64), (c) => c.charCodeAt(0));
}

export async function verify(data, pinnedKey) {
  try {
    const [rules, signature, key] = String(data).split('.');
    // The first key seen is the only one accepted afterwards, so only this Curbox can send rules.
    if (pinnedKey && key !== pinnedKey) return { ok: false, reason: 'key' };
    const publicKey = await crypto.subtle.importKey(
      'spki', bytes(key), { name: 'ECDSA', namedCurve: 'P-256' }, false, ['verify']);
    const packed = bytes(rules);
    const valid = await crypto.subtle.verify(
      { name: 'ECDSA', hash: 'SHA-256' }, publicKey, bytes(signature), packed);
    if (!valid) return { ok: false, reason: 'signature' };
    const stream = new Blob([packed]).stream().pipeThrough(new DecompressionStream('gzip'));
    const state = JSON.parse(await new Response(stream).text());
    if (!Number.isFinite(state.version) || !Array.isArray(state.groups)) return { ok: false, reason: 'format' };
    return { ok: true, key, state };
  } catch (e) {
    return { ok: false, reason: 'format' };
  }
}
