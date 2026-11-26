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
  [HISTORY, 2, 1],
  ['ConfigListenersPanel.tsx', 1, 1],
  ['ConfigEnvOverviewDrawer.tsx', 1, 0],
  ['ConfigReferencingResourcesPanel.tsx', 1, 1],
  [STREAM, 1, 0],
  ['ConfigPublishAuditPanel.tsx', 1, 1],
] as const;

/** 标尺：INFRA_SPACE_SCALE（design/tokens.ts）4/8/12/16/24/32/40 + 清零 0 + tag/描边微档 2。 */
const ON_SCALE = new Set([0, 2, 4, 8, 12, 16, 24, 32, 40]);
/** 在案残留（本波未动，改它要先裁决列宽）：发布流水行的列间距 gap 10——固定列宽模板随它调过。 */
const KNOWN_OFF_SCALE = ['ConfigPublishStreamDrawer.tsx gap:10'];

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

test('哨兵行节奏：「当前版」行与条目行等高（等差 ≤1px），文本左缘与「对比」钮右缘两行对齐', () => {
  const history = read(HISTORY);
  const sentinelAnchor = history.indexOf('diffToggleButton(CURRENT_NID)');
  assert.ok(sentinelAnchor > 0, '缺哨兵行锚 diffToggleButton(CURRENT_NID)');
  const sentinel = styleObjectAfter(history, history.lastIndexOf('<div', sentinelAnchor));
  const entryAnchor = history.indexOf('key={entry.nid}');
  assert.ok(entryAnchor > 0, '缺条目行锚 key={entry.nid}');
  const entryRow = styleObjectAfter(history, history.lastIndexOf('<div', entryAnchor));
  const entryButtonAt = history.indexOf('<button', entryAnchor);
  assert.ok(
    entryButtonAt > 0 && history.slice(entryButtonAt, entryButtonAt + 400).includes('onPick(entry)'),
    '条目行容器后第一个 button 必须是行主体（onPick）',
  );
  const entryButton = styleObjectAfter(history, entryButtonAt);

  // ① 源码断言：内距值本身
  assert.equal(declaration(sentinel, 'padding'), '8px 8px', '哨兵行内距必须是 8px 8px（没有内层 button 撑高，内距自己带）');
  assert.equal(declaration(entryButton, 'padding'), '8px 8px', '条目行主体 button 内距必须是 8px 8px');
  assert.equal(declaration(entryRow, 'padding'), undefined, '条目行容器不得声明 padding 简写——行高只由内层 button 撑');
  // 两行都不得再引入别的纵向贡献项，否则「行高差只由内距决定」这个推算前提就不成立
  for (const [name, styleBody] of [['哨兵行', sentinel], ['条目行容器', entryRow], ['条目行主体', entryButton]] as const) {
    assert.doesNotMatch(
      styleBody,
      /\b(height|minHeight|maxHeight|lineHeight|paddingTop|paddingBottom|marginTop|marginBottom|borderBottom)\s*:/,
      `${name}不得声明其它纵向贡献项（行高差将不再只由内距决定）`,
    );
  }

  // ② 盒模型推算：行高差（内容行盒两行相同，相消）
  const sentinelFrame = mustBeNumber(verticalFrame(sentinel), '哨兵行');
  const entryFrame = mustBeNumber(verticalFrame(entryRow), '条目行容器')
    + mustBeNumber(verticalFrame(entryButton), '条目行主体');
  const diff = Math.abs(sentinelFrame - entryFrame);
  assert.ok(
    diff <= 1,
    `哨兵行与条目行纵向盒差 ${diff}px（哨兵 ${sentinelFrame} / 条目 ${entryFrame}）超过 1px——整列节奏在第一行断格`,
  );
  // 守卫自证：去掉哨兵行内距（回潮旧形态）必须被算成超差，否则上面那条断言是空的
  const regress = mustBeNumber(verticalFrame(sentinel.replace("padding: '8px 8px',", '')), '哨兵行（去内距变异）');
  assert.ok(
    Math.abs(regress - entryFrame) > 1,
    `守卫自证失败：哨兵行零内距（旧形态，纵向盒 ${regress}）没有被判超差`,
  );

  // ③ 左右缘：文本左缘看哨兵行左内距 = 条目行主体左内距；「对比」钮右缘看哨兵行右内距 = 条目行容器右内距
  assert.equal(
    mustBeNumber(horizontalInset(sentinel, 'left'), '哨兵行左内距'),
    mustBeNumber(horizontalInset(entryButton, 'left'), '条目行主体左内距'),
    '哨兵行文本左缘与条目行文本左缘不等',
  );
  assert.equal(
    mustBeNumber(horizontalInset(sentinel, 'right'), '哨兵行右内距'),
    mustBeNumber(horizontalInset(entryRow, 'right'), '条目行容器右内距'),
    '哨兵行「对比」钮右缘与条目行「对比」钮右缘不等',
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
