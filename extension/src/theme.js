export function paint(theme) {
  if (!theme) return;
  for (const [name, value] of Object.entries(theme)) {
    if (/^#[0-9a-fA-F]{6}$/.test(value)) document.documentElement.style.setProperty(`--${name}`, value);
  }
}

/** A link that opens Curbox. Android only follows it after a tap. */
export const appLink = (app, host, params = {}) =>
  `intent://${host}?${new URLSearchParams(params)}#Intent;scheme=curbox-site;package=${encodeURIComponent(app)};end`;
