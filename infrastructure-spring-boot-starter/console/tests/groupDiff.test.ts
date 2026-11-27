// 整组对比（2026-11-19，斥候B缺口「无批量/整组对比」）的规则锁。
//
// 为什么大部分用例直接 import 纯函数跑行为：归并/截断/分类这些规则一旦写错，
// 表现是「整组看起来都相同」——比没有这个功能更危险，必须用行为断言钉死。
// 少量用例读源码文本锁接线（入口存在/失败隔离），一律先 stripComments，
// 否则本仓的中文注释文化会让断言匹配到注释（假绿）。
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { stripComments } from './helpers/sourceText.ts';
import {
  buildGroupDiffPlan,
  classifyGroupDiff,
  filterGroupDiffRows,
  resolveRightOnlyRows,
  suggestRightNamespace,
  summarizeGroupDiff,
  GROUP_DIFF_MAX_FILES,
  type GroupDiffInputLike,
} from '../src/features/config-center/groupDiff.ts';

const diffLike = (patch: Partial<GroupDiffInputLike>): GroupDiffInputLike => ({
  paired: true,
  identical: false,
  pairingRule: 'EXACT',
  addedLines: 0,
  removedLines: 0,
  changedLines: 0,
  rightDataId: 'app.properties',
  ...patch,
});

test('归并纯函数：两侧清单 → 并集去重按 dataId 序，origin 只看名字清单', () => {
  const plan = buildGroupDiffPlan(
    ['b.properties', 'qa-app.properties'],
    ['a.properties', 'b.properties', 'app.properties'],
  );
  // 并集 a/b/qa-app/app 按字典序，无重复（b 两侧都有只出一行）
  assert.deepEqual(
    plan.items.map((item) => [item.dataId, item.origin]),
    [
      ['a.properties', 'right-candidate'],
      ['app.properties', 'right-candidate'],
      ['b.properties', 'left'],
      ['qa-app.properties', 'left'],
    ],
  );
  assert.equal(plan.truncated, false);
  assert.equal(plan.totalFiles, 4);
});

test('截断诚实：超过 30 只对比前 30（按 dataId 序），truncated 开黄条且 totalFiles 给真总数', () => {
  const left = Array.from({ length: 40 }, (_, i) => `f${String(i).padStart(2, '0')}.properties`);
  const right = [...left.slice(0, 35), 'zz-right-only.properties']; // 并集 41 个
  const plan = buildGroupDiffPlan(left, right);
  assert.equal(plan.items.length, GROUP_DIFF_MAX_FILES, '行数必须钉在 30');
  assert.equal(plan.truncated, true, '黄条开关没开');
  assert.equal(plan.totalFiles, 41, '总数必须按并集真数（41），不能拿 30 冒充');
  // 截断必须可复现：截掉的是字典序尾巴
  assert.equal(plan.items[0].dataId, 'f00.properties');
  assert.equal(plan.items[29].dataId, 'f29.properties');
  // 小于一侧的组不许被误截断
  const small = buildGroupDiffPlan(['a'], ['a']);
  assert.equal(small.truncated, false);
});

test('结论分类三态不互相冒充：相同/有差异/仅左，KPI 计数各归各桶', () => {
  // paired && identical → 相同（这时候「相同」才是真话）
  const same = classifyGroupDiff(diffLike({ identical: true }));
  assert.equal(same.conclusion, 'same');
  // paired && !identical → 有差异，±行数原样带出
  const diff = classifyGroupDiff(diffLike({ addedLines: 3, removedLines: 1, changedLines: 2, pairingRule: 'ENVIRONMENT_NORMALIZED' }));
  assert.deepEqual(
    { c: diff.conclusion, a: diff.added, r: diff.removed, ch: diff.changed, rule: diff.pairingRule },
    { c: 'different', a: 3, r: 1, ch: 2, rule: 'ENVIRONMENT_NORMALIZED' },
  );
  // !paired → 仅左：后端同名/去环境前后缀都没配上，是「右侧没有对端」不是「两边一样」
  const unpaired = classifyGroupDiff(diffLike({ paired: false, pairingRule: 'NONE', rightDataId: null }));
  assert.equal(unpaired.conclusion, 'left-only');
  // KPI：五桶分开数，过程态（pending/running）不计入任何桶
  const summary = summarizeGroupDiff([
    { state: 'same' }, { state: 'same' },
    { state: 'different' },
    { state: 'left-only' }, { state: 'left-only' },
    { state: 'right-only' },
    { state: 'error' },
    { state: 'pending' }, { state: 'running' },
  ]);
  assert.deepEqual(summary, { same: 2, different: 1, leftOnly: 2, rightOnly: 1, error: 1 });
});

