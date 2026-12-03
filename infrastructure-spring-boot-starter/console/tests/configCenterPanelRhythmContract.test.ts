// 配置中心六面板行节奏契约锁（2026-11-22 波15 W-B5）。
//
// <h3>锁两件事</h3>
// ① 哨兵行节奏：ConfigHistoryPanel 顶部「当前版」哨兵行与历史条目行等高（等差 ≤1px），
//    且文本左缘 /「对比」钮右缘两行对齐。
// ② 族值契约：六个面板的行内距同为 8px 8px、头部口径句 4px 8px，其余间距值全部落在
//    标尺 4/8/12/16（0 是清零、2 是 tag/描边微档）。
//
// <h3>为什么是「盒模型推算」而不是渲染 DOM</h3> configCenterHistory.test.ts 同判例：antd
// 组件树在 node:test 无浏览器环境。行高 = 边框 + 纵向内距 + 内容行盒；哨兵行与条目行的
// 首个子元素同为 14px Typography.Text（行盒相同、相减相消），于是「行高差」只用源码里
// 声明的边框与内距就能算准。真实像素有无头 Chrome 实测背书（2026-11-22，1920×1080、
// DPR 1）：改前哨兵行 23px 对条目行 37px；改后 39px 对 39px，节距 26.84 / 39 / 39 / 39。
//
// <h3>哨兵行为什么会矮一格</h3> 条目行的高由**内层** button 的内距撑（行容器零纵向内距），
// 哨兵行没有内层 button——内距必须行容器自己带。原先它零内距，整列节奏在第一行断掉。
// 右内距同理：哨兵行自带右内距后，条目行容器也要同值右内距，两行的「对比」钮右缘才对齐
// （条目行容器原先零内距，动作钮顶在列表右缘，会与哨兵行错开 8px）。
//
// 一律先 stripComments：本仓注释会把旧档字面量写进解释文字（'7px 6px' → '8px 8px'），
// 不去注释就是假红。
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import test from 'node:test';
import { fileURLToPath } from 'node:url';
import { stripComments } from './helpers/sourceText.ts';

const here = path.dirname(fileURLToPath(import.meta.url));
const read = (file: string) => stripComments(
  fs.readFileSync(path.resolve(here, '../src/features/config-center', file), 'utf8'),
).replace(/\r\n/g, '\n');

const HISTORY = 'ConfigHistoryPanel.tsx';
const STREAM = 'ConfigPublishStreamDrawer.tsx';

/**
 * 行内距族：文件 → [8px 8px 处数, 头部口径句 4px 8px 处数]。
 * 8px 8px 都是谁：History=条目行主体 button + 哨兵行；Listeners=行；
 * EnvOverview=环境行；Referencing=行；Stream=流水行；Audit=行。
 * 2026-11-27「显示更多/加载更多」页脚收进共享 ShowMoreRow（内距随组件走 CSS），
 * 三处原手写按钮的字面量不再是本族成员——表中的数已相应减 1。
 * 处数对不上先回这张表核对是谁多了/少了，再改表。
 */
const ROW_FAMILY = [
  // 2026-12-02：ConfigHistoryPanel 迁到 ConsoleTableSurface，行内距由引擎控制，移出本族。

  // 2026-12-02：ConfigListenersPanel 迁到 ConsoleTableSurface，行内距由引擎控制，移出本族。
  ['ConfigEnvOverviewDrawer.tsx', 1, 0],
  // 2026-12-02：ConfigReferencingResourcesPanel 迁 ConsoleTableSurface，移出本族。
  // 2026-12-02：ConfigPublishStreamDrawer 迁 ConsoleTableSurface（原 8 列 grid 模板），移出本族。
  // 2026-12-02：ConfigPublishAuditPanel 迁 ConsoleTableSurface，移出本族。
] as const;

/** 标尺：INFRA_SPACE_SCALE（design/tokens.ts）4/8/12/16/24/32/40 + 清零 0 + tag/描边微档 2。 */
const ON_SCALE = new Set([0, 2, 4, 8, 12, 16, 24, 32, 40]);
/** 在案残留（本波未动，改它要先裁决列宽）：发布流水行的列间距 gap 10——固定列宽模板随它调过。 */
const KNOWN_OFF_SCALE: string[] = []; // 2026-12-02：流水抽屉迁引擎，原 gap:10 grid 残留已消失。

const occurrences = (source: string, literal: string) => source.split(literal).length - 1;

/** 从 from 起找第一个 style={{ … }}，按花括号配平取回对象正文（模板串里的 ${} 一并配平）。 */
function styleObjectAfter(source: string, from: number): string {
  const open = source.indexOf('style={{', from);
  assert.ok(open >= 0, `位置 ${from} 之后没有 style={{`);
  let depth = 0;
  for (let at = open + 'style='.length; at < source.length; at += 1) {
    if (source[at] === '{') {
      depth += 1;
    } else if (source[at] === '}') {
      depth -= 1;
      if (depth === 0) {
        return source.slice(open + 'style='.length, at + 1);
      }
    }
  }
  throw new Error('style 对象没有配平');
}

