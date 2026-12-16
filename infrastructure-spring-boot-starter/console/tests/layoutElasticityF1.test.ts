import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { stripComments } from './helpers/sourceText.ts';
import { resourceLocatorColumnsSource, resourceLocatorImplementationSource } from './helpers/resourceLocatorSource.ts';
import { mcpAccessImplementationSource } from './helpers/mcpAccessSource.ts';

/**
 * R185 波10 W-F1（布局弹性八刀）守卫：扫描状态/diff 表列宽拖拽、来源目录死轨道
 * 变量化、更多筛选弹层视口钳制、密钥排序受控、体检栏可收起、排障包机器值 code 档、
 * 筛选回声 chips 截断。每条都先过 stripComments——注释里写着不算数，只有代码里有才算。
 */
const read = (rel: string) => stripComments(readFileSync(
  new URL(rel, import.meta.url),
  'utf8',
)).replace(/\r\n/g, '\n');

const locator = `${resourceLocatorImplementationSource()}\n${resourceLocatorColumnsSource()}`;
const sources = read('../src/pages/SourcesPage.tsx');
const mcp = mcpAccessImplementationSource();
const locatorCss = read('../src/styles/resource-locator.css');
const sourcesCss = read('../src/styles/sources.css');
const mcpCss = read('../src/styles/mcp-tools.css');

test('刀1：扫描状态表五列宽度键按 scan|* 命名空间隔离（2026-12-07 收编统一引擎）', () => {
  // 意图不变：五列定宽列按 scan|* 独立命名空间持久化；「最近成功」列设 width: 'auto' 保持自适应不挂拖拽手柄。
  assert.match(locator, /tableId="resources\|scan-states"/, '扫描状态表缺引擎锚');
  for (const key of ['scan|source', 'scan|status', 'scan|count', 'scan|duration', 'scan|failure']) {
    assert.ok(locator.includes(`widthKey: '${key}'`), `扫描状态表缺列宽键 ${key}`);
  }
  assert.match(locator, /key: 'source',[\s\S]{0,120}?width: 180,/, '来源列缺 key 与默认宽');
  assert.match(locator, /key: 'lastSuccessAt',[\s\S]{0,160}?width: 'auto',/, '「最近成功」自适应列应声明 width: auto（ConsoleTable 自动跳过拖拽手柄）');
});

test('刀1/2：抽屉子表列宽由统一引擎提供（右侧让位 + ←/→ ±8、Shift ±24、Home）', () => {
  const kit = stripComments(readFileSync(
    new URL('../src/components/table/ConsoleTable.tsx', import.meta.url), 'utf8')).split('\r\n').join('\n');
  assert.ok(kit.includes('createHeaderResizeCell('), '统一表格缺表头手柄工厂');
  assert.ok(kit.includes('beginTableColumnResize('), '鼠标拖拽未走统一列宽引擎');
  assert.ok(kit.includes("event.key === 'ArrowLeft' || event.key === 'ArrowRight'"), '键盘调宽未接入统一引擎');
  assert.ok(kit.includes('min: minColumnWidth'), '值域未传入手柄');
  // 2026-12-07 单源统一：ConsoleTableSurface 已退役，全站只剩唯一导出 ConsoleTable
  assert.ok(kit.includes('export function ConsoleTable<'), '唯一表格导出 ConsoleTable 缺失');
  assert.ok(!kit.includes('ConsoleTableSurface'), '退役重复实现 ConsoleTableSurface 不应回潮');
  assert.ok(kit.includes("column.width !== 'auto'"), 'width: auto 列应自动禁用拖拽手柄');
  assert.ok(kit.includes("event.key === 'Home'"), 'Home 未复位该列偏好');
  assert.ok(kit.includes("event.shiftKey ? 24 : 8"), '键盘步长应为 ←/→ ±8、Shift ±24');
  assert.ok(kit.includes("'data-resizable': widthKey"), 'th 需要列序锚（让位按行收集）');
});

test('刀2：结构对比 diff 表列宽键按 diff|* 命名空间（2026-12-07 收编统一引擎）', () => {
  assert.match(locator, /tableId="resources\|structure-diff"/, '结构对比表缺引擎锚');
  for (const key of ['diff|name', 'diff|typeA', 'diff|typeB', 'diff|kind']) {
    assert.ok(locator.includes(`widthKey: '${key}'`), `结构对比表缺列宽键 ${key}`);
  }
});

