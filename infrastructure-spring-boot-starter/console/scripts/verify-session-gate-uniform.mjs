#!/usr/bin/env node
/**
 * 「无会话」时 7 个 tab 必须一致地给出会话门，而不是停在骨架屏（2026-11-28）。
 *
 * <p>实测缺陷：PipelinePage 的门控是 {@code if (!permissionsLoaded) return <Skeleton/>}，
 * 而 {@code markSessionExpired} 恰好把 permissionsLoaded 复位成 false——没 token 时
 * 该判断永远为真，页面**永远转圈**，连 ConsoleSessionGate 都看不到；其余 6 页则直接
 * 显示「未建立控制台会话」。同一状态下 6 页给文案、1 页转圈，就是用户说的不统一。</p>
 *
 * <p>判据：每个路由的可见 keepalive 宿主里必须出现会话门文案，且不得残留 ant-skeleton。</p>
 *
 * 用法：node scripts/verify-session-gate-uniform.mjs
 * 前置：vite build 后的 flat-preview（PREVIEW_PORT，默认 8897）。
 */
import { createRequire } from 'node:module';

const require = createRequire(import.meta.url);
const { chromium } = require('playwright');

const PORT = Number(process.env.PREVIEW_PORT || 8897);
const BASE = `http://127.0.0.1:${PORT}/index.html`;

const ROUTES = [
  'connections',
  'resource-locator',
  'sources',
  'platform-links',
  'pipeline',
  'config-center',
  'mcp',
];

const GATE_TEXT = '未建立控制台会话';

const browser = await chromium.launch();
const page = await browser.newPage();
const results = [];
const record = (name, ok, detail) => {
  results.push({ name, ok, detail });
  console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}  ${detail ?? ''}`);
};

await page.goto(`${BASE}#/connections`, { waitUntil: 'networkidle' });
await page.waitForTimeout(1200);

for (const route of ROUTES) {
  await page.evaluate((h) => { window.location.hash = `#/${h}`; }, route);
  await page.waitForTimeout(1400);
  const state = await page.evaluate(() => {
    const visible = [...document.querySelectorAll('.infra-keepalive-page')]
      .filter((el) => !el.hasAttribute('hidden'));
    const root = visible[visible.length - 1];
    if (!root) return { found: false };
    return {
      found: true,
      text: (root.innerText || '').replace(/\s+/g, ' ').trim(),
      skeleton: Boolean(root.querySelector('.ant-skeleton')),
    };
  });
  const hasGate = state.found && state.text.includes('未建立控制台会话');
  record(`${route}.sessionGate`, hasGate,
    state.found ? `text="${state.text.slice(0, 24)}"` : '（无可见宿主）');
  record(`${route}.noStuckSkeleton`, state.found && !state.skeleton,
    `skeleton=${state.skeleton}`);
}

await browser.close();
const failed = results.filter((r) => !r.ok).length;
console.log(`\n=== 无会话态一致性：${results.length - failed}/${results.length} 通过 ===`);
process.exit(failed === 0 ? 0 : 1);
