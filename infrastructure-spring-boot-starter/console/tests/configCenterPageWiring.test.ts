// 波9 W-F2b 页面接线八件锁（2026-11-21）：读数带 ns 切换器 / 搜索框弹性 /
// 切 ns 保留同名组 / 对比默认环境推断统一 / 蓝本新建（重新 fetch 原文 seed）/
// 发布流水入口 / 组×环境矩阵入口 / ⌘K 面板 dataId 级最近查看。
// 与 configCenterRowActions.test.ts（行菜单既有五~八项）、configCenterGroupCluster.test.ts
//（组头既有链）、configCenterPublishStreamContract / configCenterGroupEnvMatrixContract
//（W-F2a 组件契约）互补：本文件锁 **ConfigCenterPage 侧** 的接线。
// 为什么读源码文本而不是渲染 DOM：同 configCenterDrawerContract.test.ts 的裁决——
// antd Dropdown/Drawer + React 组件树，node:test 无浏览器环境；这里锁「接线在不在、
// 接的是不是同一条链」。一律先 stripComments（本仓注释文化会把同样的字面量写进解释
// 文字，不去注释就是假绿），并统一 CRLF→LF（Windows 检出）。
import { readFileSync } from 'node:fs';
import test from 'node:test';
import assert from 'node:assert/strict';
import { stripComments } from './helpers/sourceText.ts';

const read = (rel: string) => stripComments(
  readFileSync(new URL(rel, import.meta.url), 'utf8'),
).replace(/\r\n/g, '\n');
const page = read('../src/pages/ConfigCenterPage.tsx');
const commandPalette = read('../src/components/CommandPalette.tsx');

// ── ① 顶部横向命名空间分段条 + 切 ns 保留同名组（单一事实源） ────────────────────
test('W-F2b-1：顶部横向命名空间分段条——激活态从 activeNamespaceId 派生，切换走 switchNamespace 单一事实源', () => {
  // 2026-12-08：拆除旧 240px 左侧双侧栏与重复 ns Select，改为顶部单行横向分段条（.config-center-ns-bar）。
  assert.match(page, /className="config-center-ns-bar"/, '缺顶部单行横向命名空间分段条');
  assert.match(page, /role="tablist" aria-label="按命名空间切换"/, '缺横向命名空间分段条 ARIA tablist 语义');
  assert.match(page, /const isActive = !xnsMode && namespace\.namespaceId === activeNamespaceId;/, '命名空间激活态不是从 activeNamespaceId 派生');
  assert.match(
    page,
    /switchNamespace\(namespace\.namespaceId\);/,
    '命名空间切换没有走 switchNamespace 单一事实源',
  );
  assert.doesNotMatch(page, /config-center-tree/, '旧双侧栏 DOM 类名 config-center-tree 不得回潮');
});

test('W-F2b-2：switchNamespace 同名组裁决——新 ns 存在同名组保留，否则（含无快照）清空；groupFilter 无条件清', () => {
  const at = page.indexOf('const switchNamespace = useCallback((namespaceId: string) => {');
  assert.ok(at > 0, '缺 switchNamespace 函数');
  const slice = page.slice(at, at + 700);
  // 判据必须吃 namespaceGroups 全量快照（entries 聚合在选中分组后塌缩，不可判）
  assert.match(
    slice,
    /\(namespaceGroups\[namespaceId\] \?\? \[\]\)\.some\(\(\[group\]\) => group === activeGroup\)/,
    '同名组判定没有走 namespaceGroups 全量快照',
  );
  assert.match(slice, /setActiveGroup\(keepGroup \? activeGroup : null\)/, '没有按同名组存在性保留/清空 activeGroup');
  assert.match(slice, /setGroupFilter\(''\)/, '切 ns 没有清 groupFilter（旧字串过滤新空间=「看起来是空的」事故）');
});

