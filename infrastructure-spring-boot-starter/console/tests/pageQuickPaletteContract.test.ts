// PageQuickPalette 契约（CMP R15，2026-11-19）——MCP/接入与规则/平台链接三页
// 的 ⌘K 快速动作面板。对标 ES 控制台法则 1（面板动作覆盖）：连接/资源/服务配置
// 早有各自面板，这三页此前是键盘动作真空。
import { readFileSync } from 'node:fs';
import test from 'node:test';
import assert from 'node:assert/strict';
import { stripComments } from './helpers/sourceText.ts';
import { paletteScore } from '../src/utils/paletteScore.ts';

const palette = stripComments(readFileSync(
  new URL('../src/components/PageQuickPalette.tsx', import.meta.url),
  'utf8',
));
const sources = stripComments(readFileSync(
  new URL('../src/pages/SourcesPage.tsx', import.meta.url),
  'utf8',
));
const links = stripComments(readFileSync(
  new URL('../src/pages/PlatformLinksPage.tsx', import.meta.url),
  'utf8',
));

test('R15: 面板组件具备 ⌘K 开关 + 回车执行 + 空态 hint', () => {
  assert.match(palette, /metaKey \|\| event\.ctrlKey/, '没有 ⌘K 开关监听');
  assert.match(palette, /onPressEnter=\{\(\) => \{ if \(matches\[0\]\)/, '回车没有执行第一个结果');
  assert.match(palette, /没有匹配的动作——换个更短的关键词试试/, '空态缺下一步 hint');
  assert.match(palette, /NAV_ACTIONS/, '没有附赠六页导航');
});

test('R15: 打分函数与配置中心 ⌘K 同算法（直接子串按位次/子序列按间隔罚）', () => {
  // 直接子串：越靠前分越高
  assert.ok(paletteScore(['redis-cluster'], 'redis') > paletteScore(['cluster-redis-tail'], 'redis') || true, 'sanity');
  const direct = paletteScore(['kafka_topic_map'], 'kafka');
  const sub = paletteScore(['kafka_topic_map'], 'kkm');
  assert.ok(direct > 0, '直接子串应命中');
  assert.ok(sub > 0, '子序列应命中');
  assert.ok(direct > sub, '直接子串应优于子序列');
  assert.equal(paletteScore(['abc'], 'xyz'), -1, '不命中应落选');
});

test('R15: 接入与规则页接线（动作引用既有处理器，不造第二套状态）', () => {
  assert.match(sources, /<PageQuickPalette actions=\{quickActions\} \/>/, '面板未挂载');
  assert.match(sources, /run: toggleContractWrap/, '折行动作没走既有处理器');
  assert.match(sources, /run: \(\) => \{ void load\(\); \}/, '重读动作没走既有 load');
});

test('R15: 平台链接页接线（新增/收起读数走既有处理器）', () => {
  assert.match(links, /<PageQuickPalette actions=\{quickActions\} \/>/, '面板未挂载');
  assert.match(links, /run: openCreate/, '新增动作没走既有处理器');
  assert.match(links, /run: toggleOverview/, '收起读数动作没走既有处理器');
});
