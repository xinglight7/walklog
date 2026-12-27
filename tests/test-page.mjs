/* 散步记 V2 页面逻辑测试（jsdom + 模拟 Native bridge）
 * 运行：node tests/test-page.mjs
 */
import fs from 'fs';
import { createRequire } from 'module';
const require = createRequire(import.meta.url);
let JSDOM;
for (const p of ['jsdom', process.env.JSDOM_PATH, process.env.JSDOM_PATH ? '' : '/tmp/node_modules/jsdom'].filter(Boolean)) {
  try { JSDOM = require(p).JSDOM; break; } catch (e) {}
}
if (!JSDOM) { console.error('找不到 jsdom；请设置 JSDOM_PATH'); process.exit(2); }

const PAGE = new URL('../app/src/main/assets/index.html', import.meta.url).pathname;
const html = fs.readFileSync(PAGE, 'utf8');

let fails = 0, passes = 0;
const ok = (n, c, e) => { if (c) { passes++; console.log('PASS', n); } else { fails++; console.log('FAIL', n, e === undefined ? '' : JSON.stringify(e).slice(0, 400)); } };

const day0 = new Date(2026, 11, 26, 17, 30, 0).getTime();
const sleep = (ms) => new Promise(r => setTimeout(r, ms));
const click = (el) => {
  if (!el) throw new Error('click: 目标元素不存在');
  const w = el.ownerDocument.defaultView;
  el.dispatchEvent(new w.MouseEvent('click', { bubbles: true }));
};

const walk1 = { id: 'w1', start: day0, end: day0 + 1800000, dist: 2350, dur: 1680, wall: 1800, steps: 3300, sensor: true, kcal: 92, pace: 715, speed: 5.0,
  pts: [{ la: 30.0, ln: 120.0, t: 0, a: 5 }, { la: 30.001, ln: 120.001, t: 60, a: 5 }, { la: 30.002, ln: 120.0, t: 120, a: 5 }],
  splits: [700, 705, 710], h: 170, w: 60, sex: 'm', photos: [], music: [], mood: '', note: '' };

/* 与原生 Tracker/Store 等价的模拟 */
function makeNative(opts = {}) {
  const now = opts.now || day0;
  const store = {
    profile: opts.profile || { h: 175, w: 68, s: 'm', set: true },
    history: (opts.history || []).map(w => JSON.parse(JSON.stringify(w))),
    perms: Object.assign({ fine: true, coarse: true, loc: true, activity: true, notif: true, media: false, sdk: 33 }, opts.perms || {}),
    curLoc: opts.curLoc === undefined ? { la: 30.2741, ln: 120.1551 } : opts.curLoc,
    activePhotoTargets: [],
    st: Object.assign({
      active: false, paused: false, running: false, id: '', start: 0, dist: 0, dur: 0, wall: 0, steps: 0, sensor: false,
      kcal: 0, pace: 0, curPace: 0, speed: 0, pts: [], splits: [], photos: [], music: [], nowSong: null, wx: null, place: '',
      gpsOn: true, locOn: true, recoverable: !!opts.recover, mediaAccess: false,
    }, opts.state || {}),
    recover: opts.recover || null,
  };
  const calls = { start: 0, stop: [], pause: 0, resume: 0, request: [], openLocationSettings: 0, openMediaAccessSettings: 0, toast: [],
    saveProfile: [], recoverContinue: 0, recoverFinish: [], remove: [], update: [], fetchEnv: [], applyEnv: [], applyEnvToWalk: [],
    pickPhotos: [], removePhoto: [], exportBackup: 0, pickBackupFile: 0, importBackupUri: [], importPhotoUris: [] };
  const J = (o) => JSON.stringify(o);
  const brief = () => { const { pts, splits, ...rest } = store.st; return rest; };
  const N = {
    state: () => J(store.st),
    stateBrief: () => J(brief()),
    path: () => J(store.st.pts || []),
    permissions: () => J(store.perms),
    profile: () => J(store.profile),
    saveProfile(j) { calls.saveProfile.push(JSON.parse(j)); store.profile = { ...JSON.parse(j) }; return J(store.profile); },
    history: () => J(store.history),
    detail: (id) => J(store.history.find(w => w.id === id) || {}),
    remove(id) { calls.remove.push(id); store.history = store.history.filter(w => w.id !== id); return J(store.history); },
    update(id, patch) {
      calls.update.push([id, JSON.parse(patch)]);
      const w = store.history.find(x => x.id === id);
      if (w) Object.assign(w, JSON.parse(patch));
      return J(w || {});
    },
    removePhoto(id, name) {
      calls.removePhoto.push([id, name]);
      const w = store.history.find(x => x.id === id);
      if (w) w.photos = (w.photos || []).filter(p => p !== name);
      return J(w || {});
    },
    importPhotoUris(urisJson, target) { calls.importPhotoUris.push([JSON.parse(urisJson), target]); },
    pickPhotos(target) { calls.pickPhotos.push(target); },
    currentLocation: () => J(store.curLoc || {}),
    fetchEnv(lat, lng) { calls.fetchEnv.push([lat, lng]); },
    applyEnv(envJson) { const e = JSON.parse(envJson); calls.applyEnv.push(e); if (e.wx) store.st.wx = e.wx; if (e.place) store.st.place = e.place; return J(store.st); },
    applyEnvToWalk(id, envJson) { calls.applyEnvToWalk.push([id, JSON.parse(envJson)]); const w = store.history.find(x => x.id === id); if (w) { const e = JSON.parse(envJson); if (e.wx) w.wx = e.wx; if (e.place) w.place = e.place; } return J(w || {}); },
    start(j) {
      calls.start++;
      const p = JSON.parse(j);
      store.profile = { ...p };
      store.st = { active: true, paused: false, running: true, id: 'w' + now, start: now, dist: 0, dur: 0, wall: 0, steps: 0,
        sensor: true, kcal: 0, pace: 0, curPace: 0, speed: 0, pts: [], splits: [], photos: [], music: [], nowSong: null, wx: null, place: '',
        gpsOn: true, locOn: true, recoverable: false, mediaAccess: store.perms.media };
      return J(store.st);
    },
    pause() { calls.pause++; store.st.paused = true; return J(brief()); },
    resume() { calls.resume++; store.st.paused = false; return J(brief()); },
    stop(save) {
      calls.stop.push(save);
      let rec = null;
      if (store.st.active) {
        rec = { id: store.st.id || ('w' + now), start: store.st.start || now, end: now + 1000,
          dist: store.st.dist, dur: store.st.dur, wall: store.st.wall || store.st.dur, steps: store.st.steps,
          sensor: store.st.sensor, kcal: store.st.kcal, pace: store.st.pace, speed: store.st.speed, pts: store.st.pts, splits: store.st.splits,
          photos: store.st.photos || [], music: store.st.music || [], mood: '', note: '', wx: store.st.wx, place: store.st.place,
          h: store.profile.h, w: store.profile.w, sex: store.profile.s };
        if (save) store.history.unshift(rec);
      }
      store.st = { active: false, paused: false, running: false, id: '', start: 0, dist: 0, dur: 0, wall: 0, steps: 0, sensor: false,
        kcal: 0, pace: 0, curPace: 0, speed: 0, pts: [], splits: [], photos: [], music: [], nowSong: null, wx: null, place: '',
        gpsOn: true, locOn: true, recoverable: false, mediaAccess: store.perms.media };
      return J({ record: rec, state: store.st });
    },
    recoverInfo() { return J(store.recover ? { start: store.recover.start, dist: store.recover.dist, steps: store.recover.steps, pts: store.recover.pts.length } : {}); },
    recoverContinue() {
      calls.recoverContinue++;
      if (store.recover) {
        store.st = { active: true, paused: false, running: true, id: 'w' + store.recover.start, start: store.recover.start, dist: store.recover.dist,
          dur: 300, wall: 300, steps: store.recover.steps, sensor: true, kcal: 20, pace: 700, curPace: 0, speed: 5, pts: store.recover.pts, splits: [],
          photos: [], music: [], nowSong: null, wx: null, place: '', gpsOn: true, locOn: true, recoverable: false };
        store.recover = null;
      }
      return J(store.st);
    },
    recoverFinish(save) {
      calls.recoverFinish.push(save);
      let rec = null;
      if (store.recover) {
        rec = { id: 'w' + store.recover.start, start: store.recover.start, end: store.recover.start + 600000, dist: store.recover.dist,
          dur: 300, wall: 600, steps: store.recover.steps, sensor: true, kcal: 20, pace: 700, speed: 5, pts: store.recover.pts, splits: [],
          photos: [], music: [], mood: '', note: '', h: 170, w: 60, sex: 'm' };
        if (save) store.history.unshift(rec);
        store.recover = null;
      }
      store.st.recoverable = false;
      return J({ record: rec, state: store.st });
    },
    request(which) { calls.request.push(which); if (opts.autoGrant) { if (which === 'loc') store.perms.loc = store.perms.fine = true; if (which === 'activity') store.perms.activity = true; if (which === 'notif') store.perms.notif = true; } },
    openLocationSettings() { calls.openLocationSettings++; },
    openMediaAccessSettings() { calls.openMediaAccessSettings++; },
    exportBackup() { calls.exportBackup++; },
    pickBackupFile() { calls.pickBackupFile++; },
    importBackupUri(u) { calls.importBackupUri.push(u); },
    toast(m) { calls.toast.push(m); },
  };
  return { N, st: store.st, store, calls };
}

