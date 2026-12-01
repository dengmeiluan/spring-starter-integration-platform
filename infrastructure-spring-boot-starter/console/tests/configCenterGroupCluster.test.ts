// 主列表组聚拢（2026-11-20，用户实报「配置中心都没按 group 检索」的最后一公里）：
// 检索六入口都在，但主列表纯平铺——本批把默认序（=服务端返回序=分组聚集态）下的
// 主列表改成按 group 聚簇渲染组头行。本文件钉四件事：
//   ① clusterEntriesByGroup 纯函数边界（空表/单组/首现序/同组交错归并/引用保持）；
//   ② 页面接线：默认序有组头、排序态退化平铺（排序语义优先）、选组单组无组头、
//      折叠组行不渲染、组头整组对比走既有链路、导出行集不含组头；
//   ③ 两个 diff 抽屉的目标命名空间下拉补 showSearch（与同抽屉 Data ID 下拉对齐）；
//   ④ demo 路由 /config-center/groups 与 mock 数据形状/扩组对账。
import { readFileSync } from 'node:fs';
import test from 'node:test';
import assert from 'node:assert/strict';
import { stripComments } from './helpers/sourceText.ts';
import { clusterEntriesByGroup, isGroupCollapsed, revealListRows, type RevealListPlan } from '../src/features/config-center/groupCluster.ts';

// ── ① 聚簇纯函数 ───────────────────────────────────────────────────────────
const rows = [
  { dataId: 'a.properties', group: 'DEFAULT_GROUP', format: 'PROPERTIES' },
  { dataId: 'b.properties', group: 'DEFAULT_GROUP', format: 'PROPERTIES' },
  { dataId: 'c.yml', group: 'ORDER_GROUP', format: 'YML' },
  { dataId: 'd.yaml', group: 'dws-market-indicator', format: 'YAML' },
  { dataId: 'e.yaml', group: 'dws-market-indicator', format: 'YAML' },
];

test('聚簇：空表返回空数组（页面照常走空态，不特判）', () => {
  assert.deepEqual(clusterEntriesByGroup([]), []);
});

test('聚簇：单组多行收敛为一簇，组名与条数正确', () => {
  const clusters = clusterEntriesByGroup(rows.slice(0, 2));
  assert.deepEqual(clusters.map((c) => c.group), ['DEFAULT_GROUP']);
  assert.equal(clusters[0].rows.length, 2);
});

test('聚簇：组序 = 首次出现序（默认序是分组聚集态时即服务端组序）', () => {
  const clusters = clusterEntriesByGroup(rows);
  assert.deepEqual(clusters.map((c) => c.group), ['DEFAULT_GROUP', 'ORDER_GROUP', 'dws-market-indicator']);
});

test('聚簇：同组交错的行归并进首现簇——绝不产生重复组头', () => {
  // 防御：上游若某页顺序颠倒（聚集态被破坏），渲染层也不该出现两个同组头
  const shuffled = [
    rows[0], rows[2], rows[3],
    rows[1], rows[4],
  ];
  const clusters = clusterEntriesByGroup(shuffled);
  assert.deepEqual(clusters.map((c) => c.group), ['DEFAULT_GROUP', 'ORDER_GROUP', 'dws-market-indicator']);
  assert.deepEqual(
    clusters[0].rows.map((r) => r.dataId),
    ['a.properties', 'b.properties'],
    '同组行应归并到首现簇（组内保持原序）',
  );
});

test('聚簇：行对象引用保持不变（页面按引用建「组首行」索引，复制会失配）', () => {
  const clusters = clusterEntriesByGroup(rows);
  assert.equal(clusters[0].rows[0], rows[0]);
  assert.equal(clusters[2].rows[1], rows[4]);
  // 不动入参
  assert.equal(rows.length, 5);
});

// ── ①b 折叠判定（行为级，2026-11-20 回炉） ─────────────────────────────────
// 首版 bug：折叠判定挂在组首行才有的 head 上（head ? includes(head.group) : false），
// 非首行 collapsed 恒 false——Lead CDP 实测折叠 5 条组后行数 23→22（只藏了组首行）。
// 这里用与页面渲染循环同形状的 fake 数据做**行为归约**：折叠组的每一条都藏。

