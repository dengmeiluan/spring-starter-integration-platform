import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

import { stripComments } from './helpers/sourceText.ts';

/**
 * MCP 接入页 W6 两批改动的机器守卫（2026-11-21，天罗工蚁 W-MCP-A）。
 *
 * <h3>批1：三处硬分栏补拖宽手柄（用户实报「无法拉伸」收尾）</h3>
 * 01 总览（三接入面矩阵/连接体检，原 1.65fr/1fr）、02 资源面/提示词面（原两栏等宽）、
 * 03 客户端矩阵/详情（原 1fr/1.5fr）此前都是写死比例。判据逐条对齐 rail/检查器/工具
 * 详情三把既有手柄的范式（CSS 变量下发列模板 + role=separator 手柄 + localStorage
 * 记忆 + 键盘路径 + 双击复位 + 窄档藏柄，见 mcpAccessPageContract 的同名守卫）。
 *
 * <h3>批2：审计→带参重放（斥候E P0 断链）+ 资源模板折叠</h3>
 * <ol>
 *   <li>≥3 个资源模板折叠为「N 个模板」details/summary（SourcesPage 规则折叠同范式），
 *       展开保留完整串与「复制模板」钮；</li>
 *   <li>05 审计行（仅 tools/call 且 argsDigest 非空）加「带参重试」：argsDigest 原文经
 *       encodeURIComponent 进 /mcp 深链（mcp-args），落点 02 重放框预填 + 黄条声明
 *       「来自审计留档，*** 打码值需手补」；超 2000 字符截断到合法百分号边界 +
 *       mcp-args-trunc=1 + notify 诚实降级提示（手动粘贴）。</li>
 * </ol>
 * 断言口径沿用本仓「读源码文本做静态断言」的既有风格（page 过 stripComments 防注释假绿）。
 */

const page = stripComments(
  readFileSync(new URL('../src/pages/McpAccessPage.tsx', import.meta.url), 'utf8').replace(/\r\n/g, '\n'),
);
const css = readFileSync(new URL('../src/styles/mcp-tools.css', import.meta.url), 'utf8').replace(/\r\n/g, '\n');

// ───────────────────────────── 批1：三处分栏拖宽 ─────────────────────────────

test('W6 批1·手柄在场：三处新分栏各有一把 6px 手柄（aria-label 逐一可寻）', () => {
  // 三把新手柄的可访问名（与既有「检查器宽度」「工具详情宽度」两把不撞名）
  for (const label of ['拖拽调整体检栏宽度', '拖拽调整提示词面宽度', '拖拽调整客户端详情宽度']) {
    assert.ok(page.includes(`label="${label}`), `缺「${label}」手柄（01/02/03 三处硬分栏仍不可拖）`);
  }
  // 全页 .mcp-inspector-handle 手柄总数：既有 2（02 工具详情 + 04 检查器）+ 本批 3
  const handles = (page.match(/className="mcp-inspector-handle"/g) ?? []).length;
  assert.ok(handles >= 5, `分栏手柄只有 ${handles} 处，应为 5（既有 2 + W6 新增 3）`);
});

test('W6 批1·列模板变量化：三处右栏宽经 CSS 变量下发（默认值声明在组件层，JSX 只发取值）', () => {
  // 默认值 + 6px 手柄列 + var() 取值：三处同构（对齐 --mcp-inspector-w 纪律）
  for (const [decl, template] of [
    ['--mcp-overview-w: 400px;', 'grid-template-columns: minmax(0, 1fr) 6px var(--mcp-overview-w);'],
    ['--mcp-surface-w: 540px;', 'grid-template-columns: minmax(0, 1fr) 6px var(--mcp-surface-w);'],
    ['--mcp-clients-w: 640px;', 'grid-template-columns: minmax(0, 1fr) 6px var(--mcp-clients-w);'],
  ] as const) {
    assert.ok(css.includes(decl), `CSS 缺默认值声明 ${decl}（var() 引用守卫要求可解析）`);
    assert.ok(css.includes(template), `CSS 缺列模板 ${template}（缺 6px 手柄列或未变量化）`);
  }
  // JSX 按变量下发取值（不能内联 gridTemplateColumns——会压过 ≤1024 单列降级）
  for (const expr of [
    "'--mcp-overview-w': `${overviewSplitWidth}px`",
    "'--mcp-surface-w': `${surfaceSplitWidth}px`",
    "'--mcp-clients-w': `${clientsSplitWidth}px`",
  ]) {
    assert.ok(page.includes(expr), `JSX 没有下发宽度变量 ${expr}`);
  }
  // 窄档单列降级：变量模板已并回 .mcp-split-clients 原行（Lead 改约后 -resizable
  // 附加类退役），四分栏名单覆盖即可；漏登会让窄档被拖出的宽度顶爆
  assert.match(
    css,
    /\.mcp-split, \.mcp-split-tools, \.mcp-split-clients, \.mcp-split-ledger \{ grid-template-columns: minmax\(0, 1fr\); \}/,
    '≤1024 单列降级名单缺 .mcp-split-clients',
  );
});

