import assert from 'node:assert/strict';
import test from 'node:test';
import {
  envBadges,
  middleTruncate,
  shardBadge,
  truncateAroundKeyword,
} from '../src/features/resource-locator/resourceNameView.ts';

test('middleTruncate keeps short names intact', () => {
  assert.equal(middleTruncate('mysql_cdc_config', 28), 'mysql_cdc_config');
  assert.equal(middleTruncate('', 28), '');
});

test('middleTruncate preserves head and tail for long names', () => {
  const name = 'datasync_plus_client_binlog_position-mysql-soft-delete';
  const out = middleTruncate(name, 28);
  assert.equal(out.length, 28);
  assert.ok(out.startsWith('datasync_plus'));
  assert.ok(out.endsWith('soft-delete'));
  assert.ok(out.includes('…'));
});

test('truncateAroundKeyword keeps the keyword visible near the head', () => {
  const name = 'trade_query_order_detail_20260806_wide_table';
  const segs = truncateAroundKeyword(name, 'trade', 24);
  const text = segs.map((s) => s.text).join('');
  assert.ok(text.startsWith('trade'));
  assert.ok(text.endsWith('…'));
  assert.deepEqual(segs[0], { text: 'trade', matched: true });
});

test('truncateAroundKeyword centers a mid-name keyword with ellipses both sides', () => {
  const name = 'prefix_padding_before_binlog_position_and_long_tail_padding';
  const segs = truncateAroundKeyword(name, 'binlog', 24);
  const text = segs.map((s) => s.text).join('');
  assert.ok(text.startsWith('…'));
  assert.ok(text.endsWith('…'));
  assert.ok(text.includes('binlog'));
  assert.ok(segs.some((s) => s.matched && s.text === 'binlog'));
});

test('truncateAroundKeyword keeps the keyword visible near the tail', () => {
  const name = 'datasync_plus_client_binlog_position-mysql-soft-delete';
  const segs = truncateAroundKeyword(name, 'soft-delete', 28);
  const text = segs.map((s) => s.text).join('');
  assert.ok(text.startsWith('…'));
  assert.ok(text.endsWith('soft-delete'));
});

test('truncateAroundKeyword falls back to middle truncation without keyword', () => {
  const name = 'datasync_plus_client_binlog_position-mysql';
  const segs = truncateAroundKeyword(name, null, 24);
  const text = segs.map((s) => s.text).join('');
  assert.ok(text.includes('…'));
  assert.ok(segs.every((s) => !s.matched));
});

test('truncateAroundKeyword highlight is case-insensitive', () => {
  const segs = truncateAroundKeyword('MySQL_CDC_Config', 'mysql', 28);
  assert.deepEqual(segs[0], { text: 'MySQL', matched: true });
});

test('truncateAroundKeyword keeps a long keyword fully visible and highlighted', () => {
  const name = 'aaaaaaaaa' + 'binlog_position' + 'bbbbbbbbbb';
  const segs = truncateAroundKeyword(name, 'binlog_position', 24);
  const text = segs.map((s) => s.text).join('');
  assert.ok(text.includes('binlog_position'));
  assert.ok(segs.some((s) => s.matched && s.text === 'binlog_position'));
});

test('shardBadge maps sharding patterns to Chinese badges', () => {
  assert.deepEqual(shardBadge(['MONTH'], 12), { label: '按月 ×12', tone: 'warning' });
  assert.deepEqual(shardBadge(['DAY'], 30), { label: '按日 ×30', tone: 'warning' });
  assert.deepEqual(shardBadge(['NUMERIC_SLOT'], 16), { label: '哈希槽 ×16', tone: 'warning' });
  assert.deepEqual(shardBadge(['PHYSICAL_ONLY'], 4), { label: '×4 物理分片', tone: 'default' });
  assert.equal(shardBadge([], 1), null);
  assert.equal(shardBadge(null, null), null);
});

test('shardBadge supports the PARTITION pattern (pg_partman)', () => {
  assert.deepEqual(shardBadge(['PARTITION'], 27), { label: '分区 ×27', tone: 'warning' });
  assert.deepEqual(shardBadge(['PARTITION'], 1), { label: '分区 ×1', tone: 'default' });
  // 多形态取首个的既有语义不回归：PHYSICAL_ONLY 在前时仍走物理分片分支。
  assert.deepEqual(shardBadge(['PHYSICAL_ONLY', 'PARTITION'], 4), { label: '×4 物理分片', tone: 'default' });
});

test('envBadges dedupes, lowercases and orders prod > uat > qa > dev', () => {
  assert.deepEqual(envBadges(['qa', 'QA', 'uat']), ['uat', 'qa']);
  assert.deepEqual(envBadges(['dev', 'prod']), ['prod', 'dev']);
  assert.deepEqual(envBadges([]), []);
});
