// 2026-11-22 整组导入闭环 spec：批量导入（本地文件 → 逐份受控发布）。
// 与 configCenterDeleteCloneImport（删除/克隆/单文件导入门）同族互补——这里锁
// 导入本体：文件名→dataId 映射、格式嗅探矩阵、行级禁发门（校验 error / 512K /
// 脱敏导出件回灌）、「已存在→跳过 vs 覆盖」双态、执行失败分类文案，以及源码接线
// 契约（入口权限门与红线置灰、探测/CREATE/CAS 双路、并发 ≤3、进度+失败清单）。
//
// 两层判据（configCenterDeleteCloneImport 同裁决）：
// 1. 纯函数直测（configImport.ts，无 React/antd/axios 链，node:test 可 import）；
// 2. 源码文本契约（ConfigImportModal.tsx / ConfigCenterPage.tsx）——antd Modal 组件树
//    无浏览器环境渲染不了，一律先 stripComments（注释文化会把同样的字面量写进解释
//    文字，不去注释就是假绿），统一 CRLF→LF（Windows 检出）。
import assert from 'node:assert/strict';
import fs from 'node:fs';
import test from 'node:test';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { stripComments } from './helpers/sourceText.ts';
import {
  IMPORT_MAX_CONTENT_BYTES,
  IMPORT_MAX_FILES,
  filenameToDataId,
  importBlockReason,
  importFailureText,
  importRowAction,
  sniffImportFormat,
} from '../src/features/config-center/configImport.ts';

const here = path.dirname(fileURLToPath(import.meta.url));
const read = (rel: string) => stripComments(
  fs.readFileSync(path.resolve(here, rel), 'utf8'),
).replace(/\r\n/g, '\n');
const page = read('../src/pages/ConfigCenterPage.tsx');
const modal = read('../src/features/config-center/ConfigImportModal.tsx');

/* ── ① 文件名 → dataId 映射 ─────────────────────────────────────────────── */

test('文件名→dataId：basename + 去最后一个扩展名（路径段/双段后缀/隐藏文件边界）', () => {
  assert.equal(filenameToDataId('app.properties'), 'app');
  assert.equal(filenameToDataId('app'), 'app');
  assert.equal(filenameToDataId('app.dev.yaml'), 'app.dev');
  assert.equal(filenameToDataId('archive.tar.gz'), 'archive.tar');
  // 浏览器 File.name 不带路径，但拖拽/手工构造可能带——剥离路径段不连坐文件名本体
  assert.equal(filenameToDataId('C:\\configs\\app.yaml'), 'app');
  assert.equal(filenameToDataId('/tmp/queue-rules.yml'), 'queue-rules');
  // `.` 在首位（隐藏文件）整名保留——去「扩展名」会把 .hidden 变成空串
  assert.equal(filenameToDataId('.hidden'), '.hidden');
});

/* ── ② 格式嗅探矩阵 ─────────────────────────────────────────────────────── */

test('格式嗅探：扩展名优先（yaml 与 yml 同等），.txt/未知做内容嗅探（首字符 { → json）', () => {
  assert.equal(sniffImportFormat('a.properties', 'x=1'), 'properties');
  assert.equal(sniffImportFormat('a.yaml', 'k: v'), 'yaml');
  assert.equal(sniffImportFormat('a.yml', 'k: v'), 'yaml');
  assert.equal(sniffImportFormat('a.YAML', 'k: v'), 'yaml', '扩展名大小写不敏感');
  assert.equal(sniffImportFormat('a.json', '{"a":1}'), 'json');
  // .txt 嗅探：首字符 { → json（交给 JSON 校验器）；否则 text（没有语法就没有体检项）
  assert.equal(sniffImportFormat('a.txt', '  {"a":1}'), 'json', '首字符允许空白前缀');
  assert.equal(sniffImportFormat('a.txt', 'key=value'), 'text');
  assert.equal(sniffImportFormat('noext', '{"a":1}'), 'json', '未知扩展名同样嗅探');
  assert.equal(sniffImportFormat('noext', '随便什么'), 'text');
  assert.equal(sniffImportFormat('a.txt', '\uFEFF{"a":1}'), 'json', 'BOM 容忍');
});

/* ── ③ 行级禁发门：校验 error / 512K / 脱敏导出件 ─────────────────────────── */

