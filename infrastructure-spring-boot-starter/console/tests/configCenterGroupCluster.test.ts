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
import { clusterEntriesByGroup, isGroupCollapsed } from '../src/features/config-center/groupCluster.ts';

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

// ── ② 页面接线（聚拢渲染） ─────────────────────────────────────────────────
const page = stripComments(readFileSync(
  new URL('../src/pages/ConfigCenterPage.tsx', import.meta.url),
  'utf8',
));

test('接线：聚簇吃 visibleEntries，行渲染仍以 {visibleEntries 为入口（与导出同一行集）', () => {
  assert.match(
    page,
    /clusterEntriesByGroup\(visibleEntries\)/,
    '聚簇没有吃「排序+筛选」后的可见行集',
  );
  assert.match(page, /\{visibleEntries\s*[\r\n]/, '行渲染入口不再是 visibleEntries（行集与导出脱钩）');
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

test('导出行集不变：组头行不进 CSV（entriesToCsv 仍吃 visibleEntries）', () => {
  assert.match(
    page,
    /entriesToCsv\(visibleEntries\)/,
    '导出 CSV 行集不再是 visibleEntries——组聚拢不得改变导出集',
  );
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
