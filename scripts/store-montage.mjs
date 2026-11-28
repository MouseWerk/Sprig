#!/usr/bin/env node
// Builds App Store marketing images from the real simulator screenshots:
// headline + subline on a calm sage background, the unedited screenshot in a rounded frame.
//   node scripts/store-montage.mjs <raw-dir> [out-dir]
// <raw-dir> holds iphone-6.9/*.png (1320×2868) and ipad-13/*.png (2064×2752).
// Output: store/en-US/screenshots/APP_IPHONE_67/*.png and …/APP_IPAD_PRO_3GEN_129/*.png
// Rendering uses Google Chrome headless.
import { mkdirSync, writeFileSync, existsSync } from 'node:fs';
import { execFileSync } from 'node:child_process';
import { join, dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { tmpdir } from 'node:os';

const root = join(dirname(fileURLToPath(import.meta.url)), '..');
const RAW = resolve(process.argv[2] || join(root, 'store-raw'));
const OUT = resolve(process.argv[3] || join(root, 'store/en-US/screenshots'));
const TMP = join(tmpdir(), 'sprig-montage');
const CHROME = '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome';
mkdirSync(TMP, { recursive: true });

const COPY = {
  home: ['Study a little.<br><em>Every day.</em>', 'Your queue, streak and daily goal at a glance.'],
  grove: ['Every deck is<br><em>a plant.</em>', 'Keep up and it blossoms. Let it slide and it rests.'],
  'study-question': ['Right before<br><em>you’d forget.</em>', 'Spaced repetition schedules every card for you.'],
  decks: ['Bring your<br><em>own cards.</em>', 'Import CSV or text, paste a list, or open a shared deck.'],
  focus: ['Focus that<br><em>grows.</em>', 'Ambient sound and a timer. Leave the app and the plant wilts.'],
  stats: ['See what<br><em>you know.</em>', 'Streaks, your recent activity and your toughest cards.'],
};

const DEVICES = [
  { dir: 'iphone-6.9', type: 'APP_IPHONE_67', W: 1320, H: 2868, shots: ['home', 'grove', 'study-question', 'decks', 'focus', 'stats'],
    head: 132, sub: 50, top: 150, shotTop: 640, radius: 70 },
  { dir: 'ipad-13', type: 'APP_IPAD_PRO_3GEN_129', W: 2064, H: 2752, shots: ['home', 'grove', 'decks', 'stats'],
    head: 150, sub: 58, top: 150, shotTop: 640, radius: 44 },
];

function page(d, file, [head, sub]) {
  const shotH = d.H - d.shotTop - 110;
  return `<!doctype html><html><head><meta charset="utf-8">
<link href="https://fonts.googleapis.com/css2?family=Bricolage+Grotesque:opsz,wght@12..96,800&family=Instrument+Sans:wght@500&display=swap" rel="stylesheet">
<style>
*{margin:0;padding:0;box-sizing:border-box}
html,body{width:${d.W}px;height:${d.H}px;overflow:hidden}
body{background:linear-gradient(170deg,#f3f6ef 0%,#e3ecdf 55%,#d5e3d2 100%);font-family:"Instrument Sans",-apple-system,sans-serif;color:#13261b;position:relative}
.blob{position:absolute;border-radius:50%;filter:blur(10px)}
.b1{width:${d.W * 0.9}px;height:${d.W * 0.9}px;left:${-d.W * 0.35}px;top:${d.H * 0.45}px;background:radial-gradient(circle,#bcd7b4 0%,transparent 70%)}
.b2{width:${d.W * 0.7}px;height:${d.W * 0.7}px;right:${-d.W * 0.25}px;top:${-d.W * 0.2}px;background:radial-gradient(circle,#fff6dc 0%,transparent 70%)}
.head{position:absolute;left:0;right:0;top:${d.top}px;text-align:center;padding:0 60px}
h1{font-family:"Bricolage Grotesque",sans-serif;font-weight:800;font-size:${d.head}px;line-height:.98;letter-spacing:-.035em}
h1 em{font-style:normal;color:#3d8b57}
p{margin-top:${d.sub * 0.6}px;font-size:${d.sub}px;color:#4c6354;line-height:1.3}
.shot{position:absolute;left:50%;top:${d.shotTop}px;height:${shotH}px;transform:translateX(-50%);border-radius:${d.radius}px;
  box-shadow:0 0 0 10px #13261b,0 0 0 12px #2c4334,0 60px 120px rgba(19,38,27,.35)}
</style></head><body>
<div class="blob b1"></div><div class="blob b2"></div>
<div class="head"><h1>${head}</h1><p>${sub}</p></div>
<img class="shot" src="file://${file}">
</body></html>`;
}

for (const d of DEVICES) {
  const outDir = join(OUT, d.type);
  mkdirSync(outDir, { recursive: true });
  d.shots.forEach((name, i) => {
    const src = [`${String(i + 1).padStart(2, '0')}-${name}.png`].map((f) => f);
    // raw files keep their own numbering; find by name
    const raw = ['01', '02', '03', '04', '05', '06', '07', '08', '09', '10']
      .map((n) => join(RAW, d.dir, `${n}-${name}.png`)).find(existsSync);
    if (!raw) throw new Error(`missing raw screenshot ${d.dir}/${name}`);
    const html = join(TMP, `${d.type}-${name}.html`);
    writeFileSync(html, page(d, raw, COPY[name]));
    const out = join(outDir, `${String(i + 1).padStart(2, '0')}-${name}.png`);
    execFileSync(CHROME, ['--headless=new', '--disable-gpu', '--hide-scrollbars', '--force-device-scale-factor=1',
      '--allow-file-access-from-files', `--user-data-dir=${join(TMP, 'chrome')}`, '--virtual-time-budget=4000',
      `--window-size=${d.W},${d.H}`, `--screenshot=${out}`, `file://${html}`], { stdio: 'ignore' });
    console.log(out.replace(root + '/', ''), src.length ? '' : '');
  });
}