test('禁发门·512K：超限拦（文案带实际 KB），恰好 512K 不拦（边界是 > 不是 >=）', () => {
  const blocked = importBlockReason({ content: 'a=1', format: 'properties', sizeBytes: IMPORT_MAX_CONTENT_BYTES + 1 });
  assert.ok(blocked, '超 1 字节也必须拦');
  assert.match(blocked, /超过 512K 上限/);
  assert.match(blocked, /\d+ KB/, '文案必须带实际大小（人能对上是哪份文件）');
  assert.equal(
    importBlockReason({ content: 'a=1', format: 'properties', sizeBytes: IMPORT_MAX_CONTENT_BYTES }),
    null,
    '恰好 512K 可发——读取阈值按 512K 截断指的是超过才截',
  );
  assert.equal(IMPORT_MAX_CONTENT_BYTES, 512 * 1024, '上限必须钉 512K（与服务端读取截断阈值同量级）');
});

test('禁发门·脱敏导出件：# MASKED 头注释（含 BOM 形态）拦回灌，普通注释不误伤', () => {
  // 全角冒号：与 groupExport.groupExportFileBody 的真实产出逐字同形态（拦的就是回灌导出件）
  const maskedBody = '# MASKED：本文件内容来自脱敏通道（敏感值已被服务端打码为 ******）。\n\na=******';
  assert.match(importBlockReason({ content: maskedBody, format: 'properties', sizeBytes: 10 }) ?? '', /脱敏导出件/);
  assert.match(
    importBlockReason({ content: `\uFEFF${maskedBody}`, format: 'properties', sizeBytes: 10 }) ?? '',
    /脱敏导出件/,
    'file.text() 不剥 BOM，带 BOM 的脱敏导出件同样要拦',
  );
  assert.equal(
    importBlockReason({ content: '# 普通注释\na=1', format: 'properties', sizeBytes: 10 }),
    null,
    '普通 # 注释是合法配置内容，不得误伤',
  );
});

test('禁发门·校验：error 级拦（带行号与消息），warn/info 不拦（编辑抽屉 canPublish 同档位）', () => {
  // JSON 语法错误 → error → 拦
  assert.match(importBlockReason({ content: '{"a":', format: 'json', sizeBytes: 10 }) ?? '', /校验未过：第 \d+ 行/);
  // yaml tab 缩进 → error → 拦
  assert.match(importBlockReason({ content: 'root:\n\tk: v\n', format: 'yaml', sizeBytes: 10 }) ?? '', /校验未过：第 \d+ 行/);
  // properties 重复键 → warn → 不拦（建议不是事故）
  assert.equal(importBlockReason({ content: 'a=1\na=2\n', format: 'properties', sizeBytes: 10 }), null);
  // text / 空内容：没有语法就没有体检项
  assert.equal(importBlockReason({ content: '', format: 'text', sizeBytes: 0 }), null);
  assert.equal(importBlockReason({ content: '任意文本', format: 'text', sizeBytes: 10 }), null);
});

/* ── ④ 「已存在→跳过 vs 覆盖」双态 ─────────────────────────────────────── */

test('行动作三态：不存在=新建；已存在+勾跳过=skip；已存在+取消勾=overwrite（覆盖是显式动作）', () => {
  assert.equal(importRowAction(false, true), 'create', '不存在时「跳过」勾选无意义——走新建');
  assert.equal(importRowAction(false, false), 'create');
  assert.equal(importRowAction(true, true), 'skip', '默认勾选跳过（不声不响覆盖别人配置才是事故形态）');
  assert.equal(importRowAction(true, false), 'overwrite');
});

test('执行失败分类文案：五类各有可行动的人话（判别在组件层，纯函数不碰 axios 链）', () => {
  assert.match(importFailureText('conflict'), /CAS 冲突/);
  assert.match(importFailureText('public-write'), /public 命名空间严格禁止写入/);
  assert.match(importFailureText('production'), /allow-publish-production/);
  assert.match(importFailureText('no-base'), /无 ETag/);
  assert.match(importFailureText('network'), /网络\/服务端异常/);
  assert.equal(IMPORT_MAX_FILES, 30, '单轮 30 份上限（整组克隆/整组 diff 同纪律）');
});

/* ── ⑤ 源码契约：入口权限门与红线置灰（与「新建配置」同款） ────────────────── */

