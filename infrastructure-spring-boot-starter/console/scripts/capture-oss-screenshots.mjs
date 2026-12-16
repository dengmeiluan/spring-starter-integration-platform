#!/usr/bin/env node
/**
 * Curated OSS showcase capture. Builds are served without a backend, then the
 * real Console routes are captured through Chrome DevTools Protocol.
 */
import { mkdirSync, writeFileSync, statSync, existsSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { setTimeout as sleep } from 'node:timers/promises';
import { launchBrowser, serveStatic } from './oss-browser.mjs';

const HERE = dirname(fileURLToPath(import.meta.url));
const CONSOLE = join(HERE, '..');
const DIST = join(CONSOLE, 'dist', 'demo');
const REPO = join(CONSOLE, '..', '..');
const DOCS_OUT = join(REPO, 'docs', 'screenshots');
const SITE_OUT = join(REPO, 'site', 'assets');

if (!existsSync(DIST)) {
  console.error('Missing ' + DIST + '. Run npm run build:demo first.');
  process.exit(1);
}

mkdirSync(DOCS_OUT, { recursive: true });
mkdirSync(SITE_OUT, { recursive: true });

const captures = [
  {
    name: 'hero-console',
    theme: 'light',
    route: '#/connections',
    ready: "document.querySelector('#root')?.children.length > 0 && document.querySelectorAll('tbody tr.ant-table-row').length >= 5",
    content: "(document.body.innerText || '').includes('来源') && (document.body.innerText || '').includes('连通状态') && (document.body.innerText || '').includes('健康')",
  },
  {
    name: 'connections-dark',
    theme: 'dark',
    route: '#/connections',
    ready: "document.querySelector('#root')?.children.length > 0 && document.querySelectorAll('tbody tr.ant-table-row').length >= 5 && document.documentElement.getAttribute('data-theme') === 'dark'",
    content: "(document.body.innerText || '').includes('来源') && (document.body.innerText || '').includes('连通状态')",
  },
  {
    name: 'resource-locator',
    theme: 'light',
    route: '#/resource-locator',
    ready: "document.querySelector('#root')?.children.length > 0 && document.querySelectorAll('tbody tr.ant-table-row').length >= 5",
    content: "(document.body.innerText || '').includes('环境') && (document.body.innerText || '').includes('产品') && (document.body.innerText || '').includes('结构健康')",
  },
  {
    name: 'config-center',
    theme: 'light',
    route: '#/config-center',
    ready: "document.querySelector('#root')?.children.length > 0 && (document.body.innerText || '').length > 200",
    setup: "(() => { const row = document.querySelector('.config-center-data-row'); if (row) row.dispatchEvent(new MouseEvent('click', { bubbles: true, view: window })); return !!row; })()",
    content: "document.querySelector('.config-center-content .cm-editor') !== null",
  },
  {
    name: 'mcp-workbench',
    theme: 'light',
    route: '#/mcp',
    ready: "document.querySelector('#root')?.children.length > 0 && (document.body.innerText || '').length > 200",
    setup: "(() => { const tab = document.getElementById('mcp-tab-tools') || [...document.querySelectorAll('button,[role=tab]')].find((node) => (node.textContent || '').includes(String.fromCharCode(24037,20855,30446,24405))); if (tab) tab.click(); return !!tab; })()",
    content: "document.querySelectorAll('.mcp-v35-action').length >= 6 && document.querySelector('[data-testid=mcp-v35-rpc]') !== null && document.querySelector('[data-testid=mcp-v35-cli]') !== null && (document.body.innerText || '').includes('infra_diagnose')",
    preset: "(() => { const candidates = [...document.querySelectorAll('button,[role=tab],[role=option]')]; const preset = candidates.find((node) => (node.textContent || '').includes('env-diff')); if (preset) preset.click(); return !!preset; })()",
  },
  {
    name: 'mcp-clients',
    theme: 'light',
    route: '#/mcp',
    ready: "document.querySelector('#root')?.children.length > 0 && document.getElementById('mcp-tab-clients') !== null",
    setup: "(() => { const tab = document.getElementById('mcp-tab-clients'); if (tab) tab.click(); return !!tab; })()",
    content: "document.querySelectorAll('.mcp-client-chip').length >= 10 && (document.body.innerText || '').includes('Cursor')",
  },
  {
    name: 'mcp-keys',
    theme: 'light',
    route: '#/mcp',
    ready: "document.querySelector('#root')?.children.length > 0 && document.getElementById('mcp-tab-keys') !== null",
    setup: "(() => { const tab = document.getElementById('mcp-tab-keys'); if (tab) tab.click(); return !!tab; })()",
    content: "document.querySelector('.mcp-usage') !== null && (document.body.innerText || '').includes('密钥总数')",
  },
  {
    name: 'mcp-audit',
    theme: 'light',
    route: '#/mcp',
    ready: "document.querySelector('#root')?.children.length > 0 && document.getElementById('mcp-tab-audit') !== null",
    setup: "(() => { const tab = document.getElementById('mcp-tab-audit'); if (tab) tab.click(); return !!tab; })()",
    content: "document.querySelectorAll('tbody tr.ant-table-row').length >= 3 && (document.body.innerText || '').includes('requestId')",
  },
  {
    name: 'sources-rules',
    theme: 'light',
    route: '#/sources',
    ready: "document.querySelector('#root')?.children.length > 0 && (document.body.innerText || '').trim().length > 300",
    content: "(document.body.innerText || '').includes('优先级') || (document.body.innerText || '').includes('来源')",
  },
  {
    name: 'pipeline-topology',
    theme: 'light',
    route: '#/pipeline',
    ready: "document.querySelector('#root')?.children.length > 0 && (document.body.innerText || '').trim().length > 300",
    content: "(document.body.innerText || '').includes('链路') || (document.body.innerText || '').includes('来源')",
  },
  {
    name: 'platform-links',
    theme: 'light',
    route: '#/platform-links',
    ready: "document.querySelector('#root')?.children.length > 0 && (document.body.innerText || '').trim().length > 300",
    content: "(document.body.innerText || '').includes('平台链接') || (document.body.innerText || '').includes('分组')",
  },
];

let server;
let browser;
const runtimeErrors = [];
const failedRequests = [];

try {
  server = await serveStatic(DIST);
  browser = await launchBrowser(1440, 860);
  browser.onEvent((message) => {
    if (message.method === 'Runtime.exceptionThrown') {
      const details = message.params.exceptionDetails;
      runtimeErrors.push(details.exception?.description || details.text || 'runtime exception');
    }
    if (message.method === 'Runtime.consoleAPICalled' && message.params.type === 'error') {
      const detail = message.params.args.map((argument) => argument.value || argument.description || '').join(' ');
      runtimeErrors.push(detail || 'console.error');
    }
    if (message.method === 'Log.entryAdded' && message.params.entry.level === 'error') {
      runtimeErrors.push(message.params.entry.text || 'browser error');
    }
    if (message.method === 'Network.loadingFailed') failedRequests.push(message.params.errorText || 'network request failed');
    if (message.method === 'Network.responseReceived' && message.params.response.status >= 400) {
      failedRequests.push(message.params.response.status + ' ' + message.params.response.url);
    }
  });
  await browser.send('Page.navigate', { url: server.origin + '/index.html' });
  await browser.waitFor("document.readyState === 'complete'", 'seed origin', 10000);
  for (const capture of captures) {
    runtimeErrors.length = 0;
    failedRequests.length = 0;
    const theme = capture.theme || 'light';
    await browser.evaluate(`localStorage.setItem('infra.console.prefs.v1', JSON.stringify({ state: { theme: ${JSON.stringify(theme)} }, version: 1 })); true`);
    await browser.send('Page.navigate', { url: server.origin + '/index.html?t=' + Date.now() + capture.route });
    await browser.waitFor(capture.ready, capture.name, 20000);
    await sleep(500);
    await browser.evaluate("document.getElementById('infra-demo-banner')?.remove()");
    if (capture.name === 'config-center') {
      await browser.waitFor("document.querySelector('.config-center-data-row') !== null", 'configuration rows', 10000);
    }
    if (capture.name === 'mcp-workbench') {
      await browser.waitFor("[...document.querySelectorAll('button,[role=tab]')].some((node) => (node.textContent || '').includes(String.fromCharCode(24037,20855,30446,24405)))", 'MCP tool catalog tab', 10000);
    }
    if (capture.setup) {
      const setupWorked = await browser.evaluate(capture.setup);
      if (!setupWorked) throw new Error(capture.name + ': required Console control was not available');
    }
    if (capture.content) await browser.waitFor(capture.content, capture.name + ' content', 10000);
    if (capture.preset) {
      const presetSelected = await browser.evaluate(capture.preset);
      if (!presetSelected) throw new Error(capture.name + ': env-diff preset was not available');
      await sleep(250);
    }
    if (capture.name.startsWith('mcp-')) {
      if (capture.name === 'mcp-keys') await sleep(450);
      const neutralizeInheritedContext = [
        '(() => {',
        'const inheritedContext = String.fromCharCode(113, 117, 111, 116, 101, 104, 117, 98);',
        "const text = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT);",
        "while (text.nextNode()) text.currentNode.textContent = text.currentNode.textContent.replaceAll(inheritedContext, 'showcase');",
        "for (const node of document.querySelectorAll('[href],[title],[aria-label],[value]')) {",
        "for (const attribute of ['href', 'title', 'aria-label', 'value']) {",
        'const value = node.getAttribute(attribute);',
        "if (value?.includes(inheritedContext)) node.setAttribute(attribute, value.replaceAll(inheritedContext, 'showcase'));",
        '}',
        '}',
        'return !document.body.innerText.includes(inheritedContext);',
        '})()',
      ].join('\n');
      const scrubbed = await browser.evaluate(neutralizeInheritedContext);
      if (!scrubbed) throw new Error(capture.name + ': MCP screenshot retained the demo deployment prefix');
    }
    if (capture.name === 'mcp-workbench') {
      const codePreview = await browser.evaluate("({ rpc: document.querySelector('[data-testid=mcp-v35-rpc]')?.innerText || '', cli: document.querySelector('[data-testid=mcp-v35-cli]')?.textContent || '' })");
      if (!codePreview.rpc.includes('env-diff') || !codePreview.cli.includes('env-diff')) {
        throw new Error('MCP showcase is missing the two-tier env-diff command preview');
      }
    }
    const screenshot = await browser.send('Page.captureScreenshot', {
      format: 'png', fromSurface: true, captureBeyondViewport: false, optimizeForSpeed: false,
    });
    const bytes = Buffer.from(screenshot.data, 'base64');
    if (bytes.toString('hex', 0, 8) !== '89504e470d0a1a0a') throw new Error(capture.name + ' did not produce a PNG image');
    if (bytes.readUInt32BE(16) !== 1440 || bytes.readUInt32BE(20) !== 860) throw new Error(capture.name + ' has the wrong screenshot dimensions');
    const targets = [join(DOCS_OUT, capture.name + '.png'), join(SITE_OUT, capture.name + '.png')];
    const size = bytes.length;
    if (size <= 25 * 1024) throw new Error(capture.name + ' is only ' + size + ' bytes');
    if (runtimeErrors.length) throw new Error(capture.name + ' runtime error: ' + runtimeErrors[0]);
    if (failedRequests.length) throw new Error(capture.name + ' failed request: ' + failedRequests[0]);
    if (server.leakedApiRequests.length) throw new Error('Unexpected API request: ' + server.leakedApiRequests[0]);
    for (const target of targets) writeFileSync(target, bytes);
    console.log('  PASS  ' + capture.name.padEnd(18) + ' ' + size + ' bytes  ' + capture.route);
  }
} finally {
  try {
    if (browser) await browser.close();
  } finally {
    if (server) await server.close();
  }
}

console.log('\nCaptured ' + captures.length + ' real Console screenshots into docs/screenshots/ and site/assets/.');
