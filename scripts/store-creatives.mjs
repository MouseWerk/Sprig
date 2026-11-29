#!/usr/bin/env node
// App Store "header" (3840×1646) and "search results" (3840×2560) creatives for Sprig,
// in the same sage/vine style as the screenshot panorama, built from real captures.
//   node scripts/store-creatives.mjs <raw-dir> <locale>
// <raw-dir>: home.png, grove.png, study.png, focus.png, stats.png, home-dark.png (1320×2868)
// Output: store/<locale>/creatives/header.png, search.png  (Google Chrome headless)
import { mkdirSync, writeFileSync, existsSync } from 'node:fs';
import { execFileSync } from 'node:child_process';
import { join, dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { tmpdir } from 'node:os';

const root = join(dirname(fileURLToPath(import.meta.url)), '..');
const RAW = resolve(process.argv[2]);
const LOCALE = process.argv[3] || 'en-US';
const TMP = join(tmpdir(), 'sprig-creatives');
const CHROME = '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome';
mkdirSync(TMP, { recursive: true });

const T = {
  'en-US': { head: ['Flashcards that', 'grow with you.'], sub: 'Spaced repetition, focus sessions and a quiet garden — all on your phone.', chips: ['No account', 'Offline', 'Free'] },
  'de-DE': { head: ['Karteikarten,', 'die mitwachsen.'], sub: 'Spaced Repetition, Fokus-Sitzungen und ein ruhiger Garten – alles auf deinem Handy.', chips: ['Kein Konto', 'Offline', 'Kostenlos'] },
}[LOCALE];

const img = (n) => {
  const p = join(RAW, `${n}.png`);
  if (!existsSync(p)) throw new Error(`missing ${p}`);
  return `file://${p}`;
};

function vine(W, H, y0) {
  const pts = [];
  for (let x = -100; x <= W + 100; x += 200) pts.push([x, y0 + Math.sin(x / 700) * H * 0.07 + Math.sin(x / 290) * H * 0.02]);
  let d = `M${pts[0][0]},${pts[0][1]}`;
  for (let i = 1; i < pts.length; i++) {
    const [x0, yA] = pts[i - 1], [x1, yB] = pts[i];
    d += ` C${x0 + 100},${yA} ${x1 - 100},${yB} ${x1},${yB}`;
  }
  return `<svg style="position:absolute;left:0;top:0" width="${W}" height="${H}"><path d="${d}" fill="none" stroke="#3d8b57" stroke-width="56" opacity=".14" stroke-linecap="round"/><path d="${d}" fill="none" stroke="#3d8b57" stroke-width="14" opacity=".6" stroke-linecap="round"/></svg>`;
}

// phones: [name, left, top, rotation, height]
function page(W, H, phones, textBox, vineY = 0.72) {
  const phoneHtml = phones.map(([n, l, t, r, h]) => {
    const w = h * 1320 / 2868;
    return `<div class="phone" style="left:${l}px;top:${t}px;width:${w}px;height:${h}px;transform:rotate(${r}deg)"><img src="${img(n)}"></div>`;
  }).join('');
  return `<!doctype html><html><head><meta charset="utf-8">
<link href="https://fonts.googleapis.com/css2?family=Bricolage+Grotesque:opsz,wght@12..96,800&family=Instrument+Sans:wght@500;600&display=swap" rel="stylesheet">
<style>*{margin:0;padding:0;box-sizing:border-box}html,body{width:${W}px;height:${H}px;overflow:hidden}
body{position:relative;font-family:"Instrument Sans",sans-serif;color:#13261b;background:linear-gradient(110deg,#f4f7ef 0%,#e4eedf 45%,#dcead6 100%)}
.glow{position:absolute;border-radius:50%;filter:blur(40px)}
.text{position:absolute;${textBox}}
.brand{display:flex;align-items:center;gap:${H * 0.018}px;font-family:"Bricolage Grotesque";font-weight:800;font-size:${Math.min(H * 0.05, 92)}px;margin-bottom:${H * 0.04}px}
.brand img{width:${Math.min(H * 0.08, 140)}px;height:${Math.min(H * 0.08, 140)}px;border-radius:${H * 0.019}px;box-shadow:0 8px 24px rgba(19,38,27,.18)}
h1{font-family:"Bricolage Grotesque";font-weight:800;font-size:${Math.min(H * 0.105, 178)}px;line-height:.98;letter-spacing:-.035em}
h1 em{font-style:normal;color:#3d8b57;display:block}
p{margin-top:${H * 0.03}px;font-size:${Math.min(H * 0.034, 64)}px;line-height:1.3;color:#4c6354;max-width:${W * 0.36}px}
.chips{display:flex;gap:${H * 0.012}px;margin-top:${H * 0.04}px}
.chips span{background:#fff;border-radius:999px;padding:${Math.min(H * 0.011, 20)}px ${Math.min(H * 0.022, 40)}px;font-weight:600;font-size:${Math.min(H * 0.024, 44)}px;color:#2c6b42;box-shadow:0 6px 20px rgba(19,38,27,.10)}
.phone{position:absolute;border-radius:${H * 0.05}px;background:#0f1a13;padding:${H * 0.009}px;transform-origin:50% 50%;box-shadow:0 0 0 3px #2c3b31 inset,0 ${H * 0.04}px ${H * 0.08}px rgba(19,38,27,.32)}
.phone img{width:100%;height:100%;border-radius:${H * 0.042}px;display:block}
</style></head><body>
<div class="glow" style="left:${W * 0.45}px;top:${H * 0.2}px;width:${H * 1.1}px;height:${H * 1.1}px;background:radial-gradient(circle,#cfe5c6,transparent 70%)"></div>
<div class="glow" style="left:${W * 0.05}px;top:${-H * 0.4}px;width:${H}px;height:${H}px;background:radial-gradient(circle,#fff4d6,transparent 70%)"></div>
${vine(W, H, H * vineY)}
<div class="text"><div class="brand"><img src="file://${join(root, 'assets/images/icon.png')}">Sprig</div>
<h1>${T.head[0]}<em>${T.head[1]}</em></h1><p>${T.sub}</p>
<div class="chips">${T.chips.map((c) => `<span>${c}</span>`).join('')}</div></div>
${phoneHtml}
</body></html>`;
}

function render(name, W, H, phones, textBox, vineY) {
  const outDir = join(root, 'store', LOCALE, 'creatives');
  mkdirSync(outDir, { recursive: true });
  const html = join(TMP, `${LOCALE}-${name}.html`);
  writeFileSync(html, page(W, H, phones, textBox, vineY));
  const out = join(outDir, `${name}.png`);
  execFileSync(CHROME, ['--headless=new', '--disable-gpu', '--hide-scrollbars', '--force-device-scale-factor=1',
    '--allow-file-access-from-files', `--user-data-dir=${join(TMP, 'chrome')}`, '--virtual-time-budget=5000',
    `--window-size=${W},${H}`, `--screenshot=${out}`, `file://${html}`], { stdio: 'ignore' });
  console.log(out.replace(root + '/', ''));
}

// Header 3840×1646: text left, a fan of four phones on the right half.
render('header', 3840, 1646, [
  ['stats', 1850, 330, -9, 1250],
  ['grove', 2280, 180, -3, 1350],
  ['home', 2720, 150, 3, 1380],
  ['home-dark', 3150, 300, 9, 1260],
], 'left:230px;top:300px;width:1500px');

// Search results 3840×2560: text left, three larger phones.
render('search', 3840, 2560, [
  ['grove', 1780, 560, -6, 1800],
  ['home', 2360, 360, 0, 1950],
  ['study', 2940, 560, 6, 1800],
], 'left:230px;top:760px;width:1450px', 0.93);
