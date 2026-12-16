#!/usr/bin/env node
/**
 * 可达性检查的**自包含入口**：自己起预览站 + 自己起 headless Chrome，跑完再收拾干净。
 *
 * <p>为什么需要这个包装：`verify-host-height.mjs` 假设「预览站与带 CDP 的 Chrome 都已就绪」——
 * 那在本地靠手工起，在 CI 里没人给你起。于是那一整组断言长期只能手动跑，
 * 也就等于「没有把关」：第 66 轮审计页 KPI 被裁，正是断言没跑的结果。
 *
 * <p>这里把三件事串起来：spawn preview → spawn chrome --headless --remote-debugging-port →
 * 等两边都活着 → 起子进程跑守卫 → 无论成败都收掉。
 *
 * <p>Chrome 路径按 `CHROME_PATH` → 平台常见路径依次找；找不到就**明确报错并给出安装提示**，
 * 而不是静默跳过——静默跳过会让 CI 看起来全绿。
 */
import { spawn } from 'node:child_process';
import { existsSync } from 'node:fs';
import { join } from 'node:path';
import { tmpdir } from 'node:os';
import { setTimeout as sleep } from 'node:timers/promises';

import { previewPort } from './previewPort.mjs';

const PREVIEW_PORT = previewPort();
const CDP_PORT = Number(process.env.CDP_PORT || 9333);
const CANDIDATES = [
  process.env.CHROME_PATH,
  'C:/Program Files/Google/Chrome/Application/chrome.exe',
  'C:/Program Files (x86)/Google/Chrome/Application/chrome.exe',
  '/usr/bin/google-chrome',
  '/usr/bin/google-chrome-stable',
  '/usr/bin/chromium',
  '/usr/bin/chromium-browser',
  '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome',
].filter(Boolean);

function findChrome() {
  return CANDIDATES.find((path) => existsSync(path)) ?? null;
}

async function waitFor(url, label, timeoutMs = 30000) {
  const deadline = Date.now() + timeoutMs;
  while (Date.now() < deadline) {
    try {
      const response = await fetch(url);
      if (response.ok) return true;
    } catch {
      // 还没起来
    }
    await sleep(300);
  }
  throw new Error(`${label} 在 ${timeoutMs}ms 内没有就绪：${url}`);
}

async function main() {
  const chromePath = findChrome();
  if (!chromePath) {
    console.error('[FAIL] 找不到 Chrome。设置 CHROME_PATH，或安装 Chrome/Chromium。');
    console.error('       候选路径：' + CANDIDATES.join(' | '));
    process.exit(1);
  }

  const preview = spawn(process.execPath, ['scripts/flat-preview.mjs', String(PREVIEW_PORT)], {
    stdio: 'ignore',
  });
  const chrome = spawn(chromePath, [
    '--headless=new',
    `--remote-debugging-port=${CDP_PORT}`,
    '--no-first-run',
    '--no-sandbox',
    '--disable-gpu',
    `--user-data-dir=${process.env.CHROME_PROFILE || join(tmpdir(), 'infra-reachability-profile')}`,
  ], { stdio: 'ignore' });

  let code = 1;
  try {
    await waitFor(`http://127.0.0.1:${PREVIEW_PORT}/index.html`, '预览站');
    await waitFor(`http://127.0.0.1:${CDP_PORT}/json/version`, 'Chrome CDP');
    console.log(`预览站 :${PREVIEW_PORT} 与 CDP :${CDP_PORT} 就绪，开始可达性检查…\n`);

    code = await new Promise((resolve) => {
      const guard = spawn(process.execPath, ['scripts/verify-host-height.mjs'], {
        stdio: 'inherit',
        env: {
          ...process.env,
          CDP_PORT: String(CDP_PORT),
          APP_URL: `http://127.0.0.1:${PREVIEW_PORT}/index.html`,
        },
      });
      guard.on('exit', (exitCode) => resolve(exitCode ?? 1));
    });
  } finally {
    preview.kill('SIGKILL');
    chrome.kill('SIGKILL');
  }
  process.exit(code);
}

main().catch((error) => {
  console.error(`[FAIL] ${error.message}`);
  process.exit(1);
});
