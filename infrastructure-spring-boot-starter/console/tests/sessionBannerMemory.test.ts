import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

// 记忆性 #10（2026-09-05）+ 权限可疑点 4 透明化（2026-09-05）契约：
// 横幅关闭记忆 sessionStorage 化（hook 存在+两页接线+独立 key+降级守卫），
// 三段能力面板的「快照时点」口径标注锚定（拿走标注=对账口径失明）。

const hookSource = readFileSync(
  new URL('../src/hooks/useSessionDismissedBanners.ts', import.meta.url),
  'utf8',
);
const connectionsSource = readFileSync(
  new URL('../src/pages/ConnectionsPage.tsx', import.meta.url),
  'utf8',
);
const locatorSource = readFileSync(
  new URL('../src/pages/ResourceLocatorPage.tsx', import.meta.url),
  'utf8',
);

test('session banner hook persists through sessionStorage with degraded fallback', () => {
  assert.ok(hookSource.includes('sessionStorage.getItem'));
  assert.ok(hookSource.includes('sessionStorage.setItem'));
  // node/私密模式无 storage 时不抛（静默降级组件态）
  assert.ok(hookSource.includes('catch'));
  // 持久化的是数组 JSON，且只存 string 元素（脏数据过滤）
  assert.ok(hookSource.includes('JSON.parse'));
  assert.ok(hookSource.includes('typeof value === \'string\''));
});

test('both pages wire the session-dismissed banners with distinct storage keys', () => {
  assert.ok(connectionsSource.includes('useSessionDismissedBanners('));
  assert.ok(connectionsSource.includes('infra.connections.dismissedBanners.v1'));
  assert.ok(locatorSource.includes('useSessionDismissedBanners('));
  assert.ok(locatorSource.includes('infra.locator.dismissedBanners.v1'));
  // 旧组件态实现不应残留（回退=刷新重弹，#10 失效）
  assert.ok(!connectionsSource.includes(
    'const [dismissedBanners, setDismissedBanners] = useState'));
  assert.ok(!locatorSource.includes(
    'const [dismissedBanners, setDismissedBanners] = useState'));
});

test('permission enumeration panel carries snapshot-time caveat', () => {
  assert.ok(connectionsSource.includes('能力口径：快照时点'));
  // 标注必须锚定快照时间字段（拿掉时间=口径声明退化成空话）
  assert.ok(connectionsSource.includes('selected.lastVerifiedAt'));
  assert.ok(connectionsSource.includes('与实时判定可能存在时窗差'));
});