function mk(opts = {}, prefs = null) {
  const { N, st, store, calls } = makeNative(opts);
  const dom = new JSDOM(html, {
    runScripts: 'dangerously', url: 'https://walklog.local/index.html', pretendToBeVisual: true,
    beforeParse(w) {
      w.Native = N;
      w.AndroidBridge = { setTheme(t) { w.__theme = t; } };
      // 页面里的「今天 / 昨天」「本周 / 上月」都按真实时钟算：把页面的时钟固定成 day0，
      // 否则测试夹具写死的 2026-12-26 会随着日期推移变成「昨天 / 上周」，断言就失去意义。
      const RealDate = w.Date;
      class FixedDate extends RealDate {
        constructor(...a) { if (a.length === 0) super(day0); else super(...a); }
        static now() { return day0; }
      }
      w.Date = FixedDate;
      if (prefs) w.localStorage.setItem('walklog.prefs.v1', JSON.stringify(prefs));
      w.HTMLCanvasElement.prototype.getContext = function () {
        return new Proxy({}, {
          get: (_, k) => (k === 'measureText' ? () => ({ width: 30 }) : (() => {})),
          set: () => true,
        });
      };
      w.HTMLCanvasElement.prototype.getBoundingClientRect = function () { return { left: 0, top: 0, width: 340, height: 236, right: 340, bottom: 236 }; };
      // 禁止真的发图片请求
      class FakeImage {
        set src(v) { this.__src = v; this.width = 256; this.height = 256; }
        get src() { return this.__src; }
      }
      w.Image = FakeImage;
    },
  });
  const w = dom.window, d = w.document;
  const $ = (s) => d.querySelector(s);
  return { dom, w, d, $, calls, store, st, api: w.__walk, click };
}

/* ============ 1. 初始状态 ============ */
{
  const t = mk({ history: [walk1] });
  await sleep(30);
  ok('初始：停在首页待机', !t.$('#idleBlock').hidden && t.$('#runBlock').hidden);
  ok('初始：开始按钮', t.$('#btnStart').textContent === '开始散步');
  ok('初始：权限小药丸', t.$('#permLine').textContent.includes('定位已允许') && t.$('#permLine').textContent.includes('计步器可用'), t.$('#permLine').textContent);
  ok('初始：最近一次 2.35 公里', t.$('#lastKm').textContent === '2.35', t.$('#lastKm').textContent);
  ok('初始：最近一次摘要带「约 92 千卡」', t.$('#lastNums').textContent.includes('约 92 千卡'), t.$('#lastNums').textContent);
  ok('初始：向原生要了当前位置并请求环境', t.calls.fetchEnv.length >= 1 && Math.abs(t.calls.fetchEnv[0][0] - 30.2741) < 1e-6, t.calls.fetchEnv);
  ok('初始：附近文字在等结果', t.$('#nearbyText').textContent.includes('附近位置') || t.$('#nearbyText').textContent.includes('查'), t.$('#nearbyText').textContent);
}

/* ============ 2. 附近位置 / 天气回调 ============ */
{
  const t = mk();
  await sleep(30);
  const n0 = t.calls.fetchEnv.length;
  t.w.__onEnv({ place: '杭州市 · 拱墅区 · 莫干山路', wx: { t: 12.5, code: 3, text: '多云' } });
  await sleep(10);
  ok('附近回调：显示 地名 · 天气 温度', t.$('#nearbyText').textContent === '杭州市 · 拱墅区 · 莫干山路 · 多云 12.5°C', t.$('#nearbyText').textContent);
  ok('附近结果写进缓存，不再重复请求', t.calls.fetchEnv.length === n0, t.calls.fetchEnv.length);
  // 位置变了（缓存对不上）→ 会重新请求
  t.store.curLoc = { la: 31.2304, ln: 121.4737 };
  t.api.refreshAll();
  ok('位置换了：重新请求环境', t.calls.fetchEnv.length === n0 + 1 && Math.abs(t.calls.fetchEnv[t.calls.fetchEnv.length - 1][0] - 31.2304) < 1e-6, t.calls.fetchEnv);
}

