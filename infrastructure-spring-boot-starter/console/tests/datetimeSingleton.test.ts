// 时间呈现单源守卫（2026-12-02 收编）。
//
// <h3>为什么要守卫</h3> 时间格式化曾经在 8 处各写一份：导出文件名日期戳 4 处
// `toISOString().slice(0,10)`（UTC 口径，跨时区导出会把「今天」写成昨天）、
// resourceLocatorView 两处手写 pad 年月日、McpAccessPage 三处 UTC 日/时分、
// ScanTimeline 一处墙钟、groupExport/导出时间行/SourcesPage/PipelinePage 各一处。
// 这些都不是「看起来一样」就能放任的：口径（UTC vs 本地）、补零、截断位置
// 任一处漂移，用户看到的时间就会悄悄错位。
//
// <h3>判据</h3>
// ① 展示用的日期/时间组装一律走 utils/datetime.ts；其他文件出现 `getMonth()`、
//    `toISOString().slice(...)`、`.toISOString().replace(...)` 即为第二套实现。
// ② 持久化 ISO 序列化是**存储形态**而非展示，必须留在写入点（savedAt / capturedAt /
//    checkedAt / 粘贴记录），以白名单钉住——增删都要回来说明理由。
// ③ 单源函数自身行为用真值锁：本地日期戳、UTC 日/时分、墙钟、绝对/相对时间。
//
// 一律先 stripComments：注释里会引用旧写法（'toISOString().slice(0,10)'），不去注释即假红。
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import test from 'node:test';
import { fileURLToPath } from 'node:url';
import { stripComments } from './helpers/sourceText.ts';
import {
  exportDateStamp,
  formatClock,
  formatEpochMillis,
  formatRelativeFromEpoch,
  formatRelativeTime,
  formatUtcDateTime,
  utcDay,
  utcHourMinute,
} from '../src/utils/datetime.ts';

const here = path.dirname(fileURLToPath(import.meta.url));
const SRC = path.resolve(here, '../src');

/**
 * 持久化 ISO 序列化的在案白名单（存储形态，不是展示格式化）：文件 → 允许的
 * `new Date().toISOString()` 处数。判据：值被原样写进 localStorage / 快照 /
 * 检查记录，而不是渲染给人看的时间文案。增删都要回来说明理由。
 */
const PERSISTED_ISO_WHITELIST: Record<string, number> = {
  'features/connections/connectionTablePrefs.ts': 1,   // 列偏好 savedAt
  'features/connections/DetailDrawer.tsx': 1,         // 连接详情复制记录的 ISO 时间
  'pages/mcp/McpOverviewTab.tsx': 1,                  // MCP 连通性检查 checkedAt
  'features/resource-locator/scanTimelineView.ts': 1, // 扫描快照 capturedAt
};

function listSources(): string[] {
  return fs.readdirSync(SRC, { recursive: true })
    .map((p) => String(p).replace(/\\/g, '/'))
    .filter((p) => /\.tsx?$/.test(p) && !p.endsWith('.d.ts'));
}