/** fake：对齐 mock qa 形状——12 组 23 条，DEFAULT_GROUP 5 条（Lead 实测复现参数）。 */
const fakeQaRows: Array<{ dataId: string; group: string }> = [];
{
  const shape: Array<[string, number]> = [
    ['DEFAULT_GROUP', 5], ['ORDER_GROUP', 2], ['CLEARING_GROUP', 2], ['DB_GROUP', 1],
    ['MONITOR_GROUP', 1], ['SMS_CHANNEL_GROUP', 1], ['KAFKA_GROUP', 2], ['REDIS_GROUP', 2],
    ['dws-market-indicator', 3], ['ta-hermes-data-coordinator-svc', 1],
    ['ta-quote-risk-control-service', 2], ['onshore-commodity-futures', 1],
  ];
  for (const [group, count] of shape) {
    for (let i = 0; i < count; i += 1) {
      fakeQaRows.push({ dataId: `${group}-${i}`, group });
    }
  }
}

/**
 * 行为归约：按页面渲染循环的三分支（组首行+折叠→组头；折叠→藏；其余→行）
 * 数出渲染行数与组头数。判定只用纯函数 isGroupCollapsed——它对折叠组的
 * **每一条**（含非首行）都必须为真，行为才算对。
 */
function reduceRender(rows: typeof fakeQaRows, collapsedGroups: readonly string[]) {
  const firstRows = new Set(clusterEntriesByGroup(rows).map((c) => c.rows[0]));
  let dataRows = 0;
  let heads = 0;
  for (const row of rows) {
    const head = firstRows.has(row);
    const collapsed = isGroupCollapsed(row.group, collapsedGroups);
    if (head && collapsed) { heads += 1; continue; }
    if (collapsed) { continue; }
    if (head) { heads += 1; }
    dataRows += 1;
  }
  return { dataRows, heads };
}

test('折叠判定：按行自己的组查——折叠组的非首行也判定为藏（首版 bug 的直接反证）', () => {
  const collapsed = ['DEFAULT_GROUP'];
  const groupRows = fakeQaRows.filter((row) => row.group === 'DEFAULT_GROUP');
  assert.equal(groupRows.length, 5, 'fake 形状不对：DEFAULT_GROUP 应有 5 条');
  // 每一条（含非首行）都折叠——首版 head 三元式只在首行为真
  for (const row of groupRows) {
    assert.equal(isGroupCollapsed(row.group, collapsed), true, `行 ${row.dataId} 没有被判定为折叠`);
  }
  assert.equal(isGroupCollapsed('ORDER_GROUP', collapsed), false, '未折叠组被误判');
  assert.equal(isGroupCollapsed('DEFAULT_GROUP', []), false, '空折叠集应全展开');
});

test('折叠行为归约：折叠 5 条组后渲染行数 = 总数−5，组头数不变（Lead CDP 实测判据）', () => {
  assert.equal(fakeQaRows.length, 23);
  const before = reduceRender(fakeQaRows, []);
  assert.deepEqual(before, { dataRows: 23, heads: 12 }, '全展开基线不对');
  const after = reduceRender(fakeQaRows, ['DEFAULT_GROUP']);
  assert.equal(after.dataRows, 23 - 5, `折叠 5 条组后渲染行数应为 18，实际 ${after.dataRows}`);
  assert.equal(after.heads, 12, '组头数必须不变（折叠只藏行、组头仍在）');
  // 多组折叠叠加
  const two = reduceRender(fakeQaRows, ['DEFAULT_GROUP', 'dws-market-indicator']);
  assert.equal(two.dataRows, 23 - 5 - 3);
  assert.equal(two.heads, 12);
});

