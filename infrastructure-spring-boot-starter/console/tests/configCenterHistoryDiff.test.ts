import assert from 'node:assert/strict';
import fs from 'node:fs';
import test from 'node:test';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { stripComments } from './helpers/sourceText.ts';

/*
 * 2026-11-22 波14 W-F10 契约锁两件：
 * ① S3 P0 历史版本双选 diff（/diff-history + ConfigHistoryPanel 双选 + 抽屉渲染）；
 * ② S6 P0-3 发布前置引用资源健康摘要（ConfigEditDrawer 确认弹层）。
 *
 * <h3>为什么读源码而不是渲染 DOM</h3> configCenterHistory.test.ts 同判例：antd
 * 组件树在 node:test 无浏览器环境，这里锁接线（API 契约/双选交互/诚实降级/仅提示
 * 不阻断）。一律先 stripComments（注释文化会把同样的字面量写进解释文字，不去注释
 * 就是假绿）。
 */

const here = path.dirname(fileURLToPath(import.meta.url));
const read = (rel: string) => stripComments(
  fs.readFileSync(path.resolve(here, rel), 'utf8'),
).replace(/\r\n/g, '\n');
const api = read('../src/api/configCenter.ts');
const panel = read('../src/features/config-center/ConfigHistoryPanel.tsx');
const drawer = read('../src/features/config-center/ConfigContentDrawer.tsx');
const editDrawer = read('../src/features/config-center/ConfigEditDrawer.tsx');

/* ══ ① diff-history API 契约 ════════════════════════════════════════════ */

test('diff①：fetchConfigHistoryDiff 落在钉死的 URL 上，五参数逐字段映射', () => {
  assert.match(api, /`\$\{BASE\}\/diff-history`/, '端点必须复用 BASE 拼 /diff-history（独立前缀会脱离权限点）');
  const at = api.indexOf('export async function fetchConfigHistoryDiff(');
  assert.ok(at > 0, '找不到 fetchConfigHistoryDiff');
  const body = api.slice(at, at + 1200);
  for (const param of ['namespaceId', 'group', 'dataId', 'fromNid', 'toNid']) {
    assert.ok(body.includes(`params.${param}`) || body.includes(`${param}: params.${param}`), `参数 ${param} 没有逐字段映射（apiParamMappingContracts 同款事故）`);
  }
  assert.ok(body.includes('suppressGlobalError: true'), '失败由抽屉内嵌呈现，不与全局 toast 双报（历史端点同裁决）');
  // 2026-11-25：守「放宽超时」意图，用长任务预算常量断言，不钉死毫秒数。
  assert.ok(body.includes('timeout: LONG_TASK_TIMEOUT_MS'), '两侧各拉一份原文再比，必须用长任务预算（getConfigContent 同档）');
});

test('diff②：响应逐字段归一——lines 判 Array.isArray、布尔缺省 false、nid 回落请求参数', () => {
  const at = api.indexOf('export async function fetchConfigHistoryDiff(');
  const body = api.slice(at, at + 2400);
  assert.match(body, /Array\.isArray\(data\?\.lines\) \? data\.lines : \[\]/, 'lines 必须判 Array.isArray——旧网关塌 null 时渲染崩');
  assert.match(body, /identical: data\?\.identical === true/, 'identical 缺省必须按 false（宁可重比不可漏报差异）');
  assert.match(body, /masked: data\?\.masked === true/, 'masked 缺省按 false');
  assert.match(body, /honestNote: data\?\.honestNote \?\? null/, 'honestNote 缺省 null 不编造（masked=true 时由服务端下发）');
  assert.match(body, /fromNid: data\?\.fromNid \?\? params\.fromNid/, 'fromNid 缺省回落请求参数（current 哨兵回显不由前端造）');
});

/* ══ ② 面板双选：勾选与点行分离，单选语义不破坏 ════════════════════════ */

test('面板①：onDiffPair 可选 prop——不传时整组对比交互不渲染（既有消费方零变化）', () => {
  assert.match(panel, /onDiffPair\?: \(pair: ConfigHistoryDiffPair \| null\) => void;/, 'onDiffPair prop 契约形态不对');
  assert.match(panel, /if \(!onDiffPair\) \{\s*return null;\s*\}/, 'diffToggleButton 必须以 onDiffPair 存在为前提（单选面板零变化）');
});

test('面板②：「当前版」哨兵行（current）与历史行同款勾选；勾选钮 aria-pressed', () => {
  assert.match(panel, /const CURRENT_NID = 'current';/, 'current 哨兵常量必须是字面量 current（后端契约）');
  // 2026-12-02 收编引擎：哨兵行并入行数据，对比列对 current 行取 CURRENT_NID 的勾选钮。
  assert.match(
    panel,
    /diffToggleButton\(row\.kind === 'current' \? CURRENT_NID : row\.entry\.nid\)/,
    '当前版伪行必须可勾选参与对比（B 可选当前版）',
  );
  assert.match(panel, /aria-pressed=\{picked !== null\}/, '勾选钮必须暴露 aria-pressed（toggle 语义）');
  assert.match(panel, /data-testid="cc-history-diff-pick"/, '勾选钮缺 testid（探针/测试锚）');
});