test('右侧候选归并：被左侧配上对的（环境归一化）不算仅右', () => {
  // 左 qa-app.properties 配上右 app.properties → app.properties 不能再落一行「仅右」
  const matched = new Set(['app.properties']);
  assert.deepEqual(
    resolveRightOnlyRows(['app.properties', 'only-right.properties'], matched),
    ['only-right.properties'],
  );
  assert.deepEqual(resolveRightOnlyRows(['x'], new Set()), ['x']);
});

test('对比对端按环境语义推断（2026-11-27）：生产对 qa、qa 对 uat、uat 对生产；不可推断给 null', () => {
  // 线上 intl-prd 的列表下一个恰好是自定义命名空间 spider——旧实现按列表顺序会把它
  // 当默认对端（显示「未配对」）。现按 environment 字段的方向链推断。
  const namespaces = [
    { namespaceId: 'qa', environment: 'qa' },
    { namespaceId: 'uat', environment: 'uat' },
    { namespaceId: 'intl-prd', environment: 'prod' },
    { namespaceId: 'spider', environment: null },
  ];
  assert.equal(suggestRightNamespace(namespaces, 'intl-prd'), 'qa', '生产默认对测试（用户主诉场景）');
  assert.equal(suggestRightNamespace(namespaces, 'qa'), 'uat', 'qa 向上对 uat（发版方向）');
  assert.equal(suggestRightNamespace(namespaces, 'uat'), 'intl-prd', 'uat 对生产');
  // 未知/未标环境：回退列表相邻（保留旧行为）
  assert.equal(suggestRightNamespace([
    { namespaceId: 'spider', environment: null },
    { namespaceId: 'qa', environment: 'qa' },
  ], 'spider'), 'qa');
  // prd/production 归一
  assert.equal(suggestRightNamespace([
    { namespaceId: 'staging', environment: 'production' },
    { namespaceId: 'test-qa', environment: 'qa' },
  ], 'staging'), 'test-qa');
  // 不可推断：当前不在列表 / 只有一个命名空间 / 无当前——都返回 null 让用户手选
  assert.equal(suggestRightNamespace(namespaces, 'dev'), null);
  assert.equal(suggestRightNamespace([{ namespaceId: 'qa', environment: 'qa' }], 'qa'), null);
  assert.equal(suggestRightNamespace(namespaces, null), null);
  // 同环境不选自己
  assert.equal(suggestRightNamespace([
    { namespaceId: 'qa-1', environment: 'qa' },
    { namespaceId: 'qa-2', environment: 'qa' },
    { namespaceId: 'prod-1', environment: 'prod' },
  ], 'qa-1'), 'prod-1');
});

test('只看差异过滤（2026-11-20 W16）：只藏 same，过程态与四类非同终态全保留；关开关原引用返回', () => {
  // 30 行里 25 行相同是整组对比的常态——「只看差异」藏掉 same（单文件视图的 EQUAL 上下文）
  const states = ['same', 'same', 'different', 'left-only', 'right-only', 'error', 'pending', 'running'] as const;
  const rows = states.map((state) => ({ state, dataId: `${state}-x` }));
  const filtered = filterGroupDiffRows(rows, true);
  assert.deepEqual(
    filtered.map((row) => row.state),
    ['different', 'left-only', 'right-only', 'error', 'pending', 'running'],
    '只许藏 same——过程态（pending/running）藏了会被读成「被筛掉了」',
  );
  // 关开关：返回原引用（渲染层 memo 稳定，不为全量视图复制一份）
  assert.equal(filterGroupDiffRows(rows, false), rows);
  // 全 same 的组开开关后为空：由渲染层给「全部相同」提示，不许这里编造行
  assert.deepEqual(filterGroupDiffRows([{ state: 'same' }], true), []);
});

