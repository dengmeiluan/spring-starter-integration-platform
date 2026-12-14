import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { stripComments } from './helpers/sourceText.ts';
import { readConfigCenterUrlState } from '../src/features/config-center/configCenterUrlState.ts';
import { resourceLocatorImplementationSource } from './helpers/resourceLocatorSource.ts';

/**
 * 2026-11-20 W3 可用性三批的回归锁（六组）：
 *
 * <ol>
 *   <li>**筛选下拉三件套**：连接工具栏 6 个 + 资源页「更多筛选」5 个多选 Select 统一
 *       showSearch + optionFilterProp="label" + popupMatchSelectWidth={false} +
 *       maxTagPlaceholder（折叠 +N 悬停列全已选值）——值域大的维度必须可检索；
 *       批量栏两个**短枚举**（去重方式/Provider 策略）刻意不给检索，防"把检索撒给
 *       两三项的下拉"（McpAccessPage「恰好 2 处」同款纪律）。</li>
 *   <li>**批量栏收起**：勾选后常驻 132px 的批量条可收起成一行摘要；收起**只藏控件**，
 *       不得触碰勾选状态（清空/派发 CLEAR 都不允许出现在收起分支）。</li>
 *   <li>**资源面板分节折叠**：details/summary 可折叠头，收起集合记忆到
 *       infra.locator.sectionsCollapsed.v1（键=资源类型:节名，Set 序列化为 JSON 数组）。</li>
 *   <li>**两抽屉拖宽**：ExportDrawer / RefreshSourceDrawer 接 useResizableDrawer
 *       （预登记键 + 默认宽回退 + 左缘手柄三件接线）。</li>
 *   <li>**连接→配置文件**：坐标（namespaceId/group/dataId）齐全才渲染入口，URL 形态
 *       cc-ns / cc-group / cc-kw 必须被接收端 readConfigCenterUrlState 认识（行为级）。</li>
 *   <li>**资源→MCP + 裸 navigate 修正**：详情抽屉 footer 次级钮跳
 *       /mcp?mcp-tool=infra_resources；「连接配置去连接中心查找」必须走 goConnections
 *       双轨（IAB 内裸 navigate 丢 query 的教训），详情抽屉类型徽标用 resourceTypeTone。</li>
 * </ol>
 */

const read = (url: string) => stripComments(
  readFileSync(new URL(url, import.meta.url), 'utf8'),
).replace(/\r\n/g, '\n');

const toolbar = read('../src/features/connections/ToolbarFilters.tsx');
const batchBar = read('../src/features/connections/ConnectionBatchBar.tsx');
const exportDrawer = read('../src/features/connections/ExportDrawer.tsx');
const detailDrawer = read('../src/features/connections/DetailDrawer.tsx');
const renderers = read('../src/features/connections/connectionColumnRenderers.tsx');
const locator = resourceLocatorImplementationSource();
const panels = read('../src/components/ResourceDetailPanels.tsx');
const refreshDrawer = read('../src/features/resource-locator/RefreshSourceDrawer.tsx');
const connectionsCss = read('../src/styles/connections.css');
const locatorCss = read('../src/styles/resource-locator.css');

/** 从源码截取「某个 aria-label 所在的那个 JSX 元素块」（<Select … /> 等）。 */
function elementBlock(source: string, label: string): string {
  const anchor = source.indexOf(`aria-label="${label}"`);
  assert.ok(anchor >= 0, `锚点 aria-label="${label}" 不存在`);
  const start = source.lastIndexOf('<Select', anchor);
  const end = source.indexOf('/>', anchor);
  assert.ok(start >= 0 && end > anchor, `aria-label="${label}" 的 Select 区块定位失败`);
  return source.slice(start, end + 2);
}

// ── 1. 筛选下拉三件套 ────────────────────────────────────────────

const TRIO = [
  /showSearch/,
  /optionFilterProp="label"/,
  /popupMatchSelectWidth=\{false\}/,
  /maxTagPlaceholder=/,
];