/* ============ 3. 权限提示 ============ */
{
  const t = mk({ perms: { fine: false, coarse: false, loc: false, activity: false, notif: false },
    profile: { h: 170, w: 60, s: 'm', set: false }, curLoc: null });
  await sleep(30);
  const txt = t.$('#idleCallouts').textContent;
  ok('没定位权限：提示 + 允许按钮', txt.includes('还没允许定位权限'));
  ok('没通知权限：提示允许通知', txt.includes('通知栏'));
  ok('没填身高体重：提示去填写', txt.includes('还没填身高体重'));
  ok('没定位权限时附近提示「允许定位后可以看到附近位置」', t.$('#nearbyText').textContent.includes('允许定位'), t.$('#nearbyText').textContent);
  const btns = [...t.d.querySelectorAll('#idleCallouts button')];
  t.click(btns.find(b => b.textContent === '允许定位权限'));
  ok('点允许定位权限 → Native.request("loc")', t.calls.request.join(',') === 'loc');
  t.click(btns.find(b => b.textContent === '去填写'));
  ok('点去填写 → 切到我的页', t.api.tab === 'profile' && !t.$('#viewProfile').hidden);
}

/* ============ 4. 定位服务没开 ============ */
{
  const t = mk({ state: { locOn: false }, curLoc: null });
  await sleep(30);
  ok('定位服务没开：有提示', t.$('#idleCallouts').textContent.includes('定位服务没开'));
  click([...t.d.querySelectorAll('#idleCallouts button')].find(b => b.textContent === '去打开定位'));
  ok('点去打开定位 → Native.openLocationSettings', t.calls.openLocationSettings === 1);
}

/* ============ 5. 开始散步 ============ */
{
  const t = mk();
  await sleep(30);
  click(t.$('#btnStart'));
  await sleep(20);
  ok('开始：调用 Native.start 并带身体档案', t.calls.start === 1 && t.store.profile.h === 175 && t.store.profile.w === 68, t.store.profile);
  ok('开始：切到进行中视图', t.$('#idleBlock').hidden && !t.$('#runBlock').hidden);
  ok('开始：显示开始时间', t.$('#runStart').textContent.includes('今天 17:30'), t.$('#runStart').textContent);
  ok('开始：初始数值为 0', t.$('#rTime').textContent === '00:00' && t.$('#rDist').textContent === '0.00' && t.$('#rSteps').textContent === '0' && t.$('#rPace').textContent === '—');
  ok('开始：有暂停按钮和结束按钮', t.$('#btnPause').textContent === '暂停' && t.$('#btnStop').textContent === '结束并保存');
}

/* ============ 6. 逐秒计时：poll 半秒一次，dur 每 +1 秒页面就跟着变 ============ */
{
  const t = mk({ state: { active: true, paused: false, running: true, id: 'w1', start: day0, dist: 100, dur: 0, wall: 0, steps: 10, sensor: true, kcal: 1, pace: 0, curPace: 0, speed: 4, pts: [{ la: 30, ln: 120, t: 0, a: 5 }], splits: [] } });
  await sleep(30);
  ok('逐秒：页面显示 00:00', t.$('#rTime').textContent === '00:00');
  let seen = [];
  for (let s = 1; s <= 5; s++) {
    t.store.st.dur = s; t.store.st.wall = s;
    await sleep(520);   // 等轮询（500ms 一次）
    seen.push(t.$('#rTime').textContent);
  }
  ok('逐秒：1..5 秒页面依次变成 00:01 00:02 00:03 00:04 00:05', JSON.stringify(seen) === JSON.stringify(['00:01', '00:02', '00:03', '00:04', '00:05']), seen);
  // 分钟进位
  t.store.st.dur = 61; await sleep(520);
  ok('逐秒：61 秒显示 01:01', t.$('#rTime').textContent === '01:01', t.$('#rTime').textContent);
  t.store.st.dur = 3661; await sleep(520);
  ok('逐秒：3661 秒显示 1:01:01', t.$('#rTime').textContent === '1:01:01', t.$('#rTime').textContent);
  // 显示「总共 wall 时间」
  t.store.st.dur = 60; t.store.st.wall = 75; await sleep(520);
  ok('显示「总共 01:15」', t.$('#rWall').textContent.includes('总共 01:15'), t.$('#rWall').textContent);
}

/* ============ 7. 进行中数据、天气、地点、在听的歌 ============ */
{
  const t = mk({ state: { active: true, paused: false, running: true, id: 'w1', start: day0, dist: 1234, dur: 742, wall: 800, steps: 1760, sensor: true, kcal: 48, pace: 601, curPace: 590, speed: 6.0,
    pts: [{ la: 30.0, ln: 120.0, t: 0, a: 5 }, { la: 30.005, ln: 120.002, t: 300, a: 5 }], splits: [] } });
  await sleep(30);
  ok('进行中：时间 12:22', t.$('#rTime').textContent === '12:22', t.$('#rTime').textContent);
  ok('进行中：距离 1.23', t.$('#rDist').textContent === '1.23', t.$('#rDist').textContent);
  ok('进行中：步数 1760', t.$('#rSteps').textContent === '1760');
  ok('进行中：平均配速 10\'01"', t.$('#rPace').textContent === '10\'01"', t.$('#rPace').textContent);
  ok('进行中：平均速度 6.0', t.$('#rSpeed').textContent === '6.0', t.$('#rSpeed').textContent);
  ok('进行中：热量 48 标「估算」', t.$('#rKcal').textContent === '48' && t.$('#rKcal').parentNode.textContent.includes('估算'));
  ok('进行中：当前配速 9\'50"', t.$('#rCurPace').textContent === '9\'50"', t.$('#rCurPace').textContent);
  ok('进行中：地图说明显示当前配速', t.$('#rMapNote').textContent === '当前配速 9\'50"/公里', t.$('#rMapNote').textContent);

  // 天气 / 地点 / 在听的歌
  t.store.st.wx = { t: 12, code: 3, text: '多云' }; t.store.st.place = '杭州市 · 拱墅区';
  t.store.st.nowSong = { t: '起风了', a: '买辣椒也用券' };
  t.api.poll(); await sleep(20);
  ok('进行中：地图下显示天气和地名', t.$('#runMapInfo').textContent.includes('多云 12°C') && t.$('#runMapInfo').textContent.includes('杭州市'), t.$('#runMapInfo').textContent);
  ok('进行中：显示正在听的歌', !t.$('#rNowSong').hidden && t.$('#rNowSong').textContent.includes('起风了') && t.$('#rNowSong').textContent.includes('买辣椒也用券'), t.$('#rNowSong').textContent);

  // 数据更新 → 页面跟着变
  t.store.st.dist = 2500; t.store.st.dur = 900; t.store.st.steps = 3100; t.store.st.kcal = 77; t.store.st.pace = 360; t.store.st.curPace = 0; t.store.st.speed = 10;
  t.api.poll(); await sleep(20);
  ok('轮询后：数值更新（2.50 km / 15:00 / 3100 步 / 6\'00" / 77 千卡 / 10.0 km/h）',
    t.$('#rDist').textContent === '2.50' && t.$('#rTime').textContent === '15:00' && t.$('#rSteps').textContent === '3100' && t.$('#rPace').textContent === '6\'00"' && t.$('#rKcal').textContent === '77' && t.$('#rSpeed').textContent === '10.0',
    [t.$('#rDist').textContent, t.$('#rTime').textContent, t.$('#rSteps').textContent, t.$('#rPace').textContent, t.$('#rKcal').textContent, t.$('#rSpeed').textContent]);
}

