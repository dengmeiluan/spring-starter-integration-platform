import assert from 'node:assert/strict';
import fs from 'node:fs';
import test from 'node:test';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { stripComments } from './helpers/sourceText.ts';
// 2026-11-21 W-F1：md5 比对纯函数直测（不含 DOM——纯函数独立 .ts 文件才可被
// node:test import；放 .tsx 里 JSX 无转译环境，直测无从谈起）。
import { staleListenerIndexes } from '../src/features/config-center/listenerMd5.ts';

/*
 * 配置监听者消费的契约锁（2026-11-20 W-CFG-FE 批次 C2，后端 W-CFG-BE 已落地）。
 *
 * <h3>为什么读源码而不是渲染 DOM</h3>
 * 与 configCenterHistory.test.ts 同一判据：antd Alert + React 组件树在 node:test
 * 无浏览器环境，为「降级文案在不在、行字段显没显」拉起整套 JSX 得不偿失。这里锁
 * 四层接线——API 契约（URL/参数映射/409 判定/全局错误抑制/响应归一）、面板 409
 * 降级与正常渲染、抽屉常驻钮 + 互斥 + 防串台重置。一律先 stripComments（注释文化
 * 会把同样的字面量写进解释文字，不去注释就是假绿）。
 *
 * <h3>mock api 契约（200 体）</h3>
 * {available:true, namespaceId, group, dataId, listeners:[{ip, appName, agent,
 * md5, status}]}——五字段全可空（null=没回填），UI 按字段级降级渲染不炸不伪造。
 */

const here = path.dirname(fileURLToPath(import.meta.url));
const read = (rel: string) => stripComments(
  fs.readFileSync(path.resolve(here, rel), 'utf8'),
).replace(/\r\n/g, '\n');
const api = read('../src/api/configCenter.ts');
const panel = read('../src/features/config-center/ConfigListenersPanel.tsx');
const drawer = read('../src/features/config-center/ConfigContentDrawer.tsx');

/* ── ① API 契约 ─────────────────────────────────────────────────────── */