test('W6 批1·钳制常量：三处 min/max 与默认值齐备（键盘/拖拽/读回共用同一套边界）', () => {
  for (const [min, max, def] of [
    ['OVERVIEW_SPLIT_MIN_WIDTH = 280', 'OVERVIEW_SPLIT_MAX_WIDTH = 720', 'OVERVIEW_SPLIT_DEFAULT_WIDTH = 400'],
    ['CLIENTS_SPLIT_MIN_WIDTH = 400', 'CLIENTS_SPLIT_MAX_WIDTH = 960', 'CLIENTS_SPLIT_DEFAULT_WIDTH = 640'],
    ['SURFACE_SPLIT_MIN_WIDTH = 300', 'SURFACE_SPLIT_MAX_WIDTH = 860', 'SURFACE_SPLIT_DEFAULT_WIDTH = 540'],
  ] as const) {
    assert.ok(page.includes(min), `缺 ${min}`);
    assert.ok(page.includes(max), `缺 ${max}`);
    assert.ok(page.includes(def), `缺 ${def}`);
    // aria 值域绑定同一对常量（读屏播报的界与实际钳制界必须同源）
    // 2026-11-27 SplitterHandle：值域经 min/max props 绑定同一对常量
    const stem = min.split(' = ')[0].replace('_MIN_WIDTH', '');
    assert.ok(
      page.includes(`min={${stem}_MIN_WIDTH}`) && page.includes(`max={${stem}_MAX_WIDTH}`),
      `${stem} 手柄的值域没有绑定钳制常量`,
    );
  }
});

test('W6 批1·双击复位：三处手柄双击回默认宽（与键盘 Home 同语义）', () => {
  for (const [dbl, home] of [
    ['setOverviewSplitWidth(OVERVIEW_SPLIT_DEFAULT_WIDTH)', 'setOverviewSplitWidth(OVERVIEW_SPLIT_DEFAULT_WIDTH)'],
    ['setClientsSplitWidth(CLIENTS_SPLIT_DEFAULT_WIDTH)', 'setClientsSplitWidth(CLIENTS_SPLIT_DEFAULT_WIDTH)'],
    ['setSurfaceSplitWidth(SURFACE_SPLIT_DEFAULT_WIDTH)', 'setSurfaceSplitWidth(SURFACE_SPLIT_DEFAULT_WIDTH)'],
  ] as const) {
    const onDbl = `onDoubleClick={() => ${dbl}}`;
    assert.ok(page.includes(onDbl), `手柄没有双击复位（缺 ${onDbl}）`);
    void home;
  }
  // Home 键复位走同一 setter：键盘路径与鼠标双击是同一语义，不许两套默认值。
  // 2026-12-02：宽度机关收进 usePanelSplitWidth（单一实现），Home 复位=钩子的
  // defaultWidth 入参；断言改读钩子调用切片。
  for (const handler of ['onOverviewSplitKeyDown', 'onClientsSplitKeyDown', 'onSurfaceSplitKeyDown']) {
    const at = page.indexOf(`onHandleKeyDown: ${handler}`);
    assert.ok(at > 0, `缺键盘处理函数 ${handler}`);
    const slice = page.slice(at, at + 600);
    assert.match(slice, /defaultWidth: [A-Z_]+_DEFAULT_WIDTH,/, `${handler} 缺 Home 复位`);
  }
});

