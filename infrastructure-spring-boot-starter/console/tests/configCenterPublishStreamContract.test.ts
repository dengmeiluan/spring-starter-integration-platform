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

test('契约①：跨配置全库流水——fetchPublishAudit 调用不传 dataId（任意坐标过滤由命名空间/组承担）', () => {
  const call = /fetchPublishAudit\(\{[\s\S]*?\}\);/.exec(drawer)?.[0] ?? '';
  assert.ok(call, '发布流水必须走既有 fetchPublishAudit（api 已暴露全参数，零追加）');
  assert.ok(call.includes('pageNum'), '分页参数必须传');
  assert.ok(call.includes('pageSize'), '分页参数必须传');
  assert.ok(!call.includes('dataId'), '页面级流水不传 dataId——传了就退回单配置视角');
});

test('契约②：md5 只摘要不渲染原文——shortMd5 接线 + mono 令牌', () => {
  assert.match(drawer, /shortMd5\(record\.contentMd5\)/, 'contentMd5 必须走 shortMd5 截短（ConfigPublishAuditPanel 同纪律）');
  assert.match(drawer, /var\(--qh-mono\)/, 'md5 段必须用 var(--qh-mono) 等宽令牌');
  // 时间戳等宽（tabular-nums，与既有审计面板同款）
  assert.match(drawer, /fontVariantNumeric: 'tabular-nums'/);
});

test('契约③：分页 append 范式——固定 20/页 + 「加载更多」+ 末批推断 hasMore', () => {
  assert.match(drawer, /STREAM_PAGE_SIZE = 20/, '页长常量必须是 20');
  assert.match(drawer, /load\(pageNum \+ 1, true\)/, '加载更多必须 append 下一页（ConfigHistoryPanel 范式）');
  assert.match(drawer, /lastBatchSize === STREAM_PAGE_SIZE/, 'hasMore 必须按末批条数推断（后端无 total，如实实现）');
});

test('契约④：四态齐备——首屏 Skeleton / failed+重试 / unavailable（无 DataSource）/ 空', () => {
  assert.match(drawer, /<Skeleton /, '缺首屏骨架');
  assert.match(drawer, /message="发布流水未加载"/, '缺失败态');
  assert.match(drawer, /onClick=\{\(\) => void load\(1, false\)\}>重试/, '失败态必须可重试');
  assert.match(drawer, /message="该宿主未配置内置发布审计表"/, 'available=false 必须与空列表可区分');
  assert.match(drawer, /message="暂无发布记录"/, '缺空态');
});

test('契约⑤：宽度记忆零新键——复用 infra.config.drawerWidth.v1 + 默认 min(860px, 100vw)', () => {
  assert.match(drawer, /useResizableDrawer\('infra\.config\.drawerWidth\.v1'\)/,
    '必须复用 ConfigContentDrawer 宽度键（默认宽同为 860 的零新键判例，GroupDiffDrawer 同款）');
  assert.match(drawer, /drawerWidth \?\? 'min\(860px, 100vw\)'/, '默认宽必须是 min(860px, 100vw)');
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
 */
test('契约⑧：opType 列——auditOpType 归一 + DELETE 警示档 + PUBLISH 勿特殊显示', () => {
  assert.match(drawer, /const op = auditOpType\(record\);/, 'opType 归一必须走 api 层 auditOpType（旧行兜底 PUBLISH 的单源）');
  assert.match(drawer, /color: 'var\(--qh-warning\)'/, 'DELETE 行必须警示档（--qh-warning 琥珀）');
  // DELETE 是强调档（weight 600），PUBLISH 是 secondary——两档语义不得互换
  assert.match(drawer, /\.\.\.\(op === 'DELETE' \? \{ color: 'var\(--qh-warning\)', fontWeight: 600 \} : null\)/, '警示档样式必须只作用于 DELETE 行');
  assert.match(drawer, /type=\{op === 'DELETE' \? undefined : 'secondary'\}/, 'PUBLISH（含旧行兜底）必须中性 secondary，勿特殊显示');
});
