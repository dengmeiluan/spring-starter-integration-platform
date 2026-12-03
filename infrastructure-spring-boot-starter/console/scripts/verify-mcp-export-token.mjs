#!/usr/bin/env node
/*
 * **MCP 面板「生产导出令牌」真交互门禁**（2026-11-24）。
 *
 * <p>为什么要单独一条：能力只在 API 层时，超管在页面上做不了——用户诉求是
 * 「某台机器拿生产配置导入自己的 DBX」，入口必须点得到、签得出、说得清。
 * 本门禁真点按钮，验四件事：
 *   ① 有 `infra:connection:export-production` 时才出现入口；
 *   ② 点击真的走 OAuth 两步并显示一次性令牌明文；
 *   ③ 页面同时说明「一次性 / 不是 key / 不含密码」——防止被当成长期凭据；
 *   ④ 无该权限时入口不渲染（负控，避免权限死页）。
 *
 * 前置：npm run build；自起预览（8875）+ 共享 CDP 9333。
 * 用法：node scripts/verify-mcp-export-token.mjs
 */
import { spawn } from 'node:child_process';
import { setTimeout as sleep } from 'node:timers/promises';

const CDP = Number(process.env.CDP_PORT || 9333);
import { previewPort } from './previewPort.mjs';

const PORT = previewPort(8875);
const APP = `http://127.0.0.1:${PORT}`;
const CHROME = process.env.CHROME_PATH
  || 'C:/Program Files/Google/Chrome/Application/chrome.exe';

const results = [];
const record = (name, ok, detail = '') => {
  results.push({ name, ok });
  console.log(`${ok ? '  PASS' : '  FAIL'}  ${name}${detail ? ` — ${detail}` : ''}`);
};

const preview = spawn(process.execPath, ['scripts/flat-preview.mjs', String(PORT)], {
  stdio: 'ignore', env: { ...process.env, FLAT_PREVIEW_PORT: String(PORT) },
});
await sleep(2500);

// 自建独立 target：共享页面可能被并行会话注入失败态脚本，页面会整片不可用，
// 那样正向全红、负控却「碰巧」通过（2026-11-24 实测）。
const page = await (await fetch(`http://127.0.0.1:${CDP}/json/new?about:blank`, { method: 'PUT' })).json();
if (!page) {
  console.error('GATE: SETUP — CDP 上没有可用页面（Chrome 需 --remote-debugging-port=9333）');
  preview.kill();
  process.exit(2);
}
const ws = new WebSocket(page.webSocketDebuggerUrl);
let seq = 0;
const pending = new Map();
ws.addEventListener('message', (event) => {
  const msg = JSON.parse(event.data);
  const resolve = pending.get(msg.id);
  if (resolve) { pending.delete(msg.id); resolve(msg); }
});
await new Promise((resolve) => ws.addEventListener('open', resolve));
const send = (method, params) => new Promise((resolve) => {
  const id = ++seq;
  pending.set(id, resolve);
  ws.send(JSON.stringify({ id, method, params }));
});
const evalJs = async (expression) => {
  const out = await send('Runtime.evaluate', {
    expression, returnByValue: true, awaitPromise: true,
  });
  return out.result?.result?.value;
};