test('W-F2b-3：顶部命名空间分段条是唯一 ns 切换入口（接入 switchNamespace，零重复下拉与旧左栏）', () => {
  const at = page.indexOf('switchNamespace(namespace.namespaceId);');
  assert.ok(at > 0, '顶部命名空间分段条按钮没有接 switchNamespace');
  const around = page.slice(at - 700, at);
  assert.match(around, /config-center-ns-tab\$\{isActive \? ' is-active' : ''\}/, '锚点不在顶部命名空间分段条渲染段');
  assert.doesNotMatch(around, /setActiveNamespaceId\(namespace\.namespaceId\);\s*setActiveGroup\(null\);/, '不得使用旧的内联切换链（与 switchNamespace 漂移）');
  assert.doesNotMatch(page, /onChange=\{\(value\) => switchNamespace\(value\)\}/, '旧的重复命名空间下拉必须移除');
});

// ── ② 搜索框弹性 ───────────────────────────────────────────────────────────
test('W-F2b-4：两个主搜框 300px 死宽改弹性（220 保底 / 420 封顶），窄视口靠 actions flex-wrap 收缩换行', () => {
  // 2026-12-07 紧凑单行工具条：两个主搜框维持弹性宽度（160 保底 / 320 封顶），1440px 单行不折行。
  const flexible = (page.match(/inputStyle=\{\{ flex: '1 1 180px', minWidth: 160, maxWidth: 320 \}\}/g) ?? []).length;
  assert.equal(flexible, 2, `弹性宽度形态应恰有两处（坐标模式 + 内容模式），实际 ${flexible}`);
  assert.doesNotMatch(page, /(?:style|inputStyle)=\{\{ width: 300 \}\}/, '还有 300px 死宽残留');
});

// ── ③ 对比默认环境推断统一 ─────────────────────────────────────────────────
test('W-F2b-5：openDiff 默认右侧环境统一走 suggestRightNamespace（与 GroupDiffDrawer 同一推断）', () => {
  // 2026-11-21 波10 W-F3 随迁：import 行并入了 GROUP_DIFF_MAX_FILES（整组克隆消费
  // 同一模块的截断常量），锁「从 groupDiff 导入且含 suggestRightNamespace」的宽松形态。
  assert.match(page, /import \{[^}]*suggestRightNamespace[^}]*\} from '\.\.\/features\/config-center\/groupDiff';/, '缺 suggestRightNamespace 导入');
  const at = page.indexOf('const openDiff = useCallback');
  assert.ok(at > 0, '找不到 openDiff');
  const slice = page.slice(at, at + 900);
  assert.match(
    slice,
    /suggestRightNamespace\(namespaces, activeNamespaceId\)/,
    '默认右侧没有走 suggestRightNamespace（环境语义推断单源；2026-11-27 起传命名空间行以读 environment）',
  );
  assert.match(slice, /if \(!other\) \{\s*return;\s*\}/, '推断为 null 时必须直接不开（无可信推断不瞎猜对端）');
  // 旧的自写推断必须死透：整页不得再有「第一个其它命名空间」形态
  assert.doesNotMatch(page, /namespaces\.find\(\(item\) => item\.namespaceId !== activeNamespaceId\)/, '旧的两套推断残留（「第一个其它命名空间」）');
});

// ── ④ 蓝本新建（红线：seed 必须重新 fetch 原文） ───────────────────────────
test('W-F2b-6：行菜单「以此为蓝本 → 其它环境新建」子菜单——目标环境子级选、public/生产置灰同判据', () => {
  assert.equal((page.match(/key: 'blueprint',/g) ?? []).length, 1, '缺 blueprint 菜单项（或出现多次）');
  assert.match(page, /label: '以此为蓝本 → 其它环境新建'/, '蓝本菜单 label 缺失');
  // 子级 key 携带目标 ns，排除当前 ns
  assert.match(page, /key: `blueprint:\$\{item\.namespaceId\}`/, '子菜单 key 没有携带目标 ns');
  assert.match(page, /filter\(\(item\) => item\.namespaceId !== activeNamespaceId\)/, '目标环境列表没有排除当前命名空间');
  // 红线置灰：public 无条件拒写、生产默认禁（与页头「新建配置」同一判据，不容两种入口强度）
  const at = page.indexOf('key: `blueprint:${item.namespaceId}`');
  const slice = page.slice(at, at + 900);
  assert.match(slice, /isPublicNamespaceShape\(item\.namespaceId, item\.namespaceName\)/, 'public 目标没有按判据纯函数置灰');
  assert.match(slice, /\(item\.environment \?\? ''\)\.trim\(\)\.toLowerCase\(\) === 'prod'/, '生产目标没有置灰判据');
});

