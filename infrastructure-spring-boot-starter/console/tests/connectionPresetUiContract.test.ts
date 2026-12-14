import { connectionsImplementationSource } from './helpers/connectionsSource.ts';
// connectionPresetUiContract：列布局 preset 菜单（「视图」聚合钮）的源码契约
// （2026-11-19，CMP R6-UI，对标 ES 法则 7 的救急出口——列被调乱后一键回到调好的那版）。
// 为什么读源码而不是跑渲染：node --test 无 DOM，React 渲染链不可直跑——按本仓
// connectionsPageContract 先例读组件/页面源码断言接线；断言前先过 stripComments
// 去注释（注释满足断言=假绿，见 helpers/sourceText.ts 的三次踩坑史）。
// 内核语义（快照往返/名册纪律/失效列过滤）由 connectionTablePrefsPreset.test.ts
// 锁死，本文件只锁「三组菜单结构 + 三动作接线到内核」。
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { stripComments } from './helpers/sourceText.ts';

const controlsSource = stripComments(readFileSync(
  new URL('../src/features/connections/ConnectionListControls.tsx', import.meta.url),
  'utf8',
)).replace(/\r\n/g, '\n');
const pageSource = stripComments(connectionsImplementationSource()).replace(/\r\n/g, '\n');
// 内核源（锁「保存链路的快照摄取在内核」这一环——UI 只交当前 prefs 状态）。
const prefsSource = stripComments(readFileSync(
  new URL('../src/features/connections/connectionTablePrefs.ts', import.meta.url),
  'utf8',
)).replace(/\r\n/g, '\n');

test('三组菜单结构：「视图」聚合钮 = 保存当前布局… / 已存布局（空名册禁用占位）/ 条目尾随删除', () => {
  assert.match(controlsSource, /<Button icon=\{<LayoutOutlined \/>\}>视图<\/Button>/, '「视图」聚合钮存在（antd Dropdown 触发器）');
  assert.match(controlsSource, /key: 'preset-save', label: '保存当前布局…'/, '第一组：保存入口');
  assert.match(controlsSource, /key: `preset-apply:\$\{entry\.name\}`/, '第二组：已存布局项，key 含名字（点击可派发）');
  assert.match(controlsSource, /key: 'preset-empty', disabled: true, label: '还没有保存的布局'/, '无布局时禁用占位项，不是可点的空操作');
  assert.match(controlsSource, /aria-label=\{`删除布局 \$\{entry\.name\}`\}/, '第三组：每条布局尾随删除项（aria-label 可寻址）');
});

test('保存走 snapshotOf+savePreset：UI 交当前 prefs 状态，内核摄取八字段快照落 preset 键空间', () => {
  assert.match(controlsSource, /savePreset\(presetName, tablePrefs\)/, 'UI 保存 = savePreset(名, 当前 prefs)——重名覆盖保位由内核裁定');
  assert.match(prefsSource, /JSON\.stringify\(snapshotOf\(current\)\)/, '内核：savePreset 落盘前经 snapshotOf 摄快照（链路的另一半在此锁死）');
  assert.match(controlsSource, /okButtonProps=\{\{ disabled: !presetName\.trim\(\) \}\}/, '空白名前置拦截（内核 savePreset 再拒收一次，双保险）');
  assert.match(controlsSource, /title="保存当前布局"/, '取名弹窗是受控 Modal（antd 自带样式，css 净增 0）');
});

test('应用走 applyPreset+既有落盘通道：页面把结果灌进 applyTablePrefs（tablePrefs.v2 单口）', () => {
  assert.match(pageSource, /const snapshot = readPreset\(name\);/, '页面接线：点击条目先 readPreset');
  assert.match(pageSource, /applyTablePrefs\(applyPreset\(snapshot, DEFAULT_COLUMNS\)\)/, 'applyPreset 对列注册表 DEFAULT_COLUMNS 做失效列过滤，结果走 applyTablePrefs 落盘——preset 不设第二条落盘通道');
  assert.match(controlsSource, /applyColumnPreset\(info\.key\.slice\('preset-apply:'\.length\)\)/, '菜单点击按 key 前缀派发到页面注入的应用通道');
});

test('删除走 deletePreset：名册同步刷新，且不冒泡成所在项的「应用」', () => {
  assert.match(controlsSource, /setPresetCatalog\(deletePreset\(entry\.name\)\)/, '删除 = deletePreset（条目+名册两同步在内核），删后菜单刷新');
  assert.match(controlsSource, /event\.stopPropagation\(\);/, '删除点击冒泡截断——点删除不该顺手应用该布局');
  assert.match(controlsSource, /if \(open\) setPresetCatalog\(loadPresets\(\)\);/, '菜单打开时重读名册（不渲染陈旧列表）');
});

// R37（2026-11-19）：应用/删除布局的反馈闭环。为什么：应用成功后菜单不关、
// 表格列突变，用户无从确认「点的那版真的上去了」；删除成功后菜单还开着，
// 不响一声会像没点上。保存不需要——取名弹窗关闭本身就是反馈。
test('R37: 应用/删除布局都有 notify 反馈（保存不需要——弹窗关闭即反馈）', () => {
  assert.match(
    pageSource,
    /notify\(`已应用布局 \$\{name\}`, \{ tone: 'success' \}\)/,
    '应用成功：notify success 带布局名——在页面注入的 applyColumnPreset 回调里发（哑组件不接 notify 语义）',
  );
  assert.match(
    controlsSource,
    /notify\(`已删除布局 \$\{entry\.name\}`\)/,
    '删除成功：notify（缺省 info 档）带布局名——与应用同款结构',
  );
  assert.doesNotMatch(
    controlsSource,
    /已保存布局/,
    '保存成功不得加 notify：取名弹窗关闭即反馈（多一声是噪音）',
  );
});