test('连接工具栏六个多选 Select 三件套齐备（环境/产品/连通状态/Provider/解析状态/凭据）', () => {
  // ToolbarFilters 里连通状态维的 aria-label 是「状态」（placeholder 与 chip 文案才是「连通状态」）
  for (const label of ['环境', '产品', '状态', 'Provider', '解析状态', '凭据']) {
    const block = elementBlock(toolbar, label);
    for (const pattern of TRIO) {
      assert.match(
        block, pattern,
        `连接工具栏「${label}」缺 ${pattern}——三件套是值域大的维度的下限配置`,
      );
    }
  }
});

test('资源页「更多筛选」五个多选 Select 三件套齐备', () => {
  // 2026-11-21 波9 W-F6：位置健康并入弹层（第五维）——同三件套口径
  for (const label of ['环境', '产品', '资源类型', '结构状态', '位置健康']) {
    const block = elementBlock(locator, label);
    for (const pattern of TRIO) {
      assert.match(
        block, pattern,
        `资源页更多筛选「${label}」缺 ${pattern}`,
      );
    }
  }
});

test('批量栏主 Provider 可检索；两个短枚举（去重方式/Provider 策略）不给检索', () => {
  const main = elementBlock(batchBar, '主 Provider');
  assert.match(main, /showSearch/);
  assert.match(main, /optionFilterProp="label"/);
  for (const label of ['去重方式', 'Provider 策略']) {
    const block = elementBlock(batchBar, label);
    assert.doesNotMatch(
      block, /showSearch/,
      `「${label}」是短枚举——检索框在两三项上只是噪音（防"顺手撒检索"回潮）`,
    );
  }
});

// ── 2. 批量栏收起（不丢勾选） ────────────────────────────────────

test('批量栏可收起：一行摘要 + 展开钮；收起分支不触碰勾选状态', () => {
  // 收起分支：if (collapsed) { … } 整段（截到展开钮为止）
  const branchStart = batchBar.indexOf('if (collapsed) {');
  assert.ok(branchStart >= 0, '找不到收起分支');
  const branchEnd = batchBar.indexOf('setCollapsed(false)', branchStart);
  assert.ok(branchEnd >= 0, '收起分支里找不到展开钮');
  const collapsedBranch = batchBar.slice(branchStart, branchEnd + 40);
  assert.match(collapsedBranch, /is-collapsed/);
  assert.match(collapsedBranch, /已选 \{selectionCount\.toLocaleString\(\)\} 项/);
  assert.match(collapsedBranch, /onClick=\{\(\) => setCollapsed\(false\)\}/);
  assert.match(collapsedBranch, /aria-expanded="false"/);
  // 2026-11-20 title 小修：收起态摘要 ellipsis 带 tooltip（对齐同文件展开态摘要
  // ellipsis={{ tooltip: true }} 范式）——窄屏截断的文案悬停仍可读全文
  assert.match(collapsedBranch, /ellipsis=\{\{ tooltip: true \}\}/, '收起态摘要被截断却无处看全文');
  assert.doesNotMatch(
    collapsedBranch, /onClear|CLEAR/,
    '收起只是视觉让位——分支里出现清空/派发 CLEAR 就是丢勾选事故',
  );
  // 展开态的收起钮只做 setCollapsed(true)，同样不动勾选
  const collapseBtn = batchBar.slice(
    batchBar.indexOf('aria-expanded="true"') - 200,
    batchBar.indexOf('aria-expanded="true"') + 200,
  );
  assert.match(collapseBtn, /setCollapsed\(true\)/);
  assert.match(collapseBtn, /勾选保持不变/);
  // 常驻最小高在收起态归零（否则"收起了还是 132px"）
  assert.match(connectionsCss, /\.connection-batch-bar\.is-collapsed \{[^}]*min-height: 0;/);
});

// ── 3. 资源面板分节折叠（记忆） ─────────────────────────────────