// ── ①c 主列表 reveal（2026-11-20 W16）：revealListRows 纯函数 ───────────────
// 形状对齐生产实测痛点（uat 406 条 / 227 组）：造 3 组共 120 条跨过 50 额度线，
// 钉死四条裁决——数据行计额（组头不占额）、折叠组零额度、额度耗尽防孤头、
// hiddenCount 只数被截断的行（折叠行不算，两种藏的出口不同）。
const revealRows: Array<{ dataId: string; group: string }> = [];
{
  const shape: Array<[string, number]> = [
    ['DEFAULT_GROUP', 30],        // 组 A：30 条全显后还剩 20 额度给下一组
    ['dws-market-indicator', 60], // 组 B：60 条，前 20 条吃掉剩余额度，后 40 条被截断
    ['onshore-user', 30],         // 组 C：整组在截断线之后——不许出现孤头
  ];
  for (const [group, count] of shape) {
    for (let i = 0; i < count; i += 1) {
      revealRows.push({ dataId: `${group}#${i}`, group });
    }
  }
}
const revealClusters = clusterEntriesByGroup(revealRows);
/** 计划里出现的组头组名序列（保序）。 */
const headGroups = (plan: RevealListPlan<{ dataId: string; group: string }>) =>
  [...plan.headOfRow.values()].map((head) => head.group);

test('reveal 初始 50（聚簇态）：额度只数数据行，被截断的组不出孤头', () => {
  const plan = revealListRows(revealRows, revealClusters, 50, []);
  assert.equal(plan.rows.length, 50, '初始额度 50 条数据行');
  assert.deepEqual(headGroups(plan), ['DEFAULT_GROUP', 'dws-market-indicator'], '组 C 整组在截断线后，组头不得出现（孤头）');
  // 组头不占额：A 30 条 + B 前 20 条 = 50（组头白送）
  assert.ok(plan.rows.slice(0, 30).every((row) => row.group === 'DEFAULT_GROUP'));
  assert.equal(plan.rows.filter((row) => row.group === 'dws-market-indicator').length, 20);
  assert.equal(plan.hiddenCount, 70, '被截断数据行 = 120 − 50');
  // 组头 count 报全量组大小（截断不缩水——读者要的是「这组一共多少条」）
  assert.equal(plan.headOfRow.get(revealRows[30])?.count, 60);
});

test('reveal 渐进 +50：部分截断的组补齐后，后续组随组首行进入（含组头）', () => {
  // 额度 80：A 30 全显 + B 前 50（B 还剩 10 条被截断），C 整组在外
  const mid = revealListRows(revealRows, revealClusters, 80, []);
  assert.equal(mid.rows.length, 80);
  assert.deepEqual(headGroups(mid), ['DEFAULT_GROUP', 'dws-market-indicator'], 'B 部分显示、C 整组在截断线后不得出孤头');
  assert.equal(mid.hiddenCount, 40, '被截断 = B 剩 10 + C 30');
  // 额度 100：B 补齐，C 的组首行随额度进入（组头随之出现，仍带全量 count）
  const plan = revealListRows(revealRows, revealClusters, 100, []);
  assert.equal(plan.rows.length, 100);
  assert.deepEqual(headGroups(plan), ['DEFAULT_GROUP', 'dws-market-indicator', 'onshore-user'], 'C 前 10 条进入后组头必须跟着组首行出现');
  assert.equal(plan.headOfRow.get(revealRows[90])?.count, 30, '组头 count 报全量组大小（不随截断缩水）');
  assert.equal(plan.hiddenCount, 20);
  const full = revealListRows(revealRows, revealClusters, 150, []);
  assert.equal(full.rows.length, 120);
  assert.deepEqual(headGroups(full), ['DEFAULT_GROUP', 'dws-market-indicator', 'onshore-user'], '额度盖过全集后三组头齐');
  assert.equal(full.hiddenCount, 0, '全显后按钮必须消失（hiddenCount=0）');
});

test('组合态：折叠组零额度——折叠大组后额度让给后续组，折叠行不计入 hiddenCount', () => {
  // 折叠 A（30 条）：屏幕应出现 B 的 50 条而不是空转（折叠≠截断）
  const plan = revealListRows(revealRows, revealClusters, 50, ['DEFAULT_GROUP']);
  assert.deepEqual(headGroups(plan), ['DEFAULT_GROUP', 'dws-market-indicator'], '折叠组仍出组头（携带行），额度全给 B');
  assert.equal(plan.rows.filter((row) => row.group === 'dws-market-indicator').length, 50, 'B 吃满 50 额度');
  assert.equal(plan.rows.filter((row) => row.group === 'DEFAULT_GROUP').length, 1, '折叠组只出组头携带行（渲染层只画组头）');
  assert.equal(plan.hiddenCount, 40, '被截断 = B 剩 10 + C 30；A 折叠的 30 条不是截断（出口是组头展开，不是显示更多）');
  // 额度盖过全集时，折叠行也不能冒充「还有 N 条」
  const relaxed = revealListRows(revealRows, revealClusters, 200, ['DEFAULT_GROUP']);
  assert.equal(relaxed.hiddenCount, 0, '折叠行的藏不进 hiddenCount——按钮数字必须只说截断');
});

