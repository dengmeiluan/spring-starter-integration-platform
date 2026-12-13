// 页面级「发布流水」抽屉的接线层契约锁（2026-11-21 波9 W-F2a）。
// 为什么读源码文本而不是渲染 DOM：antd Drawer + React 组件树，node:test 无浏览器
// 环境；这里锁的是关键接线——全库查询参数面、md5 只摘要纪律、分页 append 范式、
// 三态呈现、宽度键复用——任何一处被顺手改掉，下一个人就要重新排障。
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
const drawer = read('../src/features/config-center/ConfigPublishStreamDrawer.tsx');

test('契约①：跨配置全库流水——坐标三键全可选过滤（空值整个消失），分页参数必传', () => {
  const call = /fetchPublishAudit\(\{[\s\S]*?\}\);/.exec(drawer)?.[0] ?? '';
  assert.ok(call, '发布流水必须走既有 fetchPublishAudit（api 已暴露全参数，零追加）');
  assert.ok(call.includes('pageNum'), '分页参数必须传');
  assert.ok(call.includes('pageSize'), '分页参数必须传');
  // 2026-11-22 波14 W-A6·任务1：dataId 过滤补位（REST 本就收、api 层已透传）——
  // 空值仍必须从 params 里整个消失（空串=限定空坐标的假筛选，与 ns/group 同纪律）。
  assert.match(call, /dataIdApplied\.trim\(\) \? \{ dataId: dataIdApplied\.trim\(\) \} : \{\}/,
    'dataId 过滤必须空值不发');
  // dataId 输入存在且是 draft/applied 两段式（回车应用，不逐键一请求——group 同款）。
  // 2026-12-07 搜索框统一收编到唯一 SearchInput（原 InlineSearch 退役）。
  assert.match(drawer, /<SearchInput[\s\S]{0,600}?ariaLabel="按数据文件筛选发布流水"/, '缺 dataId 服务端过滤输入（SearchInput）');
  assert.match(drawer, /onPressEnter=\{\(\) => setDataIdApplied\(dataIdDraft\)\}/, 'dataId 过滤必须回车应用（两段式）');
});

test('契约②：md5 只摘要不渲染原文——shortMd5 接线 + mono 令牌', () => {
  assert.match(drawer, /shortMd5\(record\.contentMd5\)/, 'contentMd5 必须走 shortMd5 截短（ConfigPublishAuditPanel 同纪律）');
  assert.match(drawer, /var\(--qh-mono\)/, 'md5 段必须用 var(--qh-mono) 等宽令牌');
  // 时间戳等宽（tabular-nums，与既有审计面板同款）
  assert.match(drawer, /fontVariantNumeric: 'tabular-nums'/);
});

test('契约③：统一服务端真分页——默认 20/页 + ConsoleTable manual 分页 + 末批推断 hasMore', () => {
  assert.match(drawer, /STREAM_PAGE_SIZE = 20/, '页长常量必须是 20');
  assert.match(drawer, /manual: true,[\s\S]{0,200}?pageSizeOptions: \[10, 20, 50, 100\],[\s\S]{0,80}?showSizeChanger: true,[\s\S]{0,80}?visibility: 'always',/, '发布流水必须接入统一 ConsoleTable 服务端分页');
  assert.match(drawer, /lastBatchSize === pageSize/, 'hasMore 必须按末批条数推断（后端无 total，如实实现）');
  assert.doesNotMatch(drawer, /<ShowMoreRow\b/, '数据表分页已统一到 ConsoleTable，不应残留 ShowMoreRow');
});

test('契约④：四态齐备——首屏 Skeleton / failed+重试 / unavailable（无 DataSource）/ 空', () => {
  // 2026-12-02：首屏骨架统一走 PanelSkeleton（原裸 <Skeleton> 退役）。
  assert.match(drawer, /<PanelSkeleton /, '缺首屏骨架');
  assert.match(drawer, /<LoadFailureAlert[\s\S]{0,120}?title="发布流水未加载"/, '缺失败态（2026-12-02 收敛到 LoadFailureAlert）');
  assert.match(drawer, /onRetry=\{\(\) => void load\(pageNum, pageSize\)\}/, '失败态必须可重试');
  assert.match(drawer, /message="该宿主未配置内置发布审计表"/, 'available=false 必须与空列表可区分');
  assert.match(drawer, /description="暂无发布记录"/, '缺空态（2026-12-02 起空态走 EmptyState）');
});

