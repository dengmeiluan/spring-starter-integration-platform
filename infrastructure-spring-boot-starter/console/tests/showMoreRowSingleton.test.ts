import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { stripComments } from './helpers/sourceText.ts';
import test from 'node:test';
import { mcpAccessImplementationSource } from './helpers/mcpAccessSource.ts';
import { resourceLocatorImplementationSource } from './helpers/resourceLocatorSource.ts';

/**
 * 「显示更多 / 加载更多」页脚单例契约（2026-11-27「同类数据同一组件」）。
 *
 * 收敛前：同一件事 9 处出口、3 套实现——配置中心三面板各抄一份手写 `<button>` +
 * 内联样式（其中一份多写 fontSize 12，同款控件字阶不一致；手写版无 hover 态），
 * 配置中心页内三处手写按钮共用一个**从未定义过 CSS 的死类名** config-center-xns-more，
 * 来源页/平台链接页/跨源抽屉用 antd `Button type="text"`——间距/字阶/加载语义全不同。
 *
 * 收敛后：{@link ShowMoreRow} 一份组件、block（列表页脚整行，顶部分隔线）与
 * inline（随文出口）两个布局变体；悬停/焦点/加载/禁用态走 .console-show-more 类。
 * 文案与剩余计数留在各宿主（数字口径各页不同，不搬）。
 */
const read = (file: string) => stripComments(
  readFileSync(new URL(`../src/${file}`, import.meta.url), 'utf8'),
).replace(/\r\n/g, '\n');

/** 仍保留轻量化「显示更多」出口的非表格 UI 列表（左侧导航栏 / 下拉筛选弹层）。
 * 2026-12-08：ConfigCenterPage 已彻底拆除旧左侧分组栏，不再使用 ShowMoreRow。 */
const NON_TABLE_HOSTS: Array<[file: string, labels: string[]]> = [
  ['pages/ResourceLocatorPage.tsx', ['显示更多（还有 ']],
  ['pages/McpAccessPage.tsx', ['显示全部 ']],
];

/** 2026-12-08 已全面升级为 ConsoleTable 真分页（ConsolePager）的数据表格宿主，禁止回潮 ShowMoreRow。 */
const PAGINATED_TABLE_HOSTS: string[] = [
  'features/config-center/ConfigHistoryPanel.tsx',
  'features/config-center/ConfigListenersPanel.tsx',
  'features/config-center/ConfigPublishStreamDrawer.tsx',
  'features/resource-locator/ResourceDistributionDrawers.tsx',
  'pages/SourcesPage.tsx',
  'pages/PlatformLinksPage.tsx',
];

test('非表格 UI 列表的展开出口统一走 ShowMoreRow（import + JSX 使用 + 宿主侧文案）', () => {
  for (const [file, labels] of NON_TABLE_HOSTS) {
    const source = file === 'pages/McpAccessPage.tsx'
      ? mcpAccessImplementationSource()
      : resourceLocatorImplementationSource();
    assert.match(
      source,
      /import \{ ShowMoreRow \} from '(\.\.\/)+(components\/console|console\/ShowMoreRow)/,
      `${file}：未 import ShowMoreRow——同款出口又分叉了`,
    );
    assert.match(source, /<ShowMoreRow\b/, `${file}：没有 <ShowMoreRow> 使用点`);
    for (const label of labels) {
      assert.ok(source.includes(label), `${file}：文案 ${label} 不在宿主——剩余计数口径属于页面，不该搬进组件`);
    }
  }
});

test('数据表格已统一走 ConsoleTable 真分页，不再使用 ShowMoreRow', () => {
  for (const file of PAGINATED_TABLE_HOSTS) {
    const source = read(file);
    assert.doesNotMatch(source, /<ShowMoreRow\b/, `${file}：数据表已迁移为 ConsoleTable 真分页，不应再出现 <ShowMoreRow>`);
    assert.match(source, /pagination=\{\{/, `${file}：数据表缺少统一 ConsoleTable pagination 配置`);
  }
});

test('手写页脚按钮与死类名零残留', () => {
  for (const [file] of NON_TABLE_HOSTS) {
    const source = read(file);
    assert.doesNotMatch(
      source,
      /config-center-xns-more/,
      `${file}：config-center-xns-more 是从未定义过 CSS 的死类名，必须清掉`,
    );
    assert.doesNotMatch(
      source,
      /borderTop: '1px solid var\(--qh-border-secondary\)'[\s\S]{0,400}?opacity: 0\.75/,
      `${file}：又出现手写「显示更多」页脚内联样式——样式应随 ShowMoreRow 走`,
    );
  }
});

test('ShowMoreRow 基座：button 语义 + busy 语义 + 两种布局变体', () => {
  const source = read('components/console/ShowMoreRow.tsx');
  assert.match(source, /type="button"/, '必须是原生 button（键盘可达）');
  assert.match(source, /aria-busy=\{busy \|\| undefined\}/, '加载中必须带 aria-busy');
  assert.match(source, /busyLabel = '加载中…'/, '加载中文案口径统一为「加载中…」');
  assert.match(source, /disabled=\{disabled \|\| busy\}/, '加载中必须禁用，防重复点击');
  assert.match(source, /console-show-more/, '缺统一类名 console-show-more');
  assert.match(source, /is-inline/, '缺 inline 布局变体');
  // 形制在 CSS：hover/焦点/禁用态必须落在类上（内联样式做不了 hover）
  const css = readFileSync(new URL('../src/styles/control-plane.css', import.meta.url), 'utf8');
  assert.match(css, /\.console-show-more:hover:not\(:disabled\)/, '缺 hover 提亮');
  assert.match(css, /\.console-show-more:focus-visible/, '缺键盘焦点态');
  assert.match(css, /\.console-show-more:disabled/, '缺禁用态');
  assert.match(css, /\.console-show-more\.is-inline/, '缺 inline 变体样式');
});

test('portal 作用域：抽屉内页脚必须够得着样式（antd Drawer 挂 body，壳前缀选择器不穿透）', () => {
  // 2026-11-27 实测：.ant-drawer 的祖先链是 body（无 .infra-console-shell），
  // 页脚若只按壳前缀配色，落进抽屉就退回 UA 默认（14px/2px 边框）。
  const css = readFileSync(new URL('../src/styles/control-plane.css', import.meta.url), 'utf8');
  assert.match(
    css,
    /body :is\(\.infra-console-shell, \.infra-console-layer\) \.console-show-more/,
    'CSS 必须双根（壳 + 抽屉根类），否则抽屉内页脚无样式',
  );
  for (const drawer of [
    'features/config-center/ConfigContentDrawer.tsx',
    'features/config-center/ConfigPublishStreamDrawer.tsx',
    'features/resource-locator/ResourceDistributionDrawers.tsx',
  ]) {
    const source = read(drawer);
    const opens = source.match(/<ConsoleDrawer\b/g) ?? [];
    const roots = source.match(/rootClassName="infra-console-layer"/g) ?? [];
    assert.ok(opens.length > 0, `${drawer}：未找到 <ConsoleDrawer> 渲染`);
    assert.equal(
      roots.length,
      opens.length,
      `${drawer}：${opens.length} 个 ConsoleDrawer 但只有 ${roots.length} 个挂了 infra-console-layer——漏挂的抽屉里页脚/代码块无样式`,
    );
  }
});