/** style 对象正文里某条声明的字面量（去引号）；没声明返回 undefined。 */
function declaration(styleBody: string, prop: string): string | undefined {
  const match = new RegExp(`(?:^|[,{\\s])${prop}:\\s*('[^']*'|[^,}\\n]+)`).exec(styleBody);
  return match?.[1].trim().replace(/^'|'$/g, '');
}

/** px 字面量 → 数字（'8px' / 8 / '0' 都认）；不是 px 字面量（var()/min() 等令牌）返回 null。 */
function px(token: string | undefined): number | null {
  if (token === undefined) {
    return 0;
  }
  const match = /^(-?\d+(?:\.\d+)?)(?:px)?$/.exec(token.trim());
  return match ? Number(match[1]) : null;
}

type Insets = { top: number; right: number; bottom: number; left: number };

/** CSS 盒模型简写展开：1 值四边同 / 2 值纵横 / 3 值上横下 / 4 值上右下左；任一段不是 px 字面量返回 null。 */
function insets(value: string | undefined): Insets | null {
  if (value === undefined) {
    return { top: 0, right: 0, bottom: 0, left: 0 };
  }
  const numbers: number[] = [];
  for (const token of value.split(/\s+/)) {
    const number = px(token);
    if (number === null) {
      return null;
    }
    numbers.push(number);
  }
  const [first, second = first, third = first, fourth = second] = numbers;
  return { top: first, right: second, bottom: third, left: fourth };
}

/**
 * 纵向盒框（不含内容行盒）：上下边框 + 上下内距 + 上下外距。
 * 没声明按 0；声明了却不是 px 字面量返回 null（源码算不出，交给人判）。
 */
function verticalFrame(styleBody: string): number | null {
  const padding = insets(declaration(styleBody, 'padding'));
  const margin = insets(declaration(styleBody, 'margin'));
  const borderWidth = (side: 'Top' | 'Bottom') => px(declaration(styleBody, `border${side}`)?.split(/\s+/)[0]);
  const values = [
    padding?.top, padding?.bottom,
    px(declaration(styleBody, 'paddingTop')), px(declaration(styleBody, 'paddingBottom')),
    margin?.top, margin?.bottom,
    px(declaration(styleBody, 'marginTop')), px(declaration(styleBody, 'marginBottom')),
    borderWidth('Top'), borderWidth('Bottom'),
  ];
  let sum = 0;
  for (const value of values) {
    if (value === null || value === undefined) {
      return null;
    }
    sum += value;
  }
  return sum;
}

/** 水平内距一侧：长写优先，其次 padding 简写的对应边。 */
function horizontalInset(styleBody: string, side: 'left' | 'right'): number | null {
  const longhand = declaration(styleBody, `padding${side === 'left' ? 'Left' : 'Right'}`);
  if (longhand !== undefined) {
    return px(longhand);
  }
  const shorthand = insets(declaration(styleBody, 'padding'));
  return shorthand ? shorthand[side] : null;
}

function mustBeNumber(value: number | null, what: string): number {
  if (value === null) {
    throw new Error(`${what}的声明不是 px 字面量，源码算不出盒框`);
  }
  return value;
}