test('展示用时间组装单源：除 utils/datetime.ts 外不许手写 getMonth()/toISOString 截断', () => {
  const offenders: string[] = [];
  for (const rel of listSources()) {
    if (rel === 'utils/datetime.ts') {
      continue; // 单源自身当然要写这些
    }
    // 只看代码形态：去掉注释（注释会引用旧写法）
    const src = stripComments(fs.readFileSync(path.join(SRC, rel), 'utf8'));
    const getMonth = (src.match(/getMonth\(\)/g) ?? []).length;
    const sliced = (src.match(/toISOString\(\)\s*\.\s*(?:slice|replace|substring|substr)\(/g) ?? []).length;
    // 第三族：new Date(...).toLocaleString()/toLocaleTimeString()/toLocaleDateString()——
    // 格式随运行环境 locale 漂移，与 zh-CN 显式格式（formatDateTime）不一致。
    const localeFormatted = (src.match(/new Date\([^()]*\)\s*\.\s*toLocale(?:Date|Time)?String\(/g) ?? []).length;
    const plain = (src.match(/new Date\(\)\.toISOString\(\)/g) ?? []).length;
    const allowed = PERSISTED_ISO_WHITELIST[rel] ?? 0;
    // 截断/拼装/locale 依赖（带 slice/replace/toLocaleString）= 一定是展示格式化，永不豁免
    if (getMonth > 0 || sliced > 0 || localeFormatted > 0) {
      offenders.push(`${rel}（getMonth×${getMonth} 截断×${sliced} toLocale×${localeFormatted}）`);
      continue;
    }
    // 裸 toISOString() 只允许白名单数量的持久化写入
    if (plain > allowed) {
      offenders.push(`${rel}（裸 toISOString×${plain}，白名单 ${allowed}）`);
    }
  }
  assert.deepEqual(offenders, [], `时间展示出现第二套实现（应改用 utils/datetime）：${offenders.join('; ')}`);
});

test('展示用时间组装单源：Intl.DateTimeFormat 只允许在 utils/datetime.ts', () => {
  // 2026-12-02：上一版守卫只抓 pad/ISO/locale 三种形态，四处
  // `new Intl.DateTimeFormat('zh-CN', …)` 副本从缝里留了下来（连接校验/抽屉折叠头/
  // 资源扫描时刻/MCP 台账）。格式化口径（分隔符、秒级、时区）必须只有一份。
  const offenders = listSources().filter((rel) => {
    if (rel === 'utils/datetime.ts') return false;
    return /new Intl\.DateTimeFormat\(/.test(stripComments(fs.readFileSync(path.join(SRC, rel), 'utf8')));
  });
  assert.deepEqual(
    offenders,
    [],
    `日期时间格式化必须走 utils/datetime，不得各持 Intl 副本：${offenders.join(', ')}`,
  );
});

test('单源真值：本地日期戳/UTC 日时分/墙钟/绝对时间', () => {
  // 2026-12-02T03:04:05.000Z（UTC）
  const utc = Date.UTC(2026, 11, 2, 3, 4, 5);
  assert.equal(utcDay(utc), '2026-12-02', 'UTC 日取 UTC 日历');
  assert.equal(utcHourMinute(utc), '03:04', 'UTC 时分取 UTC 时钟');
  assert.equal(formatUtcDateTime(utc), '2026-12-02 03:04:05', 'UTC 完整时间明确标注 UTC');
  // 本地口径：用本地构造的 Date 断言，避免测试机时区差异
  const local = new Date(2026, 11, 2, 9, 8, 7);
  assert.equal(exportDateStamp(local), '2026-12-02', '导出日期戳按本地日历');
  assert.equal(formatClock(local.getTime()), '09:08:07', '墙钟按本地时钟');
  assert.equal(formatEpochMillis(local.getTime()), '2026-12-02 09:08:07', '绝对时间按本地时钟');
});

test('单源真值：相对时间档位（刚刚/分/时/天/回退绝对）两入口口径一致', () => {
  const now = Date.UTC(2026, 11, 2, 12, 0, 0);
  const minute = 60_000;
  const hour = 60 * minute;
  const day = 24 * hour;
  assert.equal(formatRelativeFromEpoch(now - 30_000, now), '刚刚');
  assert.equal(formatRelativeTime(new Date(now - 30_000).toISOString(), now), '刚刚');
  assert.equal(formatRelativeFromEpoch(now - 5 * minute, now), '5 分钟前');
  assert.equal(formatRelativeTime(new Date(now - 5 * minute).toISOString(), now), '5 分钟前');
  assert.equal(formatRelativeFromEpoch(now - 3 * hour, now), '3 小时前');
  assert.equal(formatRelativeTime(new Date(now - 3 * hour).toISOString(), now), '3 小时前');
  // 昨天是字符串档位差异（formatRelativeTime 有「昨天」，epoch 版只有 N 天前）——两者都以天为界，不混档
  assert.match(formatRelativeTime(new Date(now - day).toISOString(), now), /昨天|1 天前/);
});
