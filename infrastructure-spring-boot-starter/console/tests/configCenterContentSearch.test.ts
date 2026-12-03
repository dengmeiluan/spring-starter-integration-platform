import assert from 'node:assert/strict';
import fs from 'node:fs';
import test from 'node:test';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { stripComments } from './helpers/sourceText.ts';
import { splitLiteralHits } from '../src/utils/highlightText.ts';
import { contentDownloadExtension, contentDownloadFilename } from '../src/features/config-center/contentExport.ts';

/*
 * 配置内容检索 + 原文下载的契约锁（2026-11-20 W-CFG-FE 批次：C1 + C4）。
 *
 * <h3>为什么读源码而不是渲染 DOM</h3>
 * 与 configCenterHistory.test.ts 同一判据：antd Select/Alert + React 组件树在
 * node:test 无浏览器环境，为「模式切换在不在、密钥行显不显内容」拉起整套 JSX
 * 得不偿失。这里锁四层接线——API 契约（URL/参数映射/响应归一/全局错误抑制）、
 * 页面模式切换与空词守卫、面板渲染纪律（头部诚实标注/密钥行不显内容）、
 * 纯函数直测（分段高亮/下载文件名）。一律先 stripComments（注释文化会把同样
 * 的字面量写进解释文字，不去注释就是假绿）。后端 REST 由另一工蚁按同一契约
 * 实现——本文件即「mock api 契约」的机械化：响应字段缺/null/类型漂移时 UI 不炸。
 */

const here = path.dirname(fileURLToPath(import.meta.url));
const read = (rel: string) => stripComments(
  fs.readFileSync(path.resolve(here, rel), 'utf8'),
).replace(/\r\n/g, '\n');
const api = read('../src/api/configCenter.ts');
const page = read('../src/pages/ConfigCenterPage.tsx');
const panel = read('../src/features/config-center/ContentSearchPanel.tsx');
const drawer = read('../src/features/config-center/ConfigContentDrawer.tsx');

/* ── C1·① API 契约 ─────────────────────────────────────────────────── */