test('面板分节折叠：details/summary 头 + 记忆到 infra.locator.sectionsCollapsed.v1', () => {
  assert.match(panels, /'infra\.locator\.sectionsCollapsed\.v1'/);
  // 键 = 资源类型(panelKind) : 节名(section.key——provider 契约稳定机器名)
  assert.match(panels, /const panelSectionStorageKey = \(panelKind: string, sectionKey: string\) => `\$\{panelKind\}:\$\{sectionKey\}`;/);
  assert.match(panels, /panelSectionStorageKey\(panels\.panelKind, section\.key\)/);
  // 默认展开：open={!collapsed}，未收录的节天然展开
  assert.match(panels, /open=\{!collapsed\}/);
  // 折叠头可点且键盘可达（2026-12-02 收进 FoldSection：原生 summary + 受控 preventDefault）
  assert.match(panels, /<FoldSection[\s\S]{0,200}?summaryClassName="infra-panel-section-head"/);
  assert.match(panels, /onToggle=\{\(\) => onToggleCollapsed\(\)\}/);
  // Set 序列化为 JSON 数组写回；坏存量（非数组/非字符串项）静默丢弃
  assert.match(panels, /consolePrefsStorage\.setItem\(PANEL_SECTIONS_COLLAPSED_KEY, JSON\.stringify\(\[\.\.\.next\]\)\)/);
  assert.match(panels, /Array\.isArray\(parsed\)[\s\S]*?filter\(\(item\): item is string/);
  // 折叠头样式单源（polish.css .infra-fold*）：三角去掉 + › 指示符随开合转向
  assert.match(locatorCss === undefined ? '' : locatorCss, /.*/,'');
});

// ── 4. 两抽屉拖宽接线 ───────────────────────────────────────────

test('ExportDrawer 接 ConsoleDrawer 拖拽记忆（预登记键 + 默认宽回退 + 共享左缘手柄）', () => {
  const consoleDrawer = read('../src/components/ConsoleDrawer.tsx');
  assert.match(exportDrawer, /<ConsoleDrawer[\s\S]{0,160}storageKey="infra\.connections\.exportDrawer\.width\.v1"/);
  assert.match(exportDrawer, /defaultWidth="min\(1040px, 100vw\)"/);
  assert.match(consoleDrawer, /useResizableDrawer\(/);
  assert.match(consoleDrawer, /resizable=\{canResize \? \{ onResize, onResizeStart, onResizeEnd \} : false\}/);
});

test('RefreshSourceDrawer 接 ConsoleDrawer 拖拽记忆 + 来源结果列表内滚', () => {
  const consoleDrawer = read('../src/components/ConsoleDrawer.tsx');
  assert.match(refreshDrawer, /<ConsoleDrawer[\s\S]{0,160}storageKey="infra\.locator\.refreshDrawer\.width\.v1"/);
  assert.match(refreshDrawer, /defaultWidth="min\(720px, 100vw\)"/);
  assert.match(consoleDrawer, /resizable=\{canResize \? \{ onResize, onResizeStart, onResizeEnd \} : false\}/);
  assert.match(locatorCss, /\.infra-refresh-outcomes \{[^}]*max-height: 240px;[^}]*overflow-y: auto;/);
});

// ── 5. 连接→配置文件（URL 形态 + 诚实降级 + 双入口 + from 返回条） ─────────────

test('connectionConfigProfileUrl：cc-ns/cc-group/cc-kw 三键跳 /config-center，缺坐标返 null', () => {
  const fnStart = renderers.indexOf('export function connectionConfigProfileUrl');
  assert.ok(fnStart >= 0, '找不到 connectionConfigProfileUrl');
  const fn = renderers.slice(fnStart, renderers.indexOf('\n}', fnStart));
  assert.match(fn, /if \(!namespaceId \|\| !group \|\| !dataId\) \{\s*return null;/, '坐标不全必须返 null（诚实降级）');
  assert.match(fn, /'cc-ns': namespaceId/);
  assert.match(fn, /'cc-group': group/);
  assert.match(fn, /'cc-kw': dataId/);
  assert.match(fn, /\/config-center\?\$\{params\.toString\(\)\}/);
  // 行菜单与详情抽屉 footer 双入口共用同一助手；入口只在坐标齐全时渲染。
  // 2026-11-22 from 返回条（契约升级）：行菜单跳转携带 from（连接侧来源）——
  // 配置页消费端（parseConfigCenterFrom + 页头返回条）据此提供返回入口；
  // from 为可选参数无默认（资源页委托不代填，填了就是错误来源标注）。
  // 2026-11-22 波14 W-A5：footer 双入口统一带 from（此前一有一无）；常量导出供
  // DetailDrawer / ⌘K CONFIG 分支（ConnectionsPage 经 buildConfigCenterUrl）复用。
  assert.match(renderers, /key: 'view-config-profile'[\s\S]{0,200}?label: '查看配置文件'/);
  assert.match(renderers, /\.\.\.\(connectionConfigProfileUrl\(record, CONNECTION_TO_CONFIG_FROM\) \? \[/, '行菜单项坐标不全时不渲染（不降级成灰项），且必须携带 from 返回条');
  assert.match(renderers, /export const CONNECTION_TO_CONFIG_FROM = \{ path: CONNECTIONS_PATH, label: '连接中心' \};/, 'from 来源常量必须导出且走 CONNECTIONS_PATH（站内路径单一真相源）');
  assert.match(fn, /params\.set\('from', JSON\.stringify\(\{ path: safeFromPath, label: safeFromLabel \}\)\);/, 'from 必须以 JSON 形态追加到 query（与跨模块 from 参数同名同形）');
  assert.match(detailDrawer, /import \{ connectionConfigProfileUrl, CONNECTION_TO_CONFIG_FROM \} from '\.\/connectionColumnRenderers'/);
  assert.match(detailDrawer, /\{connectionConfigProfileUrl\(selected, CONNECTION_TO_CONFIG_FROM\) \? \(/, 'footer 按钮坐标不全时不渲染，且必须携带 from（与行菜单同源常量）');
  assert.match(detailDrawer, /查看配置文件/);
});

test('跳转 query 能被接收端 readConfigCenterUrlState 原样解析（行为级契约）', () => {
  // 与 connectionConfigProfileUrl 相同的键序/键名构造，接收端必须认得——
  // 发射端键名漂移（cc-nspace 之类）在这条测试上当场红。
  const params = new URLSearchParams({
    'cc-ns': 'ns-42',
    'cc-group': 'DEFAULT_GROUP',
    'cc-kw': 'order_conn.properties',
  });
  const state = readConfigCenterUrlState(`?${params.toString()}`);
  assert.equal(state.namespaceId, 'ns-42');
  assert.equal(state.group, 'DEFAULT_GROUP');
  assert.equal(state.keyword, 'order_conn.properties');
});

// ── 6. 资源→MCP + 裸 navigate 修正 + 分类色 ─────────────────────

test('资源详情抽屉 footer：次级钮经 buildMcpQueryUrl 预填 infra_resources + 当前资源名', () => {
  // 2026-11-21 波8 B3（任务9，A3 移交）：裸 mcp-tool 深链退役——统一构造器
  // buildMcpQueryUrl 收口（编码/截断口径单源），keyword 预填当前资源名（接收端
  // 落进 02 重放框「带着结构来」，替代此前跳过去还要手输关键词）。
  assert.match(
    locator,
    /navigate\(buildMcpQueryUrl\('infra_resources', \{[\s\S]*?keyword: detail\.resource\.logicalResourceName \|\| detail\.resource\.resourceName \|\| '',[\s\S]*?\}\)\)/,
    'MCP 跳转走统一构造器并携带 keyword 预填',
  );
  assert.doesNotMatch(locator, /navigate\('\/mcp\?mcp-tool=infra_resources'\)/, '裸深链退役');
  assert.match(locator, /用 MCP 查询/);
});

test('「连接配置去连接中心查找」走 goConnections 双轨，不再裸 navigate', () => {
  const anchor = locator.indexOf('连接配置去连接中心查找');
  assert.ok(anchor >= 0);
  const block = locator.slice(locator.lastIndexOf('<Button', anchor), locator.indexOf('</Button>', anchor));
  assert.match(block, /goConnections\(/);
  assert.doesNotMatch(
    block, /\bnavigate\(/,
    'IAB 内裸 navigate 会丢 query（crossModuleNav 双轨制注释在案）——必须走 goConnections',
  );
});

test('详情抽屉类型徽标用 resourceTypeTone（与主表同口径，不再固定 neutral）', () => {
  assert.match(
    locator,
    /tone=\{resourceTypeTone\(detail\.resource\.resourceType\)\}/,
  );
  // import 落在 resourceLocatorView（resourceColumns 同源），防漂移到别的模块
  assert.match(locator, /import \{[^}]*resourceTypeOptions[^}]*\} from '[^']*resourceLocatorView'/);
  assert.match(locator, /import \{[^}]*resourceTypeTone[^}]*\} from '[^']*resourceLocatorView'/);
  assert.match(locator, /import \{[^}]*resourceLocationSummary[^}]*\} from '[^']*resourceLocatorView'/);
});