test('入口：页头「批量导入」在 canWriteConfig 门内，红线置灰判据与「新建配置」同款', () => {
  // 2026-11-22 波14 W-A6·任务5：⌘K 面板动作段也引用 setImportOpen(true)（位置在页头
  // 按钮之前）——定位必须锚页头按钮的 onClick 形态，不能裸 indexOf 调用串。
  const at = page.indexOf('onClick={() => setImportOpen(true)}');
  assert.ok(at > 0, '页头缺「批量导入」入口');
  const slice = page.slice(Math.max(0, at - 700), at);
  assert.match(page.slice(at, at + 120), /批量导入/, '按钮文案必须是「批量导入」');
  assert.match(slice, /canWriteConfig \? \(/, '入口必须在写权限门内（无权限不渲染，与新建配置同款）');
  assert.match(slice, /disabled=\{activeNamespaceIsPublic \|\| activeNamespaceIsProduction\}/, 'public/生产置灰必须与「新建配置」同一判据（红线不容两种入口强度）');
  assert.match(slice, /public 命名空间严格禁止写入——批量导入同样被服务端无条件拒绝/, 'public 禁令文案必须点名批量导入');
  assert.match(slice, /生产命名空间默认禁写/, '生产档 tooltip 必须如实（开关前端不可见，以实际为准）');
});

test('弹窗目标 ns：public/生产置灰（isPublicNamespaceShape + environment=prod，克隆同判据）', () => {
  assert.match(modal, /disabled: isPublicNamespaceShape\(item\.namespaceId, item\.namespaceName\)/, 'public 目标必须置灰（服务端无条件拒写）');
  assert.match(modal, /\(item\.environment \?\? ''\)\.trim\(\)\.toLowerCase\(\) === 'prod'/, '生产目标必须置灰（与克隆目标 ns 同判据）');
});

/* ── ⑥ 源码契约：文件选择与守卫接线 ─────────────────────────────────────── */

test('文件选择：multiple + 配置文件和 ZIP accept，支持文件拖放，onChange 后清 value（同文件可重选）', () => {
  assert.match(modal, /type="file"\s*multiple\s*accept="\.properties,\.yaml,\.yml,\.json,\.txt,\.zip"/, '必须 multiple + 配置后缀和 ZIP');
  assert.match(modal, /onDrop=\{\(event\) => \{\s*event\.preventDefault\(\);\s*void handleFiles\(event\.dataTransfer\.files\);/, 'ZIP 和配置文件必须可拖放导入');
  assert.match(modal, /event\.target\.value = '';/, 'onChange 后必须清空 input value（同文件可重选）');
});

test('守卫接线：行级禁发门/上限/文件数截断必须消费纯函数（不另立第二套判据）', () => {
  assert.match(modal, /importBlockReason\(\{ content, format, sizeBytes \}\)/, '单文件与 ZIP 内容必须共用 importBlockReason（校验 error / 512K / 脱敏导出件三道闸单源）');
  assert.match(modal, /parseConfigImportZip\(/, 'ZIP 导入必须调用纯函数解析 ZIP 清单并校验 manifest');
  assert.match(modal, /IMPORT_MAX_FILES/, '单轮文件数截断必须消费 IMPORT_MAX_FILES');
  assert.match(modal, /seenDataIds\.has\(dataId\)/, '同 dataId 撞名必须显式拦（后发盖先发是批量静默事故）');
});

/* ── ⑦ 源码契约：探测与 CREATE/CAS 双路（克隆同款纪律） ──────────────────── */

test('探测：逐份 getConfigContent 抑制全局 toast，404=新建、其余失败标红不盲发', () => {
  const at = modal.indexOf('runConcurrencyPool(pending, async (row)');
  assert.ok(at > 0, '缺探测池');
  const slice = modal.slice(at, at + 900);
  assert.match(slice, /await getConfigContent\(\{/, '探测必须逐份现场 fetch（不吃任何缓存清单）');
  assert.match(slice, /suppressGlobalError: true/, '探测必须抑制全局 toast（全新 ns 主用例每份 404，逐条弹是风暴）');
  assert.match(slice, /isConfigNotFound\(error\)/, '新建只能由 isConfigNotFound（404/CONFIG_NOT_FOUND）判定');
  assert.match(slice, /probe: 'probe-failed'/, '非 404 的探测失败必须标红该行（把读取失败当不存在，CREATE 会无锁覆盖）');
});

test('探测竞态守卫：坐标切换全行回 pending（含在途），落地前比对 scope 不等则丢弃重探', () => {
  // 2026-11-22 终审 P1：scope(ns/group) 切换分支此前保留 probing 行不重置——在途探测
  // 返回后旧坐标结论（含 ETag）直接落地新坐标行，拿旧环境探出的基准去发布就是发错
  // 环境。守卫口径必须与 dataId 改动（回 pending + 落地校验）同一道。
  const at = modal.indexOf('if (scopeRef.current !== scope) {');
  assert.ok(at > 0, '缺坐标切换分支');
  const scopeBranch = modal.slice(at, at + 400);
  assert.match(
    scopeBranch,
    /row\.probe === 'pending' \? row : \{ \.\.\.row, probe: 'pending', baseMd5: null \}/,
    '坐标切换必须把全部行（含在途 probing 行）重置回 pending——与 dataId 改动同守卫口径',
  );
  const landing = modal.indexOf('if (scopeRef.current !== scope) {', at + 1);
  assert.ok(landing > 0, '缺落地前 scope 比对（闭包捕获发起时坐标，在途返回的旧坐标结论不落地）');
  const landingSlice = modal.slice(landing, landing + 500);
  assert.match(
    landingSlice,
    /item\.probe !== 'pending' \? \{ \.\.\.item, probe: 'pending', baseMd5: null \} : item/,
    '旧坐标结论丢弃时必须回 pending（setRows 换引用重入 effect，新坐标重探由此接续）',
  );
});

test('执行：新建发 CREATE 哨兵、覆盖发探测 ETag（CAS），无基准绝不无锁直发', () => {
  const at = modal.indexOf('const runImport = useCallback');
  assert.ok(at > 0, '缺 runImport');
  const slice = modal.slice(at, at + 4000);
  assert.match(slice, /const baseMd5 = action === 'create' \? 'CREATE' : row\.baseMd5;/, 'CREATE/CAS 双路的基准选择');
  assert.match(slice, /if \(!baseMd5\) \{\s*failureText = importFailureText\('no-base'\);/, '覆盖无基准必须记失败（无锁直发是事故形态，克隆同裁决）');
  assert.match(slice, /await publishConfig\(\{/, '发布必须走既有 publishConfig（api 只消费不改）');
  assert.match(slice, /baseMd5,/, 'publish 必须携带 baseMd5');
  assert.match(slice, /isPublishConflict\(error\)/, '执行失败必须消费 409 判别（冲突与网络混流会误导重试）');
});

test('并发纪律：执行与探测都走 runConcurrencyPool，上限接 GROUP_EXPORT_POOL_CONCURRENCY(3)', () => {
  const pools = modal.match(/runConcurrencyPool\(/g) ?? [];
  assert.ok(pools.length >= 2, '探测+执行两个池都必须走共用并发池');
  assert.match(modal, /concurrency: GROUP_EXPORT_POOL_CONCURRENCY/, '并发上限必须接 GROUP_EXPORT_POOL_CONCURRENCY(3)');
});

/* ── ⑧ 源码契约：进度/失败清单/会话语义 ────────────────────────────────── */

test('进度与失败清单：N/M+成功+跳过+失败，失败清单可复制，导入中禁关', () => {
  assert.match(modal, /data-testid="cc-import-plan"/, '缺清单预览锚');
  assert.match(modal, /data-testid="cc-import-progress"/, '缺进度呈现锚');
  assert.match(modal, /进度：\{progress\.done\}\/\{rows\.length\}，成功 \{progress\.ok\}，跳过 \{progress\.skipped\}/, '进度必须 N/M+成功+跳过（跳过是合法终态不是失败）');
  assert.match(modal, /（进行中，失败不中断）/, '进度文案必须说明失败不中断语义');
  assert.match(modal, /复制失败清单/, '失败清单必须有复制出口');
  // 2026-12-02：复制回执单源——手写「底层 + 摘要 + notify」收敛到 copyWithToast
  // （空值守卫 + 内容摘要 + unverified 自救 + 失败落手动复制抽屉）。
  assert.match(modal, /copyWithToast\(failureClipboardText, '失败清单'\)/, '复制必须走全站单源（copyWithToast；清单 dataId+文件名+原因）');
  assert.match(modal, /closable=\{!running\}/, '导入进行中不许关弹窗（请求在飞）');
  assert.match(modal, /批量导入完成：成功 \$\{ok\}，跳过 \$\{skipped\}，失败 \$\{failures\.length\} 份（见弹窗清单）/, '结束汇总必须是 成功 N/跳过 M/失败 K 三分');
});

test('「已存在→跳过」双态接线：默认勾选跳过，取消勾=覆盖（Checkbox 挂 tooltip 说明 CAS 语义）', () => {
  assert.match(modal, /checked=\{row\.skipExists\}/, '已存在行必须有「跳过」勾选（双态出口）');
  assert.match(modal, /skipExists: true,/, '跳过必须默认勾选（覆盖是显式动作不是默认动作）');
  assert.match(modal, /disabled=\{running \|\| !row\.baseMd5\}/, '探测无 ETag 的行不得允许覆盖（无基准=无乐观锁）');
  assert.match(modal, /做乐观锁覆盖（被他人改过会 409 拒绝）/, '覆盖语义必须在 tooltip 里说清（CAS 是安全网不是流程）');
});

test('打开即重置：rows/进度/目标坐标全部回到初始态（弹窗会话态，不跨会话残留）', () => {
  const at = modal.indexOf('if (open) {');
  assert.ok(at > 0, '缺 open 重置 effect');
  const slice = modal.slice(at, at + 420);
  assert.match(slice, /setRows\(\[\]\);/, '重开必须清空清单');
  assert.match(slice, /setProgress\(null\);/, '重开必须清空进度');
  assert.match(slice, /setGroupOverride\(defaultGroup \?\? ''\);/, 'group 覆写必须每次预填当前分组（不残留上次手改）');
});