test('C1-①：searchContent 落在钉死的 URL 上，keyword 必发、namespaceId 可选不发', () => {
  assert.match(api, /`\$\{BASE\}\/search-content`/, '端点必须复用 BASE 拼 /search-content（独立前缀会脱离权限点）');
  assert.match(api, /export async function searchContent\(/, 'searchContent 未导出（契约钉的函数名）');
  // 逐字段映射：漏映射时 tsc 不报（apiParamMappingContracts 同款事故）
  assert.ok(api.includes('params.keyword'), 'keyword 必须显式映射——必发参数');
  assert.match(api, /params\.namespaceId \? \{ namespaceId: params\.namespaceId \} : \{\}/, 'namespaceId 必须空值不发（空串会变成「限定空命名空间」的假筛选）');
});

test('C1-①：响应逐字段归一——数组判 Array.isArray、布尔判 === true（缺字段不炸不伪造）', () => {
  assert.match(api, /Array\.isArray\(data\?\.matches\) \? data\.matches : \[\]/, 'matches 必须判 Array.isArray——旧网关塌成 null 时渲染崩');
  assert.match(api, /Array\.isArray\(data\?\.errors\) \? data\.errors : \[\]/, 'errors 必须判 Array.isArray');
  assert.match(api, /data\?\.truncated === true/, 'truncated 必须显式 === true——缺字段兜底 false（不把「没说」当「没截断」的反向谎）');
  // 检索失败由结果面板内嵌呈现（failed 态 + 重试），不与全局 toast 双报（历史端点同裁决）
  assert.ok(api.includes('suppressGlobalError: true'), 'searchContent 必须 suppressGlobalError');
});

test('C1-①：契约类型字段齐备（secretLine 密钥行语义写进类型）', () => {
  for (const field of ['scannedConfigs', 'truncated', 'durationMs', 'errors']) {
    assert.ok(api.includes(field), `ConfigContentSearchResult 缺契约字段 ${field}`);
  }
  assert.match(api, /secretLine: boolean;/, 'ConfigContentMatch 必须有 secretLine（密钥行只回坐标的判据位）');
  assert.match(api, /preview: string;/, 'ConfigContentMatch 必须有 preview');
});

test('R151：searchContent 收可选 signal 且透传 axios 层，与长任务预算共存', () => {
  // in-flight 抑制的服务端半：cancelled 只丢响应，500 份重扫照跑；
  // signal 传进 request.get 的 config 才能真正断开连接（axios 原生 timeout/signal 互不吞）。
  assert.match(api, /signal\?: AbortSignal;/, 'searchContent 缺可选 signal 参数（调用方无从 abort）');
  // 2026-11-25：断言从「钉死 60_000」改为「必须用长任务预算常量」——
  // 守的是「放宽超时」这个意图，不是某个具体毫秒数（数字会随预算口径漂）。
  assert.match(
    api,
    /timeout: LONG_TASK_TIMEOUT_MS,\s*\n\s*suppressGlobalError: true,\s*\n\s*signal: params\.signal,/,
    'signal 没有透传进 axios config（或透传时挤掉了长任务预算/suppressGlobalError 既有配置）',
  );
});

/* ── C1·② 模式切换与空词守卫（页面层） ─────────────────────────────── */

test('C1-②：工具栏模式切换「按坐标 / 按内容」，坐标模式既有 Input 原样保留', () => {
  assert.match(page, /aria-label="主检索模式（按坐标或按内容）"/, '模式切换缺 aria-label（读屏拿不到名字）');
  for (const option of ["{ value: 'coord', label: '按坐标' }", "{ value: 'content', label: '按内容' }"]) {
    assert.ok(page.includes(option), `缺模式选项「${option}」`);
  }
  // 坐标模式 Input 不许被模式切换改写：placeholder 字面量仍在（searchA11y 同款锚）
  assert.match(page, /placeholder="搜索 Data ID（跨页检索，不含内容）"/, '坐标模式的 Data ID 搜框被改掉——深链/防抖链应零变化');
});

test('C1-②：内容模式与 xns 面板互斥——同屏只许一个「替代主列表」的结果视图', () => {
  assert.match(page, /hidden=\{xnsMode \|\| searchMode === 'content'\}/, '主列表 hidden 判据没含内容模式——两个结果列表会并排');
  // 切内容模式退出 xns
  const modeAt = page.indexOf(`aria-label="主检索模式（按坐标或按内容）"`);
  assert.ok(modeAt > 0, '找不到模式切换 Select');
  const modeSlice = page.slice(modeAt, modeAt + 700);
  assert.match(modeSlice, /if \(value === 'content'\) \{\s*setXnsMode\(false\);/, '切「按内容」没有退出 xns 模式');
  // 开 xns 退内容模式（锚在全命名空间按钮，别处的 setSearchMode 不算数）
  const xnsAt = page.indexOf('title="跨全部命名空间按 group / dataId 检索');
  assert.ok(xnsAt > 0, '找不到「全命名空间」开关');
  const xnsSlice = page.slice(xnsAt - 800, xnsAt);
  assert.match(xnsSlice, /setXnsMode\(true\);\s*setSearchMode\('coord'\);/, '开「全命名空间」没有退回坐标模式');
});

test('C1-②：空关键词不发起检索；防抖 300ms 与坐标模式同节奏', () => {
  assert.match(
    page,
    /if \(searchMode !== 'content' \|\| !kw\) \{\s*setContentResult\(null\);/,
    '缺空词守卫——空关键词会把「逐份扫描」的全量请求误触发，且退出模式必须清面板',
  );
  assert.match(page, /window\.setTimeout\(\(\) => setDebouncedContentKeyword\(contentKeyword\), 300\)/, '内容检索词缺 300ms 防抖');
});

test('C1-②：失败绝不落成「0 命中」——独立 failed 态 + 重试信号', () => {
  assert.match(page, /setContentResult\(null\);[\s\S]{0,320}setContentSearchFailed\(true\);/, '检索失败必须置 failed 态（落 0 命中=把「没搜成」画成「没有」）');
  // 2026-11-24（并行会话·可取消检索）：用户主动 abort ≠ 失败——落 cancelled，
  // 面板给「已取消 + 重新检索」；只有未 abort 的拒绝才进 failed。
  assert.match(page, /controller\.signal\.aborted[\s\S]{0,120}setContentSearchCancelled\(true\)/);
  assert.match(page, /onRetry=\{\(\) => setContentSearchSeq\(\(seq\) => seq \+ 1\)\}/, '失败态必须带重试入口（seq 自增触发重跑——词没变也要能重发）');
});

test('R151：检索 effect 持 AbortController，cleanup abort 且 cancelled 双保险保留', () => {
  // 页面半：防抖只管「停手才发」，继续输入/切命名空间仍叠加 60s 档重扫——
  // effect cleanup 必须 abort 上一次在途请求（断连接），cancelled 继续守渲染层。
  // 2026-11-22 波14 W-A6·任务3：调用形状加 group（分组过滤进同一 effect/同一 abort 纪程）。
  assert.match(page, /const controller = new AbortController\(\);/, 'effect 缺 AbortController');
  assert.match(
    page,
    /searchContent\(\{\s*keyword: kw,\s*namespaceId: activeNamespaceId \?\? undefined,\s*group: contentSearchGroup \?\? undefined,\s*signal: controller\.signal,\s*\}\)/,
    'searchContent 调用没传 controller.signal（abort 无从抵达 axios 层）',
  );
  assert.match(
    page,
    /return \(\) => \{\s*cancelled = true;\s*controller\.abort\(\);\s*\};/,
    'cleanup 必须 cancelled 与 abort 双置（渲染层/服务端压力层各自保留）',
  );
});

/*
 * 任务3（2026-11-22 波14 W-A6）：searchContent 发 group——REST 已支持（Controller
 * 的 group 可选参数），api 层透传 + 页面分组下拉（选项复用 groupSelectSource，
 * ns 级坐标随切命名空间清空，不落 cc-group 深链——内容检索是会话性动作）。
 */
test('任务3：searchContent 透传 group——api 空值不发 + 页面分组下拉同源 groupSelectSource', () => {
  assert.match(api, /group\?: string;/, 'searchContent 缺可选 group 参数');
  assert.match(api, /params\.group \? \{ group: params\.group \} : \{\}/, 'group 必须空值不发（空串=限定空分组的假筛选）');
  // 页面下拉：aria 锚 + 选项源与坐标模式分组下拉同一份事实源
  assert.match(page, /aria-label="按分组缩小内容检索范围"/, '缺内容检索分组下拉');
  assert.match(page, /options=\{groupSelectSource\.map/, '分组选项必须复用 groupSelectSource（不另造第二份分组事实源）');
  // 切 ns 清分组（分组是 ns 级坐标，旧 ns 的组在新 ns 发出去必然空集）
  assert.match(page, /useEffect\(\(\) => \{\s*setContentSearchGroup\(null\);\s*\}, \[activeNamespaceId\]\)/, '切命名空间必须清内容检索分组');
  // 会话性动作不进深链（cc-group 是坐标检索的浏览位置语义）
  assert.doesNotMatch(page, /cc-group[^']*contentSearchGroup/, '内容检索分组不得写进 cc-group 深链');
});

test('C1-②：点击命中走 openConfig 同链，坐标 ns 以命中行为准（跨命名空间）', () => {
  // 合成最小 ConfigEntry（openGroupDiffDetail 同款范式）+ 命中 ns 作为可选参
  assert.match(
    page,
    /openConfig\(\s*\{ dataId: match\.dataId, group: match\.group, format: '', publicGroup: false, sizeBytes: null \},\s*match\.namespaceId,\s*\);/,
    '点击命中没有走 openConfig（或没把命中行的 namespaceId 传下去——跨 ns 命中会打开错空间）',
  );
  // openConfig 的可选参与回落（既有调用零变化）
  assert.match(page, /const targetNamespaceId = namespaceId \?\? activeNamespaceId;/, 'openConfig 缺 namespaceId 回落 activeNamespaceId');
});

/* ── C1·③ 结果面板渲染纪律 ─────────────────────────────────────────── */

test('C1-③：头部诚实标注——命中数/扫描份数/耗时常驻，截断与单份失败各自显式', () => {
  for (const anchor of ['result.matches.length', 'result.scannedConfigs', 'result.durationMs', '超过上限，已截断']) {
    assert.ok(panel.includes(anchor), `面板头部缺诚实标注锚点「${anchor}」`);
  }
  // errors 可展开（aria-expanded + 失败份数按钮），单份失败不连坐
  assert.match(panel, /aria-expanded=\{errorsExpanded\}/, '「N 份失败」展开钮缺 aria-expanded');
  assert.match(panel, /\$\{result\.errors\.length\} 份失败/, '失败计数入口缺失');
  assert.match(panel, /item\.dataId\}：\{item\.error\}/, '失败明细必须给 dataId+错误（展开看）');
});

test('C1-③：密钥行只显坐标——secretLine 分支不碰 preview，徽标替代内容', () => {
  // 2026-12-02 收编：密钥行分支由三元臂改为「命中内容」列 render 里的提前返回——
  // 意图不变：该分支体内不许出现 preview（一个字不上屏）。
  const secretAt = panel.indexOf('if (match.secretLine) {');
  assert.ok(secretAt > 0, '找不到密钥行分支');
  const secretBody = panel.slice(secretAt, panel.indexOf('return (', secretAt));
  assert.ok(!secretBody.includes('match.preview'), '密钥行分支渲染了 preview——凭据纪律被破（检索入口不能成为抄密钥的旁路）');
  assert.match(secretBody, /密钥行 · 仅坐标/, '密钥行缺「密钥行 · 仅坐标」徽标');
  // 徽标用警示 tone（与「历史版」旧快照语义同档的 SemanticTag 语言）
  assert.match(secretBody, /SemanticTag tone="warning"/, '密钥行徽标没用 warning tone');
  // preview 渲染必须在密钥行分支之后的 return 里（两臂仍互斥：提前返回短路 preview）
  const previewAt = panel.indexOf('text={match.preview');
  assert.ok(previewAt > secretAt, 'preview 渲染分支必须位于密钥行提前返回之后（否则密钥行也会渲染内容）');
});

test('C1-③：preview 命中词高亮走全站唯一 HighlightText（literal 模式）', () => {
  // 2026-12-03 收编：面板不再自绘 <mark>/内联 MARK_STYLE，统一交给 HighlightText；
  // mark 视觉令牌由全局 mark 规则（polish.css）+ .infrastructure-table mark 承担。
  assert.match(
    panel,
    /<HighlightText text=\{match\.preview \?\? ''\} keyword=\{keyword\} literal \/>/,
    'preview 没走共享高亮组件（第二套 <mark> 渲染回潮）',
  );
  assert.ok(!panel.includes('<mark'), '面板不应再出现手写 <mark>');
});

test('C1-③：命中行坐标三元组 + 行号齐备，命中集合走统一表格引擎', () => {
  for (const anchor of ['match.dataId', 'match.group', 'match.namespaceId', 'match.lineNumber']) {
    assert.ok(panel.includes(anchor), `命中行缺坐标字段渲染「${anchor}」`);
  }
  // 2026-12-02 收编：面板命中集合此前是自绘 config-center-row 行列表（第二套渲染），
  // 现与主列表同一张引擎表——锚点改为引擎入口 + 行交互三件套（点击/键盘激活单源）。
  assert.match(panel, /<ConsoleTableSurface<ConfigContentMatch>/, '命中集合没有走统一表格引擎（第二套行列表渲染回潮）');
  assert.match(panel, /\.\.\.rowInteractionProps\(\(\) => onOpenMatch\(match\)\)/, '命中行点击必须打开该坐标抽屉（行交互三件套单源）');
});

/* ── C4·原文下载 ───────────────────────────────────────────────────── */

test('C4：抽屉「下载」钮——所见即所导（displayed）、文件名带 nid、复用 downloadText', () => {
  assert.match(drawer, /icon=\{<DownloadOutlined \/>\}/, '缺下载钮（DownloadOutlined 图标锚）');
  assert.match(drawer, /disabled=\{!displayed\}/, '下载必须判 !displayed（没内容没法导）');
  // 所见即所导：导 displayed（历史态=当前查看的历史版原文）
  assert.match(
    drawer,
    /contentDownloadFilename\(displayed\.dataId, displayed\.format, activeHistory\?\.nid \?\? null\)/,
    '文件名没有按 displayed + activeHistory.nid 拼（历史版会互相覆盖）',
  );
  assert.match(drawer, /downloadText\(/, '下载没有复用 tableExport.downloadText（列表导出 CSV 同一通道）');
  assert.match(drawer, /displayed\.content,/, '导出的必须是 displayed.content（所见即所导）');
});

test('C4 纯函数：扩展名按 format 定，未知格式落 .txt 不硬猜', () => {
  assert.equal(contentDownloadExtension('properties'), '.properties');
  assert.equal(contentDownloadExtension('YAML'), '.yaml');
  assert.equal(contentDownloadExtension('yml'), '.yaml');
  assert.equal(contentDownloadExtension('json'), '.json');
  assert.equal(contentDownloadExtension('text'), '.txt');
  assert.equal(contentDownloadExtension(''), '.txt');
  assert.equal(contentDownloadExtension('  Json '), '.json', 'format 大小写/空白必须归一');
});

test('C4 纯函数：文件名清洗非法字符；历史版 nid 后缀防覆盖；空 dataId 兜底', () => {
  assert.equal(
    contentDownloadFilename('app:a/b\\c*d?e"f<g>h|.properties', 'properties'),
    'app_a_b_c_d_e_f_g_h_.properties',
    'Windows 非法字符必须替换（浏览器对它们静默截断/改名）',
  );
  assert.equal(contentDownloadFilename('app.yaml', 'yaml', '123'), 'app.yaml.nid-123', 'nid 后缀段错位');
  assert.equal(contentDownloadFilename('app.yaml', 'yaml', null), 'app.yaml', '非历史态不得带 nid 段');
  assert.equal(contentDownloadFilename('app.yaml', 'yaml', undefined), 'app.yaml', 'nid 缺省同非历史态');
  assert.equal(contentDownloadFilename('', 'json'), 'config.json', '空 dataId 必须兜底文件名（空名下载会被浏览器拒绝）');
});

test('C4 纯函数：dataId 已带同款扩展名不重复追加（防 app.properties.properties 双后缀）', () => {
  assert.equal(contentDownloadFilename('onshore-user.PROPERTIES', 'properties'), 'onshore-user.PROPERTIES', '已带同名扩展（大小写不同）不得重复追加');
  assert.equal(contentDownloadFilename('rule.yaml', 'yaml'), 'rule.yaml', '已带 .yaml 不得重复追加');
  assert.equal(contentDownloadFilename('bare-config', 'properties'), 'bare-config.properties', '无扩展名必须按 format 补');
  assert.equal(contentDownloadFilename('note.txt', 'properties'), 'note.txt.properties', '扩展名与 format 不符时按 format 声明补（最后扩展名即格式）');
});

/* ── C1·纯函数直测：字面高亮切分（共享实现） ─────────────────────────── */

test('splitLiteralHits：命中词分段正确（大小写不敏感、多命中全标）', () => {
  assert.deepEqual(
    splitLiteralHits('jdbc:mysql://host:3306/db?user=prod', 'mysql'),
    [
      { text: 'jdbc:', hit: false },
      { text: 'mysql', hit: true },
      { text: '://host:3306/db?user=prod', hit: false },
    ],
  );
  assert.deepEqual(
    splitLiteralHits('a Redis b redis c', 'redis'),
    [
      { text: 'a ', hit: false },
      { text: 'Redis', hit: true },
      { text: ' b ', hit: false },
      { text: 'redis', hit: true },
      { text: ' c', hit: false },
    ],
    '大小写不敏感且保留原文大小写（mark 里显示原串）',
  );
});

test('splitLiteralHits：空词/空文本原样单段；join 恒等于原串（分段不吞字符）', () => {
  assert.deepEqual(splitLiteralHits('any', ''), [{ text: 'any', hit: false }], '空关键词原样返回');
  assert.deepEqual(splitLiteralHits('', 'kw'), [{ text: '', hit: false }], '空文本原样返回');
  assert.deepEqual(splitLiteralHits('no hit here', 'zzz'), [{ text: 'no hit here', hit: false }], '无命中原样单段');
  for (const [text, kw] of [['kafka.bootstrap=app1:9092', 'bootstrap'], ['中文配置=值', '配置'], ['a.b.c', '.']]) {
    assert.equal(
      splitLiteralHits(text, kw).map((part) => part.text).join(''),
      text,
      `「${text}」分段 join 后必须还原（复制预览仍是原串）`,
    );
  }
});

/* ── 2026-11-24：内容检索可取消（真门禁 verify:cancel 的静态半）────────── */

test('可取消：面板扫描态有「取消检索」出口，取消态≠失败态且给「重新检索」', () => {
  assert.match(panel, /onCancel: \(\) => void;/, '面板缺 onCancel 契约');
  assert.match(panel, /<Button size="small" onClick=\{onCancel\}>取消检索<\/Button>/, '扫描态必须给「取消检索」按钮（60s 全量扫描不能只有骨架）');
  assert.match(panel, /cancelled: boolean;/, '面板缺 cancelled 入参（取消要单独成态）');
  assert.match(panel, /已取消检索/, '取消后必须明确说「已取消」，不能画成失败或结果');
  assert.match(panel, /重新检索/, '取消态必须给重开入口（点了没反应=假取消）');
  // 取消与失败是两条呈现：failed 分支仍在且排在 cancelled 之后各自成立
  assert.match(panel, /内容检索未完成/, '失败态文案不得被取消改动吞掉');
});

test('可取消：页面持有在飞 controller，取消=abort，abort 落 cancelled 而非 failed', () => {
  assert.match(page, /const contentSearchAbortRef = useRef<AbortController \| null>\(null\)/, '页面必须持有在飞扫描的 AbortController');
  assert.match(page, /contentSearchAbortRef\.current = controller;/, '发起扫描时必须登记 controller');
  assert.match(page, /const cancelContentSearch = useCallback\(\(\) => \{\s*contentSearchAbortRef\.current\?\.abort\(\);\s*\}, \[\]\);/, '取消必须真的 abort 连接');
  // abort 与「换词/切 ns 的静默作废」是两条通道：前者落 UI，后者不落
  assert.match(page, /if \(controller\.signal\.aborted\) \{\s*setContentSearchCancelled\(true\);\s*\} else \{\s*setContentSearchFailed\(true\);/, '取消不得误报为失败态');
  assert.match(page, /cancelled=\{contentSearchCancelled\}/, '面板没有接到页面的取消态');
  assert.match(page, /onCancel=\{cancelContentSearch\}/, '面板取消没有接到页面的 abort');
  // 新一轮检索（含重试/换词）必须清掉上一次的取消态
  assert.match(page, /setContentSearchCancelled\(false\);/, '新检索开始必须清除取消态');
});
