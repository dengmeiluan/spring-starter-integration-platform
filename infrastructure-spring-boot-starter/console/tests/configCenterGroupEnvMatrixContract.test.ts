// 组×环境矩阵抽屉的接线层契约锁（2026-11-21 波9 W-F2a）。矩阵比对/汇总的**行为**
// 在 tests/groupExport.test.ts（纯函数住 groupExport.ts，可直测）；这里读源码文本锁
// 接线：复用不新造（截断/并发池/下载判例）、md5 纪律、onCompare 只 emit、导出降级方案。
// 一律先 stripComments：本仓注释文化会把同样的字面量写进解释文字，不去注释就是假绿。
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import test from 'node:test';
import { fileURLToPath } from 'node:url';
import { stripComments } from './helpers/sourceText.ts';

const here = path.dirname(fileURLToPath(import.meta.url));
const read = (rel: string) => stripComments(
  fs.readFileSync(path.resolve(here, rel), 'utf8'),
);
const drawer = read('../src/features/config-center/GroupEnvMatrixDrawer.tsx');

test('契约①：截断/排序复用 groupDiff（buildGroupDiffPlan + GROUP_DIFF_MAX_FILES，不另造第二套窗口规则）', () => {
  assert.match(drawer, /buildGroupDiffPlan\(/, '行清单截断必须复用整组对比的同一计划函数');
  assert.match(drawer, /GROUP_DIFF_MAX_FILES/, '文件数上限必须复用 GROUP_DIFF_MAX_FILES 常量');
});

test('契约②：探测走共享并发池（runConcurrencyPool ≤3），不内联第二份 worker', () => {
  assert.match(drawer, /runConcurrencyPool\(/, '矩阵探测必须走 groupExport.runConcurrencyPool（GroupDiffDrawer 同款纪律的共用落点）');
  assert.doesNotMatch(drawer, /Array\.from\(\{ length: Math\.min\(3,/, '不得再内联游标 worker——并发纪律只允许一份实现');
});

test('契约③：基准列指纹来自列表通道 entry.md5（缺省=null 不编造锚）', () => {
  assert.match(drawer, /entry\?\.md5 \?\? null/, '基准 md5 必须取 listConfigs 的 entry.md5，缺省如实 null');
  assert.match(drawer, /initMatrixRowCells\(/, '格初始化必须走纯函数（行为有单测）');
});

test('契约④：错误分流——CONFIG_NOT_FOUND → absent（有没有≠查不到），其余如实 error', () => {
  assert.match(drawer, /CONFIG_NOT_FOUND/, '必须分流 CONFIG_NOT_FOUND 到 absent（ConfigEnvOverviewDrawer 同判例）');
  assert.match(drawer, /state: 'absent', md5: null/, 'absent 格不带指纹');
});

test('契约⑤：偏离格 onCompare 只 emit——本组件不内嵌对比视图', () => {
  // 波9 Lead 扩参：emit (dataId, namespaceId)——单文件对比链需要 dataId（页面侧平移
  // 到 openDiff）；「只 emit、不内嵌对比视图」的契约不变。
  assert.match(drawer, /onCompare\?\.\(row\.dataId, namespaceId\)/,
    '偏离格点击只回调 (dataId, 目标命名空间)，接 ConfigDiffDrawer 由调用方负责');
});

test('契约⑥：md5 短码 + mono 令牌（不渲染原文，指纹通道只吃 ETag；跨通道先归一）', () => {
  // 波9 兵蚁 P0-2：短码前先 normalizeMatrixMd5 归一（裸 entry.md5 vs ETag 带引号
  // 跨通道），否则短码首字符带引号且 diverged 误报。
  assert.match(drawer, /shortMd5\(normalizeMatrixMd5\(cell\.md5\)\)/,
    '格内指纹必须归一（剥跨通道引号形态）后再 shortMd5 截短');
  assert.match(drawer, /var\(--qh-mono\)/, '指纹必须 var(--qh-mono) 等宽');
});

test('契约⑦：整组导出降级方案——downloadText 判例 + 头注释标注 + 300ms 串行 + 预览确认', () => {
  assert.match(drawer, /downloadText\(/, '逐文件下载必须复用 tableExport.downloadText（Blob+a[download] 判例）');
  assert.match(drawer, /groupExportFileBody\(/, 'masked 内容必须过纯函数加头注释（MASKED 标注有单测）');
  assert.match(drawer, /serializeDownloads\(/, '必须串行触发下载（无 zip 库降级，间隔 300ms）');
  assert.match(drawer, /GROUP_EXPORT_DOWNLOAD_INTERVAL_MS/, '间隔必须用常量（300ms）');
  // 2026-12-07 统一二次确认到 ConfirmButton 单源：仍保留份数+大小估计清单预览
  assert.match(drawer, /<ConfirmButton[\s\S]{0,600}?confirmTitle=\{`导出整组（\$\{exportPlan\.items\.length\} 份）`\}/, '导出前必须经 ConfirmButton 清单预览确认');
  assert.match(drawer, /buildGroupExportPlan\(entries\)/, '导出计划必须走纯函数（截断与矩阵同纪律）');
});

test('契约⑧：宽度记忆零新键——经 ConsoleDrawer 复用 infra.config.diffDrawer.width.v1 + 默认 min(1080px, 100vw)', () => {
  assert.match(drawer, /<ConsoleDrawer[\s\S]{0,200}?storageKey="infra\.config\.diffDrawer\.width\.v1"/,
    '必须经 ConsoleDrawer 复用跨环境对比抽屉宽度键（默认宽同为 1080，GroupDiffDrawer 复用同键同理由）');
  assert.match(drawer, /defaultWidth="min\(1080px, 100vw\)"/, '默认宽必须是 min(1080px, 100vw)');
});

test('契约⑨：可取消 + 防串台（epoch 双半边：池侧 shouldStop + 落地侧 patchCell 检查）', () => {
  assert.match(drawer, /shouldStop: \(\) => epochRef\.current !== epoch/, '池取号前必须问 epoch');
  assert.match(drawer, /epochRef\.current !== epoch/, '回包落地必须过 epoch 检查');
});
