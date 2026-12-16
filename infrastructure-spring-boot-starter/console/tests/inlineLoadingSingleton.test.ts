import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { stripComments } from './helpers/sourceText.ts';
import test from 'node:test';
import { connectionsImplementationSource } from './helpers/connectionsSource.ts';
import { resourceLocatorImplementationSource } from './helpers/resourceLocatorSource.ts';

/**
 * 行内加载行单例契约（2026-11-27「同类数据同一组件」）。
 *
 * 三处「小区域正在加载」同形不同配：保存视图下拉 / 验证记录 / 来源刷新排队——
 * 尺寸档不一（small vs 默认）且各带一次性容器类。统一 components/console/InlineLoading。
 * 与 PanelSkeleton 的分界：整面板首次加载给骨架；小动作等待用本组件。
 */
const read = (file: string) => stripComments(
  readFileSync(new URL(`../src/${file}`, import.meta.url), 'utf8'),
).replace(/\r\n/g, '\n');

const HOSTS = [
  /* 2026-12-07：连接页 ToolbarFilters 与资源页 ResourceLocatorPage 的「保存视图」菜单
     合并进唯一组件 SavedViewsMenu，行内加载由此承载。 */
  'components/SavedViewsMenu.tsx',
  'pages/ConnectionsPage.tsx',
  'features/resource-locator/RefreshSourceDrawer.tsx',
];

const SAVED_VIEWS_DELEGATORS = [
  'features/connections/ToolbarFilters.tsx',
  'pages/ResourceLocatorPage.tsx',
];

test('行内加载全部走 InlineLoading，保存视图宿主委托 SavedViewsMenu，不再 Spin+文案手拼', () => {
  for (const file of HOSTS) {
    const source = file === 'pages/ConnectionsPage.tsx' ? connectionsImplementationSource() : read(file);
    assert.match(source, /import \{ InlineLoading \} from/, `${file}：未 import InlineLoading`);
    assert.match(source, /<InlineLoading\b/, `${file}：没有 InlineLoading 使用点`);
    assert.doesNotMatch(
      source,
      /<Spin size="small" \/>\s*\n\s*<Typography\.Text type="secondary">/,
      `${file}：又出现 Spin + 次级文案的手拼加载行`,
    );
  }
  for (const file of SAVED_VIEWS_DELEGATORS) {
    const source = file === 'pages/ResourceLocatorPage.tsx'
      ? resourceLocatorImplementationSource()
      : read(file);
    assert.match(source, /<SavedViewsMenu\b/, `${file}：未委托共享 SavedViewsMenu`);
    assert.doesNotMatch(
      source,
      /<Spin size="small" \/>\s*\n\s*<Typography\.Text type="secondary">/,
      `${file}：又出现 Spin + 次级文案的手拼加载行`,
    );
  }
});

test('InlineLoading 基座：small 档 + status 语义 + 双根样式', () => {
  const source = read('components/console/InlineLoading.tsx');
  assert.match(source, /<Spin size="small" \/>/, '尺寸必须统一 small 档');
  assert.match(source, /role="status"/, '必须带 status 角色');
  assert.match(source, /aria-label=\{text\}/, '缺无障碍标签');
  assert.match(source, /console-inline-loading/, '缺统一类名');
  const css = readFileSync(new URL('../src/styles/control-plane.css', import.meta.url), 'utf8');
  assert.match(
    css,
    /body :is\(\.infra-console-shell, \.infra-console-layer, \.ant-dropdown, \.ant-select-dropdown, \.ant-popover, \.ant-modal\) \.console-inline-loading/,
    'CSS 必须双根（抽屉 portal 也命中）',
  );
});