// ── offset 续页窗口（2026-11-21 R150：30 截断不再是大组终点） ─────────────
test('offset 窗口（R150）：同一字典序上滑窗，续窗不重叠、可取到尾巴、取完翻 truncated=false', () => {
  const left = Array.from({ length: 41 }, (_, i) => `f${String(i).padStart(2, '0')}.properties`);
  const first = buildGroupDiffPlan(left, [], GROUP_DIFF_MAX_FILES, 0);
  const second = buildGroupDiffPlan(left, [], GROUP_DIFF_MAX_FILES, 30);
  assert.equal(first.items.length, 30);
  assert.equal(first.truncated, true, '首窗后仍有剩余必须如实说截断');
  assert.equal(second.items.length, 11, '41 个文件的续窗只剩 11 个');
  assert.deepEqual(
    second.items.map((item) => item.dataId),
    left.slice(30),
    '续窗必须从字典序第 31 个（f30）起——窗口在稳定序上滑动，错位就是漏比/重比',
  );
  assert.equal(second.truncated, false, '全部取完 truncated 必须翻 false（「继续对比」按钮与黄条随之消失）');
  // 追加不重复的根基：两窗 dataId 零交集
  const firstIds = new Set(first.items.map((item) => item.dataId));
  assert.deepEqual(second.items.filter((item) => firstIds.has(item.dataId)), [], '续窗与首窗有交集');
  // offset 越过尾巴：空窗且不许再声称截断
  const beyond = buildGroupDiffPlan(left, [], GROUP_DIFF_MAX_FILES, 60);
  assert.deepEqual(beyond.items, []);
  assert.equal(beyond.truncated, false);
  // totalFiles 恒为并集真数，不随窗口移动
  assert.equal(second.totalFiles, 41);
  // 续窗里的 origin 判据与首窗同源：只看名字清单，左侧在 → left
  assert.equal(second.items[0].origin, 'left');
  assert.equal(buildGroupDiffPlan(['a'], ['b'], 30, 0).items[1].origin, 'right-candidate');
});

test('offset 默认 0（R150 向后兼容）：不传 offset 的既有调用与显式 offset=0 完全一致', () => {
  const left = Array.from({ length: 35 }, (_, i) => `f${i}.properties`);
  assert.deepEqual(buildGroupDiffPlan(left, []), buildGroupDiffPlan(left, [], GROUP_DIFF_MAX_FILES, 0));
});