/* ============ 8. 暂停 / 继续 ============ */
{
  const t = mk({ state: { active: true, paused: false, running: true, id: 'w1', start: day0, dist: 500, dur: 300, wall: 300, steps: 700, sensor: true, kcal: 20, pace: 600, curPace: 0, speed: 6, pts: [{ la: 30, ln: 120, t: 0, a: 5 }], splits: [] } });
  await sleep(30);
  ok('暂停前：按钮是「暂停」，状态「散步中」', t.$('#btnPause').textContent === '暂停' && t.$('#runState').textContent === '散步中');
  click(t.$('#btnPause')); await sleep(20);
  ok('点暂停：调用 Native.pause', t.calls.pause === 1);
  ok('点暂停后：状态「已暂停」、按钮变「继续」、卡片加 paused 样式',
    t.$('#runState').textContent === '已暂停' && t.$('#btnPause').textContent === '继续' && t.$('#runCard').classList.contains('paused'));
  ok('暂停中有提示条', t.$('#runCallouts').textContent.includes('已暂停'), t.$('#runCallouts').textContent);
  // 暂停期间时间不走
  t.store.st.dur = 300; await sleep(520);
  ok('暂停期间计时不走（仍是 05:00）', t.$('#rTime').textContent === '05:00', t.$('#rTime').textContent);
  ok('暂停期间大数字文案提示「已暂停，时间不走」', t.$('#rWall').textContent.includes('已暂停，时间不走'), t.$('#rWall').textContent);
  // 通知栏/外部点了继续 → 轮询发现 paused 变了也重绘
  t.store.st.paused = true;
  t.store.st.paused = false; t.store.st.dur = 305;
  await sleep(520);
  ok('外部继续后：轮询同步回「散步中」', t.$('#runState').textContent === '散步中' && t.$('#btnPause').textContent === '暂停', t.$('#runState').textContent);
  click(t.$('#btnPause')); await sleep(10);   // 再暂停（当前 false → pause）
  ok('再次点暂停：pause 调用了 2 次', t.calls.pause === 2, t.calls.pause);
  click(t.$('#btnPause')); await sleep(20);   // 现在 paused → 继续
  ok('点继续：调用 Native.resume', t.calls.resume === 1, t.calls.resume);
  ok('继续后：按钮回到「暂停」、状态「散步中」', t.$('#btnPause').textContent === '暂停' && t.$('#runState').textContent === '散步中');
}

/* ============ 9. 结束并保存 → 详情 → 返回 ============ */
{
  const t = mk({ state: { active: true, paused: false, running: true, id: 'w1', start: day0, dist: 1500, dur: 1000, wall: 1100, steps: 2100, sensor: true, kcal: 60, pace: 666, curPace: 0, speed: 5.4, pts: walk1.pts, splits: [] } });
  await sleep(30);
  click(t.$('#btnStop')); await sleep(20);
  ok('结束：Native.stop(true)', t.calls.stop.join(',') === 'true');
  ok('结束：toast 提示保存结果', t.calls.toast.some(m => m.includes('已保存') && m.includes('1.50 公里')), t.calls.toast);
  ok('结束：进入详情页并隐藏底栏', !!t.api.detailId && t.$('#nav').hidden);
  ok('结束：详情页显示 1.50 公里 和 平均速度 5.4', t.$('#viewDetail').textContent.includes('1.50') && t.$('#viewDetail').textContent.includes('5.4'), t.$('#viewDetail').textContent.slice(0, 200));
  click(t.$('#btnBack')); await sleep(20);
  ok('详情返回：回到记录页', !t.$('#viewHistory').hidden && t.$('#viewDetail').hidden);
  ok('记录页：有刚保存的 1 条记录', t.$('#viewHistory').textContent.includes('1 次'));
}

/* ============ 10. 放弃这次 ============ */
{
  const t = mk({ state: { active: true, start: day0, dist: 500, dur: 400 } });
  await sleep(30);
  click(t.$('#btnDiscard'));
  ok('放弃：先弹确认', !t.$('#modal').hidden && t.$('#mTitle').textContent === '放弃这次散步？');
  click([...t.d.querySelectorAll('#mRow button')].find(b => b.textContent === '继续走'));
  ok('放弃：点「继续走」 → 数据还在', t.$('#modal').hidden && t.calls.stop.length === 0 && t.api.st.active);
  click(t.$('#btnDiscard'));
  click([...t.d.querySelectorAll('#mRow button')].find(b => b.textContent === '放弃')); await sleep(20);
  ok('放弃：调用 stop(false) 并回到待机', t.calls.stop.join(',') === 'false' && !t.$('#idleBlock').hidden, t.calls.stop);
  ok('放弃：没有生成记录', t.store.history.length === 0);
}

/* ============ 11. 记录列表 ============ */
{
  const w2 = { ...walk1, id: 'w2', start: day0 - 86400000, dist: 4000, dur: 3000, steps: 5200, kcal: 160, pace: 750, mood: '开心', note: '路边的桂花开了，很香很香很香很香很香很香很香很香很香很香很香很香很香很香很香很香很香很香很香' };
  const t = mk({ history: [] });
  await sleep(30);
  click(t.d.querySelector('#nav [data-tab="history"]')); await sleep(10);
  ok('记录页空态', t.$('#viewHistory').textContent.includes('还没有散步记录'));

  const t2 = mk({ history: [walk1, w2] });
  await sleep(30);
  click(t2.d.querySelector('#nav [data-tab="history"]')); await sleep(10);
  const txt = t2.$('#viewHistory').textContent;
  ok('记录页：汇总累计 6.35 公里 / 2 次 / 8,500 步 / 252 千卡（估算）', txt.includes('6.35') && txt.includes('2 次') && txt.includes('8,500') && txt.includes('252'), txt.slice(0, 300));
  ok('记录页：昨天那条显示心情标签「开心」', txt.includes('开心'));
  ok('记录页：有日记的卡片显示摘要（截断 + 省略号）', txt.includes('路边的桂花开了') && txt.includes('…'), txt.slice(0, 500));
  const recs = t2.d.querySelectorAll('#viewHistory .rec');
  ok('记录页：2 条卡片', recs.length === 2);
  click(recs[0]); await sleep(10);
  const d = t2.$('#viewDetail').textContent;
  ok('详情：显示 2.35 公里 / 28:00 / 11\'55" / 3300 步 / 92 千卡', ['2.35', '28:00', '11\'55"', '3300', '92'].every(x => d.includes(x)), d.slice(0, 400));
  ok('详情：热量标了「估算」', d.includes('估算'));
  ok('详情：平均速度 5.0', d.includes('5.0'));
  ok('详情：每公里配速 3 段', t2.d.querySelectorAll('#viewDetail .splits li').length === 3);
  ok('详情：第 1 公里 11\'40"', t2.d.querySelectorAll('#viewDetail .splits li')[0].textContent.includes('11\'40"'));
  ok('详情：隐藏底栏与顶栏', t2.$('#nav').hidden && t2.$('#topbar').hidden);
  click(t2.$('#btnBack')); await sleep(10);
  ok('详情返回：底栏和顶栏回来', !t2.$('#nav').hidden && !t2.$('#topbar').hidden && !t2.$('#viewHistory').hidden);
}

