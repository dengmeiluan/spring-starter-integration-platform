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
  assert.match(panel, /isHistoryNotAvailable\(error\)/, '面板 catch 必须走 isHistoryNotAvailable 分流——裸 409 字符串匹配会把网络故障也当降级');
  assert.match(panel, /result\.available !== false|!result\.available/, '200 体的 available=false 防御位必须接线');
});

test('契约④：面板正常渲染态——时间/短 md5/显示更多/失败重试四件套', () => {
  assert.match(panel, /formatHistoryTimestamp\(entry\.lastModifiedAt\)/, '条目时间必须走纯函数归一（epoch/字符串双形态）');
  assert.match(panel, /shortMd5\(entry\.md5\)/, '条目必须展示短 md5');
  assert.match(panel, /显示更多/, '分页口径是「前 10 条 + 显示更多」（append 范式），不是页码翻页');
  assert.match(panel, /load\(page \+ 1, true\)/, '「显示更多」必须追加下一页');
  assert.match(panel, /message="历史列表未加载"/, '非 409 失败必须有独立失败态文案');
  assert.match(panel, /onClick=\{retry\}/, '失败态必须带重试入口');
});

test('契约⑤：抽屉历史入口常驻（不与可选能力挂钩）+ 历史版标注 + 返回当前版', () => {
  // 按钮不在 onCompare/onNavigateAdjacent 等可选 prop 的条件块里——常驻（能力探测透明）
  assert.match(drawer, /'收起历史' : '历史'/, '历史按钮必须是常驻 toggle（开=收起历史）');
  assert.match(drawer, /aria-expanded=\{historyListOpen\}/, 'toggle 按钮必须暴露 aria-expanded');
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
  assert.match(panel, /const actor = historyActorText\(entry\);/, '操作人段拼装必须走纯函数（有单测，不得内联三元拼串）');
  assert.match(panel, /\{actor \? \(/, '全空必须不渲染该段（空段占位=伪造「没人」的观感）');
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