test('组合态：额度耗尽后折叠组同样整组不出（截断层一致性，防「折叠组头漂在截断线后」）', () => {
  // 额度 30 恰好被 A 用完：B 即使折叠（组头本可零额度）也不得越过截断线冒头
  const plan = revealListRows(revealRows, revealClusters, 30, ['dws-market-indicator']);
  assert.deepEqual(headGroups(plan), ['DEFAULT_GROUP'], '截断线后的组头一律不出——折叠态不是豁免理由');
  assert.equal(plan.rows.length, 30);
  // B 折叠（30 条不算被截断），被截断的只有 C 的 30 条
  assert.equal(plan.hiddenCount, 30, 'hiddenCount 只数被截断行（折叠组的行不算）');
});

test('平铺态（clusters=null）：前缀截断 + 折叠组行照旧过滤，无组头', () => {
  const plan = revealListRows(revealRows, null, 50, []);
  assert.equal(plan.rows.length, 50);
  assert.equal(plan.headOfRow.size, 0, '平铺态无组头');
  assert.equal(plan.hiddenCount, 70);
  // 平铺 + 折叠 B：renderable = A 30 + C 30 = 60，前 50 = A 30 + C 前 20
  const folded = revealListRows(revealRows, null, 50, ['dws-market-indicator']);
  assert.equal(folded.rows.filter((row) => row.group === 'onshore-user').length, 20);
  assert.equal(folded.hiddenCount, 10);
  // 防御：limit≤0 视为全截断（页面不会传，纯函数不许因 0 变全显）
  const none = revealListRows(revealRows, revealClusters, 0, []);
  assert.equal(none.rows.length, 0);
  assert.equal(none.hiddenCount, 120);
});

// ── ② 页面接线（聚拢渲染） ─────────────────────────────────────────────────
const page = stripComments(readFileSync(
  new URL('../src/pages/ConfigCenterPage.tsx', import.meta.url),
  'utf8',
));

test('接线：聚簇吃 visibleEntries，行渲染走 revealListRows(visibleEntries) 派生（reveal 是屏幕分页）', () => {
  assert.match(
    page,
    /clusterEntriesByGroup\(visibleEntries\)/,
    '聚簇没有吃「排序+筛选」后的可见行集',
  );
  // 2026-11-20 W16：渲染入口从 visibleEntries 直接 map 改为 revealListRows 派生行集——
  // reveal 截断/组折叠是屏幕分页不是数据筛选，派生链必须是
  // sortedEntries → visibleEntries → revealPlan（导出继续吃未截断的 visibleEntries）。
  assert.match(
    page,
    /revealListRows\(visibleEntries, groupClusters, listReveal, collapsedGroups\)/,
    '行渲染入口没有从 visibleEntries 派生 reveal 行集（reveal 与数据筛选脱钩/混同）',
  );
});

test('裁决：聚拢仅在默认序且未选组时生效（!listSort && !activeGroup）', () => {
  // 排序语义优先：用户已显式选择按字段排序，聚簇会把排序结果重新按组打散，
  // 等于无声撤销排序；选组时聚拢自然单组，组头是重复标注。
  assert.match(
    page,
    /!listSort && !activeGroup \? clusterEntriesByGroup\(visibleEntries\) : null/,
    '聚簇条件不是「默认序且未选组」——排序态退化/选组隐藏的裁决被改了',
  );
});

test('组头行：组名软断行 + 条数 + aria-expanded 折叠开关（对齐 xns 组头范式）', () => {
  assert.match(page, /config-center-group-head/, '没有组头行');
  assert.match(page, /aria-expanded=\{!collapsed\}/, '折叠开关缺 aria-expanded');
  // 长组名与行内分组列同一断行语言（SoftBreakText 软断行，wbr 契约）
  assert.match(
    page,
    /<SoftBreakText text=\{head\.group\} \/>/,
    '组头组名没有走 SoftBreakText 软断行',
  );
  assert.match(page, /\{head\.count\} 条/, '组头缺条数徽标');
  assert.match(page, /点击\$\{collapsed \? '展开' : '收起'\}该组/, '折叠开关缺动作提示');
});