// ── 接线契约（读源码文本，先剥注释防「断言注释」） ─────────────────────────
{
  const page = stripComments(readFileSync(
    new URL('../src/pages/ConfigCenterPage.tsx', import.meta.url),
    'utf8',
  ));
  const drawer = stripComments(readFileSync(
    new URL('../src/features/config-center/GroupDiffDrawer.tsx', import.meta.url),
    'utf8',
  ));

  test('入口存在：分组右键菜单有「整组对比…」，命名空间不足两个时禁用', () => {
    // 入口贴在动作的宾语（分组项）上，对齐 R59 已有右键菜单语言
    assert.match(page, /\{ key: 'group-diff', label: '整组对比…', disabled: namespaces\.length < 2 \}/,
      '右键菜单缺整组对比入口（或禁用判据不对）');
    assert.match(page, /setGroupDiffGroup\(group\);\s*setGroupDiffOpen\(true\);/, '菜单项没有接线打开弹层');
    assert.match(page, /<GroupDiffDrawer/, '页面没有挂整组对比抽屉');
    // 行内「查看」必须走同一条 openDiff 链并带上该次选定的右侧命名空间（复用不重写）
    assert.match(page, /const openGroupDiffDetail = useCallback\(\(dataId: string, rightNamespaceId: string\) => \{/,
      '缺行内详情跳转回调');
    assert.match(page, /const openDiff = useCallback\(\(entry: ConfigEntry, rightNamespaceId\?: string\) => \{/,
      'openDiff 没有接受指定右侧命名空间的可选参');
  });

  test('失败隔离：逐文件 catch 只落本行 error 态并可行内重试，不许连坐成失败/清空', () => {
    // 单行失败必须是行级 catch（不是整组一个 catch 包住），否则一次超时毁掉整组结论
    assert.match(drawer, /patchRow\(epoch, dataId, \{ state: 'error', outcome: undefined \}\);/,
      '单行失败没有落行级 error 态');
    assert.match(drawer, /const retryRow = useCallback/, '失败行没有行内重试');
    // 失败与「相同」严格分开：分类函数里没有把 catch 结果归类成 same/left-only 的通道
    const pure = stripComments(readFileSync(
      new URL('../src/features/config-center/groupDiff.ts', import.meta.url),
      'utf8',
    ));
    assert.doesNotMatch(pure, /catch/, '纯函数层不允许吞异常——失败必须由调用方落 error 行');
    // KPI 行失败单列（有失败才显示），不混进四个结论桶
    assert.match(drawer, /summary\.error \? ` · 失败 \$\{summary\.error\}` : ''/, 'KPI 行失败数没有单列');
  });

  test('请求与截断纪律：并发 ≤3、逐文件右侧留空走自动配对、清单单页 200 不越服务端上限', () => {
    // 并发池必须钳在 3
    assert.match(drawer, /Math\.min\(3, leftIds\.length\)/, '并发池没有钳在 3');
    // 逐文件 diff 右侧 dataId 留空 = 后端「同名 → 去环境前后缀」自动配对（与单文件对比同语义）
    assert.match(drawer, /leftDataId: dataId,\s*rightNamespaceId: (?:rightNs|effectiveRight),\s*\}\);/,
      '逐文件 diff 没有走右侧留空自动配对');
    // 清单每侧一页 200（服务端 MAX_PAGE_SIZE），不许写更大的 pageSize
    assert.doesNotMatch(drawer, /pageSize:\s*(?:2\d\d\d|[3-9]\d\d|\d{4,})/, 'pageSize 超过服务端单页上限 200');
  });

  test('导出清单 CSV（2026-11-20 W-P2#6）：所见即所导、截断标注随文件、复用 downloadText + BOM', () => {
    // 按钮挂在汇总区（extra，与「只看差异」同区）
    assert.match(drawer, /导出清单 CSV/, '汇总区缺「导出清单 CSV」钮');
    // 列口径：组（结论分组）/方向（坐标归属侧）+ Nacos 定位三元组
    assert.match(drawer, /GROUP_DIFF_EXPORT_HEAD = \['组', '方向', 'namespace', 'group', 'dataId'\]/,
      '导出表头不是「组/方向/namespace/group/dataId」列集');
    // 所见即所导：行集取当前视图（visibleRows——「只看差异」开着就导差异视图），不是全量 rows
    assert.match(drawer, /groupDiffRowsToCsv\(visibleRows,/, '导出行集必须取当前视图 visibleRows');
    // 截断诚实：截断事实以 `#` 注释行随文件导出（导出件单独流转没有黄条陪伴）
    assert.match(drawer, /lines\.push\(`# 注：该组共 \$\{opts\.totalFiles\} 个文件/, '截断标注没有随导出');
    // 下载复用 tableExport.downloadText 且带 BOM（Excel 靠 BOM 认 UTF-8，对齐列表导出先例）
    assert.match(drawer, /import \{ downloadText \} from '\.\.\/table-align\/tableExport';/, '没有复用 tableExport.downloadText');
    assert.match(drawer, /'text\/csv',\s*\{ bom: true \}/, 'CSV 下载必须带 bom: true');
  });

  test('续页接线（2026-11-21 R150）：「继续对比剩余 N 份」按钮、offset 窗口、epoch 取消、追加去重全在', () => {
    // 按钮在汇总区（extra，与「只看差异」/「导出」同区）：文案带剩余份数（真总数 − 已对比数）
    assert.match(drawer, /继续对比剩余 \{remainingFiles\} 份/, '汇总区缺「继续对比剩余 N 份」按钮');
    assert.match(drawer, /const remainingFiles = truncation \? Math\.max\(0, truncation\.totalFiles - comparedCount\) : 0;/,
      '剩余数不是「总数 − 已对比数」口径');
    // 在途态防重复点击：running 中按钮 loading（antd loading 期间不可点）
    assert.match(drawer, /loading=\{running\}/, '续页按钮没有在途态防重复点击');
    // 窗口必须走同一 buildGroupDiffPlan 且带 offset；续窗从已对比数（窗口右缘）滑起
    assert.match(drawer, /buildGroupDiffPlan\(left, right, GROUP_DIFF_MAX_FILES, offset\)/,
      '窗口没有把 offset 传进计划函数');
    assert.match(drawer, /runWindow\(epoch, lists\.left, lists\.right, comparedCount,/,
      '继续对比没有从已对比数续窗（lists 复用同一份清单，不重拉）');
    // epoch 取消随迁：首窗与续窗共用同一 runWindow（同并发池/同逐行失败隔离/同右候选归并），
    // worker 池逐 epoch 检查——点继续后上一轮慢回包不许落地（防串台）
    assert.match(drawer, /const runWindow = useCallback/, '缺首窗/续窗共用的窗口函数');
    assert.match(drawer, /while \(epochRef\.current === epoch\)/, 'worker 池没有按 epoch 取消');
    // 追加不重复：窗口语义之外，入表前按 dataId 防御性去重
    assert.match(drawer, /filter\(\(item\) => !seen\.has\(item\.dataId\)\)/, '追加没有按 dataId 防御性去重');
    // 诚实标注：黄条从「仅对比前 30」演进为「已对比 X/Y + 剩余 N」
    assert.match(drawer, /已对比 \$\{comparedCount\}\/\$\{truncation\.totalFiles\}/, '黄条缺「已对比 X/Y」进度');
    // 全部比完后按钮消失：渲染条件钉住 truncated 且 remaining > 0
    assert.match(drawer, /truncation\?\.truncated && remainingFiles > 0/, '按钮渲染条件不是「仍截断且有剩余」');
  });
}
