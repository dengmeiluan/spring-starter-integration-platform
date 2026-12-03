import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

/**
 * 健康即沉默契约守卫。
 *
 * 链路两环（2026-11-16 补建——本文件曾长期缺失，guardsBite 的对应用例一直在空转：
 * 改写目标不存在时子进程报错退出被误判为「守卫失败」，破坏永远「成功」。guardsBite
 * 已加守卫文件存在性断言堵住该空洞，本文件把真正该守的契约补上）：
 *
 * 1. 判定单源：connectionHealthRowPresentation 里 HEALTHY（或无异常码）行 silent=true——
 *    健康判定只此一处，别处不得另立；
 * 2. 渲染沉默：健康列 render 拿到 silent 行**先于任何 JSX** 直接 return null——
 *    主行零状态元素，谁给健康行加 Tag/文字谁就破坏「色带只携带异常信息」；
 * 3. 双锁反形态：silent 分支不得 return JSX（return null 是契约本体，不是可占位的细节）。
 */
const view = readFileSync(
  new URL('../src/features/connections/connectionsView.ts', import.meta.url),
  'utf8',
).replace(/\r\n/g, '\n');

const renderers = readFileSync(
  new URL('../src/features/connections/connectionColumnRenderers.tsx', import.meta.url),
  'utf8',
).replace(/\r\n/g, '\n');

test('健康判定单源：HEALTHY（或无异常码）行 silent=true', () => {
  assert.match(
    view,
    /const healthy = record\.healthState\s*\n\s*\? record\.healthState === 'HEALTHY'\s*\n\s*: !record\.reasonCode;\s*\n\s*if \(healthy\) \{\s*\n\s*return \{ silent: true, tone: 'warning', text: '', action: null \};/,
    'connectionHealthRowPresentation 的 silent 判定变形——健康行的「沉默」语义失守',
  );
});

test('渲染沉默：silent 行在任何 JSX 之前 return null', () => {
  const render = /render: \(_: string \| null, record\) => \{[\s\S]*?\n      \},\n    \},\n    credential: \{/.exec(renderers);
  assert.ok(render, '健康列 render 函数锚点失效（列定义结构变了），需同步本守卫');
  assert.match(
    render[0],
    /const row = connectionHealthRowPresentation\(record\);(?:\s*\n|[ \t]*\/\/[^\n]*\n)*[ \t]*if \(row\.silent\) return null;/,
    'silent 早退必须紧跟 presentation 取值（中间只许注释）——插代码就可能把 null 变成别的东西',
  );
});

test('双锁：silent 分支不得渲染 JSX（null 是契约本体）', () => {
  assert.doesNotMatch(
    renderers,
    /if \(row\.silent\) return </,
    'silent 分支渲染了 JSX——健康行出现了状态元素，「健康即沉默」被破坏',
  );
  // 整个渲染链只此一处 silent 早退（多处 = 又分叉了）
  assert.equal(
    (renderers.match(/if \(row\.silent\) return null;/g) || []).length,
    1,
    'silent 早退必须只有一处',
  );
});

test('产品列走 productFamilyTone 分类档（2026-11-19 刀1），HighlightText 命中链保留', () => {
  // 产品是「身份」字段：色相由 productFamilyTone 纯函数决定（同值恒同色、与详情
  // 抽屉/资源中心产品列同一 hash 口径），不允许再退回 antd 默认底 Tag——那会让
  // 同一产品在三个视图里三副面孔。
  assert.match(
    renderers,
    /<SemanticTag tone=\{productFamilyTone\(value\)\} title=\{connectionProductLabel\(value\)\}>/,
    '产品列必须以 productFamilyTone(value) 为 tone、label 为 title——字面量锚点',
  );
  assert.doesNotMatch(
    renderers,
    /<Tag title=\{connectionProductLabel/,
    '产品列回退到 antd 默认底 Tag——分类色口径被破坏',
  );
  // tone 必须来自 connectionPagePresentation 的单一实现（防有人复制一份映射进来）
  assert.match(
    renderers,
    /import \{ copyLabel, credentialStatusTone, displayValue, productFamilyTone \} from '\.\/connectionPagePresentation';/,
    'productFamilyTone 必须自 connectionPagePresentation 导入（单源）',
  );
  // 命中高亮链是结果内查找的反馈闭环，接线换壳不得丢
  const productRender = /product: \{[\s\S]*?\n    \},\n    name: \{/.exec(renderers);
  assert.ok(productRender, '产品列 render 锚点失效（列定义结构变了），需同步本守卫');
  assert.match(
    productRender[0],
    /<HighlightText text=\{connectionProductLabel\(value\)\} keyword=\{searchAppliedKw\} literal active=\{searchActive\} \/>/,
    '产品列字面命中高亮丢失——查找态反馈闭环断裂',
  );
});

test('机器值等宽档：instance/namespace/dataId 列走 connection-cell-machine（2026-11-22）', () => {
  // 判据是 components/ResourceDetailPanels.tsx machineValueKeyOf 在 connections 域的
  // 同构实现——本地纯函数 + 注释回链，**不跨 features import**（resource-locator 域
  // 不被连接表反向耦合）。title 全文（R159-C4）保持：等宽档只加字体类，不动 title。
  assert.match(renderers, /function machineValueKeyOf\(key: string\): boolean/);
  assert.match(renderers, /const MACHINE_VALUE_KEY_PATTERN = \/endpoint\|uri\|url\|host\|addr\(ess\)\?/);
  assert.doesNotMatch(renderers, /import[^\n]*ResourceDetailPanels/, '判据不得跨 features import 原函数');
  // 四格接线：实例名 / endpoint 摘要 / namespace 主+副 / Data ID
  for (const keyAnchor of ['instanceName', 'nacosServerAddress', 'namespaceId', 'dataId']) {
    assert.match(
      renderers,
      new RegExp(`machineValueKeyOf\\('${keyAnchor}'\\)`),
      `${keyAnchor} 判据接线缺失——机器值列丢等宽档`,
    );
  }
  assert.match(
    renderers,
    /'connection-cell-text connection-cell-machine'/,
    '命中态必须叠加 connection-cell-machine 类（未命中回 connection-cell-text）',
  );
  // CSS 本体：等宽 + tabular-nums（.connection-name-primary 同款 --infra-font-mono 先例）
  const css = readFileSync(new URL('../src/styles/connections.css', import.meta.url), 'utf8');
  assert.match(
    css,
    /\.connection-cell-machine \{\s*font-family: var\(--infra-font-mono\);\s*font-variant-numeric: tabular-nums;\s*\}/,
    'connections.css 缺 .connection-cell-machine 类',
  );
});