test('刀3：来源目录列宽由统一引擎托管（2026-12-07 收编）', () => {
  // 意图不变：来源/匹配字段等列宽可调、默认落在钳制区间、记忆键按 sources|* 命名空间独立。
  assert.match(sources, /tableId="sources\|directory"/, '来源目录没有走统一表格引擎');
  assert.match(sources, /storageKey="infra\.sources\.dirColWidths\.v2"/, '来源目录列宽记忆键缺失');
  for (const key of ['sources|priority', 'sources|source', 'sources|fields', 'sources|mode', 'sources|items', 'sources|rules', 'sources|scan']) {
    assert.ok(sources.includes(`widthKey: '${key}'`), `来源目录缺列宽键 ${key}`);
  }
  const dirStart = sources.indexOf('tableId="sources|directory"');
  const dirEnd = sources.indexOf('sources-directory-note', dirStart);
  assert.ok(dirStart > 0 && dirEnd > dirStart, '来源目录表格声明缺失');
  const dirSlice = sources.slice(dirStart, dirEnd);
  const widths = [...dirSlice.matchAll(/width:\s*(\d+)/g)].map((m) => Number(m[1]));
  assert.ok(widths.length >= 7, `来源目录应有 7 列默认宽，实际 ${widths.length}`);
  for (const px of widths) {
    assert.ok(px >= 40 && px <= 420, `默认列宽 ${px} 超出 [40,420] 钳制区间`);
  }
  // 2026-12-01：760px 容器里 190/150 两列仍被压成「resourceN…/包含匹配」不可读——
  // 默认宽上抬到能放下完整名称/字段串，溢出交给表内横向滚动（scroll x=880）。
  assert.match(dirSlice, /key: 'source',[\s\S]{0,120}?width: 260/, '来源列默认宽应 ≥260（名称看得全）');
  assert.match(dirSlice, /key: 'fields',[\s\S]{0,120}?width: 180/, '匹配字段列默认宽应 ≥180（长字段串可读）');
  // 2026-12-08：实拍 1280 档「优先级/命中项/规则」三列头裁切，扩宽至 74/76/64 并改 max-content 横向滚动。
  assert.match(sources, /const SOURCE_TABLE_SCROLL = \{ x: 'max-content' as const \};/, '来源表应声明横向滚动宽度（保住列的可读下限）');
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
  assert.match(locator, /<SemanticTag tone="neutral" key=\{`\$\{chip\.group\}:\$\{chip\.value\}`\} title=\{`\$\{chip\.group\}：\$\{chip\.value\}`\}>/, 'SemanticTag 应挂 title 供悬停看全文');
  assert.match(locatorCss, /\.infra-resource-active-filters \.ant-tag \{[^}]*text-overflow: ellipsis;/, 'chips 超长应截断（CSS 一条）');
});

test('刀8：01 总览体检栏可收起——键记忆 + 单列降级 + 展开按钮位置恒定', () => {
  assert.match(mcp, /consolePrefsStorage\.getItem\('infra\.mcp\.overviewDoctorCollapsed\.v1'\) === '1'/, '收起态没有按 ConsolePrefs 读回');
  assert.match(mcp, /consolePrefsStorage\.setItem\('infra\.mcp\.overviewDoctorCollapsed\.v1'/, '收起态没有写 ConsolePrefs');
  assert.match(mcp, /is-doctor-collapsed/, '收起态容器类缺失');
  assert.match(mcp, /aria-label="展开检查器"/, '收起后应留「展开检查器」按钮');
  assert.match(mcp, /aria-label="收起检查器"/, '体检卡头应有收起入口');
  // 收起只切轨道不重置状态：展开按钮在容器内条件渲染（矩阵卡之后、同 grid 位）
  assert.match(mcpCss, /\.mcp-split\.is-doctor-collapsed \{ grid-template-columns: minmax\(0, 1fr\); \}/, '收起态单列降级规则缺失');
});

test('刀9：排障包五组机器值进等宽档（来源=人读词保持正文）', () => {
  // 2026-12-07：排障包键值改由共享 KeyValueList 渲染，机器值声明 mono: true（.infra-kv-value.is-mono），人读词「来源」不设 mono。
  const kvSrc = read('../src/components/KeyValueList.tsx');
  assert.ok(kvSrc.includes("item.mono ? ' is-mono' : ''"), 'KeyValueList 缺 mono 等宽类');
  const auditDetailStart = mcp.indexOf('ariaLabel="调用留档详情"');
  assert.ok(auditDetailStart > 0, '找不到排障包 KeyValueList');
  const slice = mcp.slice(auditDetailStart, auditDetailStart + 900);
  for (const label of ['requestId', 'transport', 'origin', 'HTTP', '主机', 'UA']) {
    assert.match(
      slice,
      new RegExp(`label: '${label}'[^}]*mono: true`),
      `${label}（机器值）应设 mono: true 进等宽档`,
    );
  }
  const sourceLine = slice.match(/\{[^}]*label: '来源'[^}]*\}/);
  assert.ok(sourceLine, '找不到排障包「来源」条目');
  assert.ok(sourceLine[0].includes('callSource(call)'), '「来源」应由 callSource(call) 渲染');
  assert.ok(!sourceLine[0].includes('mono: true'), '「来源」是人读词不应设 mono: true');
});

test('刀10：源行重扫轻接线——只跳转预填不自动触发（WS 跨页裁决）', () => {
  // 深链白名单没有「触发重扫」参数：跨页替用户发 RESOURCE_REFRESH 会绕过资源页的
  // longJob/会话/连接态三重 guard——落地裁决是不自动触发，title 指路人工刷新。
  assert.ok(!sources.includes('startResourceRefresh'), 'SourcesPage 不应直接触发资源页重扫（绕过三重 guard）');
  assert.match(sources, /落地后用工具栏「刷新来源」/, '「查资源」title 应指路落地后的重扫路径');
});
