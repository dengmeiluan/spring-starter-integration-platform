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

test('刀1：扫描状态表五列宽度键按 scan|* 命名空间隔离（2026-12-01 收编统一引擎）', () => {
  // 意图不变：五列列宽可记忆且键前缀 scan| 独立命名空间；实现从 defResizeProps 改为
  // widthKeyOf={(key) => `scan|${key}`}，列声明里逐列宽与引擎记忆键由引擎合成。
  assert.match(locator, /tableId="resources\|scan-states"/, '扫描状态表缺引擎锚');
  assert.match(locator, /widthKeyOf=\{\(key\) => `scan\|\$\{key\}`\}/, '扫描状态表列宽键未走 scan| 命名空间');
  // 2026-12-01 收编：列宽键由引擎的 widthKeyOf 前缀 + 列 key 合成（列声明不再逐列写 scan|source）
  assert.match(locator, /key: 'source',[\s\S]{0,400}?width: 180,/, '来源列缺 key 与默认宽（宽度键 scan|source 由 key 派生）');
  // 最近成功列保持自适应（不挂拖拽键）——挂满六列会把自适应列挤没
  assert.ok(!locator.includes("'scan|last'") && !locator.includes('scan|last'), '「最近成功」自适应列不应挂拖拽键');
});

test('刀1/2：抽屉子表列宽由统一引擎提供（右侧让位 + ←/→ ±8、Shift ±24、Home）', () => {
  const kit = stripComments(readFileSync(
    new URL('../src/components/table/ConsoleTable.tsx', import.meta.url), 'utf8')).split('\r\n').join('\n');
  assert.ok(kit.includes('createHeaderResizeCell('), '统一表格缺表头手柄工厂');
  assert.ok(kit.includes('beginTableColumnResize('), '鼠标拖拽未走统一右侧让位');
  assert.ok(kit.includes('yieldedPanelWidths('), '键盘调宽未按声明列序让位');
  // 2026-12-01 合并重复实现：手柄/让位/键盘收敛到 useTableEngineBase（两个导出共用），
  // 断言对象随之从内联参数改为基座选项（能力仍是同一条：值域钳制要传进手柄）。
  assert.ok(kit.includes('min: minColumnWidth') || kit.includes('min: opts.minColumnWidth'), '值域未传入手柄');
  assert.ok(kit.includes('function useTableEngineBase'), '两份导出未共用同一引擎基座（重复实现回潮）');
  assert.ok(kit.includes("event.key === 'Home'"), 'Home 未复位该列偏好');
  assert.ok(kit.includes("event.shiftKey ? 24 : 8"), '键盘步长应为 ←/→ ±8、Shift ±24');
  assert.ok(kit.includes("'data-resizable': widthKey"), 'th 需要列序锚（让位按行收集）');
});

test('刀2：结构对比 diff 表列宽键按 diff|* 命名空间（2026-12-01 收编统一引擎）', () => {
  assert.match(locator, /tableId="resources\|structure-diff"/, '结构对比表缺引擎锚');
  assert.match(locator, /widthKeyOf=\{\(key\) => `diff\|\$\{key\}`\}/, '结构对比表列宽键未走 diff| 命名空间');
});

test('刀3：来源目录列宽由统一引擎托管（2026-12-01 收编）', () => {
  // 意图不变：来源/匹配字段两列宽可调、默认 150/132 落在钳制区间、记忆键命名空间独立。
  // 实现从自持 dirColWidths/DIR_COL_*/dirColHandle 迁到统一引擎（widthKeyOf 前缀 sources|）。
  assert.match(sources, /tableId="sources\|directory"/, '来源目录没有走统一表格引擎');
  assert.match(sources, /storageKey="infra\.sources\.dirColWidths\.v2"/, '来源目录列宽记忆键缺失');
  assert.match(sources, /widthKeyOf=\{\(key\) => `sources\|\$\{key\}`\}/, '列宽键未走 sources| 命名空间');
  const widthMatch = sources.match(/const SOURCE_COL_WIDTHS: Record<string, number> = \{([\s\S]{0,300}?)\};/);
  assert.ok(widthMatch, '列宽注册表缺失');
  for (const px of [...widthMatch[1].matchAll(/:\s*(\d+)/g)].map((m) => Number(m[1]))) {
    assert.ok(px >= 40 && px <= 420, `默认列宽 ${px} 超出 [40,420] 钳制区间`);
  }
  // 2026-12-01：760px 容器里 190/150 两列仍被压成「resourceN…/包含匹配」不可读——
  // 默认宽上抬到能放下完整名称/字段串，溢出交给表内横向滚动（scroll x=880）。
  assert.match(widthMatch[1], /source: 260/, '来源列默认宽应 ≥260（名称看得全）');
  assert.match(widthMatch[1], /fields: 180/, '匹配字段列默认宽应 ≥180（长字段串可读）');
  // 2026-12-02：916 → 880——旧合在 1600 档比表区多 12px，恒显幽灵横条。
  // 只收窄工具列（优先级 56→48 / 模式 120→108 / 命中 64→56 / 规则 56→48）。
  assert.match(sources, /const SOURCE_TABLE_SCROLL = \{ x: 880 \};/, '来源表应声明横向滚动宽度（保住列的可读下限）');
  // 表内快速定位（用户要求「数据多要能筛选定位」）——引擎按 findTextOf 接管 Ctrl/⌘+F
  assert.match(sources, /findTextOf=\{\(item\) =>/, '来源目录缺表内查找取值器');
  // 窄档七列堆叠不再靠死轨道：统一引擎承担横向滚动
  assert.ok(!sources.includes('className="sources-directory-head"'), '旧自绘表头未删除');
  assert.ok(!sources.includes('dirColHandle('), '旧列宽柄未删除（应交给引擎）');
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
