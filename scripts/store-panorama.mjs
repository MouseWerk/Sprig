#!/usr/bin/env node
// App Store panorama for Sprig: five iPhone screenshots that read as one continuous
// image. A vine runs through every panel behind tilted phones; the last panel overlaps
// a light and a dark device. Renders the full panorama, then slices it into the five
// 1320 × 2868 images App Store Connect expects (APP_IPHONE_67).
//
//   node scripts/store-panorama.mjs <raw-dir> [locale]
// <raw-dir>: real simulator screenshots (1320 × 2868) named home.png, grove.png,
// study.png, focus.png, stats.png, home-dark.png
// Output: store/<locale>/screenshots/APP_IPHONE_67/0N-*.png and store/<locale>/panorama.png
// Rendering uses Google Chrome headless.
import { mkdirSync, writeFileSync, existsSync, rmSync } from 'node:fs';
import { execFileSync } from 'node:child_process';
import { join, dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { tmpdir } from 'node:os';

const root = join(dirname(fileURLToPath(import.meta.url)), '..');
const RAW = resolve(process.argv[2] || join(root, 'store-raw'));
const LOCALE = process.argv[3] || 'en-US';
const TMP = join(tmpdir(), 'sprig-panorama');
const CHROME = '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome';
mkdirSync(TMP, { recursive: true });

const PW = 1320, H = 2868, N = 5, W = PW * N;

const COPY = {
  'en-US': [
    ['Study a little.', 'Every day.', 'Your queue, streak and daily goal — one calm screen.'],
    ['Every deck', 'is a plant.', 'Keep up and it blossoms. Let it slide and it rests.'],
    ['Right before', 'you’d forget.', 'Spaced repetition schedules every card for you.'],
    ['Focus that', 'grows.', 'A timer and ambient sound. Leave the app and the plant wilts.'],
    ['Your data stays', 'on your phone.', 'No account, no tracking. Works offline. Light and dark.'],
  ],
  'de-DE': [
    ['Jeden Tag', 'ein bisschen.', 'Fällige Karten, Serie und Tagesziel – auf einem ruhigen Screen.'],
    ['Jedes Deck', 'ist eine Pflanze.', 'Lernst du dran, blüht sie. Lässt du nach, ruht sie.'],
    ['Kurz bevor', 'du’s vergisst.', 'Spaced Repetition plant jede Karte für dich ein.'],
    ['Fokus, der', 'wächst.', 'Timer und Ambient-Sounds. Verlässt du die App, welkt die Pflanze.'],
    ['Deine Daten bleiben', 'auf deinem Handy.', 'Kein Konto, kein Tracking, offline. Hell und dunkel.'],
  ],
}[LOCALE];
const CHIPS = LOCALE === 'de-DE' ? ['Kein Konto', 'Offline', 'Deutsch & Englisch'] : ['No account', 'Offline', 'English & German'];

// phone placement per panel: [image, center x within panel, top, rotation°, scale]
const PHONES = [
  [['home', 640, 900, -5, 0.72]],
  [['grove', 680, 860, 4, 0.72]],
  [['study', 640, 900, -3, 0.72]],
  [['focus', 670, 870, 5, 0.72]],
  [['stats', 330, 1180, -10, 0.56], ['home-dark', 850, 880, 6, 0.66]],
];

const img = (name) => {
  const p = join(RAW, `${name}.png`);
  if (!existsSync(p)) throw new Error(`missing ${p}`);
  return `file://${p}`;
};

function phone([name, cx, top, rot, scale], panel) {
  const w = PW * scale, h = H * scale;
  const left = panel * PW + cx - w / 2;
  return `<div class="phone" style="left:${left}px;top:${top}px;width:${w}px;height:${h}px;transform:rotate(${rot}deg)">
    <img src="${img(name)}"></div>`;
}

// vine: one smooth path across all five panels, with leaves along it
function vine() {
  const pts = [];
  for (let x = -100; x <= W + 100; x += 220) {
    const y = 1720 + Math.sin(x / 900) * 260 + Math.sin(x / 377) * 70;
    pts.push([x, y]);
  }
  let d = `M${pts[0][0]},${pts[0][1]}`;
  for (let i = 1; i < pts.length; i++) {
    const [x0, y0] = pts[i - 1], [x1, y1] = pts[i];
    d += ` C${x0 + 110},${y0} ${x1 - 110},${y1} ${x1},${y1}`;
  }
  const leaves = pts.filter((_, i) => i % 3 === 1).map(([x, y], i) => {
    const up = i % 2 === 0 ? -1 : 1;
    return `<path d="M${x},${y} q${70},${up * 150} ${210},${up * 190} q-${120},-${up * 20} -${210},-${up * 190}z" fill="url(#leaf)" opacity=".9"/>`;
  }).join('');
  return `<svg class="vine" width="${W}" height="${H}" viewBox="0 0 ${W} ${H}">
    <defs><linearGradient id="leaf" x1="0" y1="0" x2="1" y2="1"><stop offset="0" stop-color="#8cc79a"/><stop offset="1" stop-color="#3d8b57"/></linearGradient></defs>
    <path d="${d}" fill="none" stroke="#3d8b57" stroke-width="60" stroke-linecap="round" opacity=".16"/>
    <path d="${d}" fill="none" stroke="#3d8b57" stroke-width="16" stroke-linecap="round" opacity=".7"/>
    ${leaves}</svg>`;
}

const html = `<!doctype html><html><head><meta charset="utf-8">
<link href="https://fonts.googleapis.com/css2?family=Bricolage+Grotesque:opsz,wght@12..96,800&family=Instrument+Sans:wght@500;600&display=swap" rel="stylesheet">
<style>
*{margin:0;padding:0;box-sizing:border-box}
html,body{width:${W}px;height:${H}px;overflow:hidden}
body{position:relative;font-family:"Instrument Sans",-apple-system,sans-serif;color:#13261b;
  background:linear-gradient(100deg,#f4f7ef 0%,#e6efe1 30%,#eef3e8 55%,#dfeadb 80%,#e9f0e4 100%)}
.glow{position:absolute;border-radius:50%;filter:blur(40px)}
.vine{position:absolute;left:0;top:0}
.panel{position:absolute;top:0;width:${PW}px;height:${H}px}
.head{position:absolute;left:70px;right:70px;top:230px;text-align:center}
h1{font-family:"Bricolage Grotesque",sans-serif;font-weight:800;font-size:128px;line-height:.98;letter-spacing:-.035em}
h1 em{font-style:normal;color:#3d8b57;display:block}
p{margin:34px auto 0;max-width:1040px;font-size:50px;line-height:1.28;color:#4c6354}
.brand{position:absolute;left:84px;top:84px;display:flex;align-items:center;gap:22px;font-family:"Bricolage Grotesque";font-weight:800;font-size:58px;color:#13261b}
.brand img{width:92px;height:92px;border-radius:22px;box-shadow:0 8px 24px rgba(19,38,27,.18)}
.chips{position:absolute;left:0;right:0;top:770px;display:flex;justify-content:center;gap:22px}
.chips span{background:#fff;border-radius:999px;padding:16px 30px;font-weight:600;font-size:38px;color:#2c6b42;box-shadow:0 6px 20px rgba(19,38,27,.10)}
.phone{position:absolute;border-radius:110px;background:#0f1a13;padding:22px;transform-origin:50% 0;
  box-shadow:0 0 0 4px #2c3b31 inset,0 80px 140px rgba(19,38,27,.32),0 20px 40px rgba(19,38,27,.18)}
.phone img{width:100%;height:100%;border-radius:90px;display:block}
</style></head><body>
<div class="glow" style="left:${PW * 0.6}px;top:${H * 0.55}px;width:1600px;height:1600px;background:radial-gradient(circle,#cfe5c6,transparent 70%)"></div>
<div class="glow" style="left:${PW * 2.4}px;top:-400px;width:1500px;height:1500px;background:radial-gradient(circle,#fff4d6,transparent 70%)"></div>
<div class="glow" style="left:${PW * 3.7}px;top:${H * 0.5}px;width:1700px;height:1700px;background:radial-gradient(circle,#cfe5c6,transparent 70%)"></div>
${vine()}
${COPY.map(([a, b, c], i) => `<div class="panel" style="left:${i * PW}px">
  ${i === 0 ? `<div class="brand"><img src="file://${join(root, 'assets/images/icon.png')}">Sprig</div>` : ''}
  <div class="head"><h1>${a}<em>${b}</em></h1><p>${c}</p></div>
  ${i === N - 1 ? `<div class="chips">${CHIPS.map((x) => `<span>${x}</span>`).join('')}</div>` : ''}
</div>`).join('')}
${PHONES.map((list, i) => list.map((ph) => phone(ph, i)).join('')).join('')}
</body></html>`;

const outDir = join(root, 'store', LOCALE, 'screenshots', 'APP_IPHONE_67');
rmSync(outDir, { recursive: true, force: true });
mkdirSync(outDir, { recursive: true });
const page = join(TMP, `panorama-${LOCALE}.html`);
writeFileSync(page, html);
const pano = join(root, 'store', LOCALE, 'panorama.png');
execFileSync(CHROME, ['--headless=new', '--disable-gpu', '--hide-scrollbars', '--force-device-scale-factor=1',
  '--allow-file-access-from-files', `--user-data-dir=${join(TMP, 'chrome')}`, '--virtual-time-budget=5000',
  `--window-size=${W},${H}`, `--screenshot=${pano}`, `file://${page}`], { stdio: 'ignore' });
const names = ['home', 'grove', 'study', 'focus', 'private'];
for (let i = 0; i < N; i++) {
  const out = join(outDir, `0${i + 1}-${names[i]}.png`);
  execFileSync('sips', ['--cropToHeightWidth', String(H), String(PW), '--cropOffset', '0', String(i * PW), pano, '--out', out], { stdio: 'ignore' });
  console.log(out.replace(root + '/', ''));
}
console.log(pano.replace(root + '/', ''));
