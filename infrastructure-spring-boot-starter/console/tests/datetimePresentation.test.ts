import assert from 'node:assert/strict';
import test from 'node:test';
import { formatDateTime, formatRelativeTime, formatDuration } from '../src/utils/datetime.ts';

// 213 批体验审计#5/#11：相对时间与耗时进位——两页共享的唯一实现（原两页各复制
// 一份 formatDateTime、耗时裸 ms 直出）。now 注入保证断言不随时钟漂移。

const NOW = Date.parse('2026-09-09T12:00:00+08:00');

test('formatDateTime：空值与非法值如实出「-」', () => {
  assert.equal(formatDateTime(null), '-');
  assert.equal(formatDateTime(undefined), '-');
  assert.equal(formatDateTime(''), '-');
  assert.equal(formatDateTime('not-a-date'), '-');
});

test('formatDateTime：合法值输出 zh-CN 完整时间戳', () => {
  // 展示层按运行环境本地时区格式化（运维看的是本机时间）；断言同样按本地时间推导，
  // 否则 CI（UTC）下 12:34+08:00 会变成 04:34 红。
  const value = '2026-09-09T12:34:56+08:00';
  const local = new Date(value);
  const text = formatDateTime(value);
  const two = (n: number) => String(n).padStart(2, '0');
  assert.match(text, new RegExp(String(local.getFullYear())));
  assert.match(text, new RegExp(two(local.getMonth() + 1)));
  assert.match(text, new RegExp(`${two(local.getHours())}:${two(local.getMinutes())}`));
});

test('formatRelativeTime：阶梯语义（刚刚/分钟/小时/昨天/天）', () => {
  assert.equal(formatRelativeTime('2026-09-09T11:59:40+08:00', NOW), '刚刚');
  assert.equal(formatRelativeTime('2026-09-09T11:55:00+08:00', NOW), '5 分钟前');
  assert.equal(formatRelativeTime('2026-09-09T09:00:00+08:00', NOW), '3 小时前');
  assert.equal(formatRelativeTime('2026-09-08T10:00:00+08:00', NOW), '昨天');
  assert.equal(formatRelativeTime('2026-09-04T12:00:00+08:00', NOW), '5 天前');
});

test('formatRelativeTime：超一个月回退短日期，未来值回退绝对时间（不猜）', () => {
  // 短日期按本地时区出 MM/DD（UTC 下 08-01T00:00+08:00 落在 07/31）；期望值同源推导。
  const old = new Date('2026-08-01T00:00:00+08:00');
  const mmdd = `${String(old.getMonth() + 1).padStart(2, '0')}/${String(old.getDate()).padStart(2, '0')}`;
  assert.equal(formatRelativeTime('2026-08-01T00:00:00+08:00', NOW), mmdd);
  const future = formatRelativeTime('2027-01-01T00:00:00+08:00', NOW);
  assert.match(future, /^2026|^2027|\/|年/);
});

test('formatRelativeTime：空值与非法值「-」', () => {
  assert.equal(formatRelativeTime(null, NOW), '-');
  assert.equal(formatRelativeTime('garbage', NOW), '-');
});

test('formatDuration：秒以下 ms 原值，以上进位秒（万级毫秒一眼可读）', () => {
  assert.equal(formatDuration(null), '-');
  assert.equal(formatDuration(undefined), '-');
  assert.equal(formatDuration(0), '0 ms');
  assert.equal(formatDuration(840), '840 ms');
  assert.equal(formatDuration(12340), '12.34 s');
  assert.equal(formatDuration(61_000), '61.00 s');
});
