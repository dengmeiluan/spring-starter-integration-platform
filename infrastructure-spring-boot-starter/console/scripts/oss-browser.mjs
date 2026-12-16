/**
 * Shared zero-backend static server and isolated Chromium/CDP lifecycle for OSS capture and Pages verification.
 */
import { spawn } from 'node:child_process';
import { existsSync, mkdtempSync, readFileSync, rmSync, statSync } from 'node:fs';
import { createServer } from 'node:http';
import { tmpdir } from 'node:os';
import { extname, isAbsolute, join, relative, resolve } from 'node:path';
import { setTimeout as sleep } from 'node:timers/promises';

const MIME = {
  '.html': 'text/html; charset=utf-8',
  '.js': 'text/javascript; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.json': 'application/json; charset=utf-8',
  '.svg': 'image/svg+xml',
  '.woff2': 'font/woff2',
  '.png': 'image/png',
  '.ico': 'image/x-icon',
};

export async function serveStatic(directory) {
  const root = resolve(directory);
  const leakedApiRequests = [];
  const server = createServer((request, response) => {
    let pathname;
    try {
      pathname = decodeURIComponent(new URL(request.url, 'http://localhost').pathname);
    } catch {
      response.writeHead(400).end();
      return;
    }
    if (pathname.includes('/api/')) {
      leakedApiRequests.push(pathname);
      response.writeHead(404).end('no backend in demo');
      return;
    }
    let file = resolve(root, `.${pathname}`);
    const fromRoot = relative(root, file);
    if (fromRoot.startsWith('..') || isAbsolute(fromRoot)) {
      response.writeHead(403).end();
      return;
    }
    if (existsSync(file) && statSync(file).isDirectory()) file = join(file, 'index.html');
    if (!existsSync(file) && extname(pathname)) {
      response.writeHead(404).end();
      return;
    }
    if (!existsSync(file)) {
      file = join(root, pathname.startsWith('/demo/') ? 'demo/index.html' : 'index.html');
    }
    if (!existsSync(file)) {
      response.writeHead(404).end();
      return;
    }
    response.writeHead(200, { 'content-type': MIME[extname(file)] || 'application/octet-stream' });
    response.end(readFileSync(file));
  });
  await new Promise((accept, reject) => {
    server.once('error', reject);
    server.listen(0, '127.0.0.1', accept);
  });
  return {
    origin: `http://127.0.0.1:${server.address().port}`,
    leakedApiRequests,
    async close() {
      server.closeAllConnections();
      await new Promise((accept) => server.close(accept));
    },
  };
}