test('折叠接线：判定按行自己的组查（isGroupCollapsed(entry.group)），防首版 bug 回潮', () => {
  // 首版 bug（Lead CDP 实测）：collapsed 挂在组首行才有的 head 上
  // （head ? …includes(head.group)… : false）——非首行恒 false，折叠 5 条组只藏 1 条。
  assert.match(
    page,
    /const collapsed = isGroupCollapsed\(entry\.group, collapsedGroups\);/,
    '折叠判定没有按行自己的组查（isGroupCollapsed(entry.group, …)）',
  );
  assert.doesNotMatch(page, /collapsed = head \?/, '折叠判定又挂回 head 三元式——非首行会照常渲染（首版 bug 形态）');
  // 三分支：组首行+折叠→只渲染组头；非首行折叠→return null（整组行不渲染）；其余→行
  assert.match(
    page,
    /if \(head && collapsed\) \{\s*[\r\n]+\s*return groupHead;/,
    '折叠组的组首行没有短路成「只渲染组头」',
  );
  assert.match(
    page,
    /if \(collapsed\) \{\s*[\r\n]+\s*return null;/,
    '折叠组的非首行没有 return null——折叠语义必须是整组行不渲染',
  );
  assert.match(page, /toggleGroupCollapse/, '缺折叠开关函数');
});

test('组头整组对比：走左栏右键菜单同一条 setGroupDiffGroup 链，命名空间不足 2 个禁用', () => {
  // 入口逻辑复用 GroupDiffDrawer 既有链路（右键菜单 group-diff 项先例），不另起状态
  assert.match(
    page,
    /setGroupDiffGroup\(head\.group\);\s*[\r\n]+\s*setGroupDiffOpen\(true\);/,
    '组头的整组对比没有走 setGroupDiffGroup/setGroupDiffOpen 链',
  );
  assert.match(
    page,
    /disabled=\{namespaces\.length < 2\}/,
    '整组对比钮没有对齐右键菜单的「命名空间不足 2 个禁用」',
  );
  assert.match(page, /整组对比…/, '组头缺「整组对比…」钮（文案对齐右键菜单 label）');
});

test('组头两钮等高（2026-11-22 波15 W-B3）：折叠钮 8px 8px，组头 row-diff stretch + 同垂直 padding', () => {
  // 实测组头内折叠钮与 row-diff 两钮高度差 6.3px——row-diff 的 align-self:center +
  // 2px 垂直 padding 使其逃逸容器 stretch。锁两件：折叠钮垂直 padding 8px（全仓协同值
  // 8px 8px）、CSS 组头作用域把 row-diff 拉回 stretch 并同垂直 padding 8px。
  // row-wrap 内 dropdown vs row-diff 的 18.2px 差是主控件 vs 行内轻钮的层级语言，不在等高口径。
  assert.match(page, /const GROUP_HEAD_TOGGLE_STYLE: React\.CSSProperties = \{[\s\S]*?padding: '8px 8px',/, '组头折叠钮垂直/水平 padding 必须归标 8px 8px');
  const css = readFileSync(
    new URL('../src/styles/config-center.css', import.meta.url),
    'utf8',
  );
  const rule = /\.config-center-group-head \.config-center-row-diff \{[^}]*\}/.exec(css)?.[0] ?? '';
  assert.ok(rule, 'config-center.css 缺 .config-center-group-head .config-center-row-diff 等高规则');
  assert.match(rule, /align-self:\s*stretch/, '组头 row-diff 必须 stretch 拉齐行高（逃逸 center 是 6.3px 差的根因）');
  // 2026-12-01：垂直 padding 仍是 8px（水平改吃 spacing 令牌，让「整组对比…/环境矩阵…」
  // 两个钮按内容宽排开、不再被行内尾轨裁成省略号；垂直档与折叠钮同值不变）。
  assert.match(rule, /padding:\s*8px var\(--infra-space-2\)/, '组头 row-diff 垂直 padding 必须与折叠钮同值 8px');
});

test('导出行集不变：组头行不进 CSV，reveal 截断也不进（entriesToCsv 仍吃未截断 visibleEntries）', () => {
  assert.match(
    page,
    /entriesToCsv\(visibleEntries\)/,
    '导出 CSV 行集不再是 visibleEntries——组聚拢/reveal 都不得改变导出集',
  );
  // 2026-11-20 W16 诚实导出：reveal 是屏幕分页（对齐 xnsExportRows 先例），导出吃
  // 截断行集会让人以为该命名空间只有 50 条——exportListCsv 回调内不得引用 revealPlan。
  const exportAt = page.indexOf('const exportListCsv = useCallback');
  assert.ok(exportAt > 0, '找不到 exportListCsv 回调');
  const exportSlice = page.slice(exportAt, exportAt + 900);
  assert.doesNotMatch(exportSlice, /revealPlan/, '导出链路混进了 reveal 截断行集（诚实导出被破坏）');
});

// ── ②b 主列表 reveal 接线（2026-11-20 W16，对齐 xns XNS_REVEAL_STEP 范式） ──
test('reveal 接线：步长 50 + 显示更多按钮（剩余计数=hiddenCount）+ 视图定义参数变化重置', () => {
  assert.match(page, /LIST_REVEAL_STEP = 50;/, '主列表 reveal 步长不是 50（对齐任务裁决）');
  assert.match(
    page,
    /显示更多（还有 \$\{revealPlan\.hiddenCount\} 条）/,
    '缺「显示更多」按钮，或剩余计数不是 hiddenCount（折叠行混入会骗人）',
  );
  assert.match(
    page,
    /setListReveal\(\(current\) => current \+ LIST_REVEAL_STEP\)/,
    '「显示更多」没有按步长递增',
  );
  // 视图定义参数（ns/分组/关键字防抖/左栏分组筛选/排序）任一变化回初始额度——
  // 对齐 xns「换关键字重置」防残留语义；折叠不重置（渲染态不是数据态）。
  const resetAt = page.indexOf('setListReveal(LIST_REVEAL_STEP);');
  assert.ok(resetAt > 0, '缺 reveal 重置 effect');
  const resetSlice = page.slice(resetAt, resetAt + 260);
  const depMatch = /\}, \[([^\]]+)\]\);/.exec(resetSlice);
  assert.ok(depMatch, 'reveal 重置 effect 缺依赖数组');
  assert.equal(
    depMatch[1],
    'activeNamespaceId, activeGroup, debouncedKeyword, groupFilter, listSort',
    'reveal 重置依赖不是五个视图定义参数（折叠 collapsedGroups 不得混入）',
  );
  // 渲染循环吃 reveal 行集：入口 revealPlan.rows + 组头索引 headOfRow
  assert.match(page, /revealPlan\.headOfRow\.get\(entry\) \?\? null/, '组头索引没有取自 revealPlan（折叠组携带行断了）');
  assert.doesNotMatch(page, /groupHeadOfRow/, '旧 groupHeadOfRow memo 已被 revealPlan.headOfRow 取代，不得残留');
});

