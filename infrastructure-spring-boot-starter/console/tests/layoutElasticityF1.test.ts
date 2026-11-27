import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { stripComments } from './helpers/sourceText.ts';

/**
 * R185 波10 W-F1（布局弹性八刀）守卫：扫描状态/diff 表列宽拖拽、来源目录死轨道
 * 变量化、更多筛选弹层视口钳制、密钥排序受控、体检栏可收起、排障包机器值 code 档、
 * 筛选回声 chips 截断。每条都先过 stripComments——注释里写着不算数，只有代码里有才算。
 */
const read = (rel: string) => stripComments(readFileSync(
  new URL(rel, import.meta.url),
  'utf8',
)).replace(/\r\n/g, '\n');

const locator = read('../src/pages/ResourceLocatorPage.tsx');
const sources = read('../src/pages/SourcesPage.tsx');
const mcp = read('../src/pages/McpAccessPage.tsx');
const locatorCss = read('../src/styles/resource-locator.css');
const sourcesCss = read('../src/styles/sources.css');
const mcpCss = read('../src/styles/mcp-tools.css');

test('刀1：扫描状态表五列接 defResizeProps（键 scan|* 与 width 成对，来源列默认 180）', () => {
  const keys = ['scan|source', 'scan|status', 'scan|count', 'scan|duration', 'scan|failure'];
  for (const key of keys) {
    const uses = (locator.match(new RegExp(key.replace('|', '\\|'), 'g')) ?? []).length;
    assert.ok(uses >= 2, `scan|${key.split('|')[1]} 应同时出现在 width 与 onHeaderCell（至少 2 处），实际 ${uses}`);
  }
  assert.match(locator, /width: defColWidths\['scan\|source'\] \?\? 180/, '来源列默认宽应提高到 180（名字看不全的用户直诉）');
  // 最近成功列保持自适应（不挂拖拽键）——挂满六列会把自适应列挤没
  assert.ok(!locator.includes("defResizeProps('scan|last"), '「最近成功」自适应列不应挂拖拽键');
});

