#!/usr/bin/env node
/**
 * MCP 面窄档（390×844）**走查取证**：五个工作台各一张图 + 一份文字摘要。
 *
 * <p>为什么是脚本而不是「我看过了」：截图不能入库（`.gitignore` 拦图片），
 * 口头结论又会过期。把「怎么看」固化成脚本，任何人随时能重新生成同一份证据。
 *
 * <p>产出（都在 `.design-review/mcp-390/`，已被 .gitignore 忽略）：
 * <ul>
 *   <li>`01-overview.png` … `05-audit.png`：五张实拍</li>
 *   <li>`digest.txt`：每个工作台的舞台标题、KPI/关键读数、以及**几何自检**
 *       （舞台是否横滚、有无元素越界）——图片给人看，摘要给机器比对</li>
 * </ul>
 *
 * <p>前置：预览站已起（`npm run preview`），或用 `--start-preview` 让它自己起。
 * 用法：`node scripts/capture-mcp-390.mjs [--start-preview]`
 */
import { spawn } from 'node:child_process';
import { existsSync, mkdirSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { tmpdir } from 'node:os';
import { setTimeout as sleep } from 'node:timers/promises';

const CDP_PORT = Number(process.env.CDP_PORT || 9475);
const PREVIEW_PORT = Number(process.env.PREVIEW_PORT || 8899);
const START_PREVIEW = process.argv.includes('--start-preview');
const OUT_DIR = 'D:/idea_project/spring-starter-integration-platform/.design-review/mcp-390';
const TABS = ['01-overview', '02-tools', '03-clients', '04-keys', '05-audit'];

const CANDIDATES = [
  process.env.CHROME_PATH,
  'C:/Program Files/Google/Chrome/Application/chrome.exe',
  '/usr/bin/google-chrome',
  '/usr/bin/chromium',
].filter(Boolean);
const chromePath = CANDIDATES.find((path) => existsSync(path));
if (!chromePath) {
  console.error('[FAIL] 找不到 Chrome（设置 CHROME_PATH）');
  process.exit(1);
}

mkdirSync(OUT_DIR, { recursive: true });
const preview = START_PREVIEW
  ? spawn(process.execPath, ['scripts/flat-preview.mjs', String(PREVIEW_PORT)], { stdio: 'ignore' })
  : null;
const chrome = spawn(chromePath, [
  '--headless=new',
  `--remote-debugging-port=${CDP_PORT}`,
  '--no-first-run',
  '--no-sandbox',
  `--user-data-dir=${join(tmpdir(), 'dsh-mcp390-' + Date.now())}`,
], { stdio: 'ignore' });

const cleanup = () => {
  try { ws?.close(); } catch { /* 已关 */ }
  chrome.kill('SIGKILL');
  preview?.kill('SIGKILL');
};
let ws;

try {
  if (START_PREVIEW) await sleep(2500);
  let target;
  for (let i = 0; i < 60 && !target; i += 1) {
    try {
      target = (await (await fetch(`http://127.0.0.1:${CDP_PORT}/json/list`)).json()).find((x) => x.type === 'page');
    } catch { /* 还没起来 */ }
    if (!target) await sleep(300);
  }
  if (!target) throw new Error(`Chrome CDP 在 ${CDP_PORT} 没有就绪`);

  ws = new WebSocket(target.webSocketDebuggerUrl);
  await new Promise((resolve, reject) => {
    ws.addEventListener('open', resolve);
    ws.addEventListener('error', reject);
  });

  let id = 0;
  const pending = new Map();
  ws.addEventListener('message', (event) => {
    const message = JSON.parse(event.data);
    if (message.id && pending.has(message.id)) {
      pending.get(message.id)(message);
      pending.delete(message.id);
    }
  });
  const send = (method, params = {}) => new Promise((resolve) => {
    const current = ++id;
    pending.set(current, resolve);
    ws.send(JSON.stringify({ id: current, method, params }));
  });
  const evaluate = async (expression) => (await send('Runtime.evaluate', {
    expression, returnByValue: true, awaitPromise: true,
  })).result?.result?.value;

  await send('Page.enable');
  await send('Page.addScriptToEvaluateOnNewDocument', {
    source: `localStorage.setItem('quote-hub-admin-auth', JSON.stringify({ state: { token: 'design-review' }, version: 0 }));`,
  });
  await send('Emulation.setDeviceMetricsOverride', { width: 390, height: 844, deviceScaleFactor: 1, mobile: false });
  await send('Page.navigate', { url: `http://127.0.0.1:${PREVIEW_PORT}/index.html#/mcp` });
  await sleep(5200);

  const lines = ['# MCP 面 390×844 走查摘要（由 scripts/capture-mcp-390.mjs 生成）', ''];
  for (let index = 0; index < TABS.length; index += 1) {
    await evaluate(`document.querySelectorAll('.mcp-rail-item')[${index}]?.click()`);
    await sleep(1600);

    const digest = await evaluate(`(() => {
      const stage = document.querySelector('.mcp-stage');
      if (!stage) return { error: 'no-stage' };
      const sr = stage.getBoundingClientRect();
      const offenders = [];
      for (const el of stage.querySelectorAll('*')) {
        const r = el.getBoundingClientRect();
        if (r.width > 0 && r.right > sr.right + 0.5) {
          // 跳过被各自滚动容器包住的（那是白名单里的有意横滚）
          if (el.closest('.mcp-table-audit, .mcp-signal-chain, .infra-resource-table-wrap')) continue;
          offenders.push((String(el.className) || el.tagName).slice(0, 26));
        }
      }
      const title = document.querySelector('.mcp-stage-title')?.textContent?.trim() ?? '';
      const readouts = [...document.querySelectorAll('.mcp-kpi-label')].map((el) => el.textContent.trim());
      return {
        title,
        readouts,
        stageScroll: stage.scrollWidth > stage.clientWidth + 1,
        offenders: [...new Set(offenders)].slice(0, 4),
      };
    })()`);

    const shot = await send('Page.captureScreenshot', { format: 'png' });
    writeFileSync(join(OUT_DIR, `${TABS[index]}.png`), Buffer.from(shot.result.data, 'base64'));

    if (digest?.error) {
      lines.push(`${TABS[index]}: 取不到舞台（${digest.error}）`);
      continue;
    }
    lines.push(
      `${TABS[index]} | 标题=${digest.title || '—'} | 读数=${digest.readouts.join('/') || '—'}`
      + ` | 舞台横滚=${digest.stageScroll ? 'YES' : 'no'} | 越界=${digest.offenders.length ? digest.offenders.join(',') : '无'}`,
    );
  }

  writeFileSync(join(OUT_DIR, 'digest.txt'), lines.join('\n') + '\n', 'utf8');
  console.log(lines.join('\n'));
  console.log(`\n产出：${OUT_DIR}（5 张图 + digest.txt）`);
} catch (error) {
  console.error('[FAIL] ' + error.message);
  process.exitCode = 1;
} finally {
  cleanup();
}
