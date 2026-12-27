// V2 真实渲染截图 + 交互冒烟（playwright-core 无头 Chromium，390x844）
import { createRequire } from 'module';
import fs from 'fs';
import path from 'path';
const require = createRequire(import.meta.url);
const { chromium } = require('/tmp/pw/node_modules/playwright-core');
const PAGE = path.resolve('app/src/main/assets/index.html');
const OUT = process.argv[2] || 'design';
const day0 = new Date(2026, 11, 26, 17, 30, 0).getTime();
const pts2 = []; for (let i = 0; i < 40; i++) pts2.push({ la: 30.2741 + i * 0.0004 + Math.sin(i / 4) * 0.0007, ln: 120.1551 - 0.0006 + i * 0.0005 + Math.cos(i / 3) * 0.0008, t: i * 30, a: 5 });
const walk1 = { id: 'w1', start: day0, end: day0 + 1800000, dist: 2350, dur: 1680, wall: 1800, steps: 3300, sensor: true, kcal: 92, pace: 715, speed: 5.0,
  pts: pts2, splits: [700, 705, 710], h: 170, w: 60, sex: 'm', mood: '放松', note: '晚风很舒服，巷口那只橘猫在路灯下打滚，路过桂树的时候整条街都是香的。',
  photos: ['p1.jpg', 'p2.jpg', 'p3.jpg'],
  music: [{ t: '起风了', a: '买辣椒也用券', p: '网易云音乐', s: 210 }, { t: '晴天', a: '周杰伦', p: '网易云音乐', s: 190 }],
  wx: { t: 12, code: 3, text: '多云' }, place: '杭州市 · 拱墅区 · 莫干山路' };
const walk2 = { ...walk1, id: 'w2', start: day0 - 86400000, dist: 4000, dur: 3000, wall: 3100, steps: 5200, kcal: 160, pace: 750, speed: 4.8, mood: '', note: '', photos: [], music: [] };
const walk3 = { ...walk1, id: 'w3', start: day0 - 2 * 86400000, dist: 1000, dur: 600, wall: 700, steps: 1400, kcal: 40, pace: 600, speed: 6.0 };

const mock = (o) => `
  const store = {
    profile: ${JSON.stringify(o.profile || { h: 175, w: 68, s: 'm', set: true })},
    history: ${JSON.stringify(o.history || [])},
    perms: ${JSON.stringify(Object.assign({ fine: true, coarse: true, loc: true, activity: true, notif: true, media: true, sdk: 33 }, o.perms || {}))},
    curLoc: ${JSON.stringify(o.curLoc === undefined ? { la: 30.2741, ln: 120.1551 } : o.curLoc)},
    st: ${JSON.stringify(Object.assign({ active: false, paused: false, running: false, id: '', start: 0, dist: 0, dur: 0, wall: 0, steps: 0, sensor: false, kcal: 0, pace: 0, curPace: 0, speed: 0, pts: [], splits: [], photos: [], music: [], nowSong: null, wx: null, place: '', gpsOn: true, locOn: true, recoverable: false, mediaAccess: true }, o.state || {}))},
    env: ${JSON.stringify(o.env || { place: '杭州市 · 拱墅区 · 莫干山路', wx: { t: 12, code: 3, text: '多云' } })}
  };
  const J = (x) => JSON.stringify(x);
  const brief = () => { const { pts, splits, ...rest } = store.st; return rest; };
  window.Native = {
    state: () => J(store.st), stateBrief: () => J(brief()), path: () => J(store.st.pts || []),
    permissions: () => J(store.perms), profile: () => J(store.profile),
    saveProfile: (j) => { store.profile = JSON.parse(j); return J(store.profile); },
    history: () => J(store.history), detail: (id) => J(store.history.find(w => w.id === id) || {}),
    remove: (id) => { store.history = store.history.filter(w => w.id !== id); return J(store.history); },
    update: (id, p) => { const w = store.history.find(x => x.id === id); if (w) Object.assign(w, JSON.parse(p)); return J(w); },
    removePhoto: (id, name) => { const w = store.history.find(x => x.id === id); if (w) w.photos = (w.photos || []).filter(p => p !== name); return J(w); },
    start: () => { store.st = {...store.st, active: true, paused: false, id: 'w9', start: Date.now(), pts: [], photos: [], music: []}; return J(store.st); },
    pause: () => { store.st.paused = true; return J(brief()); },
    resume: () => { store.st.paused = false; return J(brief()); },
    stop: (save) => { store.st.active = false; return J({ state: store.st }); },
    recoverInfo: () => J({}), recoverContinue: () => J(store.st), recoverFinish: () => J({ state: store.st }),
    currentLocation: () => J(store.curLoc || {}),
    fetchEnv: (lat, lng) => { setTimeout(() => window.__onEnv && window.__onEnv(store.env), 10); },
    applyEnv: (j) => { const e = JSON.parse(j); if (e.wx) store.st.wx = e.wx; if (e.place) store.st.place = e.place; return J(store.st); },
    applyEnvToWalk: (id, j) => J({}), pickPhotos(){}, importPhotoUris(){}, request(){}, openLocationSettings(){}, openMediaAccessSettings(){},
    exportBackup(){}, pickBackupFile(){}, importBackupUri(){}, toast(){}
  };
  window.AndroidBridge = { setTheme(){} };
`;

