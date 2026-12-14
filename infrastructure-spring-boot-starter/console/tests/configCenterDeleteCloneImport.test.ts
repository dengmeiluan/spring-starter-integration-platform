// 2026-11-21 波10 W-F3·写动作四件套 spec：受控删除（R178 前端面）/ 整组克隆 /
// 单文件导入 / 编辑器折行偏好。与 configCenterRowActions（菜单项接线）、
// configCenterPublishStreamContract（opType 列）互补——这里锁动作本体：
// 确认弹窗四要素、克隆的 seed 红线与并发纪律、导入只入草稿不直发、折行键登记。
//
// 为什么读源码文本而不是渲染 DOM：antd Modal/Drawer + React 组件树，node:test
// 无浏览器环境（configCenterRowActions 同裁决）；mock 层的 deleteConfigEntryMock
// 是纯 .mjs 函数，可直测的部分直测。一律先 stripComments（注释文化会把同样的
// 字面量写进解释文字，不去注释就是假绿），统一 CRLF→LF（Windows 检出）。
import { readFileSync } from 'node:fs';
import test from 'node:test';
import assert from 'node:assert/strict';
import { stripComments } from './helpers/sourceText.ts';
// mock 数据模块是纯 .mjs（无 React/axios 链），可静态直测（configEntriesMock 聚合计数
// 的 groupExport.test.ts 同先例）
import { CONFIG_NAMESPACES_MOCK, configEntriesMock, deleteConfigEntryMock } from '../scripts/design-mock-data.mjs';

const read = (rel: string) => stripComments(
  readFileSync(new URL(rel, import.meta.url), 'utf8'),
).replace(/\r\n/g, '\n');
const page = read('../src/pages/ConfigCenterPage.tsx');
const api = read('../src/api/configCenter.ts');
const editDrawer = read('../src/features/config-center/ConfigEditDrawer.tsx');
// 2026-11-22 编辑器 overlay 语法高亮：排版属性（whiteSpace/overflowWrap 两态）移入
// editorOverlay.ts 的 editorSharedGeometry（textarea 与 overlay pre 同源生成），折行
// 断言的目标随迁——语义不变：开=pre-wrap、关=pre。
const editorOverlay = read('../src/features/config-center/editorOverlay.ts');
const prefsKeys = read('../src/features/prefsKeys.ts');

/* ── ① 受控删除：api 契约 + 确认弹窗四要素 + 失败分类接线 ─────────────────── */