export async function launchBrowser(width, height) {
  // Keep verify-demo-site.mjs candidates, with macOS and local installs added.
  const candidates = [
    process.env.CHROME_PATH,
    '/usr/bin/google-chrome',
    '/usr/bin/google-chrome-stable',
    '/usr/bin/chromium-browser',
    '/usr/bin/chromium',
    'C:/Program Files/Google/Chrome/Application/chrome.exe',
    'C:/Program Files (x86)/Google/Chrome/Application/chrome.exe',
    process.env.LOCALAPPDATA && join(process.env.LOCALAPPDATA, 'Google/Chrome/Application/chrome.exe'),
    '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome',
    '/Applications/Chromium.app/Contents/MacOS/Chromium',
  ];
  const executable = candidates.find((candidate) => candidate && existsSync(candidate));
  if (!executable) throw new Error('Chrome/Chromium not found. Set CHROME_PATH to the browser executable.');
  const profile = mkdtempSync(join(tmpdir(), 'infra-oss-chrome-'));
  const chrome = spawn(executable, [
    '--remote-debugging-port=0', '--headless=new', '--no-first-run',
    '--no-default-browser-check', '--no-sandbox', '--disable-gpu',
    '--disable-dev-shm-usage', '--hide-scrollbars',
    `--window-size=${width},${height}`, '--force-device-scale-factor=1',
    `--user-data-dir=${profile}`, 'about:blank',
  ], { stdio: 'ignore', windowsHide: true });
  let launchError;
  chrome.on('error', (error) => { launchError = error; });
  let ws;
  let nextId = 0;
  const pending = new Map();
  const listeners = new Set();
  const send = (method, params = {}) => new Promise((accept, reject) => {
    const id = ++nextId;
    const timer = setTimeout(() => {
      pending.delete(id);
      reject(new Error(`CDP timeout: ${method}`));
    }, 20000);
    timer.unref();
    pending.set(id, { accept, reject, timer });
    ws.send(JSON.stringify({ id, method, params }));
  });
  async function close() {
    if (ws?.readyState === WebSocket.OPEN) {
      await send('Browser.close').catch(() => {});
      ws.close();
    }
    if (chrome.exitCode === null && chrome.signalCode === null) {
      await Promise.race([new Promise((accept) => chrome.once('exit', accept)), sleep(1500)]);
      if (chrome.exitCode === null && chrome.signalCode === null) chrome.kill();
    }
    for (const entry of pending.values()) {
      clearTimeout(entry.timer);
      entry.reject(new Error('Browser closed'));
    }
    pending.clear();
    rmSync(profile, { recursive: true, force: true, maxRetries: 8, retryDelay: 150 });
  }
  try {
    const deadline = Date.now() + 30000;
    let target;
    while (Date.now() < deadline && !target) {
      if (launchError) throw launchError;
      if (chrome.exitCode !== null) throw new Error(`Chrome exited with code ${chrome.exitCode}`);
      try {
        const port = readFileSync(join(profile, 'DevToolsActivePort'), 'utf8').split(/\r?\n/)[0];
        const response = await fetch(`http://127.0.0.1:${port}/json/list`);
        const targets = await response.json();
        target = targets.find((item) => item.type === 'page');
      } catch {
        // Chrome writes DevToolsActivePort after its isolated profile is ready.
      }
      if (!target) await sleep(100);
    }
    if (!target) throw new Error(`Chrome did not expose a CDP page (${executable})`);
    ws = new WebSocket(target.webSocketDebuggerUrl);
    await new Promise((accept, reject) => {
      ws.addEventListener('open', accept, { once: true });
      ws.addEventListener('error', reject, { once: true });
    });
    ws.addEventListener('message', (event) => {
      const message = JSON.parse(event.data);
      const entry = pending.get(message.id);
      if (entry) {
        clearTimeout(entry.timer);
        pending.delete(message.id);
        if (message.error) entry.reject(new Error(`${message.error.message}`));
        else entry.accept(message.result);
      }
      for (const listener of listeners) listener(message);
    });
    ws.addEventListener('close', () => {
      for (const entry of pending.values()) {
        clearTimeout(entry.timer);
        entry.reject(new Error('CDP socket closed'));
      }
      pending.clear();
    });
    await send('Page.enable');
    await send('Runtime.enable');
    await send('Network.enable');
    await send('Log.enable');
    await send('Emulation.setDeviceMetricsOverride', { width, height, deviceScaleFactor: 1, mobile: false });
    const evaluate = async (expression) => {
      const result = await send('Runtime.evaluate', { expression, returnByValue: true, awaitPromise: true, userGesture: true });
      if (result.exceptionDetails) {
        throw new Error(result.exceptionDetails.exception?.description || result.exceptionDetails.text);
      }
      return result.result.value;
    };
    const waitFor = async (expression, description, timeout = 15000) => {
      const expires = Date.now() + timeout;
      while (Date.now() < expires) {
        if (await evaluate(expression)) return;
        await sleep(100);
      }
      throw new Error(`Timed out waiting for ${description}`);
    };
    return { send, evaluate, waitFor, close, onEvent: (listener) => listeners.add(listener) };
  } catch (error) {
    await close();
    throw error;
  }
}
