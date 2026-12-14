#!/usr/bin/env node
/**
 * 设计评审取证器（零依赖，CDP 驱动）——把「设计怎么验收」变成可复现的一条命令。
 *
 * 为什么要有它：这个控制台的设计契约（读数带量级、目录行节奏、失败态语气、390 无横滚）
 * 全靠**真实构建产物 + 真实数据形状**的截图来守。截图脚本散在临时目录里，评审结论就不可复现，
 * 下一个人只能凭感觉说「好像不太对」。这里把它固化进仓：
 *
 *   npm run build                      # 先产出 static/infrastructure-console
 *   npm run preview                    # 另开一台（默认 8899）
 *   npm run design-review              # 默认连 CDP 9333 + 预览 8899，产物进 .design-review/
 *
 * 环境变量：
 *   CDP_PORT   调试端口（默认 9333；Chrome 需 --remote-debugging-port=9333）
 *   CDP_HOST   默认 127.0.0.1
 *   APP_URL    控制台地址（默认 http://127.0.0.1:8899/index.html）
 *   OUT_DIR    产物目录（默认 .design-review，已被 .gitignore 忽略——图片不进仓）
 *   ROUTES     逗号分隔的 hash 路由子集（默认全部四面）
 *
 * 产物：<OUT_DIR>/<route>-<width>-<theme>.png + manifest.json（含每张图的几何断言）。
 * 任一张出现横向溢出（scrollWidth > innerWidth）→ 退出码 1，可直接进 CI。
 */
import { mkdirSync, writeFileSync } from 'node:fs';
import path from 'node:path';

const CDP_HOST = process.env.CDP_HOST || '127.0.0.1';
const CDP_PORT = Number(process.env.CDP_PORT || 9333);
import { previewBase } from './previewPort.mjs';

const APP_URL = process.env.APP_URL || previewBase();
const OUT_DIR = process.env.OUT_DIR || '.design-review';

const ALL_ROUTES = [
  ['connections', '#/connections'],
  ['resources', '#/resource-locator'],
  ['links', '#/platform-links'],
  ['sources', '#/sources'],
  ['config-center', '#/config-center'],
  // 2026-11-13 MCP 接入：只读面板（key 清单 / 工具面 / 生产写禁令生效值）
  ['mcp', '#/mcp'],
  // 2026-12-02 补「接入链路」：七页里唯一没进设计取证的页面，白屏/溢出无人看。
  ['pipeline', '#/pipeline'],
];
const ROUTE_FILTER = (process.env.ROUTES || '')
  .split(',').map((value) => value.trim()).filter(Boolean);
const ROUTES = ROUTE_FILTER.length
  ? ALL_ROUTES.filter(([name]) => ROUTE_FILTER.includes(name))
  : ALL_ROUTES;

// 宿主内高（1440×606）不在这里取证：它会让 1440 宽出现两个同名文件（互相覆盖），
// 也会打破「7 面 × 3 视口 × 亮暗 = 42 张」的既有契约。宿主档由
// scripts/verify-host-height.mjs 单独核查——它断言的是「内容可达」，不是截图张数。
const VIEWPORTS = [[1440, 900], [1024, 768], [390, 844]];
const THEMES = ['light', 'dark'];
const AUTH = JSON.stringify({ state: { token: 'design-review' }, version: 0 });
const wait = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

async function connect() {
  const list = await (await fetch(`http://${CDP_HOST}:${CDP_PORT}/json/list`)).json();
  const page = list.find((tab) => tab.type === 'page');
  if (!page) throw new Error('CDP 上没有可用页面：请带 --remote-debugging-port 启动 Chrome');
  const ws = new WebSocket(page.webSocketDebuggerUrl);
  await new Promise((resolve, reject) => {
    ws.addEventListener('open', resolve, { once: true });
    ws.addEventListener('error', reject, { once: true });
  });
  let nextId = 0;
  const pending = new Map();
  ws.addEventListener('message', (event) => {
    const message = JSON.parse(event.data);
    if (message.id && pending.has(message.id)) {
      pending.get(message.id)(message);
      pending.delete(message.id);
    }
  });
  const send = (method, params = {}) => new Promise((resolve) => {
    const id = ++nextId;
    pending.set(id, resolve);
    ws.send(JSON.stringify({ id, method, params }));
  });
  return { ws, send };
}