// ── ③ diff 抽屉目标命名空间下拉检索 ────────────────────────────────────────
const diffDrawer = stripComments(readFileSync(
  new URL('../src/features/config-center/ConfigDiffDrawer.tsx', import.meta.url),
  'utf8',
));
const groupDiffDrawer = stripComments(readFileSync(
  new URL('../src/features/config-center/GroupDiffDrawer.tsx', import.meta.url),
  'utf8',
));

test('两个 diff 抽屉的目标命名空间下拉都可输入检索（showSearch + optionFilterProp）', () => {
  // 同抽屉「手动指定 Data ID」下拉早有 showSearch：命名空间多了同样只能滚动找，
  // 与 Data ID 下拉对齐（label 过滤，选项源都带 label）。
  for (const [name, source] of [['ConfigDiffDrawer', diffDrawer], ['GroupDiffDrawer', groupDiffDrawer]] as const) {
    const selects = [...source.matchAll(/<Select[\s\S]*?\/>/g)].map((m) => m[0]);
    const namespaceSelect = selects.find((block) => /选择要对比的命名空间/.test(block));
    assert.ok(namespaceSelect, `${name} 找不到目标命名空间下拉`);
    assert.match(
      namespaceSelect,
      /showSearch/,
      `${name} 目标命名空间下拉不可输入检索`,
    );
    assert.match(
      namespaceSelect,
      /optionFilterProp="label"/,
      `${name} 目标命名空间下拉缺 optionFilterProp="label"（按 label 过滤）`,
    );
  }
});

