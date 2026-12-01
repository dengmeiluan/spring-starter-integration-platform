import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import { stripComments } from './helpers/sourceText.ts';

/**
 * 资源表首窗不得为 0（2026-11-24 实测缺陷的行为锁）。
 *
 * <p><b>缺陷形态</b>：窗口化渲染的初始状态是 `{ start: 0, count: 0 }`，等「滚动/尺寸」
 * 同步 effect 回填。但那个 effect 依赖 `records.length` 只触发一次 rAF；一旦那次 rAF
 * 被清理（`measuredRowHeight` 变化会先 cleanup）或 scroller 在那一刻查不到，窗口就
 * **永久停在 0 行**——页面表现为「页脚 1-15/15 条，表体却是空态」，而且**滚一下也不会
 * 恢复**（没有行就没有滚动事件再来触发同步）。实测复现与修复：首窗给保守上限后
 * 同一次采样从 0 行变 15 行。
 *
 * <p>所以这里钉死两件事：① 初始窗口 count 必须 > 0；② 同步 effect 仍在（且仍以
 * records.length 为触发条件）——删掉它同样会让窗口失去收敛能力。
 */
const page = stripComments(
  readFileSync(new URL('../src/pages/ResourceLocatorPage.tsx', import.meta.url), 'utf8'),
);

test('窗口化初始渲染窗口必须非空（空窗会死锁成空表）', () => {
  const match = page.match(
    /useState<WindowedRenderView>\(\s*\{\s*start:\s*0,\s*count:\s*(\d+)\s*\}\s*\)/,
  );
  assert.ok(match, '找不到 renderWindow 的初始状态声明（可能被改写了形状）');
  const count = Number(match[1]);
  assert.ok(count > 0,
    `首窗 count=${count}——为 0 时一旦同步 effect 未生效，表格会永久空白（页脚仍显示总数）`);
  assert.ok(count >= 20, `首窗 count=${count} 偏小，首屏可能露白；建议 ≥20`);
});

test('窗口同步 effect 仍在，且由 records.length 驱动', () => {
  // 没有这条 effect，窗口永远不会从首窗收敛到真实滚动位置
  const at = page.indexOf('setRenderWindow((prev) => {');
  assert.ok(at > 0, '找不到 setRenderWindow 的同步回调');
  // 前后两段分别断言：容器查找在回调之前，依赖数组在回调之后（间隔 >600 字符），
  // 用单一取样窗口会漏掉其中一段（首版就这么误红过一次）。
  const before = page.slice(Math.max(0, at - 1600), at);
  assert.match(before, /querySelector<HTMLElement>\('\.infra-resource-table \.ant-table-body'\)/,
    '同步 effect 不再查 .infra-resource-table .ant-table-body（滚动容器改了就失效）');
  assert.ok(page.indexOf('}, [records.length, measuredRowHeight]);', at) > 0,
    '同步 effect 的依赖必须含 records.length（数据到达时收敛）');
});

/*
 * 2026-11-24 用户实报「表格的伸缩位置和方向反人类」：两块主表的拖拽手柄曾是
 * 5px 透明描边（看不见、抓不准），与审计表/来源目录的 12–14px 手柄不成一档。
 * 统一为「14px 命中区 + 1px 常显中线 + hover 底色」后，钉住这两条规则，
 * 防止回退成细窄不可见手柄；并确认判定阈值仍是右缘 8px（行为不变）。
 */
{
  const fs = await import('node:fs');
  const path = await import('node:path');
  const stylesDir = path.resolve(import.meta.dirname, '../src/styles');
  const connections = fs.readFileSync(path.join(stylesDir, 'connections.css'), 'utf8');
  const locator = fs.readFileSync(path.join(stylesDir, 'resource-locator.css'), 'utf8');
  const connectionsPage = fs.readFileSync(
    path.resolve(import.meta.dirname, '../src/pages/ConnectionsPage.tsx'), 'utf8');
  const locatorPage = fs.readFileSync(
    path.resolve(import.meta.dirname, '../src/pages/ResourceLocatorPage.tsx'), 'utf8');

  for (const [name, text] of [['连接表', connections], ['资源表', locator]]) {
    const rule = text.match(
      /th\[data-resizable\]::after\s*\{[^}]*\}/);
    assert.ok(rule, `${name} 手柄规则缺失`);
    assert.match(rule[0], /width:\s*14px/, `${name} 手柄命中区必须是 14px（不是 5px 看不见）`);
    assert.match(rule[0], /right:\s*-7px/, `${name} 手柄必须横跨列右缘两侧`);
    assert.match(rule[0], /border-left:\s*1px solid/, `${name} 手柄必须有常显中线`);
  }
  // 2026-11-27 两页拖拽统一进 utils/tableColumnResize（右侧让位版）：8px 热区判定在共享实现里。
  const resizeUtil = readFileSync(new URL('../src/utils/tableColumnResize.ts', import.meta.url), 'utf8');
  assert.match(resizeUtil, /event\.clientX < rect\.right - 8/,
    '右缘判定阈值必须是 8px（与手柄几何配套）');
  // 2026-12-01：两页的表头手势收进 ConsoleTableSurface（页面不再各自 beginTableColumnResize）。
  const surface = readFileSync(new URL('../src/components/table/ConsoleTable.tsx', import.meta.url), 'utf8');
  assert.match(surface, /beginTableColumnResize\(/, '统一引擎未接右侧让位拖拽');
  const connectionsTable = fs.readFileSync(
    path.resolve(import.meta.dirname, '../src/features/connections/ConnectionsTable.tsx'), 'utf8');
  for (const [name, page] of [['连接表', connectionsTable], ['资源表', locatorPage]]) {
    assert.match(page, /<ConsoleTableSurface</, `${name} 未走统一表格表面`);
    assert.match(page, /onWidthsChange=/, `${name} 未把列宽提交回偏好`);
  }
  assert.match(connectionsPage, /onWidthsChange=\{applyColumnWidths\}/, '连接页未把引擎提交接回偏好');
}

/*
 * 2026-11-24 用户实拍：暗色下抽屉「连接坐标」整块发白。根因是 Descriptions 的
 * label/content/输入框底色取宿主 antd 令牌，而生成表只覆盖 `css-var-` 容器。
 * 守卫：兜底必须按语义令牌给出，且不得新增硬编码色值。
 */
{
  const fs = await import('node:fs');
  const path = await import('node:path');
  const polish = fs.readFileSync(
    path.resolve(import.meta.dirname, '../src/styles/polish.css'), 'utf8');
  const block = polish.slice(polish.indexOf('深色下抽屉「连接坐标」描述列表整块发白'));
  assert.ok(block.includes("html[data-theme='dark'] .infra-detail-kv .ant-descriptions-item-label"),
    '暗色兜底缺 label 规则');
  assert.ok(block.includes("html[data-theme='dark'] .infra-detail-kv .ant-descriptions-item-content"),
    '暗色兜底缺 content 规则');
  assert.match(block, /background:\s*var\(--qh-muted-bg\)/,
    '输入框兜底必须走语义令牌（--qh-muted-bg），不得硬编码色值');
  assert.doesNotMatch(block, /#[0-9a-fA-F]{3,8}\b/, '暗色兜底不得硬编码十六进制色值');
}
