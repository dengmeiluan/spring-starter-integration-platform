import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import test from 'node:test';
import { fileURLToPath } from 'node:url';
import { stripComments } from './helpers/sourceText.ts';
import { formatHistoryTimestamp, historyActorText, shortMd5 } from '../src/features/config-center/history.ts';

/*
 * 配置历史消费的契约锁（2026-11-20 W19）。
 *
 * <h3>为什么读源码而不是渲染 DOM</h3>
 * 与 configCenterDrawerContract 同一判据：antd Drawer + React 组件树在 node:test
 * 无浏览器环境，为「按钮在不在、409 走哪条降级」拉起整套 JSX 得不偿失。这里锁
 * 四层接线——API 契约（URL/409 判定/全局错误抑制）、面板 409 降级文案与正常渲染、
 * 抽屉的历史版切换、时间格式化纯函数。一律先 stripComments（注释文化会把同样
 * 的字面量写进解释文字，不去注释就是假绿）。
 */

const here = path.dirname(fileURLToPath(import.meta.url));
const read = (rel: string) => stripComments(
  fs.readFileSync(path.resolve(here, rel), 'utf8'),
);
const api = read('../src/api/configCenter.ts');
const panel = read('../src/features/config-center/ConfigHistoryPanel.tsx');
const drawer = read('../src/features/config-center/ConfigContentDrawer.tsx');