test('删除 api：POST /delete 带 expectedMd5 乐观锁，group/expectedMd5 空值整个消失（不造假筛选）', () => {
  assert.match(api, /request\.post<unknown, unknown>\(`\$\{BASE\}\/delete`/, '删除必须走 POST /config-center/delete');
  assert.match(api, /\.\.\.\(params\.group \? \{ group: params\.group \} : \{\}\),/, 'group 空值必须整个消失（public 分组形态）');
  assert.match(api, /\.\.\.\(params\.expectedMd5 \? \{ expectedMd5: params\.expectedMd5 \} : \{\}\),/, 'expectedMd5 空值必须整个消失（无锁删除形态）');
  // 四种业务态的判别函数都要存在（页面失败分类消费）
  for (const fn of ['isDeleteConflict', 'isProductionDeleteForbidden', 'isConfigNotFound']) {
    assert.match(api, new RegExp(`export function ${fn}\\(`), `缺判别函数 ${fn}`);
  }
  // 生产拒删只认 domainCode（403 双语义，isPublicWriteForbidden 头注释同裁决）
  assert.match(
    api,
    /export function isProductionDeleteForbidden\(error: unknown\): boolean \{\s*return error instanceof ApiError && error\.domainCode === 'PRODUCTION_DELETE_FORBIDDEN';/,
    '生产拒删判据必须只认 domainCode（裸 403 会与 public 红线混流）',
  );
});

test('删除确认弹窗：坐标+md5 短码+可恢复提示齐备，danger 主行动，expectedMd5 取打开时刻快照', () => {
  // 2026-12-07 统一收敛到 confirmAction 单源：四要素（danger+focusCancel / 乐观锁 / 恢复路径 / 坐标）+ onConfirm 异步锁
  assert.match(page, /confirmAction\(\{[\s\S]{0,120}?title: `删除 \$\{entry\.dataId\} ？`/, '弹窗标题必须带 dataId（经 confirmAction 单源）');
  assert.match(page, /okText: '确认删除'/, '删除弹窗主行动必须是「确认删除」');
  assert.match(page, /danger: true,/, '删除弹窗主行动必须 danger 档（不可逆动作）');
  assert.match(page, /focusCancel: true,/, '不可逆删除弹窗必须默认聚焦取消按钮');
  assert.match(page, /携带当前内容 md5 乐观锁/, '必须说明乐观锁语义（被他人变更会拒删，不删错版本）');
  assert.match(page, /列表未返回该配置的内容 md5，删除将不带乐观锁/, 'md5 未知时必须如实说明（无锁删除是降级不是常态）');
  assert.match(page, /删错可从历史版恢复——历史面板「回滚到此版」以新建式发布还原/, '必须给恢复路径提示（历史回滚链已有）');
  // expectedMd5 取 entry 快照（打开那一刻的列表已知值），不是执行时追新
  assert.match(
    page,
    /expectedMd5: entry\.md5 \?\? null,/,
    'expectedMd5 必须取 entry.md5（列表通道已知值；null=无锁删除）',
  );
  // 异步执行交给 confirmAction 的 onConfirm（confirmAction 内部在途自动锁定确认钮与取消/ESC/遮罩）
  assert.match(page, /onConfirm: \(\) => doDeleteEntry\(entry\)/, '删除执行必须挂进 confirmAction onConfirm 以持有在途锁');
});

test('删除失败分类：409 给刷新出口、404 刷新对账、生产文案指向独立开关 allow-delete-production', () => {
  assert.match(page, /isDeleteConflict\(error\)/, '页面必须消费 409 判别');
  assert.match(page, /内容已被他人变更，请刷新后重试（删除未执行）/, '409 文案必须是「刷新后重试」（契约口径）');
  assert.match(page, /isConfigNotFound\(error\)/, '页面必须消费 404 判别');
  assert.match(page, /allow-delete-production/, '生产拒删文案必须指向删除的独立开关（与 allow-publish-production 分立）');
  // 409/404 都要刷新列表（内容已变，屏幕上的是旧账）
  const conflictAt = page.indexOf('内容已被他人变更，请刷新后重试（删除未执行）');
  const conflictSlice = page.slice(conflictAt, conflictAt + 200);
  assert.match(conflictSlice, /loadEntries\(activeNamespaceId, activeGroup, keyword\);/, '409 后必须刷新列表');
});

/* ── ② 整组克隆：清单现场拉 + seed 现场取 + CAS/CREATE 双路 + 并发纪律 ─────── */

test('克隆入口：挂在 groupContextMenu 共享工厂（左栏+组头零复制），权限门内', () => {
  assert.match(page, /key: 'clone-group',\s*label: '整组克隆到…',/, '分组菜单缺「整组克隆到…」项');
  assert.match(page, /\.\.\.\(canWriteConfig && namespaces\.length > 1 \? \[\{\s*key: 'clone-group',/, '克隆项必须在写权限门内（无权限不渲染）');
});

test('克隆目标 ns Select 判例三件套：showSearch + 弹层放宽 + option 原生 title（2026-11-22）', () => {
  // 与读数带 ns 切换 Select（同文件既有判例）逐字对齐：环境一多滚动找没有输入快；
  // 长 ns ID 不被窄输入框截断；title 悬停看全登记名。
  const at = page.indexOf('aria-label="选择整组克隆的目标命名空间"');
  assert.ok(at > 0, '缺克隆目标 ns Select');
  const slice = page.slice(Math.max(0, at - 400), at + 1400);
  assert.match(slice, /showSearch/, '目标 ns Select 必须可搜索（判例三件套之一）');
  assert.match(slice, /filterOption=\{\(input, option\) =>/, '搜索必须走 filterOption 子串匹配（ns 切换 Select 同款）');
  assert.match(slice, /popupMatchSelectWidth=\{false\}/, '弹层必须放宽到选项实际宽（长 ns ID 截断成前缀不可辨）');
  assert.match(slice, /title: item\.namespaceName \|\| item\.namespaceId,/, 'option 必须挂原生 title（悬停看全登记名，ns 切换 Select 同款载荷）');
});

test('克隆清单：现场拉组内全量（listConfigEntries + group），不吃被关键字过滤的 entries', () => {
  // 宾语是「整组」不是「当前过滤视图」——清单必须独立拉（GroupDiffDrawer 同款取法）
  const at = page.indexOf('const openCloneGroup = useCallback');
  assert.ok(at > 0, '缺 openCloneGroup');
  const slice = page.slice(at, at + 1200);
  assert.match(slice, /listConfigEntries\(\{ namespaceId: activeNamespaceId, group, pageNum: 1, pageSize: 200 \}\)/, '组内清单必须现场拉（group 精确 + 200/页，整组对比同款）');
  assert.match(slice, /buildGroupExportPlan\(page\.records\)/, '截断必须走 buildGroupExportPlan（dataId 字典序截前 30，整组 diff 同纪律）');
});

test('克隆 seed 红线：源原文必须现场 getConfigContent（绝不克隆 masked 内容），目标 CAS/CREATE 双路', () => {
  const at = page.indexOf('const runCloneGroup = useCallback');
  assert.ok(at > 0, '缺 runCloneGroup');
  const slice = page.slice(at, at + 3600);
  // R173 判例：显示层内容可能是掩码，克隆 seed 必须现场 fetch
  assert.match(slice, /const source = await getConfigContent\(\{\s*namespaceId: activeNamespaceId,\s*group: cloneGroup,\s*dataId: item\.dataId,\s*suppressGlobalError: true,/, '源原文必须现场按坐标 fetch 且抑制全局 toast（克隆批内 404 逐份弹是风暴）');
  assert.match(slice, /源内容被脱敏\/截断，禁止克隆/, 'masked/截断源必须记失败跳过（掩码写进目标是写路径最危险事故）');
  // 目标环境基准：有 → ETag 走 CAS；404/CONFIG_NOT_FOUND → CREATE 哨兵新建（既有单文件 publish 链）
  assert.match(slice, /let baseMd5 = 'CREATE';/, '目标不存在时的基准必须是 CREATE 哨兵');
  assert.match(slice, /if \(target\.etag\) \{\s*baseMd5 = target\.etag;/, '目标已存在时必须用其 ETag 做乐观锁基准');
  assert.match(slice, /if \(isConfigNotFound\(error\)\) \{/, 'CREATE 只能由 isConfigNotFound（404/CONFIG_NOT_FOUND）触发——catch 吞一切错误把读取失败当不存在，会跳过 CAS 无锁覆盖');
  assert.match(slice, /目标基准读取失败（网络\/权限\/数据面拒绝）/, '非 404 的目标 fetch 失败必须记该份失败（裸覆盖是事故形态）');
  assert.match(slice, /目标基准缺失（无 ETag），无法带乐观锁克隆/, '目标 200 但无 ETag 必须按失败处理（CREATE 哨兵会盲发）');
  // 基准不明绝不 publish：reason 判空守卫在 publishConfig 之前
  assert.match(slice, /if \(!reason\) \{\s*await publishConfig\(/, '基准不明/源被脱敏时不得走到 publish');
  // 并发 ≤3 走共用池（groupExport.runConcurrencyPool）
  assert.match(slice, /runConcurrencyPool\(clonePlan,/, '克隆必须走 runConcurrencyPool（不设限就是请求风暴）');
  assert.match(slice, /concurrency: GROUP_EXPORT_POOL_CONCURRENCY/, '并发上限必须接 GROUP_EXPORT_POOL_CONCURRENCY(3)');
  // 目标 fetch 同样抑制全局 toast（全新目标环境主用例每份 404 弹一条最多 30 条）
  const targetAt = slice.indexOf('const target = await getConfigContent');
  const targetSlice = slice.slice(targetAt, targetAt + 320);
  assert.match(targetSlice, /suppressGlobalError: true/, '目标基准 fetch 必须抑制全局 toast（失败语义由弹层失败清单承担）');
  // api 层 opt-in 抑制位：getConfigContent 参数面要有（透传给本地信封归一 + HTTP 错误链）
  assert.match(api, /suppressGlobalError\?: boolean;/, 'getConfigContent 必须有 opt-in suppressGlobalError 参数');
  assert.match(api, /suppressGlobalError: params\.suppressGlobalError,/, '抑制位必须透传给 axios config（拦截器与本地归一两路都吃它）');
});

test('克隆进度：N/M+失败清单（dataId+原因）呈现，失败不中断，汇总 notify 部分失败警示档', () => {
  assert.match(page, /data-testid="cc-clone-progress"/, '缺进度呈现锚');
  assert.match(page, /进度：\{cloneProgress\.done\}\/\{clonePlan\?\.length \?\? 0\}，成功 \{cloneProgress\.ok\}/, '进度必须是 N/M+成功数（tabular-nums）');
  assert.match(page, /data-testid="cc-clone-plan"/, '缺清单预览锚');
  // 失败不中断：池对 reject 吞掉（groupExport 判例），克隆中不许关弹窗
  assert.match(page, /closable=\{!cloneRunning\}/, '克隆进行中不许关弹窗（请求在飞）');
  assert.match(page, /（进行中，失败不中断）/, '进度文案必须说明失败不中断语义');
  assert.match(page, /整组克隆完成：成功 \$\{ok\}\/\$\{done\}，失败 \$\{failures\.length\} 份（见弹层清单）/, '部分失败汇总必须给 N/M+失败数');
  // 终审 P2：汇总 notify 用池后局部计数发出——放进 setState updater 是副作用，
  // StrictMode 双调用 updater 就是双 toast（判例：updater 必须纯）。
  const notifyAt = page.indexOf('整组克隆完成：成功 ');
  assert.ok(notifyAt > 0, '缺克隆汇总 notify');
  const notifySlice = page.slice(Math.max(0, notifyAt - 400), notifyAt);
  assert.doesNotMatch(notifySlice, /setCloneProgress\(\(prev\) => \{\s*if \(prev\) \{\s*notify/, '汇总 notify 不得放进 setState updater（StrictMode 双 toast）');
  const cloneAt = page.indexOf('const runCloneGroup = useCallback');
  const cloneSlice = page.slice(cloneAt, cloneAt + 4000);
  assert.match(cloneSlice, /const failures: Array<\{ dataId: string; reason: string \}> = \[\];/, '汇总须用局部计数（池 worker 内累计）');
});

test('克隆清单展开出口：超阈值给「展开全部 N 条/收起」，maxHeight 160→480（2026-11-22）', () => {
  // 固定 maxHeight 160 只能滚动——30 份的组核对清单要「展开」出口；展开 ×3 防弹窗溢出
  assert.match(page, /data-testid="cc-clone-plan-expand"/, '缺清单展开开关锚');
  assert.match(page, /maxHeight: clonePlanExpanded \? CLONE_PLAN_MAX_EXPANDED : CLONE_PLAN_MAX_COLLAPSED,/, '展开/收起必须切换 maxHeight（480/160）');
  assert.match(page, /展开全部 \$\{clonePlan\.length\} 条/, '展开钮必须给真实总数 N');
  // 会话态纪律：弹窗重开复位（不持久化），克隆进行中禁用（防拖动滚动打断核对）
  assert.match(page, /setClonePlanExpanded\(false\);/, '重开弹窗必须复位展开态（会话态）');
  assert.match(page, /disabled=\{cloneRunning\}/, '克隆进行中展开钮必须禁用');
});

/* ── ③ 单文件导入：只入草稿，不直发 ──────────────────────────────────────── */

test('导入文件：accept 五后缀 + 读文本入草稿（setDraft），绝不在导入链上出现 publish', () => {
  assert.match(editDrawer, /accept="\.properties,\.yml,\.yaml,\.json,\.txt"/, 'file input 必须限定配置五类后缀');
  assert.match(editDrawer, /type="file"/, '缺 file input');
  // 读到的文本必须落草稿（setDraft）——后续走既有校验器+diff+CAS 全链，后端零改动
  const at = editDrawer.indexOf('const handleImportFile = useCallback');
  assert.ok(at > 0, '缺 handleImportFile');
  const slice = editDrawer.slice(at, at + 420);
  assert.match(slice, /const text = await file\.text\(\);\s*setDraft\(text\);/, '导入必须读文本入草稿（不直接发布）');
  assert.doesNotMatch(slice, /publishConfig/, '导入链上不得出现 publish（直发是事故形态）');
  // 同文件可重复导入（onChange 后清 value）
  assert.match(editDrawer, /event\.target\.value = '';/, 'onChange 后必须清空 input value（同文件可重选）');
  // 读失败如实告知，不静默
  assert.match(editDrawer, /文件读取失败（可能已被移动或无权限），草稿未改动/, '读失败必须如实 notify');
});

/* ── ④ 编辑器折行偏好：键登记 + 开时 soft/pre-wrap + 行号槽收起 ───────────── */

test('折行开关：localStorage 持久化（键登记 prefsKeys），开时 wrap soft + pre-wrap，行号槽收起', () => {
  // 偏好键登记（prefsAllowlist 对账：没登记就红）
  assert.match(prefsKeys, /'infra\.config\.editWrap\.v1'/, '折行键必须登记 prefsKeys（没登记会被 allowlist 守卫抓）');
  assert.match(editDrawer, /const EDIT_WRAP_PREF_KEY = 'infra\.config\.editWrap\.v1';/, '编辑器必须用登记键读写');
  assert.match(editDrawer, /consolePrefsStorage\.getItem\(EDIT_WRAP_PREF_KEY\) === '1'/, '默认必须不折（载荷 1/0，缺省关）');
  assert.match(editDrawer, /consolePrefsStorage\.setItem\(EDIT_WRAP_PREF_KEY, next \? '1' : '0'\);/, '翻转必须写入统一偏好 store');
  // 开时 wrap=soft + pre-wrap；行号槽收起（textarea 折行下行号无法与视觉行对齐）
  assert.match(editDrawer, /wrap=\{wrapDraft \? 'soft' : 'off'\}/, 'wrap 属性必须随开关切 soft/off');
  // whiteSpace 两态随 2026-11-22 overlay 语法高亮移入共享几何（textarea 与 overlay
  // 垫底层必须同一来源生成排版，手写字面量会漂移成错位）——断言目标随迁，语义不变
  assert.match(editDrawer, /\.\.\.editorSharedGeometry\(wrapDraft\)/, 'textarea 排版必须经共享几何随开关切换（overlay 同源）');
  assert.match(editorOverlay, /whiteSpace: wrap \? 'pre-wrap' : 'pre'/, 'whiteSpace 必须随开关切 pre-wrap/pre');
  assert.match(editDrawer, /\{wrapDraft \? null : \(\s*<pre\s*ref=\{gutterRef\}/, '折行时行号槽必须收起（错位比缺席更误导）');
  // 行高不变：lineHeight 恒钉 EDITOR_LINE_HEIGHT（不出现按 wrapDraft 切行高的形态）
  assert.doesNotMatch(editDrawer, /lineHeight: wrapDraft/, '折行不得改变行高（行高不变是任务口径）');
  assert.match(editDrawer, /aria-pressed=\{wrapDraft\}/, '开关缺 aria-pressed（查看器 wrapLines 同范式）');
});

/* ── ⑤ mock 层：DELETE 真改内存态（预览站「删除成功列表也动」） ───────────── */

test('mock 删除：真删 CONFIG_ENTRIES 并回契约回执；删不到按 CONFIG_NOT_FOUND/404 回', () => {
  const ns = CONFIG_NAMESPACES_MOCK[0].namespaceId;
  const before = configEntriesMock(ns).length;
  const victim = configEntriesMock(ns)[0];
  const receipt = deleteConfigEntryMock(ns, victim.group, victim.dataId);
  assert.ok(receipt, '组内第一条应删得动');
  assert.equal(receipt.dataId, victim.dataId);
  assert.equal(receipt.group, victim.group);
  assert.match(receipt.deletedMd5, /^[0-9a-f]{32}$/, 'deletedMd5 必须是小写 hex 32 位（后端契约形态）');
  assert.ok(receipt.deletedAtEpochMs > 0, 'deletedAtEpochMs 必须是毫秒时间戳');
  assert.equal(configEntriesMock(ns).length, before - 1, '内存态必须真删（否则预览站删除成功列表不动）');
  // 再删同一条 → null（调用方按 404 回——「已被他人删除」分支可演示）
  assert.equal(deleteConfigEntryMock(ns, victim.group, victim.dataId), null, '重复删除必须失败（null → 404）');
  // 终审 P2 跨组不连坐：group 是坐标三元组的一员——不传（public 空组形态）或传错组
  // 都绝不能当跨组通配删掉别组条目（旧行为 `!group ||` 会删到第一个同名 dataId）。
  const survivor = configEntriesMock(ns)[0];
  const beforeCross = configEntriesMock(ns).length;
  assert.equal(deleteConfigEntryMock(ns, undefined, survivor.dataId), null, '不传 group 不得跨组通配删除（public 空组 ≠ 任意组）');
  assert.equal(deleteConfigEntryMock(ns, '__no_such_group__', survivor.dataId), null, '错的 group 不得删到别组条目');
  assert.equal(configEntriesMock(ns).length, beforeCross, '跨组尝试不得产生任何误删');
});

/* ── ⑥ 继续克隆出口（2026-11-22 波14 W-A6·任务4，GroupDiffDrawer「继续对比」R150 同构） ── */

/*
 * 截断不再是终点：buildGroupExportPlan 截前 30 后此前无续跑——大组（>30 份）永远
 * 只能克隆前 30。三件钉死：排序快照整份存 cloneInventory（续窗不重拉、序不错位）、
 * offset 窗口 + dataId 去重（同一文件不得两行/两次发布）、克隆进行中禁改清单
 * （跑动中改宾语会让进度 N/M 失义）。
 */
test('继续克隆：排序快照整份存（cloneInventory）+ offset 续窗 + dataId 去重', () => {
  // 快照与首窗同源：openCloneGroup 里 plan 与 inventory 同一次 listConfigEntries 产物，
  // 排序与 buildGroupExportPlan 同一字典序（续窗 slice 才与首窗同序）
  const openAt = page.indexOf('const openCloneGroup = useCallback');
  const openSlice = page.slice(openAt, openAt + 2400);
  assert.match(openSlice, /setCloneInventory\(\[\.\.\.page\.records\]/, '清单快照必须整份存（不只前 30）');
  assert.match(openSlice, /left\.dataId\.localeCompare\(right\.dataId\)/, '快照排序必须与 buildGroupExportPlan 同一字典序');
  // 续窗：offset 取 clonePlan.length、窗口 GROUP_DIFF_MAX_FILES、按 dataId 防御性去重
  const contAt = page.indexOf('const continueCloneWindow = useCallback');
  assert.ok(contAt > 0, '缺 continueCloneWindow（继续克隆出口）');
  const contSlice = page.slice(contAt, contAt + 1200);
  assert.match(contSlice, /\.slice\(clonePlan\.length, clonePlan\.length \+ GROUP_DIFF_MAX_FILES\)/, '续窗必须是 [offset, offset+30) 滑窗');
  assert.match(contSlice, /!seen\.has\(item\.dataId\)/, '续窗必须按 dataId 去重（同一文件不得重复入单/重复发布）');
  assert.match(contSlice, /cloneRunning/, '克隆进行中必须禁改清单');
});

test('继续克隆：出口按钮与截断文案——真总数 + 剩余可续（不默默砍 30）', () => {
  assert.match(page, /data-testid="cc-clone-continue"/, '缺继续克隆按钮锚');
  assert.match(page, /继续克隆剩余 \{cloneInventory\.length - clonePlan\.length\} 份/, '按钮必须给真实剩余数 N');
  assert.match(page, /将逐份克隆 \$\{clonePlan\.length\}\/\$\{cloneInventory\?\.length/, '预览文案必须是 X/N（已选/总数）');
  assert.match(page, /disabled=\{cloneRunning\}/, '按钮必须克隆中禁用');
});