test('面板③：勾选分配——A 空占 A、B 空占 B、两满替换 B、已选取消；凑齐才上抛', () => {
  const at = panel.indexOf('const toggleDiffPick = (nid: string) => {');
  assert.ok(at > 0, '缺 toggleDiffPick');
  const slice = panel.slice(at, at + 600);
  assert.match(slice, /if \(diffPickA === nid\) \{\s*setDiffPickA\(null\);/, '已选 A 再点=取消 A');
  assert.match(slice, /if \(diffPickB === nid\) \{\s*setDiffPickB\(null\);/, '已选 B 再点=取消 B');
  assert.match(slice, /if \(diffPickA === null\) \{\s*setDiffPickA\(nid\);/, 'A 空先占 A（基线侧）');
  assert.match(slice, /\}\s*setDiffPickB\(nid\);\s*\};/, '两满后新勾选必须替换 B 侧（fallthrough 到末行 setDiffPickB，A 是既定基线）');
  assert.match(
    panel,
    /if \(diffPickA && diffPickB && diffPickA !== diffPickB\) \{\s*onDiffPair\(\{/,
    '凑齐一对才上抛对象',
  );
  assert.match(panel, /\} else \{\s*onDiffPair\(null\);/, '不足一对必须上抛 null（抽屉清空结果——半选态不能挂着旧 diff 冒充当前选择）');
});

test('面板④：单选语义不破坏——点行仍走 onPick 查看原文，行主体与勾选钮分离', () => {
  // 2026-12-07 收编 ConsoleTable 单源：行激活经 onRowActivate，勾选钮仍是独立的「对比」列按钮。
  assert.match(panel, /onRowActivate=\{\(row\) => \{\s*if \(row\.kind === 'entry'\) \{\s*onPick\(row\.entry\);/, '行主体激活仍是查看该版原文（既有语义）');
  assert.match(panel, /diffToggleButton\(/, '对比列必须独立于行点击（cell 内按钮，不嵌在行主体按钮里）');
  assert.ok(panel.includes('点行=查看该版原文'), '双开时必须有一句操作说明（两个动作并存要让用户知道各干什么）');
});

/* ══ ③ 抽屉接线：取数 + 渲染 + 脱敏诚实 ════════════════════════════════ */

test('抽屉①：onDiffPair 接线 handleHistoryDiffPair + fetchConfigHistoryDiff 取数', () => {
  assert.match(drawer, /onDiffPair=\{handleHistoryDiffPair\}/, '面板没接 onDiffPair（双选死接线）');
  assert.match(drawer, /fetchConfigHistoryDiff\(\{/, '抽屉必须调 /diff-history 取结果');
  const at = drawer.indexOf('fetchConfigHistoryDiff({');
  const slice = drawer.slice(at, at + 400);
  assert.match(slice, /fromNid: historyDiffPair\.fromNid,/, 'fromNid 必须取 pair（含 current 哨兵）');
  assert.match(slice, /toNid: historyDiffPair\.toNid,/, 'toNid 必须取 pair');
});

test('抽屉②：masked=true 时 honestNote 必须展示（黄条警示档）', () => {
  assert.match(
    drawer,
    /message="对比内容含脱敏，密钥行差异可能被掩盖"/,
    'masked 黄条缺标题文案（契约：不伪造「没有差异」）',
  );
  const at = drawer.indexOf('对比内容含脱敏，密钥行差异可能被掩盖');
  const slice = drawer.slice(at, at + 300);
  assert.match(slice, /historyDiff\.honestNote \?\?/, 'honestNote 必须原样展示（服务端下发的脱敏影响说明，非空必须展示；空串兜底只是防御位）');
});

test('抽屉③：truncated 黄条 + identical 成功态 + diff 行复用 config-center-diff-* 形态', () => {
  assert.ok(drawer.includes('任一侧原文被截断，下面的对比只覆盖已取到的部分'), 'truncated 必须如实标注（ConfigDiffDrawer 同款）');
  assert.match(drawer, /message="两版内容一致"/, 'identical 必须有成功态（逐行比过的结论，与「没比」分立）');
  assert.match(
    drawer,
    /className=\{`config-center-diff-row is-\$\{line\.kind\.toLowerCase\(\)\}`\}/,
    'diff 行必须复用 config-center-diff-row 既有形态（与跨环境对比/编辑预览同构，零新 CSS）',
  );
  assert.match(drawer, /data-testid="cc-history-diff"/, 'diff 渲染位缺 testid（探针/测试锚）');
});

test('抽屉④：失败态独立 + 重试 nonce；半选清空（pair=null 清结果）', () => {
  assert.ok(drawer.includes('版本对比未加载'), '失败态缺独立文案（失败 ≠ 没有差异）');
  assert.match(drawer, /setHistoryDiffRetry\(\(nonce\) => nonce \+ 1\)/, '失败态必须带重试入口（同 pair 重发 nonce）');
  assert.match(drawer, /if \(!content \|\| !historyDiffPair\) \{\s*setHistoryDiff\(null\);/, 'pair 清空必须同步清结果（半选态不能挂旧 diff 冒充当前选择）');
});

test('抽屉⑤：防串台——换配置/关抽屉重置 diff 态（独立 effect，不挤首个重置 effect 的契约窗口）', () => {
  const at = drawer.indexOf('setHistoryDiffPair(null);');
  assert.ok(at > 0, '缺 diff 态重置');
  const slice = drawer.slice(at, at + 300);
  assert.match(
    slice,
    /\}, \[open, content\?\.namespaceId, content\?\.group, content\?\.dataId\]\);/,
    'diff 态重置必须与历史态同判据（open + 三段坐标）',
  );
});

test('抽屉⑥：同 pair 去重——「显示更多」重算标签不重复发请求', () => {
  const at = drawer.indexOf('const handleHistoryDiffPair = React.useCallback(');
  assert.ok(at > 0, '缺 handleHistoryDiffPair');
  const slice = drawer.slice(at, at + 500);
  assert.match(slice, /prev\.fromNid === pair\.fromNid && prev\.toNid === pair\.toNid/, '必须按 nid 对去重（entries 变化重抛同 pair 是标签重算，不是新选择）');
});

/* ══ ④ 编辑抽屉：发布前置引用资源健康摘要（仅提示不阻断） ══════════════ */

test('健康①：确认弹层打开才拉 referencing-resources（编辑坐标），新建模式不拉', () => {
  // 2026-12-07：发布确认改为 confirmAction，弹层内嵌 PublishRefHealthSummary（打开 confirmAction 才挂载，不预取）。
  assert.match(editDrawer, /confirmAction\(\{[\s\S]{0,600}?<PublishRefHealthSummary target=\{target\} createMode=\{createMode\} \/>/, '健康摘要组件必须只在 confirmAction 确认弹层打开时挂载（不预取）');
  const at = editDrawer.indexOf('fetchConfigReferencingResources({');
  assert.ok(at > 0, '缺引用资源摘要取数');
  const effectSlice = editDrawer.slice(editDrawer.lastIndexOf('useEffect(() => {', at), at);
  assert.match(effectSlice, /if \(!target \|\| createMode\) \{/, '新建模式或无坐标不得发起引用资源拉取');
  const callSlice = editDrawer.slice(at, at + 300);
  assert.match(callSlice, /namespaceId: target\.namespaceId,/, '坐标必须取 target（编辑坐标，非草稿态）');
  assert.match(callSlice, /dataId: target\.dataId,/, 'dataId 必须取 target');
});

test('健康②：摘要行三档文案——N 处/M 处异常（warning 档）、无异常（次要档）、无引用资源数据', () => {
  assert.ok(editDrawer.includes('引用资源 ${refHealth.total} 处，其中 ${refHealth.unhealthy} 处连接异常（BLOCKED/DEGRADED）'), '异常档缺「N 处，M 处 BLOCKED/DEGRADED」摘要行');
  assert.ok(editDrawer.includes('引用资源 ${refHealth.total} 处，连接健康无异常'), '无异常档缺次要文案');
  assert.ok(editDrawer.includes('无引用资源数据'), '无引用/无权/失败必须一行「无引用资源数据」');
  assert.match(editDrawer, /data-testid="cc-publish-ref-health"/, '摘要行缺 testid（探针/测试锚）');
  assert.match(
    editDrawer,
    /type=\{refHealth\?\.state === 'ok' && refHealth\.unhealthy > 0 \? 'warning' : 'secondary'\}/,
    '有异常走 warning（黄条警示语义），无异常走 secondary（次要文案）——照既有弹层文案范式',
  );
});

test('健康③：仅提示不阻断——publishDisabled 判据不得包含 refHealth（红线仍走服务端）', () => {
  const at = editDrawer.indexOf('const publishDisabled =');
  assert.ok(at > 0, '缺 publishDisabled 判据');
  const slice = editDrawer.slice(at, editDrawer.indexOf(';', at) + 1);
  assert.ok(!slice.includes('refHealth'), '摘要态不得进发布禁发判据（仅提示不阻断，红线由服务端守卫链裁决）');
  assert.ok(editDrawer.includes('此处仅提示不阻断，红线仍由服务端守卫'), '异常档文案必须明说「仅提示不阻断，红线仍由服务端守卫」');
});

test('健康④：异常计数只认 BLOCKED/DEGRADED（UNKNOWN 是未验证事实，不吓人）', () => {
  const at = editDrawer.indexOf("row.locationHealth === 'BLOCKED'");
  assert.ok(at > 0, '缺异常计数');
  const slice = editDrawer.slice(at, at + 160);
  assert.match(slice, /\|\| row\.locationHealth === 'DEGRADED'/, '异常档必须是 BLOCKED 或 DEGRADED 二值（UNKNOWN=没做过验证，不是异常结论）');
});