/* ============ 12. 详情：日记（心情 + 文字）保存 ============ */
{
  const t = mk({ history: [walk1] });
  await sleep(30);
  t.api.openDetail('w1'); await sleep(10);
  ok('详情：6 个心情按钮、初始都未选中', t.d.querySelectorAll('#dMoods button').length === 6 && t.d.querySelectorAll('#dMoods button.on').length === 0);
  click([...t.d.querySelectorAll('#dMoods button')].find(b => b.textContent === '放松'));
  ok('点心情「放松」：高亮', t.d.querySelectorAll('#dMoods button.on').length === 1 && t.d.querySelectorAll('#dMoods button.on')[0].textContent === '放松');
  t.$('#dNote').value = '晚风很舒服，看到一只橘猫在路灯下打滚。';
  click(t.$('#btnSaveDiary')); await sleep(10);
  ok('保存日记：调用 Native.update 带 note + mood', t.calls.update.length === 1 && t.calls.update[0][0] === 'w1' && t.calls.update[0][1].mood === '放松' && t.calls.update[0][1].note.includes('橘猫'), t.calls.update);
  ok('保存日记：toast 提示', t.calls.toast.includes('日记已保存'));
  ok('保存日记：详情里的数据也更新了', t.api.detailRec.mood === '放松');
  // 再点一次同心情 → 取消选中
  click([...t.d.querySelectorAll('#dMoods button')].find(b => b.textContent === '放松'));
  ok('再点同一心情 → 取消', t.d.querySelectorAll('#dMoods button.on').length === 0);
  // 记录页也带上心情
  t.api.closeDetail(); await sleep(10);
  ok('记录页卡片带心情标签', t.$('#viewHistory').textContent.includes('放松'));
  // 超长日记拦截
  t.api.openDetail('w1'); await sleep(10);
  t.$('#dNote').value = '啊'.repeat(2001);
  click(t.$('#btnSaveDiary'));
  ok('超长日记：报错不保存', t.$('#dErr').textContent.includes('太长') && t.calls.update.length === 1, t.$('#dErr').textContent);
}

/* ============ 13. 详情：照片（显示 / 添加 / 删除） ============ */
{
  const withPhotos = { ...walk1, photos: ['p1.jpg', 'p2.jpg'] };
  const t = mk({ history: [withPhotos] });
  await sleep(30);
  t.api.openDetail('w1'); await sleep(10);
  const imgs = t.d.querySelectorAll('#dPhotos img');
  ok('详情：有 2 张照片，地址指向本机 /photo/', imgs.length === 2 && imgs[0].getAttribute('src') === 'https://walklog.local/photo/p1.jpg', [...imgs].map(i => i.getAttribute('src')));
  click(t.$('#btnAddPhotoDetail'));
  ok('点加照片：Native.pickPhotos("w1")', t.calls.pickPhotos.join(',') === 'w1');
  // 原生回调：新加了 1 张
  t.store.history[0].photos = ['p1.jpg', 'p2.jpg', 'p3.jpg'];
  t.w.__onPhotos('w1', ['p3.jpg']); await sleep(10);
  ok('加照片回调：详情刷新为 3 张并提示', t.d.querySelectorAll('#dPhotos img').length === 3 && t.calls.toast.some(m => m.includes('已添加 1 张')), t.calls.toast);
  // 删除第一张
  click(t.d.querySelector('#dPhotos .x[data-rm="p1.jpg"]')); await sleep(10);
  ok('删除照片：调用 Native.removePhoto("w1","p1.jpg")', t.calls.removePhoto.length === 1 && t.calls.removePhoto[0][1] === 'p1.jpg');
  ok('删除照片：详情剩 2 张且提示', t.d.querySelectorAll('#dPhotos img').length === 2 && t.calls.toast.includes('已删除照片'), t.d.querySelectorAll('#dPhotos img').length);
  // 进行中加照片
  const t2 = mk({ state: { active: true, start: day0, pts: [], photos: ['a.jpg'] } });
  await sleep(30);
  ok('进行中：显示已有照片和「加照片」', t2.d.querySelectorAll('#runPhotos img').length === 1 && !!t2.$('#btnAddPhotoRun'));
  click(t2.$('#btnAddPhotoRun'));
  ok('进行中点加照片：Native.pickPhotos("active")', t2.calls.pickPhotos.join(',') === 'active');
  t2.store.st.photos = ['a.jpg', 'b.jpg'];
  t2.w.__onPhotos('active', ['b.jpg']); await sleep(10);
  ok('进行中加照片回调：显示 2 张并提示', t2.d.querySelectorAll('#runPhotos img').length === 2 && t2.calls.toast.some(m => m.includes('已添加 1 张')));
}

/* ============ 14. 详情：音乐列表 ============ */
{
  const wm = { ...walk1, music: [
    { t: '起风了', a: '买辣椒也用券', p: '网易云音乐', s: 210 },
    { t: '晴天', a: '周杰伦', p: '网易云音乐', s: 3 },
  ] };
  const t = mk({ history: [wm] });
  await sleep(30);
  t.api.openDetail('w1'); await sleep(10);
  const lis = t.d.querySelectorAll('#viewDetail .musiclist li');
  ok('详情：歌单 2 首', lis.length === 2, lis.length);
  ok('详情：第 1 首 起风了 / 买辣椒也用券 / 网易云音乐 / 约 4 分钟', lis[0].textContent.includes('起风了') && lis[0].textContent.includes('买辣椒也用券') && lis[0].textContent.includes('网易云音乐') && lis[0].textContent.includes('约 4 分钟'), lis[0].textContent);
  ok('详情：不到 5 秒的写「断续」', lis[1].textContent.includes('断续'), lis[1].textContent);
  // 没有歌时不显示歌单卡片
  const t2 = mk({ history: [walk1] });
  await sleep(30);
  t2.api.openDetail('w1'); await sleep(10);
  ok('没有歌：不显示「这次听过的歌」', !t2.$('#viewDetail').textContent.includes('这次听过的歌'));
}

/* ============ 15. 详情：天气/地点显示 ============ */
{
  const ww = { ...walk1, wx: { t: 12, code: 3, text: '多云' }, place: '杭州市 · 拱墅区 · 莫干山路' };
  const t = mk({ history: [ww] });
  await sleep(30);
  t.api.openDetail('w1'); await sleep(10);
  ok('详情：显示天气 多云 12°C 和地名', t.$('#viewDetail').textContent.includes('多云 12°C') && t.$('#viewDetail').textContent.includes('杭州市'), t.$('#viewDetail').textContent.slice(0, 300));
}