test('契约⑤：宽度记忆零新键——经 ConsoleDrawer 复用 infra.config.drawerWidth.v1 + 默认 min(1004px, 100vw)', () => {
  assert.match(drawer, /<ConsoleDrawer[\s\S]{0,200}?storageKey="infra\.config\.drawerWidth\.v1"/,
    '必须经 ConsoleDrawer 复用 ConfigContentDrawer 宽度键（零新键判例，GroupDiffDrawer 同款）');
  // 2026-11-22 波15：默认宽 860→1004——8 轨列模板最小宽合计 978px，860 下末两列
  // （内容 md5/结果）恒落横滚=「平铺后不对齐」病族；1004 恰容纳（978+内边距）。
  assert.match(drawer, /defaultWidth="min\(1004px, 100vw\)"/, '默认宽必须是 min(1004px, 100vw)（列模板 978px 的容纳档）');
});

test('契约⑥：操作人筛选如实——本地过滤（后端无此参数）且 UI 明示口径', () => {
  // 本地过滤实现在 visibleRecords 的 useMemo 里（服务端过滤只有 ns/group）
  assert.match(drawer, /operatorKeyword[\s\S]*?records\.filter/, '操作人过滤必须落在已加载 records 上');
  assert.match(drawer, /本地过滤/, '必须明示「本地过滤」口径，不冒充服务端过滤');
});

test('契约⑦：防串台 epoch——筛选变更/重开作废在途回包', () => {
  assert.match(drawer, /epochRef\.current !== epoch/, '在途回包必须过 epoch 检查才落地');
});

/*
 * 契约⑧（2026-11-21 波10 R180）：opType 列——删除入审计后流水要能区分发布/删除。
 * 三件事：归一走 auditOpType（api 层单源，旧行缺字段兜底 PUBLISH）、DELETE 警示档
 * （--qh-warning 琥珀——删除是不可逆动作，凭据=琥珀不用 error 红判例延伸）、
 * PUBLISH（含旧行兜底）中性次要文本勿特殊显示。
 * 2026-11-22 波14 W-A6·任务2：ROLLBACK 第三档（一键回滚入审计后回滚行此前误显
 * 「发布」；api 层 auditOpType 已放宽三值）——色彩照「灰度」徽标琥珀档
 * （var(--qh-warning)），字重不加 600（删除专属强调档，回滚烈度低一档）。
 */
test('契约⑧：opType 列——auditOpType 归一 + DELETE/ROLLBACK 警示档 + PUBLISH 勿特殊显示', () => {
  assert.match(drawer, /const op = auditOpType\(record\);/, 'opType 归一必须走 api 层 auditOpType（旧行兜底 PUBLISH 的单源）');
  assert.match(drawer, /color: 'var\(--qh-warning\)'/, 'DELETE/ROLLBACK 行必须警示档（--qh-warning 琥珀）');
  // DELETE 是强调档（weight 600），PUBLISH 是 secondary——档位语义不得互换
  assert.match(drawer, /\.\.\.\(op === 'DELETE' \? \{ color: 'var\(--qh-warning\)', fontWeight: 600 \}/, 'DELETE 警示档必须保留 600 强调');
  assert.match(drawer, /: op === 'ROLLBACK' \? \{ color: 'var\(--qh-warning\)' \}/, 'ROLLBACK 第三档必须琥珀但不加 600（回滚可重做，烈度低一档）');
  assert.match(drawer, /type=\{op === 'DELETE' \|\| op === 'ROLLBACK' \? undefined : 'secondary'\}/, '警示两档不得套 secondary；PUBLISH（含旧行兜底）必须中性 secondary');
  assert.match(drawer, /\{op === 'DELETE' \? '删除' : op === 'ROLLBACK' \? '回滚' : '发布'\}/, '三档文案：删除/回滚/发布（ROLLBACK 不得误显「发布」）');
});

/*
 * 契约⑨（2026-11-22 波14 W-A6·任务1）：流水行 dataId 可点——跳配置中心定位该配置。
 * 四件事：buildConfigCenterUrl 单源构造器（cc-ns/cc-group/cc-kw 三键不另拼）、
 * from=发布流水（返回条上下文）、postMessage 双轨（IAB 嵌入下 iframe shim 跳转
 * query 会丢——goConnectionsFromConfigCenter 同款出口纪律）、无 dataId 行保持 '—'
 * 不可点（null 坐标不编造跳转）。
 */
test('契约⑨：行 dataId 可点——buildConfigCenterUrl 单源 + from=发布流水 + 双轨出口', () => {
  assert.match(drawer, /buildConfigCenterUrl\(\{/, 'dataId 跳转必须走 crossModuleNav 单源构造器（不另拼 cc-* 参数）');
  assert.match(drawer, /from: \{ path: CONFIG_CENTER_PATH, label: '发布流水' \}/, 'from 必须带「发布流水」上下文（label 单源写死一处）');
  assert.match(drawer, /postCrossModuleNavToHost\(url\);/, 'IAB 嵌入必须 postMessage 双轨（只 navigate 会丢 query）');
  assert.match(drawer, /data-testid="cc-publish-stream-dataid"/, '缺 dataId 可点行测试锚');
  assert.match(drawer, /\) : '—'\}/, '无 dataId 的行必须保持占位符不可点');
});