test('W-F2b-7：蓝本 seed 红线——必须现场重新 getConfigContent，绝不拿显示层（可能 masked 的）内容 seed', () => {
  const at = page.indexOf('const openBlueprintCreate = useCallback');
  assert.ok(at > 0, '缺 openBlueprintCreate');
  const slice = page.slice(at, at + 1600);
  // 重新 fetch 源环境原文（getConfigContent 带 ETag 通道）
  assert.match(slice, /await getConfigContent\(\{\s*namespaceId: activeNamespaceId,\s*group: entry\.group,\s*dataId: entry\.dataId,\s*\}\)/, '没有现场重新 fetch 蓝本原文');
  // 红线反向钉：seed 链内不得触碰显示层 content state（脱敏环境下抄走 ****** 会发布出坏配置）
  assert.doesNotMatch(slice, /setContent\(/, 'seed 链混进了显示层 content state');
  assert.doesNotMatch(slice, /content\.content/, 'seed 链不得引用显示层内容对象');
  // masked 如实透传（编辑抽屉既有禁发兜底接住）
  assert.match(slice, /seedDraft: fetched\.content,/, 'seedDraft 不是重新 fetch 的原文');
  assert.match(slice, /seedMasked: fetched\.masked === true,/, 'seedMasked 没有如实透传');
  // 新建通道形态：mode create + 目标 ns 坐标（CREATE 哨兵在抽屉侧，seed 不影响哨兵）
  assert.match(slice, /namespaceId: targetNamespaceId,/, '编辑抽屉目标不是所选环境');
  assert.match(slice, /mode: 'create',/, '蓝本新建没有走 create 模式（CREATE 哨兵通道）');
  // fetch 失败不打开抽屉（蓝本不完整，打开只会让人白填一稿）
  assert.match(slice, /notify\('蓝本原文读取失败/, 'fetch 失败没有如实提示且不打开');
});

test('W-F2b-7b：行菜单 onClick blueprint 分支接 openBlueprintCreate', () => {
  assert.match(page, /key\.startsWith\('blueprint:'\)/, 'onClick 没有分发 blueprint 子菜单 key');
  assert.match(page, /void openBlueprintCreate\(entry, key\.slice\('blueprint:'.length\)\)/, 'blueprint 分支没有接 openBlueprintCreate 打开链');
});

// ── ⑤ 发布流水入口 ─────────────────────────────────────────────────────────
test('W-F2b-8：工具栏「发布流水」次级按钮（对齐「导出 CSV」档位）挂 ConfigPublishStreamDrawer', () => {
  assert.match(page, /<Button size="small" onClick=\{\(\) => setPublishStreamOpen\(true\)\}>发布流水<\/Button>/, '缺「发布流水」入口按钮');
  assert.match(page, /<ConfigPublishStreamDrawer\s+open=\{publishStreamOpen\}/, 'ConfigPublishStreamDrawer 没有挂载（或 open 没接会话态）');
  assert.match(page, /onClose=\{\(\) => setPublishStreamOpen\(false\)\}\s+namespaces=\{namespaces\}/, '发布流水抽屉 props 接线不完整');
});

// ── ⑥ 组×环境矩阵入口 ──────────────────────────────────────────────────────
test('W-F2b-9：组头行「整组对比」旁挂「环境矩阵」（全宽完整展示无省略），GroupEnvMatrixDrawer 以当前 ns 为基准列', () => {
  assert.match(page, /setEnvMatrixGroup\(row\.group\);\s*setEnvMatrixOpen\(true\);/, '组头行没有环境矩阵打开链');
  assert.match(page, />\s*环境矩阵\s*<\/button>/, '组头缺「环境矩阵」完整按钮（无尾随省略号截断）');
  const at = page.indexOf('<GroupEnvMatrixDrawer');
  assert.ok(at > 0, '缺 GroupEnvMatrixDrawer 挂载');
  const slice = page.slice(at, at + 420);
  assert.match(slice, /group=\{envMatrixGroup\}/, '矩阵抽屉没有接组坐标');
  assert.match(slice, /baseNamespaceId=\{activeNamespaceId\}/, '矩阵基准列不是当前命名空间');
  assert.match(slice, /namespaces=\{namespaces\}/, '矩阵列源没有接全量命名空间');
  // 层叠纪律：矩阵点偏离格打开的整组对比要叠在矩阵之上——挂载序必须在 GroupDiffDrawer 之前
  const groupDiffAt = page.indexOf('<GroupDiffDrawer');
  assert.ok(groupDiffAt > 0 && at < groupDiffAt, 'GroupEnvMatrixDrawer 必须挂在 GroupDiffDrawer 之前（antd 弹层按挂载序递增 z-index）');
});

// ── ⑦ ⌘K 面板 dataId 级最近查看 ────────────────────────────────────────────
test('W-F2b-10：paletteRecent 载荷扩到 dataId 级（同键扩展、零新键）——打开内容抽屉即记账', () => {
  // 类型：可选 dataId 字段（旧载荷=分组项，向后兼容）
  assert.match(page, /useState<Array<\{ namespaceId: string; group: string; dataId\?: string \}>>/, 'paletteRecent 类型没有扩展可选 dataId');
  // 记账在 openConfig（打开内容抽屉的单一入口：行点击/上下条/内容检索命中/palette 直达全走它）
  const openAt = page.indexOf('const openConfig = useCallback');
  const openSlice = page.slice(openAt, openAt + 2200);
  assert.match(openSlice, /\{ namespaceId: targetNamespaceId, group: entry\.group, dataId: entry\.dataId \},/, '打开内容抽屉没有记 {ns,group,dataId} 账');
  assert.match(openSlice, /\.slice\(0, 8\)/, '记账没有沿用 8 条上限');
  // 同键扩展反向钉：不得新增 paletteRecent.v2 之类的第二把键
  assert.doesNotMatch(page, /paletteRecent\.v2/, '不得新键——同键扩展是本件裁决（prefsKeys 零登记）');
});

test('W-F2b-11：palette 最近条目两族分流——配置项直达重开内容抽屉（openConfig 链），分组项照旧 jumpToGroup', () => {
  const at = page.indexOf('item.dataId');
  assert.ok(at > 0, '最近条目没有按 dataId 分流');
  const quickAt = page.indexOf('const quickPaletteActions = useMemo');
  assert.ok(quickAt > 0, '缺 quickPaletteActions（QuickCommandPalette 动作装配）');
  const slice = page.slice(quickAt, quickAt + 1600);
  assert.match(slice, /openConfig\(\s*\{ dataId: item\.dataId \?\? '', group: item\.group, format: '', publicGroup: false, sizeBytes: null \},\s*item\.namespaceId,\s*\)/, '配置项没有合成最小 ConfigEntry 走 openConfig 链（ns 以条目为准）');
  assert.match(slice, /jumpToGroup\(\{ namespaceId: item\.namespaceId, group: item\.group \} as ConfigGroupRef\)/, '分组项没有照旧走 jumpToGroup');
  // 命中后收起面板由 QuickCommandPalette.runAction 统一负责（close() 清 open/query/expanded）
  assert.match(commandPalette, /const runAction = useCallback\(\(action: QuickAction\) => \{\s*close\(\);\s*action\.run\(\);/, 'QuickCommandPalette 命中执行前未收起面板');
  // 主列表去重只认分组项（配置项不吞同坐标的分组索引行）
  assert.match(
    slice,
    /paletteRecent\.filter\(\(item\) => !item\.dataId\)\.map\(\(item\) => `\$\{item\.namespaceId\}\\u0000\$\{item\.group\}`\)/,
    'palette 主列表去重没有排除配置项（最近看过某文件不该吞掉该组的分组行）',
  );
  // jumpToGroup 记账去重同样只压分组项（跳分组不得挤掉配置项账）
  const jumpAt = page.indexOf('const jumpToGroup = useCallback');
  const jumpSlice = page.slice(jumpAt, jumpAt + 900);
  assert.match(jumpSlice, /item\.group === row\.group && !item\.dataId/, 'jumpToGroup 记账没有保留配置项');
});

// ── ⑧ ⌘K 面板页面动作化（2026-11-22 波14 W-A6·任务5 → 2026-12-07 收编 QuickCommandPalette） ──

test('W-A6-1：palette 页面动作五件——run 挂既有函数链，关闭收复由 QuickCommandPalette 统一承担', () => {
  const at = page.indexOf('const paletteActions = useMemo');
  assert.ok(at > 0, '缺 paletteActions（页面动作段）');
  const slice = page.slice(at, at + 2600);
  assert.match(slice, /run: openCreateConfig/, '新建配置动作必须走 openCreateConfig（页头按钮同一函数）');
  assert.match(slice, /run: \(\) => setImportOpen\(true\)/, '批量导入动作必须开同一个 importOpen 弹窗');
  assert.match(slice, /run: exportListCsv/, '导出动作必须走 exportListCsv（页头按钮同一函数）');
  assert.match(slice, /setSearchMode\('content'\);/, '切内容检索动作必须 setSearchMode');
  assert.match(slice, /setXnsMode\(true\);/, '切 xns 动作必须 setXnsMode');
  // 执行后关面板收复原（setOpen(false) + setQuery('') + setExpanded(false)）由共享 QuickCommandPalette.close 统一执行
  assert.match(
    commandPalette,
    /const close = useCallback\(\(\) => \{\s*setOpen\(false\);\s*setQuery\(''\);\s*setExpanded\(false\);/,
    'QuickCommandPalette 执行动作后未完整收回复原',
  );
});

test('W-A6-2：写路径动作与页头按钮同门——canWriteConfig + public/生产红线（缺席即置灰）', () => {
  const at = page.indexOf('const paletteActions = useMemo');
  const slice = page.slice(at, at + 1200);
  assert.match(
    slice,
    /canWriteConfig && !activeNamespaceIsPublic && !activeNamespaceIsProduction \? \[/,
    '新建/导入两动作必须与页头按钮同判据同门（红线不容两种入口强度）',
  );
});

test('W-A6-3：互斥接线原样复刻——切内容检索清 xns、开 xns 回 coord（页头 Select/左栏开关同语义）', () => {
  const at = page.indexOf("id: 'cc/toggle-content-search'");
  const slice = page.slice(at, at + 1400);
  assert.match(slice, /setSearchMode\('content'\);\s*setXnsMode\(false\);/, '切内容检索必须同时关 xns（两个「替代主列表」面板互斥）');
  assert.match(slice, /setXnsMode\(true\);\s*setSearchMode\('coord'\);/, '开 xns 必须同时回坐标检索（互斥的另一侧）');
});

test('W-A6-4：动作段置顶进 QuickCommandPalette——回车首达选中项、统一 paletteScore、空态与展开基于全量 matches', () => {
  // 页面动作排在最前（paletteActions → recentActions → groupActions）
  assert.match(page, /return \[\.\.\.paletteActions, \.\.\.recentActions, \.\.\.groupActions\];/, '动作段必须排在 quickPaletteActions 最前');
  assert.match(page, /<QuickCommandPalette[\s\S]{0,200}?actions=\{quickPaletteActions\}/, 'quickPaletteActions 未接入 QuickCommandPalette');
  // QuickCommandPalette 内部：paletteScore 统一打分、Enter 执行 matches[clampedIndex]（默认 0）、空态基于 matches.length === 0、展开计数基于 matches.length
  const quickBody = commandPalette.slice(commandPalette.indexOf('export function QuickCommandPalette'));
  assert.match(quickBody, /paletteScore\(\[action\.label, action\.hint, action\.badge, \.\.\.\(action\.keywords \?\? \[\]\)\], needle\)/, 'QuickCommandPalette 必须复用 paletteScore 统一打分');
  assert.match(quickBody, /event\.key === 'Enter'[\s\S]{0,160}?const target = matches\[clampedIndex\];\s*if \(target\) runAction\(target\);/, '回车必须执行当前聚焦/首个匹配项');
  assert.match(quickBody, /matches\.length === 0 \? \(\s*<EmptyState/, '空态条件必须基于全量 matches（含动作段）');
  assert.match(quickBody, /count=\{matches\.length\}/, '展开按钮计数必须基于全量 matches');
});
