import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

// 第二十六轮（2026-09-05）面板复制契约：八面元信息面板的值/单元格点击复制——
// 渲染器 onCopy 注入式（message 上下文留页面层）、'—' 占位不复制、
// 页面接线 copySafeIdentifier（manualCopy 兜底+内容摘要 toast 第十九轮防线）。

const rendererSource = readFileSync(
  new URL('../src/components/ResourceDetailPanels.tsx', import.meta.url),
  'utf8',
);
const pageSource = readFileSync(
  new URL('../src/pages/ResourceLocatorPage.tsx', import.meta.url),
  'utf8',
);
const cssSource = readFileSync(
  new URL('../src/styles/detail-drawer.css', import.meta.url),
  'utf8',
);

test('panel renderer exposes onCopy and guards placeholder values', () => {
  assert.ok(rendererSource.includes('onCopy?: (value: string, label: string) => void'));
  assert.ok(rendererSource.includes("value === COPYABLE_PLACEHOLDER"));
  assert.ok(rendererSource.includes('infra-panel-copyable'));
  // KV 与 CHILD_TABLE 两型都接线（METRICS 不接——指标卡片点击复制语义弱）。
  // 第二十七轮起 ChildTable 增 panelKind/onNavigate（跳转语义位），归一空白后断言。
  const normalized = rendererSource.replace(/\s+/g, ' ');
  assert.ok(normalized.includes(
    '<KvTable section={section} onCopy={onCopy} sparklineOf={sparklineOf} />'));
  assert.ok(normalized.includes(
    '<ChildTable section={section} panelKind={panelKind} onCopy={onCopy} onNavigate={onNavigate} colWidths={colWidths} startPanelColumnResize={startPanelColumnResize} resetPanelColumnWidth={resetPanelColumnWidth} />'));
});

test('resource page injects copySafeIdentifier into panels', () => {
  assert.ok(pageSource.includes('onCopy={copySafeIdentifier}'));
  // 216 批：copiedPreview 直用改为 copiedToastText 统一出口（unverified 自救指引）
  assert.ok(pageSource.includes("import { copyWithManualFallback, copiedToastText } from '../utils/manualCopy'"));
});

test('copyable hover affordance exists in panel css', () => {
  assert.ok(cssSource.includes('.infra-panel-copyable { cursor: copy; }'));
  assert.ok(cssSource.includes('.infra-panel-copyable:hover'));
});

test('第三十七轮：复制整份面板 JSON——注入式回调+空态守卫+页面接线', () => {
  // 渲染器：onCopyJson 可选注入（未注入不渲染按钮），panels 非空守卫
  const normalized = rendererSource.replace(/\s+/g, ' ');
  assert.ok(normalized.includes('onCopyJson?: (json: string, label: string) => void'));
  assert.ok(normalized.includes('{onCopyJson && panels ? ('));
  assert.ok(normalized.includes('JSON.stringify(panels.sections, null, 2)'));
  // 页面接线：复用 copySafeIdentifier 链（19 轮加固的手动兜底+摘要 toast）
  assert.ok(pageSource.includes("onCopyJson={(json, label) => void copySafeIdentifier(json, label)}"));
});