test('契约①：fetchConfigListeners 落在钉死的 URL 上，坐标三段逐字段映射', () => {
  assert.match(api, /`\$\{BASE\}\/listeners`/, '端点必须复用 BASE 拼 /listeners（独立前缀会脱离权限点）');
  assert.match(api, /export async function fetchConfigListeners\(/, 'fetchConfigListeners 未导出（契约钉的函数名）');
  // 锚在 listeners 函数体内逐字段断言（api 里 history/search-content 也有 params.*，裸查会误满足）
  const at = api.indexOf('export async function fetchConfigListeners(');
  assert.ok(at > 0, '找不到 fetchConfigListeners 函数体');
  const body = api.slice(at, at + 900);
  for (const param of ['namespaceId', 'group', 'dataId']) {
    assert.ok(body.includes(`params.${param}`), `坐标 ${param} 没有逐字段映射——漏映射时 tsc 不报（apiParamMappingContracts 同款事故）`);
  }
  // 409 是能力探测不是故障：全局 toast 一弹，内嵌降级就成了二次噪音
  assert.ok(body.includes('suppressGlobalError: true'), 'listeners 端点必须 suppressGlobalError（内嵌降级不与全局 toast 双报）');
});

test('契约①：响应逐字段归一——坐标缺省回落请求参数、listeners 判 Array.isArray、available 防御位', () => {
  const at = api.indexOf('export async function fetchConfigListeners(');
  const body = api.slice(at, at + 1600);
  assert.match(body, /namespaceId: data\?\.namespaceId \?\? params\.namespaceId/, '响应没回显坐标时必须回落请求参数（不拿到 undefined 坐标）');
  assert.match(body, /Array\.isArray\(data\?\.listeners\) \? data\.listeners : \[\]/, 'listeners 必须判 Array.isArray——旧网关塌成 null 时渲染崩');
  assert.match(body, /available: data\?\.available !== false/, 'available 防御位必须接线（200 体声明不支持时走降级，不落空列表）');
});

test('契约②：409 判定双通道（httpStatus 主判、domainCode 兜底）', () => {
  assert.match(api, /export function isListenerNotAvailable\(/, 'isListenerNotAvailable 判定函数缺失');
  const at = api.indexOf('export function isListenerNotAvailable(');
  const body = api.slice(at, at + 400);
  assert.match(body, /httpStatus === 409/, '主判据必须是 HTTP 409');
  assert.match(body, /domainCode === 'LISTENER_NOT_AVAILABLE'/, '兜底判据必须是 LISTENER_NOT_AVAILABLE 信封码');
});

/* ── ② 面板降级与渲染 ──────────────────────────────────────────────── */

test('契约③：面板 409 降级文案存在且分流走 isListenerNotAvailable（不伪造空列表）', () => {
  assert.ok(panel.includes('该数据面不支持监听者查询'), '409 降级必须给出这条诚实文案（任务钉的口径：版本/端点形态受限）');
  assert.match(panel, /isListenerNotAvailable\(error\)/, '面板 catch 必须走 isListenerNotAvailable 分流——裸 409 字符串匹配会把网络故障也当降级');
  assert.match(panel, /!result\.available/, '200 体的 available=false 防御位必须接线');
  // 失败 ≠ 空列表：非 409 失败必须有独立失败态 + 重试，绝不渲染成「暂无监听者」
  assert.match(panel, /title="监听者列表未加载"/, '非 409 失败缺独立失败态文案（2026-12-02 收敛到 LoadFailureAlert，标题走 antd 6 title）');
  assert.match(panel, /description="暂无监听者"/, '空态文案缺失（2026-12-02 起空态走 EmptyState）');
});

test('契约④：头部排障语义 + 行五字段渲染（ip/appName mono、agent title 全文、status 徽标、md5 截断）', () => {
  // 头部一句排障语义（任务钉的口径）：md5 不一致 = 未生效
  assert.match(panel, /md5 与服务端不一致 = 该实例还没收到最新配置（未生效）/, '头部缺排障口径（这面板回答的是「哪些实例没收到」，不是「谁订阅了」）');
  // 五字段全渲染（null 容忍在 ⑤ 钉）
  assert.match(panel, /listener\.ip \?\? '—'/, 'ip 缺失没有 — 占位（行坐标丢失可扫读性）');
  assert.match(panel, /listener\.appName \?\? '—'/, 'appName 缺失没有 — 占位');
  assert.match(panel, /title=\{listener\.agent\}/, 'agent 必须 title 给全文（行内截断显示）');
  assert.match(panel, /listener\.status[\s\S]{0,40}?\?\s*<SemanticTag/, 'status 必须条件渲染（null 不编造）');
  assert.match(panel, /<SemanticTag tone="neutral"/, 'status 没走 SemanticTag（本页徽标语言）');
  assert.match(panel, /shortMd5\(listener\.md5\)/, 'md5 必须截短显示（shortMd5 与历史面板同源）');
  // 2026-11-21 W-F1：md5 的 title 升级为三元——stale 行给「与服务端不一致」判据，
  // 非 stale 行仍给全串（比对用）；两分支都必须含实例 md5 本串，不截断到短码。
  assert.match(
    panel,
    /title=\{stale\.has\(index\)[\s\S]*?实例 md5 \$\{listener\.md5\} 与服务端当前内容不一致[\s\S]*?:\s*listener\.md5\}/,
    'md5 截短后 title 必须给全串（比对用）；stale 行还须说明判据',
  );
});

test('契约④：空态诚实——「没有客户端订阅」不与失败/降级混流', () => {
  assert.match(panel, /该配置当前没有客户端订阅（数据面返回空列表）/, '空态必须说明这是数据面返回的空列表——不是没加载/不支持');
  // 渲染顺序钉死：空态在 failed/unavailable 之后（前面的态优先，空列表才是真空）
  const order = [
    panel.indexOf('该数据面不支持监听者查询'),
    panel.indexOf('title="监听者列表未加载"'),
    panel.indexOf('description="暂无监听者"'),
  ];
  assert.ok(order[0] > 0 && order[1] > 0 && order[2] > 0, '三态文案必须齐备');
  assert.ok(order[0] < order[1] && order[1] < order[2], '降级/失败/空态的判定顺序被改——空列表会被 409 或失败短路冒充');
});

/* ── ③ 抽屉接线 ───────────────────────────────────────────────────── */

test('契约⑤：抽屉「监听者」钮常驻（能力透明）+ 与「历史」互斥', () => {
  // 常驻 toggle（开=收起监听者），不在可选 prop 条件块里——与历史钮同一口径
  assert.match(drawer, /<DrawerPanelToggle label="监听者" open=\{listenersOpen\}/, '监听者按钮必须是常驻 toggle（开=收起监听者）');
  assert.match(drawer, /aria-expanded=\{open\}/, 'toggle 组件必须暴露 aria-expanded');
  // disabled 判据同历史钮（没内容=没坐标可查）
  const at = drawer.indexOf('<DrawerPanelToggle label="监听者"');
  assert.ok(at > 0, '找不到监听者按钮');
  const btnSlice = drawer.slice(at, at + 200);
  assert.match(btnSlice, /disabled=\{!content\}/, 'disabled 判据必须是 !content（与历史钮同款）');
  // 2026-12-03 收编：面板互斥由 setPanel/togglePanel 单源维护（此前每个按钮手写 4×3 关闭）。
  assert.match(drawer, /const togglePanel = \(key: DrawerPanelKey\) => setPanel\(openPanelKey === key \? null : key\);/, '面板互斥未走单源 togglePanel');
  // 渲染位接线：listeners 面板挂在 history ? : 之后、<pre> 之前（同一渲染位三态切换）
  assert.match(drawer, /listenersOpen \? \(\s*<ConfigListenersPanel/, '监听者面板没有接进原文渲染位');
});

test('契约⑥（防串台）：换配置/关抽屉必须重置监听者面板态', () => {
  // Drawer destroyOnHidden 只销毁 children DOM，组件 state 残留会让上一条配置的
  // 监听者面板「串台」到下一条——重置 effect 必须收全部面板（setPanel(null)）。
  const at = drawer.indexOf('setPanel(null);');
  assert.ok(at > 0, '找不到重置 effect');
  const slice = drawer.slice(at, at + 400);
  assert.match(slice, /\}, \[open, content\?\.namespaceId, content\?\.group, content\?\.dataId\]\);/, '重置 effect 必须同时依赖 open 与配置三段坐标（历史面板同款判据）');
  assert.match(drawer, /setListenersOpen\(key === 'listeners'\)/, '面板状态收口未覆盖监听者（重置会串台）');
  // 负向：手写「开一个关三个」与手写 toggle 不得回潮（2026-12-03 收编判例）
  assert.doesNotMatch(drawer, /setHistoryListOpen\(false\);\s*setListenersOpen\(false\);/, '手写互斥关闭回潮——应走 setPanel');
  assert.doesNotMatch(drawer, /setListenersOpen\(\(current\) => !current\)/, '手写 toggle 回潮——应走 togglePanel');
});

/* ── ④ md5 自动比对（2026-11-21 W-F1：纯函数行为 + 面板接线） ──────── */

test('纯函数①：服务端基准缺席（undefined/null/空白）→ 空集——拿不到基准绝不造对比', () => {
  const listeners = [{ ip: '10.0.0.1', md5: 'aaa' }, { ip: '10.0.0.2', md5: 'bbb' }];
  assert.equal(staleListenerIndexes(listeners, undefined).size, 0, 'undefined 基准必须给空集');
  assert.equal(staleListenerIndexes(listeners, null).size, 0, 'null 基准必须给空集（旧网关无 ETag）');
  assert.equal(staleListenerIndexes(listeners, '').size, 0, '空串基准必须给空集');
  assert.equal(staleListenerIndexes(listeners, '   ').size, 0, '空白串基准必须给空集');
  assert.equal(staleListenerIndexes([], 'abc').size, 0, '空列表天然空集');
});

test('纯函数②：实例 md5 未回填不计入——「没给」≠「未生效」，不伪造警示', () => {
  const listeners = [{ ip: 'a' }, { ip: 'b', md5: null }, { ip: 'c', md5: '' }, { ip: 'd', md5: '   ' }];
  assert.equal(staleListenerIndexes(listeners, 'aaa').size, 0, '未回填行全部不计入不一致集合');
});

test('纯函数③：大小写/首尾空白归一比对，同值异形不误判；真不一致索引入集', () => {
  const listeners = [
    { ip: 'a', md5: 'ABCDEF12' },       // 与基准同值（大小写异形）→ 不入集
    { ip: 'b', md5: 'abcdef12\n' },     // 首尾空白异形 → 不入集
    { ip: 'c', md5: 'ffffffff' },       // 真不一致 → 入集（索引 2）
    { ip: 'd', md5: 'ABCDEF12' },       // 再次一致 → 不入集
  ];
  const stale = staleListenerIndexes(listeners, 'abcdef12');
  assert.deepEqual([...stale].sort(), [2], '只有真不一致的行进入集合（索引口径与渲染行序一致）');
});

test('纯函数③b：ETag 带引号基准与裸 hex 实例 md5 跨通道比对不误报（波9 兵蚁 P0-1）', () => {
  // HTTP ETag 头按 RFC 7232 形如 "hex" 原样透传，listener.md5 是裸 hex——不剥成对
  // 引号则所有回填 md5 的实例全部误报「未生效」（狼来了告警）。
  const listeners = [
    { ip: 'a', md5: 'abcdef12' },       // 与基准同值（基准带引号）→ 不入集
    { ip: 'b', md5: 'ffffffff' },       // 真不一致 → 入集（索引 1）
  ];
  const stale = staleListenerIndexes(listeners, '"ABCDEF12"');
  assert.deepEqual([...stale].sort(), [1], '带引号 ETag 基准剥成对引号后与裸 hex 等价');
});

test('接线④：面板自拉 ETag 做基准 + staleListenerIndexes 接线 + 头部「未生效 N/M」汇总', () => {
  // 基准来源：页面 openConfig 把 getConfigContent 的 etag 解包丢弃（查看器 props 链没有），
  // 面板必须自己拉（ConfigEditDrawer「打开时自拉原文+ETag」同款先例）
  assert.match(panel, /import \{\s*fetchConfigListeners,\s*getConfigContent,/, '面板必须引入 getConfigContent（自拉 ETag 基准）');
  assert.match(panel, /import \{ staleListenerIndexes \} from '\.\/listenerMd5';/, '比对必须走独立纯函数（node:test 可直测）');
  assert.match(panel, /staleListenerIndexes\(listeners, serverMd5\)/, '纯函数必须以 listeners+serverMd5 接线');
  // 头部汇总（任务钉的口径）：有基准才显示，分母是「可比数」而不是订阅总数
  assert.match(panel, /自动比对：未生效 \{stale\.size\}\/\{comparable\}/, '头部缺「未生效 N/M」汇总');
  assert.match(panel, /listener\.md5\?\.trim\(\)\)\.length/, '可比数分母必须只数有 md5 的行（未回填不计入分母）');
  // 行级警示档：不一致行 md5 挂 --infra-warning（与查看器校验 warn 行号槽同一令牌）
  assert.match(panel, /var\(--infra-warning\)/, '不一致行 md5 必须挂警示档令牌');
  assert.match(panel, /与服务端当前内容不一致（该实例未收到最新配置）/, '不一致行 title 必须说明判据（悬停可读）');
});

test('接线⑤：etag 拉取失败诚实降级 + epoch 防串台', () => {
  // 拿不到基准 = 退回人眼比对现状：catch → setServerMd5(null)（纯函数对 null 给空集）
  assert.match(panel, /setServerMd5\(etag\)/, 'etag 到货必须落地（着色驱动）');
  assert.ok(panel.includes('setServerMd5(null);'), 'etag 拉取失败必须回 null（不造对比）');
  // 防串台：换配置时上一个 etag 晚到不许写进新面板（ConfigDiffDrawer ignoreEpochRef 同范式）
  assert.match(panel, /etagEpochRef/, 'etag 后台拉取必须有 epoch 防串台');
  assert.match(panel, /etagEpochRef\.current !== epoch/, '晚到的 etag 回包必须被 epoch 作废');
});

test('接线⑥：监听者表统一走 ConsoleTable 真分页（全量数据入表 + 20/页 + 切页长 + 零 localStorage）', () => {
  assert.match(panel, /const listenerRows = listeners\.map\(\(listener, index\) => \(\{ listener, index \}\)\);/, '监听者表应将全量监听者交给 ConsoleTable 以支持全集排序与检索');
  assert.match(
    panel,
    /tableId="config\|listeners"[\s\S]{0,420}?pagination=\{\{ pageSize: 20, pageSizeOptions: \[10, 20, 50\], showSizeChanger: true, visibility: 'always' \}\}/,
    '监听者表未接入统一 ConsoleTable 分页（20/页 + [10,20,50] + always）',
  );
  assert.doesNotMatch(panel, /<ShowMoreRow\b/, '数据表分页已统一到 ConsoleTable，不应残留 ShowMoreRow');
  // 零新 localStorage 键（任务纪律）
  assert.ok(!panel.includes('localStorage'), '监听者面板不得落盘新 localStorage 键');
});