test('刀1/2：defResizeProps 并入统一手柄（可见手柄 + 右侧让位 + ←/→ ±8、Shift ±24、Home）', () => {
  // 2026-11-27 收编：th 只带列序锚；ARIA/键盘/焦点语义在 HeaderResizeGrip。
  const defAt = locator.indexOf('const defResizeProps');
  assert.ok(defAt > 0, '找不到 defResizeProps 定义');
  const slice = locator.slice(defAt, defAt + 2600);
  assert.match(slice, /createHeaderResizeCell\(/, '应使用统一表头手柄工厂');
  assert.match(slice, /beginTableColumnResize\(/, '鼠标拖拽应走统一右侧让位');
  assert.match(slice, /yieldedRowWidths\(/, '键盘调宽应按表头行让位');
  assert.match(slice, /min: PANEL_COL_MIN_WIDTH,\s*max: PANEL_COL_MAX_WIDTH/, '值域 60..800 应传入手柄');
  assert.match(slice, /const step = event\.shiftKey \? 24 : 8;/, '键盘步长应为 ←/→ ±8、Shift ±24');
  assert.match(slice, /event\.key === 'Home'[\s\S]{0,200}resetDefColWidth\(key\)/, 'Home 应复位该列偏好');
  assert.match(slice, /'data-resizable': widthKey/, 'th 需要列序锚（让位按行收集）');
});

test('刀2：结构对比 diff 表四列接 defResizeProps（键 diff|* 与 width 成对）', () => {
  const keys = ['diff|field', 'diff|typeA', 'diff|typeB', 'diff|kind'];
  for (const key of keys) {
    const uses = (locator.match(new RegExp(key.replace('|', '\\|'), 'g')) ?? []).length;
    assert.ok(uses >= 2, `${key} 应同时出现在 width 与 onHeaderCell（至少 2 处），实际 ${uses}`);
  }
});

test('刀3：来源目录死轨道变量化——容器默认值 + 表头柄 + 整组持久化 + 表头不藏柄', () => {
  // 2026-11-23 v3.3：匹配字段列默认 170→132——1440 的 759px 目录列装不下
  // 56+140+170+88+68+56+150 的超额轨道，底部露出常驻横滚条。来源列仍 140（契约下限）。
  assert.match(sources, /const DIR_COL_DEFAULT_WIDTHS = \[140, 132\];/, '默认列宽数组缺失（来源 140 / 匹配字段 132）');
  // 默认值必须落在钳制区间内（防有人把某一列默认写成 0 或超上限）
  const defaultMatch = sources.match(/const DIR_COL_DEFAULT_WIDTHS = \[([\d,\s]+)\];/);
  assert.ok(defaultMatch, '默认列宽数组格式不可解析');
  for (const px of defaultMatch[1].split(',').map((n) => Number(n.trim()))) {
    assert.ok(px >= 96 && px <= 420, `默认列宽 ${px} 超出 [96,420] 钳制区间`);
  }
  assert.match(sources, /JSON\.parse\(window\.localStorage\.getItem\('infra\.sources\.dirColWidths\.v1'\)/, '列宽数组没有按 JSON 读回');
  assert.match(sources, /localStorage\.setItem\('infra\.sources\.dirColWidths\.v1'/, '列宽没有整组写 localStorage');
  assert.match(sources, /dirColHandle\(0, '来源'\)/, '来源列（列2）没有挂柄');
  assert.match(sources, /dirColHandle\(1, '匹配字段'\)/, '匹配字段列（列3）没有挂柄');
  // 柄键盘语义（本页契约栏手柄同款步长）：切片钉在 dirColHandle 定义上
  const handleAt = sources.indexOf('const dirColHandle');
  assert.ok(handleAt > 0, '找不到 dirColHandle 定义');
  const handleSlice = sources.slice(handleAt, handleAt + 900);
  // 2026-11-27：手柄收进 <ColumnResizeHandle />（role/tabIndex/aria 值域在组件内单源，
  // 由 columnResizeHandleSingleton.test.ts 锁）；页面侧只留几何类与值域绑定。
  assert.match(handleSlice, /<ColumnResizeHandle/, '未使用统一列宽手柄组件');
  assert.match(handleSlice, /className="sources-dir-col-handle"/, '柄类名缺失');
  assert.match(handleSlice, /min=\{DIR_COL_MIN_WIDTH\}/, '柄缺钳制下界');
  assert.match(handleSlice, /max=\{DIR_COL_MAX_WIDTH\}/, '柄缺钳制上界');
  assert.match(handleSlice, /width=\{dirColWidths\[index\]\}/, '柄缺当前宽度绑定');
  assert.match(handleSlice, /onKeyDown=\{\(event\) => handleResizeKeydown\(event, \{/, '来源目录柄缺键盘调宽接线');
  // 2026-11-27 键盘统一 handleResizeKeydown：步长/复位走 options。
  assert.match(handleSlice, /step: 8,\s*shiftStep: 24,/, '键盘步长应为 ±8、Shift ±24（契约栏手柄同律）');
  assert.match(handleSlice, /defaultWidth: DIR_COL_DEFAULT_WIDTHS\[index\]/, 'Home 应复位列宽');
  // 表头容器不得整块 aria-hidden：柄可聚焦，藏在 aria-hidden 里是可达性禁区
  assert.ok(!sources.includes('className="sources-directory-head" aria-hidden="true"'),
    '表头容器不应整块 aria-hidden（列宽柄可聚焦，纯文本格各自 aria-hidden）');
  // 终审 P1 补锚：柄也不得嵌进 aria-hidden 格子的文本里（hidden 子节点=可聚焦零播报）——
  // 修复后柄与纯文本标签分家成兄弟节点（<span aria-hidden>标签</span>{dirColHandle(…)}）。
  assert.doesNotMatch(sources, /<[a-z]+[^>]*aria-hidden="true"[^>]*>[^<]*\{dirColHandle\(/,
    '可聚焦列宽柄不得嵌在 aria-hidden 元素内（文本格与柄必须是兄弟节点）');
  assert.match(sources, /<span aria-hidden="true">来源<\/span>\{dirColHandle\(0, '来源'\)\}/,
    '来源列文本格与柄应为兄弟节点形态');
  // CSS：轨道吃变量 + 默认值声明在目录容器（写行类会被自身声明压过，拖拽弹回）
  assert.match(sourcesCss, /minmax\(var\(--sources-dir-col-2\), 1\.1fr\)/, '表头列2 没有吃变量');
  assert.match(sourcesCss, /minmax\(var\(--sources-dir-col-3\), 1\.5fr\)/, '表头列3 没有吃变量');
  assert.match(sourcesCss, /\.sources-row \{[^}]*minmax\(var\(--sources-dir-col-2\), 1\.1fr\)/, '行列2 没有吃变量');
  assert.match(sourcesCss, /\.sources-directory \{[^}]*--sources-dir-col-2: 140px;/, '默认值没有声明在目录容器上');
  assert.match(sourcesCss, /\.sources-directory \{[^}]*overflow-x: auto;/, '容器缺 overflow-x 兜底（拖宽后总轨宽可超容器）');
  assert.match(sourcesCss, /\.sources-dir-col-handle \{ position: absolute;/, '列宽柄样式缺失');
});

test('刀4：更多筛选弹层视口钳制 + 窄档 1×N 降级', () => {
  assert.match(locatorCss, /width: min\(460px, calc\(100vw - 24px\)\);/, '460 定宽应钳到视口（窄视口/iframe 横向溢出的用户直诉）');
  assert.ok(!locatorCss.includes('width: 460px;'), '460 死宽声明不应残留');
  assert.match(locatorCss, /@media \(max-width: 404px\) \{\s*\.infra-resource-more-filters \{\s*grid-template-columns: minmax\(0, 1fr\);/, '≤404px（弹层宽已 <380）应降 1×N 单列');
});

test('刀5：密钥排序 Select 受控（补 value={keySort}）', () => {
  const sortAt = mcp.indexOf('aria-label="密钥排序方式"');
  assert.ok(sortAt > 0, '找不到排序 Select');
  const slice = mcp.slice(Math.max(0, sortAt - 120), sortAt + 200);
  assert.match(slice, /value=\{keySort\}/, '排序 Select 应受控（无 value 时选项漂移不回显）');
});

test('刀7：筛选回声 chips——title 全文 + 超长截断', () => {
  assert.match(locator, /<Tag key=\{`\$\{chip\.group\}:\$\{chip\.value\}`\} title=\{`\$\{chip\.group\}：\$\{chip\.value\}`\}>/, 'Tag 应挂 title 供悬停看全文');
  assert.match(locatorCss, /\.infra-resource-active-filters \.ant-tag \{[^}]*text-overflow: ellipsis;/, 'chips 超长应截断（CSS 一条）');
});

test('刀8：01 总览体检栏可收起——键记忆 + 单列降级 + 展开按钮位置恒定', () => {
  assert.match(mcp, /window\.localStorage\.getItem\('infra\.mcp\.overviewDoctorCollapsed\.v1'\) === '1'/, '收起态没有按 railCollapsed 键模式读回');
  assert.match(mcp, /localStorage\.setItem\('infra\.mcp\.overviewDoctorCollapsed\.v1'/, '收起态没有写 localStorage');
  assert.match(mcp, /is-doctor-collapsed/, '收起态容器类缺失');
  assert.match(mcp, /aria-label="展开检查器"/, '收起后应留「展开检查器」按钮');
  assert.match(mcp, /aria-label="收起检查器"/, '体检卡头应有收起入口');
  // 收起只切轨道不重置状态：展开按钮在容器内条件渲染（矩阵卡之后、同 grid 位）
  assert.match(mcpCss, /\.mcp-split\.is-doctor-collapsed \{ grid-template-columns: minmax\(0, 1fr\); \}/, '收起态单列降级规则缺失');
});

test('刀9：排障包五组机器值进 code 档（来源=人读词保持正文）', () => {
  // 全文匹配（mcp-audit-detail-grid 在页内多处出现，切片锚不可靠）
  for (const label of ['transport', 'origin', 'HTTP', 'UA', '主机']) {
    assert.match(mcp, new RegExp(`<span>${label}</span><code>\\{call\\.`), `${label}（机器值）应进 code 档`);
  }
  assert.match(mcp, /<span>来源<\/span><span>\{callSource\(call\)\}<\/span>/, '「来源」是人读词应保持正文');
  assert.match(mcp, /<span>requestId<\/span><code>\{call\.requestId/, 'requestId 原有 code 档不应回退');
});

test('刀10：源行重扫轻接线——只跳转预填不自动触发（WS 跨页裁决）', () => {
  // 深链白名单没有「触发重扫」参数：跨页替用户发 RESOURCE_REFRESH 会绕过资源页的
  // longJob/会话/连接态三重 guard——落地裁决是不自动触发，title 指路人工刷新。
  assert.ok(!sources.includes('startResourceRefresh'), 'SourcesPage 不应直接触发资源页重扫（绕过三重 guard）');
  assert.match(sources, /落地后用工具栏「刷新来源」/, '「查资源」title 应指路落地后的重扫路径');
});