/* ============ 16. 删除记录 ============ */
{
  const t = mk({ history: [walk1] });
  await sleep(30);
  t.api.openDetail('w1'); await sleep(10);
  click(t.$('#btnDelete'));
  ok('删除：先弹确认', !t.$('#modal').hidden && t.$('#mTitle').textContent === '删除这条记录？');
  click([...t.d.querySelectorAll('#mRow button')].find(b => b.textContent === '不删'));
  ok('删除：点不删 → 记录还在', t.calls.remove.length === 0 && t.store.history.length === 1);
  click(t.$('#btnDelete'));
  click([...t.d.querySelectorAll('#mRow button')].find(b => b.textContent === '删除')); await sleep(20);
  ok('删除：调用 Native.remove 并回到记录页空态', t.calls.remove.join(',') === 'w1' && t.$('#viewHistory').textContent.includes('还没有散步记录'));
}

/* ============ 17. 未正常结束的那次（可恢复） ============ */
{
  const recPts = [{ la: 30.0, ln: 120.0, t: 0, a: 5 }, { la: 30.001, ln: 120.01, t: 60, a: 5 }];
  const t = mk({ recover: { start: day0 - 3600000, dist: 800, steps: 1200, pts: recPts } });
  await sleep(30);
  ok('有未结束的快照：开始按钮变「开始新的散步」', t.$('#btnStart').textContent === '开始新的散步', t.$('#btnStart').textContent);
  ok('有未结束的快照：提示条说明已走 0.80 公里', t.$('#idleCallouts').textContent.includes('没正常结束') && t.$('#idleCallouts').textContent.includes('0.80 公里'), t.$('#idleCallouts').textContent);
  const btns = [...t.d.querySelectorAll('#idleCallouts button')];
  t.click(btns.find(b => b.textContent === '接着记')); await sleep(20);
  ok('点接着记：进入进行中', t.calls.recoverContinue === 1 && !t.$('#runBlock').hidden);
  ok('接着记：沿用原来的开始时间', t.$('#runStart').textContent.includes('16:30'), t.$('#runStart').textContent);

  const t2 = mk({ recover: { start: day0 - 3600000, dist: 800, steps: 1200, pts: recPts } });
  await sleep(30);
  click(t2.$('#btnStart'));
  ok('有未结束的快照时点开始：弹窗先处理', !t2.$('#modal').hidden && t2.$('#mTitle').textContent.includes('没结束'));
  click([...t2.d.querySelectorAll('#mRow button')].find(b => b.textContent === '保存那次')); await sleep(20);
  ok('选「保存那次」：保存 + 开始新的一趟', t2.calls.recoverFinish.join(',') === 'true' && t2.calls.start === 1 && t2.api.st.active === true);
  ok('保存的那次进了记录', t2.store.history.length === 1 && t2.store.history[0].dist === 800);
}

/* ============ 18. 我的页 ============ */
{
  const t = mk({ profile: { h: 170, w: 60, s: 'm', set: false }, perms: { media: false } });
  await sleep(30);
  click(t.d.querySelector('#nav [data-tab="profile"]')); await sleep(10);
  ok('我的页：显示当前身高体重', t.$('#pH').value === '170' && t.$('#pW').value === '60');
  ok('我的页：性别按钮「男」选中', t.$('#pSex [data-sex="m"]').classList.contains('on'));
  t.$('#pH').value = '175'; t.$('#pH').dispatchEvent(new t.w.Event('input', { bubbles: true }));
  t.$('#pW').value = '68'; t.$('#pW').dispatchEvent(new t.w.Event('input', { bubbles: true }));
  ok('改身高体重：实时显示步幅和每步消耗（0.73 米 / 0.034 千卡）', t.$('#pCalc').textContent.includes('0.73') && t.$('#pCalc').textContent.includes('0.034'), t.$('#pCalc').textContent);
  ok('我的页：热量说明带「估算」', t.$('#pCalc').textContent.includes('估算'));
  click(t.$('#pSex [data-sex="f"]'));
  ok('切到女：步幅系数变 0.413（0.72 米）', t.$('#pCalc').textContent.includes('0.72'), t.$('#pCalc').textContent);
  t.$('#pH').value = '30'; click(t.$('#btnSaveProfile'));
  ok('身高 30cm：校验报错不保存', t.$('#pErr').textContent.includes('身高') && t.calls.saveProfile.length === 0);
  t.$('#pH').value = '175'; t.$('#pW').value = '999'; click(t.$('#btnSaveProfile'));
  ok('体重 999kg：校验报错不保存', t.$('#pErr').textContent.includes('体重') && t.calls.saveProfile.length === 0);
  t.$('#pW').value = '68'; click(t.$('#btnSaveProfile')); await sleep(10);
  ok('合法数据：保存（175 / 68 / 女 / set）', t.calls.saveProfile.length === 1 && t.store.profile.h === 175 && t.store.profile.w === 68 && t.store.profile.s === 'f' && t.store.profile.set === true, t.store.profile);
  ok('保存后 toast 提示', t.calls.toast.includes('已保存'));

  // 听歌记录入口
  ok('听歌记录：未开启时的说明', t.$('#mediaState').textContent.includes('未开启'), t.$('#mediaState').textContent);
  click(t.$('#btnMediaAccess'));
  ok('点「开启听歌记录」→ Native.openMediaAccessSettings', t.calls.openMediaAccessSettings === 1);

  // 备份
  click(t.$('#btnExport'));
  ok('点导出 → Native.exportBackup', t.calls.exportBackup === 1);
  t.w.__onBackupSaved('下载/散步记备份-20261226.json'); await sleep(5);
  ok('导出回调：toast 显示路径', t.calls.toast.some(m => m.includes('已导出到') && m.includes('散步记备份')), t.calls.toast);
  click(t.$('#btnImport'));
  ok('点导入 → Native.pickBackupFile', t.calls.pickBackupFile === 1);
  // 导入回调：新增 2 条
  t.store.history.push({ ...walk1, id: 'imp1' }, { ...walk1, id: 'imp2', start: day0 - 90000000 });
  t.w.__onImportResult({ added: 2, skipped: 0, total: 2 }); await sleep(5);
  ok('导入回调：toast 显示新增 2 条', t.calls.toast.some(m => m.includes('新增 2 条')), t.calls.toast);
  t.w.__onImportResult({ error: '备份文件格式不对' }); await sleep(5);
  ok('导入出错：toast 显示错误', t.calls.toast.some(m => m.includes('备份文件格式不对')));
}