// ── ④ demo /groups 路由 + mock 扩组对账 ────────────────────────────────────
const demoBackend = stripComments(readFileSync(
  new URL('../scripts/demo-backend.mjs', import.meta.url),
  'utf8',
));

test('demo 路由表有 /config-center/groups（否则 xns/⌘K 面板在演示站必落「索引读取失败」）', () => {
  assert.match(
    demoBackend,
    /config-center\/groups'\)\) return configGroupsMock\(\)/,
    'demo 路由表缺 /config-center/groups → configGroupsMock',
  );
});

test('configGroupsMock：字段形状对齐 ConfigGroupRef，计数与各命名空间 entries 聚合一致', async () => {
  const mod = await import('../scripts/design-mock-data.mjs');
  const index = mod.configGroupsMock();
  assert.ok(index.length >= 1, '分组索引为空');
  for (const row of index) {
    assert.deepEqual(
      Object.keys(row).sort(),
      ['configCount', 'group', 'namespaceId', 'staleAfterMillis'],
      `索引行字段形状与 ConfigGroupRef 不符：${JSON.stringify(row)}`,
    );
    assert.equal(row.configCount, mod.configEntriesMock(row.namespaceId)
      .filter((entry) => entry.group === row.group).length, `分组 ${row.group}@${row.namespaceId} 计数与 entries 不一致`);
  }
  // 每个命名空间都必须有索引行（xns 面板按命名空间分组展示）
  for (const ns of mod.CONFIG_NAMESPACES_MOCK) {
    assert.ok(index.some((row) => row.namespaceId === ns.namespaceId), `命名空间 ${ns.namespaceId} 没有索引行`);
  }
});

test('mock 扩组：qa ≥12 组 ≥20 条，覆盖大组/单条组/多条组/长名组，且按组聚集排列', async () => {
  const mod = await import('../scripts/design-mock-data.mjs');
  const qa = mod.configEntriesMock('ns-qa-0001');
  const groups = new Map();
  for (const entry of qa) {
    groups.set(entry.group, (groups.get(entry.group) ?? 0) + 1);
  }
  assert.ok(groups.size >= 12, `qa 只有 ${groups.size} 组——组聚拢/下拉滚动/组头折叠类病在预览复现不了`);
  assert.ok(qa.length >= 20, `qa 只有 ${qa.length} 条`);
  assert.ok((groups.get('DEFAULT_GROUP') ?? 0) >= 5, 'DEFAULT_GROUP 大组不足 5 条——组头折叠的大组形态没有取证对象');
  assert.ok([...groups.values()].some((n) => n === 1), '缺单条组');
  assert.ok([...groups.values()].some((n) => n >= 2), '缺多条组');
  assert.ok([...groups.keys()].some((g) => g.length >= 20), '缺 20+ 字符长名组（分组列断行/组头软断行的取证对象）');
  // 按组聚集排列：mock 数组序就是预览的「服务端返回序（默认序）」，散排会让
  // 组聚拢在预览里退化成交错态。判定：一旦离开某组（相邻行换组），该组不得再出现。
  const seen = new Set<string>();
  let lastGroup: string | null = null;
  const offenders: string[] = [];
  for (const entry of qa) {
    if (lastGroup !== entry.group && seen.has(entry.group)) {
      offenders.push(entry.group);
    }
    seen.add(entry.group);
    lastGroup = entry.group;
  }
  assert.deepEqual(
    [...new Set(offenders)],
    [],
    'qa 的 mock 行没有按组聚集排列——默认序的分组聚集态被 mock 自己破坏',
  );
});

test('mock 命名空间条数与 entries 实际条数一致（configCount 是读数带展示值）', async () => {
  const mod = await import('../scripts/design-mock-data.mjs');
  for (const ns of mod.CONFIG_NAMESPACES_MOCK) {
    assert.equal(
      ns.configCount,
      mod.configEntriesMock(ns.namespaceId).length,
      `命名空间 ${ns.namespaceId} 的 configCount=${ns.configCount} 与实际条数不符`,
    );
  }
});