const GEOMETRY = `(() => {
  const doc = document.documentElement;
  const band = document.querySelector('.infra-readout-band');
  const row = document.querySelector('tbody tr.ant-table-row');
  const cards = [...document.querySelectorAll('.connection-kpi-card, .infra-readout-cell')];
  // 服务配置中心的行已迁到统一表格引擎（tr.config-center-data-row）。主选择器
  // tbody tr.ant-table-row 在这一页已能命中；保留引擎行类作为兜底，防止将来又换形态。
  const configRow = document.querySelector('.config-center-data-row');
  const configCells = [...document.querySelectorAll('.config-center-readout-cell')];
  return {
    docWidth: doc.scrollWidth,
    winWidth: window.innerWidth,
    bandHeight: band ? Math.round(band.getBoundingClientRect().height) : null,
    rowHeight: row
      ? Math.round(row.getBoundingClientRect().height)
      : (configRow ? Math.round(configRow.getBoundingClientRect().height) : null),
    readoutRows: cards.length
      ? new Set(cards.map((card) => Math.round(card.getBoundingClientRect().top))).size
      : (configCells.length
        ? new Set(configCells.map((cell) => Math.round(cell.getBoundingClientRect().top))).size
        : null),
  };
})()`;

async function main() {
  mkdirSync(OUT_DIR, { recursive: true });
  const { ws, send } = await connect();
  await send('Page.enable');
  await send('Emulation.setDeviceMetricsOverride', { width: 1440, height: 900, deviceScaleFactor: 1, mobile: false });
  const seed = await send('Page.addScriptToEvaluateOnNewDocument', {
    source: `try{localStorage.setItem('quote-hub-admin-auth', ${JSON.stringify(AUTH)});}catch(e){}`,
  });
  const manifest = { generatedAt: new Date().toISOString(), appUrl: APP_URL, shots: [] };
  let overflow = 0;

  for (const [name, route] of ROUTES) {
    for (const [width, height] of VIEWPORTS) {
      for (const theme of THEMES) {
        await send('Emulation.setDeviceMetricsOverride', {
          width, height, deviceScaleFactor: 1, mobile: width < 600,
        });
        await send('Page.addScriptToEvaluateOnNewDocument', {
          source: `try{localStorage.setItem('infra.console.prefs.v1',JSON.stringify({state:{theme:'${theme}'},version:1}));}catch(e){}`,
        });
        await send('Page.navigate', { url: `${APP_URL}?t=${Date.now()}${route}` });
        await wait(2600);
        // 鼠标移到角落：不要拍到悬停态，评审要的是静止形态
        await send('Input.dispatchMouseEvent', { type: 'mouseMoved', x: width - 4, y: height - 4 });
        await wait(200);
        const geometry = await send('Runtime.evaluate', { expression: GEOMETRY, returnByValue: true });
        const shot = await send('Page.captureScreenshot', { format: 'png' });
        const file = `${name}-${width}-${theme}.png`;
        if (shot.result?.data) {
          writeFileSync(path.join(OUT_DIR, file), Buffer.from(shot.result.data, 'base64'));
        }
        const metrics = geometry.result?.result?.value || {};
        const horizontalOverflow = metrics.docWidth > metrics.winWidth;
        if (horizontalOverflow) overflow += 1;
        manifest.shots.push({ file, route, width, theme, ...metrics, horizontalOverflow });
        process.stdout.write(
          `${file}  band=${metrics.bandHeight}px row=${metrics.rowHeight}px `
          + `readoutRows=${metrics.readoutRows}${horizontalOverflow ? '  ⚠ 横向溢出' : ''}\n`,
        );
      }
    }
  }

  await send('Page.removeScriptToEvaluateOnNewDocument', { identifier: seed.result?.identifier })
    .catch(() => {});
  ws.close();
  writeFileSync(path.join(OUT_DIR, 'manifest.json'), `${JSON.stringify(manifest, null, 2)}\n`);
  if (overflow > 0) {
    console.error(`\n${overflow} 张图出现横向溢出——设计契约（无横滚）不成立`);
    process.exit(1);
  }
  console.log(`\n完成：${manifest.shots.length} 张图 → ${OUT_DIR}/（manifest.json 内含几何断言）`);
}

main().catch((error) => {
  console.error(String(error?.stack || error));
  process.exit(1);
});