/* ============ 19. 听歌权限已开启时的我的页 ============ */
{
  const t = mk({ perms: { media: true } });
  await sleep(30);
  click(t.d.querySelector('#nav [data-tab="profile"]')); await sleep(10);
  ok('已开启听歌：说明与按钮文案', t.$('#mediaState').textContent.includes('已开启') && t.$('#btnMediaAccess').textContent.includes('已开启'), t.$('#btnMediaAccess').textContent);
}

/* ============ 20. 统计页 ============ */
{
  // 固定「现在」= day0（2026-12-26 周六 17:30）
  const now = day0;
  const mkAt = (start, dist, dur, kcal) => ({ ...walk1, id: 't' + start, start, dist, dur, kcal, steps: 1000, speed: dur > 0 ? (dist / 1000) / (dur / 3600) : 0 });
  const hs = [
    mkAt(now, 2000, 1500, 80),                       // 今天 2 km
    mkAt(now - 86400000, 3000, 1800, 120),           // 昨天 3 km
    mkAt(now - 2 * 86400000, 1000, 600, 40),         // 前天 1 km
    mkAt(now - 8 * 86400000, 5000, 3000, 200),       // 8 天前 5 km（上周）
    mkAt(new Date(2026, 10, 20, 10, 0).getTime(), 4000, 2400, 150), // 11 月 20 日 4 km（上月）
  ];
  const t = mk({ history: hs, now });
  await sleep(30);
  click(t.d.querySelector('#nav [data-tab="stats"]')); await sleep(10);
  const txt = t.$('#viewStats').textContent;
  ok('统计：累计 15.0 公里（≥10km 一位小数）/ 5 次', txt.includes('15.0') && txt.includes('5散步次数'), txt.slice(0, 200));
  ok('统计：页面有「累计」「本周报告」「里程碑」「连续记录」', txt.includes('累计') && txt.includes('本周报告') && txt.includes('里程碑') && txt.includes('连续记录'));

  // 直接用纯函数核对数值（与渲染同源）
  const s = t.api.calcStats(hs, now);
  ok('calcStats：累计 15 km / 5 次 / 9300 秒 / 590 千卡', Math.round(s.km) === 15 && s.count === 5 && s.totDur === 9300 && s.totKcal === 590, s);
  ok('calcStats：本周 3 次 / 6 km / 3900 秒', s.week.count === 3 && s.week.dist === 6000 && s.week.dur === 3900, s.week);
  ok('calcStats：本月 4 次 / 11 km', s.month.count === 4 && s.month.dist === 11000, s.month);
  ok('calcStats：本周平均速度 = 6/1.0833 ≈ 5.5 km/h', Math.abs(s.week.speed - 5.538) < 0.05, s.week.speed);
  ok('calcStats：本周平均配速 ≈ 650 s/km', Math.abs(s.week.pace - 650) < 1, s.week.pace);
  ok('calcStats：近 7 天 7 根柱子，今天 2000 m', s.days.length === 7 && s.days[6].today && s.days[6].dist === 2000, s.days);
  ok('calcStats：连续 3 天（今天、昨天、前天）', s.streak === 3 && s.walkedToday === true, s);
  ok('calcStats：里程碑下一个是 50 km', s.nextMile === 50, s.nextMile);

  // 没走今天，但昨天走了 → 连续不断
  const hs2 = hs.slice(1);
  const s2 = t.api.calcStats(hs2, now);
  ok('calcStats：今天没走但昨天走了 → 连续仍是 2 天（不惩罚）', s2.streak === 2 && s2.walkedToday === false, s2.streak);
  // 昨天也没走（中断）→ 连续从 0 开始，但总数照常
  const hs3 = hs.slice(2);
  const s3 = t.api.calcStats(hs3, now);
  ok('calcStats：昨天也没走 → 连续 0 天，不报错', s3.streak === 0 && s3.walkedToday === false, s3.streak);
  ok('calcStats：空记录 → 全 0，nextMile=10', (() => { const e = t.api.calcStats([], now); return e.count === 0 && e.streak === 0 && e.nextMile === 10; })());

  // 切换 本月
  click([...t.d.querySelectorAll('#statsSeg button')].find(b => b.textContent === '本月')); await sleep(10);
  ok('统计：切到「本月报告」并显示本月 11.0 公里', t.$('#viewStats').textContent.includes('本月报告') && t.$('#viewStats').textContent.includes('11.0公里'), t.$('#viewStats').textContent.slice(0, 300));

  // 里程碑渲染：累计 15 km → 10 已点亮、50 未点亮
  click([...t.d.querySelectorAll('#statsSeg button')].find(b => b.textContent === '本周')); await sleep(10);
  const doneMiles = [...t.d.querySelectorAll('#viewStats .mile.done')].map(e => e.textContent);
  ok('里程碑：已点亮 10 km，未点亮 50/100/500/1000', doneMiles.length === 1 && doneMiles[0].includes('10'), doneMiles);
  ok('里程碑：进度提示「还差 35.00 公里」', t.$('#viewStats').textContent.includes('还差 35.00 公里'), t.$('#viewStats').textContent.slice(-200));

  // 连续记录文案
  ok('连续记录：显示 3 天 + 今天已经走过了', t.$('#viewStats').textContent.includes('今天已经走过了'), t.$('#viewStats').textContent.slice(-160));
}

/* ============ 21. 统计页：完全没记录 ============ */
{
  const t = mk({ history: [] });
  await sleep(30);
  click(t.d.querySelector('#nav [data-tab="stats"]')); await sleep(10);
  const txt = t.$('#viewStats').textContent;
  ok('空统计：累计 0.00、连续 0 天、里程碑都未点亮', txt.includes('0.00') && txt.includes('还没有连续记录') && t.d.querySelectorAll('#viewStats .mile.done').length === 0 && txt.includes('还差 10.00 公里'), txt.slice(0, 300));
}

/* ============ 22. 地图：WGS84→GCJ02 偏移 + 绘制不抛错 ============ */
{
  const t = mk();
  await sleep(30);
  const g = t.api.wgs2gcj(30.2741, 120.1551);
  ok('wgs2gcj：杭州偏移 ≈ 纬 −0.00233、经 +0.00469（与标准公式一致）', Math.abs((g[0] - 30.2741) - (-0.002329)) < 0.0002 && Math.abs((g[1] - 120.1551) - 0.004694) < 0.0002, g);
  const o = t.api.wgs2gcj(48.8566, 2.3522);
  ok('wgs2gcj：国外坐标原样返回', o[0] === 48.8566 && o[1] === 2.3522, o);
  ok('wgs2gcj：北京偏移 ≈ 纬 +0.00140、经 +0.00624', Math.abs(t.api.wgs2gcj(39.9087, 116.3975)[0] - 39.9087 - 0.001403) < 0.0002 && Math.abs(t.api.wgs2gcj(39.9087, 116.3975)[1] - 116.3975 - 0.006244) < 0.0002, t.api.wgs2gcj(39.9087, 116.3975));

  const cv = t.$('#liveCanvas');
  let err = null;
  try {
    t.api.drawMap(cv, [], { live: true });
    t.api.drawMap(cv, [{ la: 30, ln: 120, t: 0, a: 5 }], { live: false });
    t.api.drawMap(cv, walk1.pts, { live: false });
    const big = []; for (let i = 0; i < 200; i++) big.push({ la: 30 + i * 0.0002 + Math.sin(i / 4) * 0.0004, ln: 120 + i * 0.0003, t: i, a: 5 });
    t.api.drawMap(cv, big, { live: true });
  } catch (e) { err = e.message; }
  ok('drawMap 各种点集（空 / 单点 / 正常 / 200 点）都不抛错', err === null, err);
  ok('liveCanvas 尺寸被设置', cv.width > 0 && cv.height > 0, [cv.width, cv.height]);
}