const browser = await chromium.launch({ args: ['--no-sandbox'] });
const ctx = await browser.newContext({ viewport: { width: 390, height: 844 }, deviceScaleFactor: 2, locale: 'zh-CN' });
const errs = [];

// 让页面能请求到高德瓦片（直接联网）；给详情页照片一个本地假图
await ctx.route('https://walklog.local/photo/**', route => {
  const name = route.request().url().split('/').pop();
  const p = '/tmp/walk-shots/photos/' + name;
  if (fs.existsSync(p)) route.fulfill({ status: 200, contentType: 'image/jpeg', body: fs.readFileSync(p) });
  else route.fulfill({ status: 404, body: 'no' });
});
await ctx.route('https://walklog.local/index.html', route => route.fulfill({ status: 200, contentType: 'text/html; charset=utf-8', body: fs.readFileSync(PAGE, 'utf8') }));

async function shot(name, o, fn, prefs, waitMs){
  const page = await ctx.newPage();
  page.on('pageerror', e => errs.push(name + ': ' + e.message));
  page.on('console', m => { if (m.type() === 'error') errs.push(name + ': console ' + m.text()); });
  await page.addInitScript(mock(o) + (prefs ? `\ntry{localStorage.setItem('walklog.prefs.v1', ${JSON.stringify(JSON.stringify(prefs))});}catch(e){}` : ''));
  await page.goto('https://walklog.local/index.html');
  await page.waitForTimeout(200);
  if (fn) await fn(page);
  await page.waitForTimeout(waitMs || 1500);
  await page.screenshot({ path: path.join(OUT, name + '.png'), fullPage: true });
  await page.close();
}

const runState = { active: true, paused: false, running: true, start: day0, dist: 1234, dur: 742, wall: 800, steps: 1760, sensor: true, kcal: 48, pace: 601, curPace: 590, speed: 6.0,
  pts: pts2, splits: [], photos: ['p1.jpg'], music: [{ t: '起风了', a: '买辣椒也用券', p: '网易云音乐', s: 200 }],
  nowSong: { t: '起风了', a: '买辣椒也用券' }, wx: { t: 12, code: 3, text: '多云' }, place: '杭州市 · 拱墅区 · 莫干山路' };

await shot('shot-idle', { history: [walk1, walk2] });
await shot('shot-run', { state: runState }, null, null, 2200);
await shot('shot-paused', { state: { ...runState, paused: true } }, null, null, 1800);
await shot('shot-history', { history: [walk1, walk2, walk3] }, async p => { await p.click('#nav [data-tab="history"]'); });
await shot('shot-stats', { history: [walk1, walk2, walk3] }, async p => { await p.click('#nav [data-tab="stats"]'); });
await shot('shot-detail', { history: [walk1, walk2] }, async p => {
  await p.click('#nav [data-tab="history"]'); await p.waitForTimeout(80); await p.click('#viewHistory .rec');
}, null, 2200);
await shot('shot-profile', { profile: { h: 170, w: 60, s: 'm', set: false } }, async p => { await p.click('#nav [data-tab="profile"]'); });
await shot('shot-light', { history: [walk1] }, null, { theme: 'light' }, 1800);
await browser.close();
console.log(errs.length ? 'ERRORS:\n' + errs.join('\n') : 'NO PAGE ERRORS');