test('哨兵行节奏：当前版哨兵与历史条目同入一张引擎表，行高由 tbody 统一（不再手拼两套行）', () => {
  // 2026-12-02 收编引擎：历史面板从「哨兵 div + 条目 div + 内层 button」自绘两套行，
  // 迁到同一张 ConsoleTableSurface。等高/左右缘由 antd tbody 统一单元格保证，不再靠
  // 两处内距手算对齐。守卫意图不变：哨兵与条目必须同表同行模型。
  const history = read(HISTORY);
  assert.match(history, /<ConsoleTableSurface</, '历史列表必须走统一表格引擎（第二套自绘行回潮）');
  assert.match(history, /const historyRows:[\s\S]{0,160}?historyRows\.push\(\{ kind: 'current' \}\)/, '当前版哨兵必须并入行数据（与条目同表）');
  assert.match(history, /for \(const entry of entries\) \{\s*historyRows\.push\(\{ kind: 'entry', entry \}\);/, '历史条目必须并入同一行数组');
  // 唯一分派点：对比列对 current 取 CURRENT_NID、对条目取 entry.nid——两行同列同控件
  assert.match(
    history,
    /diffToggleButton\(row\.kind === 'current' \? CURRENT_NID : row\.entry\.nid\)/,
    '哨兵与条目的对比钮必须同列同控件（行高/右缘天然一致）',
  );
});

test('族值契约①：六面板行内距 8px 8px、头部口径句 4px 8px；旧档 7px 6px / 6px 6px / 4px 6px / 6px 0 零残留', () => {
  for (const [file, rowSites, hintSites] of ROW_FAMILY) {
    const source = read(file);
    assert.equal(
      occurrences(source, "padding: '8px 8px'"), rowSites,
      `${file}：行内距 8px 8px 应 ${rowSites} 处（都是谁见本文件 ROW_FAMILY 表）`,
    );
    assert.equal(
      occurrences(source, "padding: '4px 8px'"), hintSites,
      `${file}：头部口径句 4px 8px 应 ${hintSites} 处（左缘随行文本 8px；DetailDrawer 同节协同值）`,
    );
    assert.doesNotMatch(
      source, /'7px 6px'|'6px 6px'|'4px 6px'|'6px 0'/,
      `${file}：离标尺半格的旧档内距回潮`,
    );
  }
});

/** 源码里全部间距声明（padding/margin 及长写、gap）拆成单值；非 px 字面量记为 null。 */
function spacingValues(source: string): Array<{ prop: string; value: number | null }> {
  const values: Array<{ prop: string; value: number | null }> = [];
  for (const match of source.matchAll(/\b(padding|margin)(Top|Right|Bottom|Left)?\s*:\s*('[^']*'|[\d.]+)/g)) {
    for (const token of match[3].replace(/'/g, '').split(/\s+/)) {
      values.push({ prop: `${match[1]}${match[2] ?? ''}`, value: px(token) });
    }
  }
  for (const match of source.matchAll(/\bgap\s*:\s*([\d.]+)/g)) {
    values.push({ prop: 'gap', value: px(match[1]) });
  }
  return values;
}

test('族值契约②：间距值全落标尺（在案残留仅发布流水列间距 gap 10）；tag 档 2px 8px 与灰度徽标左距 8 如实钉住', () => {
  const offScale: string[] = [];
  for (const [file] of ROW_FAMILY) {
    for (const { prop, value } of spacingValues(read(file))) {
      if (value === null || !ON_SCALE.has(value)) {
        offScale.push(`${file} ${prop}:${value ?? '?'}`);
      }
    }
  }
  assert.deepEqual(
    offScale, KNOWN_OFF_SCALE,
    '出现新的离标尺间距值（或 gap 10 被改了却没回来更新在案残留）——标尺 4/8/12/16，0 清零，2 是 tag/描边微档',
  );
  // tag 档合法保留：「对比」「回滚到此版」钮 2px 8px 不归 8px 8px（行内轻钮，不是行容器）
  assert.equal(occurrences(read(HISTORY), "padding: '2px 8px'"), 2, '「对比」「回滚到此版」钮的 tag 档内距 2px 8px 应恰 2 处');
  // 灰度徽标：左距归 8（原 6）；内距 '0 4px' 本在标尺上不动
  const stream = read(STREAM);
  assert.equal(occurrences(stream, 'marginLeft: 8'), 1, '灰度徽标 marginLeft 应为 8');
  assert.equal(occurrences(stream, "padding: '0 4px'"), 1, '灰度徽标内距应保持 0 4px');
});

/*
 * 分节头口径句单源（2026-12-02 收敛，全源守卫）。
 *
 * 抽屉/面板顶部的「口径句」（次级灰、行内 8px 左缘、12px 字阶）此前 6 处
 * 逐字重复内联样式（历史/监听者/引用资源/发布审计/连接详情的同源资源与
 * 同源配置），另有一处属性顺序变体（fontSize 在前）。现收进
 * components/SectionHint.tsx——排印应只有一处定义，附加样式用 style 覆盖。
 */
test('分节头口径句单源：display:block + padding 4px 8px 只许在 components/SectionHint.tsx', () => {
  const SRC = new URL('../src/', import.meta.url);
  const files = fs.readdirSync(SRC, { recursive: true })
    .map((p) => String(p).replace(/\\/g, '/'))
    .filter((p) => /\.tsx?$/.test(p) && !p.endsWith('.d.ts'));
  const offenders = files.filter((rel) => {
    const src = stripComments(fs.readFileSync(new URL(rel, SRC), 'utf8'));
    // 同一处内联样式里同时出现 display:'block' 与 padding:'4px 8px'（属性顺序不限）
    return /display:\s*'block'[\s\S]{0,160}?padding:\s*'4px 8px'/.test(src)
      || /padding:\s*'4px 8px'[\s\S]{0,160}?display:\s*'block'/.test(src);
  });
  assert.deepEqual(
    offenders, ['components/SectionHint.tsx'],
    `分节头口径句出现多源（应改用 SectionHint）：${offenders.join(', ')}`,
  );
});
