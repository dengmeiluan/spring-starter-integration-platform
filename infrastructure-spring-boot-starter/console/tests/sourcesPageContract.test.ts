// 接入与规则页补充契约锁（2026-11-19，兵蚁 P2#3）。
// 上一批落了「契约栏拖宽 / 折行开关 / 目录分批」三件套实现，契约没锁——
// 删钳制、删键盘、删批次出口都属于「页面照常渲染」的静默回退，功能测试抓不住，
// 只能靠源码断言。历史守卫在 appCrossCuttingContracts.test.ts 的
// 「原 sourcesPageContract.test.ts」块；本文件只补新面，不重复旧断言。
import { readFileSync } from 'node:fs';
import test from 'node:test';
import assert from 'node:assert/strict';
import { stripComments } from './helpers/sourceText.ts';

const page = stripComments(readFileSync(
  new URL('../src/pages/SourcesPage.tsx', import.meta.url),
  'utf8',
)).replace(/\r\n/g, '\n');
/** 压平全部空白：断言不随换行/缩进格式漂（heroHealthGrid 同款手法，更彻底一档）。 */
const packed = page.replace(/\s+/g, '');

test('契约栏拖宽三要素：钳制 260~560 / 双击复位 380 / 记忆键 infra.sources.contractWidth.v1', () => {
  for (const anchor of [
    'constCONTRACT_RAIL_MIN_WIDTH=260;',
    'constCONTRACT_RAIL_MAX_WIDTH=560;',
    'constCONTRACT_RAIL_DEFAULT_WIDTH=380;',
  ]) {
    assert.ok(packed.includes(anchor), `缺少常量 ${anchor}（拖宽边界/默认值必须是有名常量，键盘与鼠标共用）`);
  }
  // 钳制必须双向 min(max())：只钳一头，另一头能把契约栏拖出屏或拖到没有
  assert.match(
    packed,
    /Math\.min\(CONTRACT_RAIL_MAX_WIDTH,Math\.max\(CONTRACT_RAIL_MIN_WIDTH,/,
    '拖宽钳制不是双向 min(max())——单边钳制会拖出界',
  );
  // 双击复位必须走默认常量（不是另写一个 380 魔数）
  assert.match(
    packed,
    /onDoubleClick=\{\(\)=>setContractWidth\(CONTRACT_RAIL_DEFAULT_WIDTH\)\}/,
    '双击复位丢了，或复位值不是默认常量',
  );
  // 宽度记忆：读与写必须是同一个键，键名漂移会「一边写一边读不着」
  assert.match(packed, /localStorage\.getItem\('infra\.sources\.contractWidth\.v1'\)/, '缺宽度记忆读取');
  assert.match(packed, /localStorage\.setItem\('infra\.sources\.contractWidth\.v1'/, '缺宽度记忆写回');
});

test('契约栏手柄键盘可调宽（ARIA window-splitter 规范，与 ConfigCenter 分组栏手柄同款）', () => {
  // role=separator 没有 tabIndex 就是键盘不可达的装饰；valuemin/max/now 让读屏知道界与当前值
  assert.match(packed, /className="sources-rail-handle"[\s\S]{0,400}?tabIndex=\{0\}/, '手柄缺 tabIndex（键盘不可达）');
  assert.match(packed, /aria-valuemin=\{CONTRACT_RAIL_MIN_WIDTH\}/, '缺 aria-valuemin');
  assert.match(packed, /aria-valuemax=\{CONTRACT_RAIL_MAX_WIDTH\}/, '缺 aria-valuemax');
  assert.match(packed, /aria-valuenow=\{contractWidth\}/, '缺 aria-valuenow（读屏不知道当前宽度）');
  // ←/→ ±8、Shift ±24；方向语义与鼠标拖拽一致（手柄在契约栏左缘：向左 = 更宽）
  assert.match(packed, /event\.key==='ArrowLeft'\|\|event\.key==='ArrowRight'/, '缺 ←/→ 方向键调宽');
  assert.match(packed, /event\.shiftKey\?24:8/, '缺 Shift 加速档（24/8）');
  assert.match(packed, /event\.key==='ArrowLeft'\?step:-step/, '← 必须加宽——与「向左拖变宽」的鼠标语义同向');
  // 键盘钳制必须复用鼠标那对常量（另写一组数字，两边界迟早漂开）
  assert.match(
    packed,
    /Math\.min\(CONTRACT_RAIL_MAX_WIDTH,Math\.max\(CONTRACT_RAIL_MIN_WIDTH,contractWidth\+delta\)/,
    '键盘调宽没有钳制，或钳制用了独立数字',
  );
  assert.match(
    packed,
    /event\.key==='Home'[\s\S]{0,140}?setContractWidth\(CONTRACT_RAIL_DEFAULT_WIDTH\)/,
    'Home 缺复位默认（应与双击同语义）',
  );
  // ≤1180 单列时手柄不渲染：单列没有可调的第二列，留着只会是一条幽灵间隔
  assert.match(packed, /\{wideLayout\?\(/, '手柄不在 wideLayout 门内');
});

test('目录分批：默认 12 条，「显示更多」按批展开', () => {
  assert.ok(packed.includes('constDIRECTORY_BATCH_SIZE=12;'), '缺批次常量 12');
  assert.match(packed, /ordered\.slice\(0,directoryLimit\)/, '目录渲染没走分批切片');
  assert.match(packed, /ordered\.length>directoryLimit/, '缺「还有剩余」判定——有剩不报等于静默截断');
  assert.match(
    packed,
    /setDirectoryLimit\(\(limit\)=>limit\+DIRECTORY_BATCH_SIZE\)/,
    '「显示更多」不是按批展开（增量必须复用批次常量）',
  );
  assert.ok(packed.includes('显示更多（还有'), '缺「显示更多（还有 N 个）」出口文案');
});

test('折行开关默认不折（yml 层级靠缩进表达），状态记忆', () => {
  // 默认值唯一来源是「显式记忆 === '1'」：无记忆 / 隐私模式 / 读失败一律回落不折
  assert.match(
    packed,
    /localStorage\.getItem\('infra\.sources\.wrapLines\.v1'\)==='1'/,
    '折行默认不是「只有显式记忆才折」——默认必须不折',
  );
  assert.match(packed, /whiteSpace:contractWrapped\?'pre-wrap':'pre'/, '折行切换语义丢了');
  assert.match(packed, /aria-pressed=\{contractWrapped\}/, '折行开关缺 aria-pressed（读屏不知道它是开关）');
});