test('契约①：历史 API 两函数落在钉死的 URL 上（/history、/history-content）', () => {
  assert.match(api, /`\$\{BASE\}\/history`/, '列表端点必须复用 BASE 拼 /history（独立前缀会脱离权限点）');
  assert.match(api, /`\$\{BASE\}\/history-content`/, '原文端点必须复用 BASE 拼 /history-content');
  assert.match(api, /export async function listConfigHistory\(/, 'listConfigHistory 未导出');
  assert.match(api, /export async function getConfigHistoryContent\(/, 'getConfigHistoryContent 未导出');
  for (const param of ['namespaceId', 'group', 'dataId', 'pageNum', 'pageSize']) {
    assert.ok(api.includes(`params.${param}`), `listConfigHistory 必须逐字段映射 ${param}——漏映射时 tsc 不报（apiParamMappingContracts 同款事故）`);
  }
  for (const param of ['nid', 'namespaceId', 'group', 'dataId']) {
    assert.ok(api.includes(`params.${param}`), `getConfigHistoryContent 必须逐字段映射 ${param}`);
  }
});

test('契约②：409 判定双通道（httpStatus 为主、domainCode 兜底）且两端点抑制全局报错', () => {
  assert.match(api, /isHistoryNotAvailable/, 'isHistoryNotAvailable 判定函数缺失');
  assert.match(api, /httpStatus === 409/, '主判据必须是 HTTP 409');
  assert.match(api, /domainCode === 'HISTORY_NOT_AVAILABLE'/, '兜底判据必须是 HISTORY_NOT_AVAILABLE 信封码');
  // 409 是能力探测不是故障：全局 toast 一弹，内嵌降级文案就成了二次噪音
  const historyBlocks = api.match(/suppressGlobalError: true/g) ?? [];
  assert.ok(historyBlocks.length >= 2, '两个历史端点都必须 suppressGlobalError（内嵌降级不与全局 toast 双报）');
});

test('契约③：面板 409 降级文案存在且按钮不藏（能力探测透明）', () => {
  assert.ok(panel.includes('该数据面不支持历史查询'), '409 降级必须给出这条诚实文案（任务钉的口径）');
  assert.match(panel, /isHistoryNotAvailable\(historyQuery\.error\)/, '查询错误必须走 isHistoryNotAvailable 分流——裸 409 字符串匹配会把网络故障也当降级');
  assert.match(panel, /historyQuery\.data\?\.available === false/, '200 体的 available=false 防御位必须接线');
});

test('契约④：面板正常渲染态——时间/短 md5/统一服务端真分页/失败重试四件套', () => {
  // 2026-12-07 统一真分页：历史列表走 ConsoleTable manual 服务端分页（不再 ShowMoreRow append）。
  assert.match(panel, /formatHistoryTimestamp\(row\.entry\.lastModifiedAt\)/, '条目时间必须走纯函数归一（epoch/字符串双形态）');
  assert.match(panel, /shortMd5\(row\.entry\.md5\)/, '条目必须展示短 md5');
  assert.match(panel, /manual: true,[\s\S]{0,200}?pageSizeOptions: \[10, 20, 50\],[\s\S]{0,80}?showSizeChanger: true,[\s\S]{0,80}?visibility: 'always',/, '历史表必须接入统一服务端 ConsoleTable 分页');
  assert.match(panel, /const historyPageNum = Math\.max\(0, page - 1\);/, '后端 /history 接口为 0-based pageNum，必须将 1-based UI 页码减一');
  assert.match(panel, /pageNum: historyPageNum/, '服务端分页 query 必须使用计算出的 0-based pageNum');
  assert.doesNotMatch(panel, /<ShowMoreRow\b/, '数据表分页已统一到 ConsoleTable，不应残留 ShowMoreRow');
  // 2026-12-02：失败态收敛到 LoadFailureAlert（title 走 antd 6 新属性，重试按钮由组件统一提供）
  assert.match(panel, /<LoadFailureAlert[\s\S]{0,120}?title="历史列表未加载"/, '非 409 失败必须有独立失败态文案');
  assert.match(panel, /onRetry=\{retry\}/, '失败态必须带重试入口');
});

/*
 * ── 契约⑧（C5 色调分层）：md5 短码 = 机器读法胶囊、时间/操作人 = 背景信息 ──────
 * 对照主列表行（format 胶囊 / md5 chip 的 .infra-code-chip 跨页原语）：历史条目里
 * md5 是「版本指纹」这一辨识主体，套 chip；时间与操作人降 secondary——行的重点
 * 从「一排同灰文本」变成「版本指纹突出、背景信息退后」。
 */
test('契约⑧：md5 短码套 infra-code-chip 胶囊、时间戳降 secondary（色调分层）', () => {
  assert.match(
    panel,
    /className="infra-code-chip" title=\{`内容 md5 \$\{row\.entry\.md5\}`\}/,
    'md5 短码必须套跨页原语 chip（主列表行同款「机器读法」语言，零新 CSS），title 悬停给全串',
  );
  assert.match(
    panel,
    /<Typography\.Text[\s\S]{0,80}?type="secondary" style=\{\{ fontFamily: 'var\(--qh-mono\)', fontVariantNumeric: 'tabular-nums', whiteSpace: 'nowrap'/,
    '时间戳必须降 secondary（背景信息）且保持 --qh-mono 等宽（竖读对齐不回退）',
  );
});

/*
 * ── 契约⑨：一键回滚 API（2026-11-22，后端 POST /config-center/rollback 同波）──
 * 回滚从「拉 history-content → 编辑器草稿 → publish」三跳改为单端点：历史原文在
 * 服务端内部直达数据面，不经手浏览器往返。rollbackConfig 的函数名/参数名/签名是
 * 页面侧（工蚁5）的消费契约，逐字钉死。
 */
test('契约⑨：rollbackConfig 钉在 POST /rollback 上，五入参逐字段映射 + 抑制全局报错', () => {
  assert.match(api, /`\$\{BASE\}\/rollback`/, '回滚端点必须复用 BASE 拼 /rollback（独立前缀会脱离权限点）');
  const start = api.indexOf('export async function rollbackConfig');
  assert.ok(start >= 0, 'rollbackConfig 未导出（消费契约钉死的函数名）');
  const end = api.indexOf('\nexport ', start + 10);
  const rollbackFn = api.slice(start, end < 0 ? undefined : end);
  assert.match(
    rollbackFn,
    /rollbackConfig\(request: \{\s*namespaceId: string;\s*group: string;\s*dataId: string;\s*nid: string;\s*expectedMd5: string;\s*\}(?:,\s*options\?: \{ signal\?: AbortSignal \})?\): Promise<\{ md5: string \}>/,
    '签名必须逐字一致：参数名 request，五字段类型与返回 {md5: string} 钉死（页面侧按此接线）',
  );
  for (const param of ['namespaceId', 'group', 'dataId', 'nid', 'expectedMd5']) {
    assert.ok(rollbackFn.includes(`request.${param}`), `rollbackConfig 必须逐字段映射 ${param}`);
  }
  assert.match(rollbackFn, /Number\(request\.nid\)/, 'nid 契约是 string（HistoryEntry 同源），发 wire 前转 number');
  assert.match(rollbackFn, /suppressGlobalError: true/, '409/403 是业务语义态，必须 suppressGlobalError（调用方内嵌呈现，不与全局 toast 双报）');
  assert.match(rollbackFn, /data\?\.md5 \?\? ''/, 'md5 缺省容忍（服务端没回不编造），调用方按「未知」降级');
});

/** 契约⑨辅助：回滚的错误判定双通道（与 isDeleteConflict 同款形态）。 */
test('契约⑨：回滚冲突/生产拒判定函数只认 domainCode 区分语义', () => {
  assert.match(api, /domainCode === 'ROLLBACK_CONFLICT'/, 'isRollbackConflict 兜底判据必须是 ROLLBACK_CONFLICT 信封码');
  assert.match(api, /domainCode === 'PRODUCTION_ROLLBACK_FORBIDDEN'/, 'isProductionRollbackForbidden 只认 domainCode（403 双语义不并档）');
});

/*
 * 契约⑨-接线（2026-11-22 一键回滚页面侧）：查看抽屉「回滚到此版」直调 POST /rollback，
 * 旧「拉 history-content → seedDraft 编辑器 → publish」三跳删除。锁四件事：
 * 直调单端点（不经手历史原文）、expectedMd5 取查看路径留存的当前 ETag（必填契约，
 * 缺失时如实降级不盲发）、失败四分类走既有 notify 横幅（删除链同语言）、
 * 成功后刷新当前内容+ETag 与列表 md5 链。
 */
test('契约⑨-接线：页面直调 rollbackConfig 单端点，三跳路径（seedDraft/编辑器）不再出现在回滚链', () => {
  const page = read('../src/pages/ConfigCenterPage.tsx');
  const at = page.indexOf('const rollbackToHistory = useCallback');
  assert.ok(at > 0, '缺页面级 rollbackToHistory');
  const slice = page.slice(at, at + 2600);
  assert.match(slice, /await rollbackConfig\(\{/, '回滚必须直调 rollbackConfig（单端点）');
  assert.match(slice, /nid: history\.nid,/, '目标历史版必须取 history.nid');
  assert.match(slice, /expectedMd5: currentMd5,/, '乐观锁基准必须是当前内容 md5');
  assert.match(slice, /const currentMd5 = contentEtag \?\? pendingEntry\.md5 \?\? null;/, '基准来源必须是查看路径 ETag（列表 md5 兜底）');
  assert.match(slice, /无法安全回滚——刷新重开此配置后重试/, '基准缺失必须如实降级（契约必填，不盲发覆盖写）');
  assert.doesNotMatch(slice, /setEditTarget\(/, '回滚链不得再开编辑抽屉（三跳已删）');
  assert.doesNotMatch(slice, /seedDraft/, '回滚链不得再走 seedDraft 草稿路径');
  // 成功后刷新当前内容+ETag（下一轮乐观锁基准）与列表 md5 链（浏览坐标同 ns 才有意义）
  assert.match(slice, /openConfig\(pendingEntry, content\.namespaceId\);/, '成功后必须刷新当前内容+ETag');
  assert.match(slice, /loadEntries\(activeNamespaceId, activeGroup, keyword\);/, '成功后必须刷新列表 md5 链');
  // 失败分类：409 刷新出口 + 生产/public/历史不可用三态语义横幅（notify 单源）
  assert.match(slice, /isRollbackConflict\(error\)/, '页面必须消费 409 判别');
  assert.match(slice, /内容已被他人变更，请刷新后重试（回滚未执行）/, '409 文案必须是「刷新后重试」（契约口径）');
  assert.match(slice, /isProductionRollbackForbidden\(error\)/, '页面必须消费生产拒判别');
  assert.match(slice, /isHistoryNotAvailable\(error\)/, '页面必须消费历史不可用判别（与历史面板同语义）');
  // 查看路径留存 ETag（读路径此前解包丢弃——回滚乐观锁的数据源）
  assert.match(page, /(?:setContentEtag\(result\.etag \?\? null\)|contentEtag\s*=\s*contentQuery\.isFetching \? null : contentQuery\.data\?\.etag \?\? null)/, 'openConfig 必须留存当前内容 ETag');
});

test('契约⑨-接线：抽屉回滚不再拉 history-content（原文不经手浏览器），loading 覆盖全程', () => {
  const at = drawer.indexOf('const rollbackToHistory = React.useCallback');
  assert.ok(at > 0, '缺抽屉级 rollbackToHistory');
  const slice = drawer.slice(at, at + 700);
  assert.doesNotMatch(slice, /getConfigHistoryContent/, '回滚链不得拉历史原文（服务端内部直达，浏览器往返纯浪费）');
  assert.match(slice, /await onRollbackDraft\(entry\);/, '抽屉必须 await 页面回调（loading 覆盖请求全程）');
  assert.match(drawer, /onRollbackDraft\?: \(history: ConfigHistoryEntry\) => void \| Promise<void>;/, '回调签名必须只带 history（单端点坐标+nid 足够）');
});

/*
 * ── 契约⑩：auditOpType 扩 ROLLBACK（2026-11-22 回滚入审计的读取面兼容）──
 * 后端 op_type 列与读取面全透传（无枚举拒绝链），安全扩第三值；旧行/未知值兜底
 * PUBLISH 不变。类型同步放宽，消费方（发布流水抽屉）补 ROLLBACK 档时无需再动 api。
 */
test('契约⑩：auditOpType 三值归一——ROLLBACK 显式识别、旧行兜底 PUBLISH 不变', () => {
  assert.match(api, /'PUBLISH' \| 'DELETE' \| 'ROLLBACK'/, 'auditOpType 返回类型必须含 ROLLBACK');
  assert.match(
    api,
    /normalized === 'DELETE' \? 'DELETE' : normalized === 'ROLLBACK' \? 'ROLLBACK' : 'PUBLISH'/,
    '归一顺序：DELETE/ROLLBACK 显式识别，其余（缺省/null/未知值/旧行）兜底 PUBLISH',
  );
});

test('契约⑤：抽屉历史入口常驻（不与可选能力挂钩）+ 历史版标注 + 返回当前版', () => {
  // 按钮不在 onCompare/onNavigateAdjacent 等可选 prop 的条件块里——常驻（能力探测透明）
  assert.match(drawer, /<DrawerPanelToggle label="历史" open=\{historyListOpen\}/, '历史按钮必须是常驻 toggle（开=收起历史）');
  // 2026-12-03 收编：开合钮共用 DrawerPanelToggle（aria-expanded={open} 在组件内）。
  assert.match(drawer, /<DrawerPanelToggle label="历史" open=\{historyListOpen\}/, 'toggle 按钮未接线历史面板状态');
  assert.match(drawer, /aria-expanded=\{open\}/, 'toggle 组件必须暴露 aria-expanded');
  assert.match(drawer, /历史版 · \{formatHistoryTimestamp\(activeHistory\.lastModifiedAt\)\}/, '历史版头部必须标注「历史版 · 时间」');
  assert.match(drawer, /返回当前版/, '历史版必须有「返回当前版」按钮');
  assert.match(drawer, /setActiveHistory\(entry\)/, '点选历史条目必须切换 activeHistory');
  assert.match(drawer, /getConfigHistoryContent\(/, '抽屉必须接线历史原文加载');
  assert.match(drawer, /displayed: ConfigContent \| null = activeHistory \? historyContent : content/, '展示对象必须历史版优先（displayed 派生）');
});

test('契约⑥（防串台）：换配置/关抽屉必须重置历史态', () => {
  // Drawer destroyOnHidden 只销毁 children DOM，组件 state 残留会让上一条配置的
  // 历史版「串台」到下一条——必须有显式重置 effect
  assert.match(
    drawer,
    /\[open, content\?\.namespaceId, content\?\.group, content\?\.dataId\]/,
    '重置 effect 必须同时依赖 open 与配置三段坐标',
  );
});

/*
 * ── 契约⑦：历史操作人（2026-11-20 W-CFG-FE 批次 C3，后端契约可选下发）──
 * 「谁在什么时候改的」是历史面板最被问的问题。契约：HistoryEntry 可选带
 * srcUser/srcIp/opType；数据面给不了时缺省/null——展示层全空不显示该段，
 * 绝不编造「系统/未知」充当操作人（诚实降级）。
 */

test('契约⑦：ConfigHistoryEntry 可选操作人三字段（null 容忍写进类型）', () => {
  for (const field of ['srcUser', 'srcIp', 'opType']) {
    assert.match(api, new RegExp(`${field}\\?: string \\| null;`), `ConfigHistoryEntry 缺可选字段 ${field}（或不容忍 null——旧数据面不给时 tsc 逼人写 ! 断言）`);
  }
});

test('契约⑦：条目渲染走 historyActorText 纯函数，全空不渲染该段', () => {
  assert.match(panel, /const actor = historyActorText\(row\.entry\);/, '操作人段拼装必须走纯函数（有单测，不得内联三元拼串）');
  assert.match(panel, /actor\s*\?/, '全空必须不渲染该段（空段占位=伪造「没人」的观感）');
  assert.match(panel, /\{actor\}/, '渲染的必须是拼装结果本身（title 与正文同源）');
});

test('historyActorText：全形「操作人 user（ip） · opType」与三种单边降级', () => {
  assert.equal(
    historyActorText({ srcUser: 'zhang.san', srcIp: '10.0.0.9', opType: 'PUBLISH' }),
    '操作人 zhang.san（10.0.0.9） · PUBLISH',
  );
  // 全空 → 空串（展示层据此不渲染）
  assert.equal(historyActorText({}), '');
  assert.equal(historyActorText({ srcUser: null, srcIp: null, opType: null }), '');
  // 缺 ip：去括号不硬凑
  assert.equal(historyActorText({ srcUser: 'ops', opType: 'IMPORT' }), '操作人 ops · IMPORT');
  // 缺 user：占 — 但 ip 仍在（来源可信）
  assert.equal(historyActorText({ srcIp: '10.0.0.9' }), '操作人 —（10.0.0.9）');
  // 仅 opType：不硬凑「操作人」前缀
  assert.equal(historyActorText({ opType: 'PUBLISH' }), 'PUBLISH');
});

/*
 * ── 纯函数直测（history.ts 零依赖，可 import）──────────────────────
 */

test('formatHistoryTimestamp：epoch millis 补零格式化为 YYYY-MM-DD HH:mm:ss', () => {
  const millis = new Date(2026, 10, 20, 9, 5, 3).getTime();
  assert.equal(formatHistoryTimestamp(millis), '2026-11-20 09:05:03');
});

test('formatHistoryTimestamp：纯数字字符串（后端序列化丢类型）转 number 再格式化', () => {
  const millis = new Date(2025, 0, 2, 23, 59, 59).getTime();
  assert.equal(formatHistoryTimestamp(String(millis)), '2025-01-02 23:59:59');
});

test('formatHistoryTimestamp：已格式化字符串与非法值原样返回（不编造）', () => {
  assert.equal(formatHistoryTimestamp('2026-11-20 10:00:00'), '2026-11-20 10:00:00');
  assert.equal(formatHistoryTimestamp('not-a-date'), 'not-a-date');
  assert.equal(formatHistoryTimestamp(Number.NaN), 'NaN');
});

test('shortMd5：32 位截前 8；不足 8 位原样（不补零）', () => {
  assert.equal(shortMd5('0123456789abcdef0123456789abcdef'), '01234567');
  assert.equal(shortMd5('abc'), 'abc');
  assert.equal(shortMd5(''), '');
});
