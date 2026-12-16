#!/usr/bin/env node
/**
 * Assemble the exact GitHub Pages tree and verify the landing page and bundled
 * backend-free demo in real desktop and mobile Chromium viewports.
 */
import { cpSync, existsSync, mkdirSync, rmSync, statSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { setTimeout as sleep } from 'node:timers/promises';
import { launchBrowser, serveStatic } from './oss-browser.mjs';

const HERE = dirname(fileURLToPath(import.meta.url));
const CONSOLE = join(HERE, '..');
const REPO = join(CONSOLE, '..', '..');
const SITE = join(REPO, 'site');
const DEMO = join(CONSOLE, 'dist', 'demo');
const OUTPUT = join(CONSOLE, 'dist', 'pages');
const SHOTS = [
  'mcp-workbench',
  'mcp-clients',
  'mcp-keys',
  'mcp-audit',
  'hero-console',
  'connections-dark',
  'resource-locator',
  'config-center',
  'sources-rules',
  'pipeline-topology',
  'platform-links',
];

if (!existsSync(join(SITE, 'index.html'))) throw new Error('Missing site/index.html');
if (!existsSync(join(DEMO, 'index.html'))) throw new Error('Missing dist/demo. Run npm run build:demo first.');
rmSync(OUTPUT, { recursive: true, force: true });
mkdirSync(OUTPUT, { recursive: true });
cpSync(SITE, OUTPUT, { recursive: true });
cpSync(DEMO, join(OUTPUT, 'demo'), { recursive: true });

let server;
const errors = [];
const failedRequests = [];
let browser;

try {
  server = await serveStatic(OUTPUT);
  for (const [width, height, name] of [[1440, 900, 'desktop'], [390, 844, 'mobile'], [375, 844, 'narrow'], [768, 1024, 'tablet'], [1024, 768, 'compact']]) {
    errors.length = 0;
    failedRequests.length = 0;
    browser = await launchBrowser(width, height);
    browser.onEvent((message) => {
      if (message.method === 'Runtime.exceptionThrown') {
        const details = message.params.exceptionDetails;
        errors.push(details.exception?.description || details.text || 'runtime exception');
      }
      if (message.method === 'Runtime.consoleAPICalled' && message.params.type === 'error') {
        const detail = message.params.args.map((argument) => argument.value || argument.description || '').join(' ');
        errors.push(detail || 'console.error');
      }
      if (message.method === 'Log.entryAdded' && message.params.entry.level === 'error') {
        errors.push(message.params.entry.text || 'console error');
      }
      if (message.method === 'Network.loadingFailed') failedRequests.push(message.params.errorText || 'network failure');
      if (message.method === 'Network.responseReceived' && message.params.response.status >= 400) {
        failedRequests.push(message.params.response.status + ' ' + message.params.response.url);
      }
    });
    await browser.send('Page.navigate', { url: server.origin + '/?t=' + Date.now() });
    await browser.waitFor("document.querySelector('[data-workbench-tab]') !== null", name + ' landing page', 20000);
    await browser.waitFor("document.querySelectorAll('[data-gallery-image]').length === 1", name + ' gallery', 10000);
    await sleep(200);
    const landingResponse = await fetch(server.origin + '/');
    if (landingResponse.status !== 200) throw new Error(name + ': / returned HTTP ' + landingResponse.status);

    const tabExpression = [
      '(async () => {',
      "const tabs = [...document.querySelectorAll('[data-workbench-tab]')];",
      'const modes = [];',
      'for (const tab of tabs) {',
      'tab.click();',
      'await new Promise((resolve) => requestAnimationFrame(() => requestAnimationFrame(resolve)));',
      'modes.push({ selected: tab.getAttribute("aria-selected") === "true", label: document.querySelector("[data-workbench-label]")?.textContent?.trim() || "", code: document.querySelector("[data-workbench-code]")?.textContent?.trim() || "" });',
      '}',
      'tabs[2]?.click();',
      'await new Promise((resolve) => requestAnimationFrame(resolve));',
      'const keyboard = [];',
      'async function press(key) {',
      'const before = tabs.findIndex((tab) => tab.getAttribute("aria-selected") === "true");',
      'tabs[before]?.focus();',
      'tabs[before]?.dispatchEvent(new KeyboardEvent("keydown", { key, bubbles: true }));',
      'await new Promise((resolve) => requestAnimationFrame(resolve));',
      'const current = tabs.findIndex((tab) => tab.getAttribute("aria-selected") === "true");',
      'keyboard.push({ key, current, moved: current !== before, focusMatches: document.activeElement === tabs[current], singular: tabs.filter((tab) => tab.getAttribute("aria-selected") === "true").length === 1 });',
      '}',
      'for (const key of ["ArrowUp", "ArrowDown", "ArrowLeft", "ArrowRight", "End", "Home"]) await press(key);',
      'return { count: tabs.length, modes, keyboard };',
      '})()',
    ].join('\n');
    const tabReport = await browser.evaluate(tabExpression);
    if (tabReport.count !== 6 || tabReport.modes.some((mode) => !mode.selected || mode.label.length < 2 || mode.code.length < 24)) {
      throw new Error(name + ': six workbench tabs did not render distinct, complete mode content');
    }
    if (new Set(tabReport.modes.map((mode) => mode.code)).size !== 6
      || tabReport.keyboard.length !== 6
      || tabReport.keyboard.some((key) => !key.focusMatches || !key.singular || (key.key.startsWith('Arrow') && !key.moved))
      || tabReport.keyboard[4].current !== 5
      || tabReport.keyboard[5].current !== 0) {
      throw new Error(name + ': workbench payloads duplicate or keyboard tab selection is not singular');
    }

    const galleryExpression = [
      '(async () => {',
      "const tabs = [...document.querySelectorAll('[data-gallery-tab]')];",
      'const shots = [];',
      'for (const tab of tabs) {',
      'tab.click();',
      'await new Promise((resolve) => requestAnimationFrame(() => requestAnimationFrame(resolve)));',
      'const image = document.querySelector("[data-gallery-image]");',
      'if (!image.complete) await new Promise((resolve, reject) => { image.onload = resolve; image.onerror = reject; });',
      'shots.push({ selected: tab.getAttribute("aria-selected") === "true", src: image.currentSrc, width: image.naturalWidth, height: image.naturalHeight });',
      '}',
      'return { count: tabs.length, shots };',
      '})()',
    ].join('\n');
    const galleryReport = await browser.evaluate(galleryExpression);
    const expectedImages = SHOTS.map((shot) => '/assets/' + shot + '.png');
    if (galleryReport.count !== SHOTS.length
      || galleryReport.shots.some((shot) => !shot.selected || shot.width !== 1440 || shot.height !== 860)
      || new Set(galleryReport.shots.map((shot) => new URL(shot.src).pathname)).size !== SHOTS.length
      || expectedImages.some((expected) => !galleryReport.shots.some((shot) => new URL(shot.src).pathname.endsWith(expected)))) {
      throw new Error(name + ': gallery does not contain all ' + SHOTS.length + ' unique 1440x860 real screenshots');
    }
    for (const shot of SHOTS) {
      const filepath = join(OUTPUT, 'assets', shot + '.png');
      if (!existsSync(filepath) || statSync(filepath).size <= 25 * 1024) throw new Error('Missing or too small landing screenshot ' + shot + '.png');
    }

    const langBefore = await browser.evaluate('({ lang: document.documentElement.lang, heading: document.querySelector("main h1")?.innerText || "" })');
    await browser.evaluate("document.querySelector('[data-language-toggle]').click()");
    const langAfter = await browser.evaluate('({ lang: document.documentElement.lang, heading: document.querySelector("main h1")?.innerText || "" })');
    await browser.evaluate("document.querySelector('[data-language-toggle]').click()");
    const langRestored = await browser.evaluate('({ lang: document.documentElement.lang, heading: document.querySelector("main h1")?.innerText || "" })');
    if (langBefore.lang === langAfter.lang || langBefore.heading === langAfter.heading
      || langBefore.lang !== langRestored.lang || langBefore.heading !== langRestored.heading
      || !['en', 'zh-CN', 'zh'].includes(langAfter.lang)) {
      throw new Error(name + ': language switch failed to toggle and restore document.lang');
    }
    const overflow = await browser.evaluate('({ viewport: innerWidth, document: document.documentElement.scrollWidth })');
    if (overflow.document > overflow.viewport) throw new Error(name + ': horizontal overflow ' + overflow.document + ' > ' + overflow.viewport);
    console.log('  PASS  ' + name.padEnd(8) + ' landing HTTP 200, 6 workbench modes, ' + SHOTS.length + ' loaded screenshots, language switch, no overflow');

    for (const route of (width === 1440 || width === 390 ? ['connections', 'mcp'] : [])) {
      await browser.send('Page.navigate', { url: server.origin + '/demo/?t=' + Date.now() + '#/' + route });
      await browser.waitFor("document.querySelector('#root')?.children.length > 0 && (document.body.innerText || '').trim().length > 200", '/demo/#/' + route, 20000);
      const state = await browser.evaluate("({ rootChildren: document.querySelector('#root')?.children.length ?? 0, textLength: (document.body.innerText || '').trim().length, hash: location.hash })");
      if (state.hash !== '#/' + route || state.rootChildren < 1 || state.textLength <= 200) {
        throw new Error(name + ': /demo/#/' + route + ' did not render cleanly');
      }
    }
    if (server.leakedApiRequests.length) throw new Error('Leaked API requests: ' + server.leakedApiRequests.join(', '));
    if (errors.length) throw new Error(name + ': browser runtime/console error: ' + errors[0]);
    if (failedRequests.length) throw new Error(name + ': browser request failed: ' + failedRequests[0]);
    console.log('  PASS  ' + name.padEnd(8) + ' /demo/#/connections and /demo/#/mcp, 0 API leaks, 0 runtime errors, 0 failed requests');
    await browser.close();
    browser = null;
  }
} finally {
  try {
    if (browser) await browser.close();
  } finally {
    if (server) await server.close();
  }
}

console.log('\nPages assembly verified at 1440x900, 1024x768, 768x1024, 390x844 and 375x844.');
