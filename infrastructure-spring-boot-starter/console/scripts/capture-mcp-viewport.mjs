#!/usr/bin/env node
/**
 * MCP 面**走查取证**：五个工作台各一张图 + 一份文字摘要（默认 390×844，可用 `--width/--height` 换档）。
 *
 * <p>为什么参数化：同一条取证链在 768 / 1280 上一样有用（平板与笔记本的观感问题各不相同），
 * 而把它写死成 390 意味着换个档位就得复制一份脚本。**一份脚本 + 一个参数**，比两份脚本好维护。
 *
 * <p>为什么是脚本而不是「我看过了」：截图不能入库（`.gitignore` 拦图片），
 * 口头结论又会过期。把「怎么看」固化成脚本，任何人随时能重新生成同一份证据。
 *
 * <p>产出（都在 `.design-review/mcp-390/`，已被 .gitignore 忽略）：
 * <ul>
 *   <li>`01-overview.png` … `05-audit.png`：五张实拍，外加 `04-keys-drilled.png`
 *       （「即将耗尽」下钻后的状态——**默认态干净不代表交互态干净**）</li>
 *   <li>`digest.txt`：每个工作台的舞台标题、KPI/关键读数、以及**几何自检**
 *       （舞台是否横滚、有无元素越界）；下钻那一步还记录「卡片数变化 / 提示是否出现 /
 *       取消按钮是否在视口内」——图片给人看，摘要给机器比对</li>
 * </ul>
 *
 * <p>前置：预览站已起（`npm run preview`），或用 `--start-preview` 让它自己起。
 * 用法：`node scripts/capture-mcp-viewport.mjs [--width 390] [--height 844] [--start-preview]`
 */