test('W6 批1·键盘调宽：←/→ ±16、Shift ±48，方向与检查器手柄一致（← = 右栏加宽）', () => {
  for (const handler of ['onOverviewSplitKeyDown', 'onClientsSplitKeyDown', 'onSurfaceSplitKeyDown']) {
    const at = page.indexOf(`onHandleKeyDown: ${handler}`);
    assert.ok(at > 0, `缺键盘处理函数 ${handler}`);
    const slice = page.slice(at, at + 900);
    assert.ok(page.includes(`onKeyDown={${handler}}`), `手柄没有绑键盘处理 ${handler}`);
    // 2026-12-02：步长/方向经 usePanelSplitWidth 入参传给 handleResizeKeydown（单一实现）。
    assert.match(slice, /step: 16,\s*shiftStep: 48,/, `${handler} 缺键盘步长（±16 / Shift ±48）`);
    // 右栏宽手柄：← 是加宽（leftDelta +1）——「箭头 = 手柄几何移动」的既有惯例，防被改反
    assert.match(slice, /leftDelta: 1/, `${handler} 键盘方向被改反`);
  }
});

test('W6 批1·拖拽路径：mousedown 起算 + min/max 钳制（右栏手柄向左拖 = 加宽）', () => {
  for (const starter of ['startOverviewSplitResize', 'startClientsSplitResize', 'startSurfaceSplitResize']) {
    const at = page.indexOf(`startResize: ${starter}`);
    assert.ok(at > 0, `缺拖拽处理器 ${starter}`);
    const slice = page.slice(at, at + 900);
    // 2026-12-02：拖拽循环收进 usePanelSplitWidth（内部仍走 beginDragResize），
    // 方向与边界经钩子入参传入；与检查器同向 direction -1（手柄左移 → 右栏加宽）。
    assert.match(slice, /direction: -1,/, `${starter} 的拖拽方向与检查器手柄不一致`);
    assert.match(slice, /minWidth: [A-Z_]+,/, `${starter} 缺下限`);
    assert.match(slice, /maxWidth: [A-Z_]+,/, `${starter} 缺上限`);
    assert.ok(page.includes(`onMouseDown={${starter}}`), `手柄没有绑 ${starter}`);
  }
  // 机制本体单源：beginDragResize 只在共享钩子（与其它非分栏站点）里被调用。
  const panelHook = readFileSync(new URL('../src/features/usePanelSplitWidth.ts', import.meta.url), 'utf8');
  assert.match(panelHook, /beginDragResize\(event, \{/, '共享钩子丢了统一拖拽机制');
});

test('W6 批1·记忆持久化：三处宽度记忆 localStorage（键名对齐 infra.mcp.* 命名空间，读回过钳制）', () => {
  for (const key of [
    'infra.mcp.overviewSplitWidth.v1',
    'infra.mcp.clientsSplitWidth.v1',
    'infra.mcp.surfaceSplitWidth.v1',
  ]) {
    assert.ok(page.includes(`'${key}'`), `宽度记忆键 ${key} 不在页面源码里（刷新即丢）`);
  }
  // 读回消毒：越界载荷回落默认而不是丢弃报错（2026-12-02 起单源在 usePanelSplitWidth）。
  const panelHook = readFileSync(new URL('../src/features/usePanelSplitWidth.ts', import.meta.url), 'utf8');
  assert.match(
    panelHook,
    /Number\.isFinite\(raw\) && raw >= minWidth && raw <= maxWidth \? Math\.round\(raw\) : defaultWidth/,
    '共享钩子的读回没有按钳制界消毒',
  );
  // 每个面板的钩子调用必须带自己的钳制入参（越界界值不许各写一份）
  for (const def of ['OVERVIEW_SPLIT_DEFAULT_WIDTH', 'CLIENTS_SPLIT_DEFAULT_WIDTH', 'SURFACE_SPLIT_DEFAULT_WIDTH']) {
    const at = page.indexOf(`defaultWidth: ${def}`);
    assert.ok(at > 0, `缺钩子调用 ${def}`);
    const slice = page.slice(at, at + 200);
    assert.match(slice, /minWidth: [A-Z_]+,/, `${def} 缺下限入参`);
    assert.match(slice, /maxWidth: [A-Z_]+,/, `${def} 缺上限入参`);
  }
});

// ─────────────────────────── 批2·刀1：资源模板折叠 ───────────────────────────

test('W6 批2·模板折叠：≥3 个模板收成「N 个模板」details/summary，展开保留完整串与复制钮', () => {
  assert.match(page, /const RESOURCE_TEMPLATE_COLLAPSE_THRESHOLD = 3;/, '缺折叠阈值常量（3 起折，魔法数字会漂移）');
  // 折叠壳：details/summary（原生折叠无 JS 状态，SourcesPage 规则折叠同范式）
  assert.match(
    page,
    /resourceTemplates\.length >= RESOURCE_TEMPLATE_COLLAPSE_THRESHOLD \? \([\s\S]{0,500}?<FoldSection[\s\S]{0,200}?className="mcp-details"/,
    '≥3 个模板没有走 details 折叠',
  );
  assert.match(
    page,
    /className="infra-fold-text">模板：\{resourceTemplates\.length\} 个（默认收起，展开查看全部）/,
    '摘要行没有报「N 个（默认收起）」',
  );
  // 展开态保留 join(' · ') 完整串与「复制模板」钮（契约 mcpAccessPageContract 钉的复制入口不回退）
  assert.match(page, /resourceTemplates\.map\(\(template\) => template\.uriTemplate\)\.join\(' · '\)/, '展开态丢了完整模板串');
  assert.match(page, /aria-label="复制全部资源模板地址"/, '展开态丢了「复制模板」钮（契约钉着的复制入口）');
});

// ─────────────────────────── 批2·刀2：审计→带参重放 ───────────────────────────

test('W6 批2·带参重试按钮：仅 tools/call 行且工具名在场才渲染，出口走 replayCallFromAudit', () => {
  // 条件钉死：别的方法（initialize / resources/list 等）没有 arguments 语义
  assert.match(
    page,
    /call\.method === 'tools\/call' && call\.tool \? \(/,
    '「带参重试」没有限定 tools/call 行（别的方法重放没有落点）',
  );
  assert.match(page, /onClick=\{\(event\) => \{ event\.stopPropagation\(\); replayCallFromAudit\(call\); \}\}/, '按钮没有接 replayCallFromAudit');
  // 按钮文案（JSX 文本独占一行，用宽松边界断言）
  assert.match(page, />\s*带参重试\s*<\/Button>/, '缺「带参重试」按钮文案');
});

test('W6 批2·深链发送端：JSON 经 encodeURIComponent，超 2000 截断到合法百分号边界并如实标注', () => {
  assert.match(page, /const REPLAY_ARGS_URL_LIMIT = 2000;/, '缺 URL 长度上限常量（2000）');
  const at = page.indexOf('const replayCallFromAudit = useCallback');
  assert.ok(at > 0, '缺发送端 replayCallFromAudit');
  const slice = page.slice(at, at + 1400);
  assert.match(slice, /encodeURIComponent\(raw\)/, 'argsDigest 原文没有经 encodeURIComponent 进 URL');
  // 截断到合法百分号边界：结尾半个转义序列（%2 或 %）会让接收端解码吃进字面 %
  assert.match(slice, /encoded\.slice\(0, REPLAY_ARGS_URL_LIMIT\)\.replace\(\/%\[0-9A-Fa-f\]\?\$\/, ''\)/, '截断没有修百分号边界');
  assert.match(slice, /&mcp-args-trunc=1/, '截断时没有带 mcp-args-trunc=1 标记（黄条无从得知「被截过」）');
  // 诚实降级：截断必须说出来（notify warning + 指出「复制参数」可取完整 JSON）
  assert.match(slice, /notify\(`参数超过 URL \$\{REPLAY_ARGS_URL_LIMIT\} 字符上限[\s\S]{0,120}?手动补齐/, '截断没有 notify 提示手动补齐');
  assert.match(slice, /navigate\(`\/mcp\?mcp-tool=\$\{encodeURIComponent\(call\.tool \|\| ''\)\}&mcp-args=\$\{encoded\}/, '深链 URL 形状不对（mcp-tool + mcp-args 同行）');
});

test('W6 批2·深链接收端：读 mcp-args 预填重放框，消费后清键，同页（KeepAlive）经 hashchange 补吃', () => {
  assert.match(page, /params\.get\('mcp-args'\)/, '接收端没有读 mcp-args');
  assert.match(page, /params\.delete\('mcp-args'\);/, '消费后没有删 mcp-args（刷新会重放）');
  assert.match(page, /params\.delete\('mcp-args-trunc'\);/, '消费后没有删 mcp-args-trunc');
  // args 只与 tool 同行才预填：没有工具名的重放没有落点（与 mcp-tab 非法值整段忽略同裁决）
  assert.match(
    page,
    /if \(argsParam !== null && toolParam\) \{[\s\S]{0,120}?setReplayArgs\(argsParam\);[\s\S]{0,80}?setReplayArgsTruncated\(argsTruncated\);/,
    'mcp-args 没有在 tool 在场时预填重放框',
  );
  // 同页深链：本页 KeepAlive 不重挂，shim navigate 派发的 hashchange 是唯一补吃时机
  assert.match(
    page,
    /window\.addEventListener\('hashchange', onDeepLinkHashChange\);/,
    '缺 hashchange 补吃（05→02 同页重放时挂载 effect 不会再跑）',
  );
  assert.match(page, /const consumeMcpDeepLink = useCallback\(\(\) => \{/, '消费体没有抽成可复用回调');
});

test('W6 批2·重放框：黄条置顶声明打码口径，截断另有一条黄条，参数框可编辑', () => {
  assert.ok(page.includes('参数来自审计留档：敏感值已打码为 ***'), '重放框缺「来自审计留档 / *** 需手补」黄条');
  assert.match(
    page,
    /replayArgsTruncated \? \([\s\S]{0,400}?超过 URL \$\{REPLAY_ARGS_URL_LIMIT\} 字符上限/,
    '截断态没有第二条黄条（用户无从知道参数不完整）',
  );
  assert.match(page, /aria-label="重放调用参数\(JSON 对象,可编辑\)"/, '参数框缺可访问名（可编辑是它的本职）');
  // 收起重放 = 清空退出（不留半份打码参数）
  assert.match(page, /setReplayArgs\(null\); setReplayArgsTruncated\(false\);/, '收起重放没有清空重放态');
});

test('W6 批2·重放命令出口：合法 JSON 对象才生成 curl（本页不发请求），非法落行内错误', () => {
  const at = page.indexOf('const replayCommand = useMemo');
  assert.ok(at > 0, '缺 replayCommand 生成器');
  const slice = page.slice(at, at + 1100);
  // 参数必须是 JSON 对象：数组/裸值/非法串一律不出命令（不替用户猜形状）
  assert.match(slice, /typeof parsed !== 'object' \|\| parsed === null \|\| Array\.isArray\(parsed\)/, '没有排除非对象 JSON');
  assert.match(slice, /catch \{[\s\S]{0,40}?return null;/, '非法 JSON 没有静默回落 null');
  // 命令是 tools/call 的 JSON-RPC 形状（与 02 示例调用同一协议）
  assert.match(slice, /method\\?":\\?"tools\/call/, '命令不是 tools/call 形状');
  assert.match(page, /当前参数不是合法的 JSON 对象，修正后自动生成重放命令。/, '非法参数缺行内错误提示');
  assert.match(page, />\s*复制重放命令\s*<\/Button>/, '缺「复制重放命令」出口');
  assert.match(page, /disabled=\{!replayCommand\}/, '命令未生成时复制钮没有禁用（防复制空串）');
});

test('W-FIX-B·重放命令单引号转义：argumentsJson 先转义再拼 -d 单引号串（O\'Brien 不折断）', () => {
  const at = page.indexOf('const replayCommand = useMemo');
  assert.ok(at > 0, '缺 replayCommand 生成器');
  const slice = page.slice(at, at + 1400);
  // -d '...' 是 shell 单引号串：值里的 '（O'Brien 这类）会提前闭合引号串——轻则命令
  // 折断，重则拼接注入。必须先按 POSIX 惯例转成 '\''（闭引号 + 转义引号 + 重开）再拼。
  assert.ok(
    slice.includes(`JSON.stringify(parsed).replaceAll("'", "'\\\\''")`),
    'argumentsJson 拼进 -d 前没有转义单引号——含 \' 的 JSON 生成裸单引号命令，O\'Brien 即折断',
  );
});
