/**
 * Roo7 Liquid Player — Android offline WebView asset builder.
 *
 * The Android UI is intentionally mobile-first and self-contained: no Tailwind,
 * no FontAwesome, no CDN and no runtime internet access. The only external
 * data embedded here are the three offline wallpaper presets, the display
 * font subset and the supplied Roo7 mark.
 */
const fs = require('fs');
const path = require('path');

const ROOT = __dirname;
const SOURCE_HTML = path.join(ROOT, 'source-html', 'mobile.html');
const OUT_HTML = path.join(ROOT, 'app', 'src', 'main', 'assets', 'public', 'index.html');

const CSP = "default-src 'self' data: blob: filesystem:; " +
  "script-src 'self' 'unsafe-inline' 'unsafe-eval'; " +
  "style-src 'self' 'unsafe-inline'; " +
  "font-src 'self' data:; " +
  "img-src 'self' data: blob: content:; " +
  "media-src 'self' data: blob: content: file:; " +
  "connect-src 'self' data: blob:;";

function main() {
  if (!fs.existsSync(SOURCE_HTML)) throw new Error('Missing source-html/mobile.html');
  let out = fs.readFileSync(SOURCE_HTML, 'utf8');

  out = out.replace(
    /<meta\s+http-equiv=["']Content-Security-Policy["'][^>]*>/i,
    `<meta http-equiv="Content-Security-Policy" content="${CSP}">`
  );

  const presetDir = path.join(ROOT, 'build-resources', 'presets');
  const presets = [];
  for (let i = 0; i < 3; i++) {
    let picked = null;
    for (const ext of ['png', 'jpg', 'jpeg', 'webp']) {
      const p = path.join(presetDir, `preset-${i}.${ext}`);
      if (fs.existsSync(p)) { picked = p; break; }
    }
    if (!picked) break;
    const mime = picked.endsWith('.png') ? 'image/png' : picked.endsWith('.webp') ? 'image/webp' : 'image/jpeg';
    presets.push(`data:${mime};base64,${fs.readFileSync(picked).toString('base64')}`);
  }
  const injected = [];
  if (presets.length === 3) {
    injected.push(`window.ROO7_PRESET_IMAGES = ${JSON.stringify(presets)};`);
  }

  // The user-supplied icon replaces the old letter mark in the header and
  // splash. Its dark field is already removed in make-icons.ps1, so it sits
  // directly on the glass without a white square behind it.
  const markPath = path.join(ROOT, 'build-resources', 'roo7-mark.png');
  if (fs.existsSync(markPath)) {
    const mark = `data:image/png;base64,${fs.readFileSync(markPath).toString('base64')}`;
    injected.push(`window.ROO7_MARK_IMAGE = ${JSON.stringify(mark)};`);
  }
  if (injected.length) {
    out = out.replace('</head>', `<script>${injected.join('\n')}</script>\n</head>`);
  }

  // The Roo7 display wordmark uses the same offline Rock Salt face as the PC
  // build. Embed only that latin subset — not the whole font bundle — so the
  // WebView asset stays small and fully offline.
  const fontCssPath = path.join(ROOT, 'build-resources', 'offline-fonts.css');
  if (fs.existsSync(fontCssPath)) {
    const css = fs.readFileSync(fontCssPath, 'utf8');
    const faces = css.match(/@font-face\s*\{[^}]*\}/g) || [];
    const rockSalt = faces
      .filter((face) => face.includes("font-family: 'Rock Salt'") && face.includes('U+0000-00FF'))
      .join('\n');
    if (rockSalt && /font-family:\s*'Rock Salt'/.test(out)) {
      out = out.replace('</style>', rockSalt + '\n</style>');
    }
  }

  fs.mkdirSync(path.dirname(OUT_HTML), { recursive: true });
  fs.writeFileSync(OUT_HTML, out, 'utf8');
  console.log(`Built offline Android WebView asset: ${OUT_HTML} (${(out.length / 1024).toFixed(1)} KB)`);
}

main();