try {
  // 会话注入：预览站按 SESSION_MOCK 回权限（含 export-production）
  // 深链直达 04 密钥工作台（生产导出令牌在「密钥台账」卡里；默认台是 01 总览）
  await send('Page.navigate', { url: `${APP}/index.html?mcp-tab=keys#/mcp` });
  await sleep(1500);
  await evalJs(
    "localStorage.setItem('quote-hub-admin-auth', JSON.stringify({state:{token:'preview-token'},version:0}))",
  );
  await send('Page.navigate', { url: `${APP}/index.html?t=${Date.now()}&mcp-tab=keys#/mcp` });
  await sleep(4000);

  // 页面健康门：MCP 页没渲染或被失败态注入时，后面的「入口不可见」都是环境假象
  const health = await evalJs(`(() => {
    const text = document.body.innerText || '';
    return {
      panel: Boolean(document.querySelector('.page-panel')),
      permError: text.includes('操作权限加载失败') || text.includes('模拟后端不可用'),
    };
  })()`);
  if (!health?.panel || health?.permError) {
    // throw 而不是 process.exit：让外层 finally 关掉预览站，避免孤儿进程占端口
    throw new Error('GATE: SETUP — MCP 页未健康渲染（代理/注入/预览站异常），不据此判定权限门控');
  }

  const hasButton = await evalJs(`(() => {
    const btn = [...document.querySelectorAll('button')]
      .find((b) => (b.innerText || '').trim() === '生产导出令牌');
    return Boolean(btn);
  })()`);
  record('有超管权限时「生产导出令牌」入口可见', hasButton === true);

  const clicked = await evalJs(`(() => {
    const btn = [...document.querySelectorAll('button')]
      .find((b) => (b.innerText || '').trim() === '生产导出令牌');
    if (!btn) return false;
    btn.click();
    return true;
  })()`);
  await sleep(1200);

  const tokenShown = await evalJs(`(() => {
    const code = [...document.querySelectorAll('code.mcp-cell-mono')]
      .map((el) => (el.textContent || '').trim())
      .find((text) => text.startsWith('preview-export-token'));
    const note = (document.body.innerText || '');
    return {
      token: Boolean(code),
      once: note.includes('120 秒内一次性'),
      notKey: note.includes('不是') && note.includes('MCP key'),
      noPassword: note.includes('不含密码'),
    };
  })()`);
  record('点击后显示一次性令牌明文', clicked === true && tokenShown?.token === true);
  record('页面说明「一次性」', tokenShown?.once === true);
  record('页面说明「它不是 MCP key」', tokenShown?.notKey === true);
  record('页面重申「不含密码」', tokenShown?.noPassword === true);

  /*
   * 真负控：另起一个预览实例（同一构建），会话里**去掉** infra:connection:export-production。
   * 只验「有权限时按钮在」是半条命——权限门控写错成恒显示，靠正向断言永远抓不到。
   */
  const deniedPort = PORT + 1;
  const deniedPreview = spawn(process.execPath, ['scripts/flat-preview.mjs', String(deniedPort)], {
    stdio: 'ignore',
    env: {
      ...process.env,
      FLAT_PREVIEW_PORT: String(deniedPort),
      FLAT_PREVIEW_DENY_EXPORT_PROD: '1',
    },
  });
  try {
    await sleep(2500);
    await send('Page.navigate', { url: `http://127.0.0.1:${deniedPort}/index.html?t=${Date.now()}&mcp-tab=keys#/mcp` });
    await sleep(4000);
    // 负控也要页面健康：坏页面上「按钮不存在」是假阴性，必须排除
    const deniedHealth = await evalJs(`(() => {
      const text = document.body.innerText || '';
      return {
        panel: Boolean(document.querySelector('.page-panel')),
        permError: text.includes('操作权限加载失败') || text.includes('模拟后端不可用'),
      };
    })()`);
    const stillThere = deniedHealth?.panel && !deniedHealth?.permError
      ? await evalJs(`(() => [...document.querySelectorAll('button')]
        .some((b) => (b.innerText || '').trim() === '生产导出令牌'))()`)
      : 'unhealthy';
    record('无该权限时入口不渲染（真负控）', stillThere === false,
      `present=${stillThere}${stillThere === 'unhealthy' ? '（页面不健康，负控无效）' : ''}`);
  } finally {
    deniedPreview.kill();
  }

  const failures = results.filter((r) => !r.ok);
  console.log(`\n=== 汇总：${results.length - failures.length}/${results.length} 通过 ===`);
  if (failures.length) {
    failures.forEach((r) => console.log(`  - ${r.name}`));
    process.exitCode = 1;
  }
} finally {
  try { ws.close(); } catch { /* ignore */ }
  try { await fetch(`http://127.0.0.1:${CDP}/json/close/${page.id}`); } catch { /* ignore */ }
  preview.kill();
}
