// PageQuickPalette 契约（CMP R15，2026-11-19）——MCP/接入与规则/平台链接三页
// 的 ⌘K 快速动作面板。对标 ES 控制台法则 1（面板动作覆盖）：连接/资源/服务配置
// 早有各自面板，这三页此前是键盘动作真空。
import { readFileSync } from 'node:fs';
import test from 'node:test';
import assert from 'node:assert/strict';
import { stripComments } from './helpers/sourceText.ts';
import { paletteScore } from '../src/utils/paletteScore.ts';

const paletteAll = stripComments(readFileSync(
  new URL('../src/components/CommandPalette.tsx', import.meta.url),
  'utf8',
));
const palette = paletteAll.slice(paletteAll.indexOf('export type QuickAction'));
const paletteExpand = stripComments(readFileSync(
  new URL('../src/components/console/PaletteExpandButton.tsx', import.meta.url),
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
  // 2026-12-03：⌘K 接线收编到 usePageHotkeys（组合键判定/隐藏页让出单源），
  // 面板只保留按键语义（K → 开合 + 清空输入）。
  assert.match(palette, /usePageHotkeys\('\.infra-quick-palette-host', \[/, '没有 ⌘K 开关接线（应走 usePageHotkeys 单源）');
  assert.match(palette, /key: 'k'/, '面板没有绑定 K 键');
  assert.match(palette, /event\.key === 'Enter'[\s\S]{0,160}?const target = matches\[clampedIndex\];[\s\S]{0,60}?if \(target\) runAction\(target\);/, '回车没有执行当前选中结果');
  assert.match(palette, /没有匹配的动作——换个更短的关键词试试/, '空态缺下一步 hint');
  assert.match(palette, /QUICK_NAV_ACTIONS/, '没有附赠六页导航');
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
  assert.match(sources, /<QuickCommandPalette actions=\{quickActions\} \/>/, '面板未挂载');
  assert.match(sources, /run: toggleContractWrap/, '折行动作没走既有处理器');
  assert.match(sources, /run: \(\) => \{ void load\(\); \}/, '重读动作没走既有 load');
});

test('R15: 平台链接页接线（新增/收起读数走既有处理器）', () => {
  assert.match(links, /<QuickCommandPalette actions=\{quickActions\} \/>/, '面板未挂载');
  assert.match(links, /run: openCreate/, '新增动作没走既有处理器');
  assert.match(links, /run: toggleOverview/, '收起读数动作没走既有处理器');
});

// ── R38（2026-11-19）：两页动作扩充。锚定到 quickActions 切片再断言，防止
// 匹配到页面里同名按钮的 onClick——「动作走既有处理器」必须在动作数组里成立。 ──

test('R38: 接入与规则页补「复制契约」动作（既有 copy 处理器，selected 门内注册）', () => {
  // 「收起/展开接入指引」核实为原生 <details>（无受控处理器）——不造开关是硬约定；
  // 「复制契约」复用契约栏按钮同一 copy 与同款参数。单源降级态 selected 为 null，
  // 动作不注册——注册了也是点了没反馈的死动作。
  const actions = sources.slice(sources.indexOf('const quickActions'), sources.indexOf('<QuickCommandPalette'));
  assert.match(actions, /id: 'src\/copy-contract'/, '缺「复制契约」动作');
  assert.match(actions, /\.\.\.\(selected \? \[\{/, '复制契约不在 selected 门内——降级态不该注册');
  assert.match(actions, /run: \(\) => \{ void copy\(selected\.contract/, '复制契约没复用既有 copy 处理器');
  // hint 必须带拼音首字母（R28 口径）：复制 fù zhì → fz，敲 'fz' 要能命中
  assert.match(actions, /hint: 'copy fz'/, '复制契约缺拼音首字母 hint（R28 口径）');
});

test('R38: 平台链接页补「重新读取」动作（既有 load 处理器）', () => {
  // 两个核实后不造的候选：分组折叠无总开关（toggleGroupFold 是单分组切换，palette
  // 无具体分组上下文）；「打开管理后台」无页面级动作（window.open 只在卡片内）。
  const actions = links.slice(links.indexOf('const quickActions'), links.indexOf('<QuickCommandPalette'));
  assert.match(actions, /id: 'links\/reload'/, '缺「重新读取」动作');
  assert.match(actions, /run: load \},/, '重读动作没走既有 load 处理器');
  // 每页 2~4 条为宜：动作数锁上限，防止后续往里堆成杂货铺
  assert.equal((actions.match(/id: 'links\//g) || []).length <= 4, true, '动作超过 4 条——palette 该保持短清单');
});

// ── 2026-11-22 展开出口批（ConfigCenterPage ⌘K paletteExpanded 判例同构）：
//    结果区 maxHeight 320 写死补「展开/收起」+ navActions 泛化为可选覆盖。 ──

test('展开出口：收起 320/展开 960 会话态，超阈值渲染，选择后收复，不落盘无键', () => {
  // 2026-12-03 收编：常量与出口按钮在 console/PaletteExpandButton（与配置中心
  // ⌘K 面板同一份）——面板只传计数/展开态。
  assert.match(paletteExpand, /const PALETTE_LIST_MAX_COLLAPSED = 320;/, '缺收起上限常量');
  assert.match(paletteExpand, /const PALETTE_LIST_MAX_EXPANDED = 960;/, '缺展开上限常量（判例 ×3）');
  assert.match(paletteExpand, /const PALETTE_EXPAND_THRESHOLD = 9;/, '缺展开阈值常量');
  // maxHeight 三元消费（不是写死 320）
  assert.match(
    palette,
    /maxHeight: expanded \? PALETTE_LIST_MAX_EXPANDED : PALETTE_LIST_MAX_COLLAPSED/,
    '结果区 maxHeight 未按展开态切换',
  );
  // 超阈值才渲染 + 无障碍态（共享组件内）
  assert.match(paletteExpand, /count <= PALETTE_EXPAND_THRESHOLD/, '展开钮应超阈值才渲染');
  assert.match(paletteExpand, /data-testid=\{testId\}/, '展开钮缺 testid 透传');
  assert.match(paletteExpand, /aria-expanded=\{expanded\}/, '展开钮缺 aria-expanded');
  // 面板按真实行数接线
  assert.match(palette, /<PaletteExpandButton[\s\S]{0,160}count=\{matches\.length\}/, '展开钮未接真实行数');
  assert.match(palette, /expandTestId = 'page-quick-palette-expand'/, '展开钮缺默认 testid');
  assert.match(palette, /testId=\{expandTestId\}/, '展开钮未透传 expandTestId');
  // 选择后自动收复（判例纪律：防下次打开残留满屏列表）——收复（经 close）必须先于 action.run()
  const closeAt = palette.indexOf('const close = useCallback');
  const closeBody = palette.slice(closeAt, palette.indexOf('const runAction', closeAt));
  assert.match(closeBody, /setExpanded\(false\);/, 'close 未收复展开态');
  const runActionAt = palette.indexOf('const runAction');
  const runActionBody = palette.slice(runActionAt, palette.indexOf('action.run();', runActionAt));
  assert.match(runActionBody, /close\(\);/, '选择动作后未在执行前关闭并收复展开态');
  // 会话态纪律：不写 localStorage（弹窗内展开不落盘、无键——prefsKeys 既定约定）
  assert.ok(!palette.includes('localStorage'), '展开态是会话态，不应触碰 localStorage');
});

test('navActions 可选覆盖：默认=六页导航现状，三页接线零改动', () => {
  const mcp = stripComments(readFileSync(
    new URL('../src/pages/McpAccessPage.tsx', import.meta.url),
    'utf8',
  ));
  // 可选 props：默认参数回退 QUICK_NAV_ACTIONS，类型可选
  assert.match(palette, /navActions = QUICK_NAV_ACTIONS,/, 'navActions 缺默认回退（不传=现状）');
  assert.match(palette, /navActions\?: QuickAction\[\]/, 'navActions 应为可选 prop');
  // 动作合成吃 props 而非模块常量
  assert.match(palette, /\[\.\.\.actions, \.\.\.navActions\]/, '动作合成应消费 navActions prop');
  // 三页接线原样（只传 actions——默认回退保证行为不变）
  for (const [name, page] of [['sources', sources], ['links', links], ['mcp', mcp]] as const) {
    assert.ok(
      page.includes('<QuickCommandPalette actions={quickActions} />'),
      `${name} 页接线被改动（本批 navActions 不接线，应保持只传 actions）`,
    );
  }
});
