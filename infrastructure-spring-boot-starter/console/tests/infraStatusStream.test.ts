import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { stripComments } from './helpers/sourceText.ts';
// @ts-expect-error Node native TS runner requires explicit extension
import {
  SSE_RECONNECT_DELAYS_MS,
  createSseParser,
  extractActiveJob,
  isCatalogRefreshSignal,
  isConnectionRefreshSignal,
  nextReconnectDelayMs,
  normalizeStreamEventKind,
  parseInfraStreamFrame,
  type RawSseFrame,
} from '../src/utils/infraStatusStreamCore.ts';

test('SSE 帧解析器：兼容 CRLF/LF、分片、注释心跳与多行 data 拼接', () => {
  const frames: RawSseFrame[] = [];
  const parser = createSseParser((frame) => frames.push(frame));

  parser.push(':ping\r\n');
  parser.push('id: 42\r\nevent: snapshot\r\ndata: {"connections":{"available":true},');
  parser.push('"resources":{"scanRunning":true}}\r\n\r\n');
  parser.push('event: heartbeat\ndata: {"ts":1700000000000}\n\n');
  parser.push('event: INFRA_CONNECTION_UPDATED\ndata: {"type":"INFRA_CONNECTION_UPDATED",\ndata: "data":{"status":"COMPLETED"}}\n\n');
  parser.flush();

  assert.equal(frames.length, 3);
  assert.equal(frames[0].event, 'snapshot');
  assert.equal(frames[0].id, '42');
  assert.equal(frames[1].event, 'heartbeat');
  assert.equal(frames[2].event, 'INFRA_CONNECTION_UPDATED');

  const e0 = parseInfraStreamFrame(frames[0], 1000);
  assert.equal(e0.kind, 'snapshot');
  assert.deepEqual(extractActiveJob(e0), {
    kind: 'scan',
    label: '目录扫描',
    running: true,
    detail: '后台正在扫描资源目录',
    updatedAt: 1000,
  });

  const e2 = parseInfraStreamFrame(frames[2], 2000);
  assert.equal(e2.kind, 'connection_progress');
  assert.equal(isConnectionRefreshSignal(e2), true);
  assert.equal(extractActiveJob(e2), 'clear');
});

test('SSE 事件归一与刷新信号判定覆盖前后端全部事件名', () => {
  assert.equal(normalizeStreamEventKind('CATALOG_STATS_UPDATED', null), 'catalog_stats_updated');
  assert.equal(normalizeStreamEventKind('RESOURCE_SCAN_PROGRESS', null), 'scan_progress');
  assert.equal(normalizeStreamEventKind('RESOURCE_SCAN_COMPLETED', null), 'scan_progress');
  assert.equal(normalizeStreamEventKind('INFRA_CONNECTION_PROGRESS', null), 'connection_progress');

  const scanProgress = parseInfraStreamFrame({
    event: 'RESOURCE_SCAN_PROGRESS',
    data: JSON.stringify({ status: 'RUNNING', completed: 3, total: 6, message: '扫描中' }),
  }, 3000);
  assert.equal(isCatalogRefreshSignal(scanProgress), false);
  assert.deepEqual(extractActiveJob(scanProgress), {
    kind: 'scan',
    label: '目录扫描',
    percent: 50,
    detail: '扫描中',
    running: true,
    updatedAt: 3000,
  });

  const scanDone = parseInfraStreamFrame({
    event: 'RESOURCE_SCAN_COMPLETED',
    data: JSON.stringify({ status: 'COMPLETED' }),
  }, 4000);
  assert.equal(isCatalogRefreshSignal(scanDone), true);
  assert.equal(extractActiveJob(scanDone), 'clear');

  const statsUpdated = parseInfraStreamFrame({
    event: 'catalog_stats_updated',
    data: JSON.stringify({ totalResources: 120 }),
  }, 5000);
  assert.equal(isCatalogRefreshSignal(statsUpdated), true);
});

test('重连退避阶梯为 2s → 5s → 15s → 30s 且封顶', () => {
  assert.deepEqual([...SSE_RECONNECT_DELAYS_MS], [2000, 5000, 15000, 30000]);
  assert.equal(nextReconnectDelayMs(0), 2000);
  assert.equal(nextReconnectDelayMs(1), 5000);
  assert.equal(nextReconnectDelayMs(2), 15000);
  assert.equal(nextReconnectDelayMs(3), 30000);
  assert.equal(nextReconnectDelayMs(10), 30000);
});

test('SSE 传输安全与跨中间件联动契约', () => {
  const clientSrc = stripComments(readFileSync(
    new URL('../src/utils/infraStatusStream.ts', import.meta.url), 'utf8',
  ));
  assert.match(clientSrc, /\/api\/infrastructure\/events\/stream/, 'SSE 端点路径缺失');
  assert.match(clientSrc, /Authorization:\s*`Bearer \$\{token\}`/, '必须通过 Authorization Header 传递令牌');
  assert.doesNotMatch(clientSrc, /\?.*token=/i, '禁止在 SSE URL 查询串中泄露令牌');
  assert.match(clientSrc, /new AbortController\(\)/, '缺少 AbortController 清理机制');
  assert.match(clientSrc, /visibilitychange/, '缺少后台标签页静默暂停逻辑');

  const demoSrc = readFileSync(
    new URL('../scripts/demo-backend.mjs', import.meta.url), 'utf8',
  );
  assert.match(demoSrc, /\/infrastructure\/events\/stream/, 'demo-backend 缺少 SSE 端点模拟');
  assert.match(demoSrc, /text\/event-stream/, 'demo-backend SSE 未返回 text/event-stream');
});