/* ============ 23. 天气预报：活动中的 __onEnv 写进本次散步 ============ */
{
  const t = mk({ state: { active: true, start: day0, dist: 100, dur: 60, pts: [{ la: 30.27, ln: 120.15, t: 55, a: 5 }] } });
  await sleep(30);
  const before = t.calls.fetchEnv.length;
  await sleep(600);   // 等轮询
  ok('进行中：轮询会请求天气/地名（拿到轨迹点后）', t.calls.fetchEnv.length > before, t.calls.fetchEnv);
  t.w.__onEnv({ place: '杭州市 · 拱墅区', wx: { t: 15, code: 0, text: '晴' } }); await sleep(10);
  ok('进行中：__onEnv 调用 applyEnv 写入本次散步', t.calls.applyEnv.length === 1 && t.calls.applyEnv[0].place === '杭州市 · 拱墅区');
  ok('进行中：地图下立刻显示 天气 + 地名', t.$('#runMapInfo').textContent.includes('晴 15°C') && t.$('#runMapInfo').textContent.includes('杭州市'), t.$('#runMapInfo').textContent);
}

/* ============ 24. 主题与记忆 ============ */
{
  const t = mk();
  await sleep(30);
  click(t.$('#btnTheme'));
  ok('切主题：data-theme=light 且通知原生', t.d.documentElement.getAttribute('data-theme') === 'light' && t.w.__theme === 'light');
  const t2 = mk({}, { theme: 'light' });
  await sleep(30);
  ok('重开：恢复浅色', t2.d.documentElement.getAttribute('data-theme') === 'light');
}

/* ============ 25. 格式化函数 ============ */
{
  const t = mk();
  await sleep(30);
  const a = t.api;
  ok('fmtDuration 65 → 01:05', a.fmtDuration(65) === '01:05');
  ok('fmtDuration 3661 → 1:01:01', a.fmtDuration(3661) === '1:01:01');
  ok('fmtDuration 0 → 00:00', a.fmtDuration(0) === '00:00');
  ok('fmtPace 720 → 12\'00"', a.fmtPace(720) === '12\'00"');
  ok('fmtPace 0 → —', a.fmtPace(0) === '—' && a.fmtPace(99999) === '—');
  ok('fmtKm 12340 → 12.3（≥10km 一位小数）', a.fmtKm(12340) === '12.3');
  ok('fmtKm 850 → 0.85', a.fmtKm(850) === '0.85');
  ok('fmtDate 今天', a.fmtDate(day0) === '今天 17:30', a.fmtDate(day0));
  ok('fmtDate 昨天', a.fmtDate(day0 - 86400000) === '昨天 17:30', a.fmtDate(day0 - 86400000));
}

/* ============ 26. 没有 Native（普通浏览器） ============ */
{
  const dom = new JSDOM(html, { runScripts: 'dangerously', url: 'https://walklog.local/index.html', pretendToBeVisual: true,
    beforeParse(w) {
      w.HTMLCanvasElement.prototype.getContext = function () { return null; };
      w.HTMLCanvasElement.prototype.getBoundingClientRect = function () { return { left: 0, top: 0, width: 340, height: 236 }; };
    } });
  await sleep(30);
  const d = dom.window.document;
  ok('无 Native：首页正常显示', !d.getElementById('idleBlock').hidden && d.getElementById('btnStart').textContent === '开始散步');
  d.getElementById('btnStart').dispatchEvent(new dom.window.MouseEvent('click', { bubbles: true }));
  ok('无 Native：点开始不崩，不进入进行中', d.getElementById('runBlock').hidden === true);
  dom.window.__walk.switchTab('stats');
  ok('无 Native：统计页能打开', d.getElementById('viewStats').textContent.includes('累计'));
  dom.window.__walk.switchTab('profile');
  ok('无 Native：我的页能打开', String(d.getElementById('pH').value) === '170' && String(d.getElementById('pW').value) === '60');
}

/* ============ 27. 返回键层级 ============ */
{
  const t = mk({ history: [walk1] });
  await sleep(30);
  ok('返回键在首页：返回 false（交给系统退出）', t.w.__goBack() === false);
  click(t.d.querySelector('#nav [data-tab="history"]')); await sleep(10);
  ok('返回键在记录页：回到首页', t.w.__goBack() === true && t.api.tab === 'home');
  click(t.d.querySelector('#nav [data-tab="stats"]')); await sleep(10);
  ok('返回键在统计页：回到首页', t.w.__goBack() === true && t.api.tab === 'home');
  click(t.d.querySelector('#nav [data-tab="history"]')); await sleep(10);
  click(t.d.querySelector('#viewHistory .rec')); await sleep(10);
  ok('返回键在详情：回记录页', t.w.__goBack() === true && !t.$('#viewHistory').hidden);
  click(t.$('#btnDelete'));
  ok('返回键在弹层：先关弹层', t.w.__goBack() === true && t.$('#modal').hidden && !t.$('#viewHistory').hidden);
}

/* ============ 28. 开始散步时未授权定位：会请求权限，但仍可开始 ============ */
{
  const t = mk({ perms: { fine: false, coarse: false, loc: false, activity: true, notif: true }, autoGrant: true });
  await sleep(30);
  click(t.$('#btnStart')); await sleep(10);
  ok('开始散步时未授权定位：先 request("loc")', t.calls.request.includes('loc'), t.calls.request);
  ok('仍会开始记录（时间/步数）', t.calls.start === 1 && t.api.st.active === true);
}

/* ============ 29. 外部结束（通知栏点了「结束并保存」）→ 页面回到待机并刷新记录 ============ */
{
  const t = mk({ state: { active: true, start: day0, dist: 300, dur: 200, pts: [] } });
  await sleep(30);
  t.store.st.active = false;
  t.store.history.unshift({ ...walk1, id: 'ext1', start: day0 });
  await sleep(600);
  ok('通知栏结束后：页面回到待机', !t.$('#idleBlock').hidden && t.$('#runBlock').hidden);
  ok('通知栏结束后：最近一次卡片更新', t.$('#lastCard').hidden === false && t.$('#lastKm').textContent === '2.35', t.$('#lastKm').textContent);
}

console.log(`\n${passes} passed, ${fails} failed`);
process.exit(fails ? 1 : 0);
