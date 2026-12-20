// Renders the first-person weapon pictures into the app's assets.
//   npm install && node render.mjs            -> app/src/main/assets/weapons/
//   node render.mjs --preview <dir>           -> also writes preview PNGs over a sky
import http from 'node:http';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { createRequire } from 'node:module';

const require = createRequire(import.meta.url);
const { chromium } = require('playwright');

const here = path.dirname(fileURLToPath(import.meta.url));
const outDir = path.resolve(here, '../../app/src/main/assets/weapons');
const previewIdx = process.argv.indexOf('--preview');
const previewDir = previewIdx > 0 ? process.argv[previewIdx + 1] : null;

const types = { '.html': 'text/html', '.js': 'text/javascript', '.mjs': 'text/javascript' };
const server = http.createServer((req, res) => {
  const file = path.join(here, decodeURIComponent(new URL(req.url, 'http://x').pathname));
  if (!file.startsWith(here) || !fs.existsSync(file) || fs.statSync(file).isDirectory()) {
    res.writeHead(404); res.end(); return;
  }
  res.writeHead(200, { 'Content-Type': types[path.extname(file)] || 'application/octet-stream' });
  fs.createReadStream(file).pipe(res);
});
await new Promise((r) => server.listen(0, '127.0.0.1', r));
const url = `http://127.0.0.1:${server.address().port}/index.html`;

const browser = await chromium.launch({ args: ['--use-gl=angle', '--use-angle=swiftshader', '--enable-unsafe-swiftshader'] });
const page = await browser.newPage();
page.on('pageerror', (e) => console.error('page error:', e.message));
await page.goto(url);
await page.waitForFunction(() => window.ready === true);

fs.mkdirSync(outDir, { recursive: true });
const meta = {};
for (const name of ['rifle', 'pistol']) {
  // 16:9 design frame; the app anchors it to the bottom-right of the screen.
  const r = await page.evaluate(([n]) => window.renderWeapon(n, 1920, 1080, null, 'image/webp', 0.9), [name]);
  const buf = Buffer.from(r.data.split(',')[1], 'base64');
  fs.writeFileSync(path.join(outDir, `${name}.webp`), buf);
  meta[name] = { muzzle: r.muzzle.map((v) => Math.round(v * 10000) / 10000) };
  console.log(`${name}: ${(buf.length / 1024).toFixed(0)} KB, muzzle at`, meta[name].muzzle);
  if (previewDir) {
    const p = await page.evaluate(([n]) => window.renderWeapon(n, 960, 540, 0x9fb4c8, 'image/png'), [name]);
    fs.writeFileSync(path.join(previewDir, `${name}-preview.png`), Buffer.from(p.data.split(',')[1], 'base64'));
  }
}
fs.writeFileSync(path.join(outDir, 'weapons.json'), JSON.stringify(meta, null, 2) + '\n');
await browser.close();
server.close();