import { spawn } from 'node:child_process';
import { existsSync, mkdirSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { tmpdir } from 'node:os';
import { setTimeout as sleep } from 'node:timers/promises';

const CDP_PORT = Number(process.env.CDP_PORT || 9475);
import { previewPort } from './previewPort.mjs';

const PREVIEW_PORT = previewPort();
const START_PREVIEW = process.argv.includes('--start-preview');
const argOf = (name, fallback) => {
  const index = process.argv.indexOf('--' + name);
  if (index < 0) return fallback;
  const next = process.argv[index + 1];
  return next === undefined || next.startsWith('--') ? fallback : Number(next);
};
const WIDTH = argOf('width', 390);
const HEIGHT = argOf('height', 844);
const TIER = WIDTH + 'x' + HEIGHT;
const OUT_DIR = 'D:/idea_project/spring-starter-integration-platform/.design-review/mcp-' + TIER;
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
  `--user-data-dir=${join(tmpdir(), 'infra-mcp390-' + Date.now())}`,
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
    source: `localStorage.setItem('infra-console-auth', JSON.stringify({ state: { token: 'design-review' }, version: 0 }));`,
  });
  await send('Emulation.setDeviceMetricsOverride', { width: WIDTH, height: HEIGHT, deviceScaleFactor: 1, mobile: false });
  await send('Page.navigate', { url: `http://127.0.0.1:${PREVIEW_PORT}/index.html#/mcp` });
  await sleep(5200);

  const lines = ['# MCP 面 ' + TIER + ' 走查摘要（由 scripts/capture-mcp-viewport.mjs 生成）', ''];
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
    // 01 接入总览：额外拍「跑完协议自检」之后的状态。
    // 2026-11-19 实测：那一步会在体检卡里插入一张判定报告，其中一行是长命令
    // （`mcp/infra-mcp-cli.mjs probe --url …`），它曾把舞台撑出 73px 横向滚动——
    // 默认态干净、交互态不干净。已修，这里留一份可重复的证据。
    if (TABS[index] === '01-overview') {
      const checkRan = await evaluate(`(() => {
        const button = [...document.querySelectorAll('button')].find((el) => el.textContent.includes('协议自检'));
        if (!button) return false;
        button.click();
        return true;
      })()`);
      await sleep(2200);
      if (checkRan) {
        const after = await evaluate(`(() => {
          const stage = document.querySelector('.mcp-stage');
          if (!stage) return { error: 'no-stage' };
          const sr = stage.getBoundingClientRect();
          const offenders = [];
          for (const el of stage.querySelectorAll('*')) {
            const r = el.getBoundingClientRect();
            if (r.width > 0 && r.right > sr.right + 0.5) {
              if (el.closest('.mcp-table-audit, .mcp-signal-chain, .infra-resource-table-wrap, code, pre')) continue;
              offenders.push((String(el.className) || el.tagName).slice(0, 26));
            }
          }
          return {
            verdict: document.querySelector('.mcp-verdict-summary')?.textContent?.trim() ?? '',
            scroll: stage.scrollWidth > stage.clientWidth + 1,
            offenders: [...new Set(offenders)].slice(0, 4),
          };
        })()`);
        const shot = await send('Page.captureScreenshot', { format: 'png' });
        writeFileSync(join(OUT_DIR, '01-overview-after-check.png'), Buffer.from(shot.result.data, 'base64'));
        lines.push(
          `01-overview-after-check | 判定=${after.verdict || '—'} | 舞台横滚=${after.scroll ? 'YES' : 'no'}`
          + ` | 越界=${after.offenders.length ? after.offenders.join(',') : '无'}`,
        );
      }
    }

    if (TABS[index] === '05-audit') {
      // 三个交互态，各自都可能挤坏窄档布局，而默认态看不出来：
      // ① 展开排障包（插入一块 6 字段的详情网格）② 筛选到 0 条（空态文案是否诚实）
      // ③ 导出菜单（下拉面板是否落到视口外）
      const expander = await evaluate(`(() => {
        const button = document.querySelector('.mcp-audit-expander');
        if (!button) return false;
        button.click();
        return true;
      })()`);
      await sleep(800);
      if (expander) {
        const expanded = await evaluate(`(() => {
          const detail = document.querySelector('.mcp-audit-detail');
          if (!detail) return { visible: false };
          const rect = detail.getBoundingClientRect();
          return { visible: true, width: Math.round(rect.width), height: Math.round(rect.height) };
        })()`);
        const expandedShot = await send('Page.captureScreenshot', { format: 'png' });
        writeFileSync(join(OUT_DIR, '05-audit-expanded.png'), Buffer.from(expandedShot.result.data, 'base64'));
        lines.push(`05-audit-expanded | 排障包可见=${expanded.visible ? 'yes' : 'NO'} | 尺寸=${expanded.width ?? 0}×${expanded.height ?? 0}`);
        await evaluate(`(() => { document.querySelector('.mcp-audit-expander')?.click(); })()`);
        await sleep(400);
      }

      // 筛选到 0 条：用原生 setter + input 事件驱动 React 受控输入（直接改 value 不生效）
      const filtered = await evaluate(`(() => {
        const input = [...document.querySelectorAll('input')].find((el) => (el.placeholder || '').includes('requestId') || (el.placeholder || '').includes('按工具'));
        if (!input) return false;
        const setter = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value').set;
        setter.call(input, 'zzz-not-exist');
        input.dispatchEvent(new Event('input', { bubbles: true }));
        return true;
      })()`);
      await sleep(1200);
      if (filtered) {
        const empty = await evaluate(`(() => {
          const text = (document.querySelector('.mcp-stage')?.innerText || '').replace(/\\s+/g, ' ');
          return {
            saysFiltered: text.includes('筛选') || text.includes('没有命中') || text.includes('命中 0'),
            saysNoHistory: text.includes('还没有留档'),
            rows: document.querySelectorAll('[data-console-table="mcp|audit"] .ant-table-row').length,
          };
        })()`);
        const emptyShot = await send('Page.captureScreenshot', { format: 'png' });
        writeFileSync(join(OUT_DIR, '05-audit-empty.png'), Buffer.from(emptyShot.result.data, 'base64'));
        lines.push(
          `05-audit-empty | 行数=${empty.rows} | 说的是「筛选没命中」=${empty.saysFiltered ? 'yes' : 'NO'}`
          + ` | 说的是「还没有留档」=${empty.saysNoHistory ? 'YES（把筛选说成没数据？）' : 'no'}`,
        );
        await evaluate(`(() => {
          const input = [...document.querySelectorAll('input')].find((el) => (el.placeholder || '').includes('requestId') || (el.placeholder || '').includes('按工具'));
          if (!input) return;
          const setter = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value').set;
          setter.call(input, '');
          input.dispatchEvent(new Event('input', { bubbles: true }));
        })()`);
        await sleep(900);
      }

      // 导出菜单：**只截图，不下结论**。
      // 2026-11-19 实测教训：antd 的浮层挂在 body（portal）里，程序化点击后立刻测量并不可靠——
      // 同一段探针在 1440 与 390 分别读出 left = -10×视口宽、尺寸 0×0，而截图里菜单其实没打开。
      // 与其报一个我证明不了的「首项在视口外」，不如把图留给人工看。
      const menuOpened = await evaluate(`(() => {
        const button = [...document.querySelectorAll('button')].find((el) => el.textContent.includes('导出 CSV'));
        if (!button) return false;
        button.click();
        return true;
      })()`);
      await sleep(1200);
      if (menuOpened) {
        const menuShot = await send('Page.captureScreenshot', { format: 'png' });
        writeFileSync(join(OUT_DIR, '05-audit-export-menu.png'), Buffer.from(menuShot.result.data, 'base64'));
        lines.push('05-audit-export-menu | 已点击并截图（**需人工看图**：portal 浮层的程序化测量不可靠，见脚本注释）');
        await evaluate(`(() => { document.body.click(); })()`);
        await sleep(400);
      }
    }

    lines.push(
      `${TABS[index]} | 标题=${digest.title || '—'} | 读数=${digest.readouts.join('/') || '—'}`
      + ` | 舞台横滚=${digest.stageScroll ? 'YES' : 'no'} | 越界=${digest.offenders.length ? digest.offenders.join(',') : '无'}`,
    );

    // 04 密钥：额外拍一张「即将耗尽」下钻后的状态。
    // 默认态干净不代表交互态干净——下钻会插入一条提示行并收窄台账，这两件事在 390 上
    // 都可能挤坏布局，而它此前从未在窄档验过（桌面验过）。取消按钮够不够大也在这一步看。
    if (TABS[index] === '04-keys') {
      // 分三步：先点、再等一帧、再读。**同一个 evaluate 里点完立刻读是错的**——
      // React 还没重渲染，读到的是点之前的状态（第一版就这么得到「卡片 3→3、提示 MISSING」的假结果）。
      const before = await evaluate(`document.querySelectorAll('.mcp-key-card').length`);
      const clicked = await evaluate(`(() => {
        const button = document.querySelector('button.mcp-kpi');
        if (!button) return false;
        button.click();
        return true;
      })()`);
      await sleep(900);
      const after = clicked ? await evaluate(`(() => {
        const note = [...document.querySelectorAll('.mcp-note')].find((el) => el.textContent.includes('正在只看'));
        const cancel = [...document.querySelectorAll('button')].find((el) => el.textContent.includes('取消这个筛选'));
        const rect = cancel?.getBoundingClientRect();
        return {
          after: document.querySelectorAll('.mcp-key-card').length,
          note: note ? note.innerText.replace(/\\n/g, ' ') : 'MISSING',
          cancelInViewport: rect ? rect.right <= window.innerWidth && rect.width >= 40 : false,
        };
      })()`) : null;

      const drilledShot = await send('Page.captureScreenshot', { format: 'png' });
      writeFileSync(join(OUT_DIR, '04-keys-drilled.png'), Buffer.from(drilledShot.result.data, 'base64'));
      lines.push(
        '04-keys-drilled | '
        + (!clicked
          ? '没有可点的「即将耗尽」（0 把时不渲染成按钮）'
          : `卡片 ${before}→${after.after} | 提示=${after.note} | 取消按钮在视口内=${after.cancelInViewport ? 'yes' : 'NO'}`),
      );
      // 复位，别把筛选状态带进后续工作台
      await evaluate(`(() => { const b = [...document.querySelectorAll('button')].find((el) => el.textContent.includes('取消这个筛选')); b?.click(); })()`);
      await sleep(500);
    }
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
