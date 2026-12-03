/**
 * 两页共享的时间/耗时呈现（2026-09-09 第 213 批体验审计 #5/#11）：
 * ConnectionsPage 与 ResourceLocatorPage 此前各复制一份 formatDateTime，
 * 且全部时间直出绝对时间戳——「最近发现/最近验证」用户真正关心的是多久之前。
 */

/** 绝对时间：zh-CN 完整时间戳（列表 Tooltip 与抽屉元数据的权威口径）。 */
export function formatDateTime(value: string | null | undefined): string {
  if (!value) {
    return '-';
  }
  const parsed = Date.parse(value);
  if (!Number.isFinite(parsed)) {
    return '-';
  }
  return new Intl.DateTimeFormat('zh-CN', {
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
    second: '2-digit',
    hour12: false,
  }).format(parsed);
}

/**
 * 绝对时间（分钟精度，本地）：摘要/单元格里的紧凑时刻（无秒）。
 * 2026-12-02 收编：resourceLocatorView 曾自持一份 Intl.DateTimeFormat 版本。
 */
export function formatDateTimeMinute(value: string | null | undefined): string {
  if (!value) {
    return '-';
  }
  const parsed = Date.parse(value);
  if (!Number.isFinite(parsed)) {
    return '-';
  }
  const date = new Date(parsed);
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}`
    + ` ${pad(date.getHours())}:${pad(date.getMinutes())}`;
}

/**
 * 相对时间：排障第一问是「这条多久没见了」，绝对时间降级为 Tooltip。
 * now 参数供测试注入；value 在未来（时钟偏移）时如实回退绝对日期，不猜「刚刚」。
 */
export function formatRelativeTime(value: string | null | undefined, now = Date.now()): string {
  if (!value) {
    return '-';
  }
  const parsed = Date.parse(value);
  if (!Number.isFinite(parsed)) {
    return '-';
  }
  const diffMs = now - parsed;
  if (diffMs < 0) {
    return formatDateTime(value);
  }
  const minute = 60_000;
  const hour = 60 * minute;
  const day = 24 * hour;
  if (diffMs < minute) {
    return '刚刚';
  }
  if (diffMs < hour) {
    return `${Math.floor(diffMs / minute)} 分钟前`;
  }
  if (diffMs < day) {
    return `${Math.floor(diffMs / hour)} 小时前`;
  }
  if (diffMs < 30 * day) {
    const days = Math.floor(diffMs / day);
    return days === 1 ? '昨天' : `${days} 天前`;
  }
  // 超过一个月：相对语义失去分辨力，回退短日期（年内省略年份）
  return new Intl.DateTimeFormat('zh-CN', {
    month: '2-digit', day: '2-digit', hour12: false,
  }).format(parsed);
}

/** 耗时进位：万级毫秒「12,340 ms」读两遍，「12.34 s」一眼即得；秒以下保持 ms 原值。 */
export function formatDuration(ms: number | null | undefined): string {
  if (ms === null || ms === undefined || !Number.isFinite(ms)) {
    return '-';
  }
  if (ms < 1000) {
    return `${Math.round(ms)} ms`;
  }
  return `${(ms / 1000).toFixed(2)} s`;
}

/**
 * epoch millis（后端强类型时间列）→ 同一绝对口径（`YYYY-MM-DD HH:mm:ss`，本地时区）。
 * 2026-11-26 统一：config-center/history 曾手写 pad 版本，与上面的 Intl 版本并存
 * 两套；这里合并成一份，历史/审计/链接三处都委托过来。
 */
export function formatEpochMillis(epochMillis: number | null | undefined): string {
  if (epochMillis === null || epochMillis === undefined || !Number.isFinite(epochMillis)) {
    return '-';
  }
  const date = new Date(epochMillis);
  if (Number.isNaN(date.getTime())) {
    return '-';
  }
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}`
    + ` ${pad(date.getHours())}:${pad(date.getMinutes())}:${pad(date.getSeconds())}`;
}

/** epoch millis → 相对时间（同一档位：刚/分/时/天，≥30 天回退绝对）。 */
export function formatRelativeFromEpoch(epochMillis: number, now = Date.now()): string {
  const diffMs = now - epochMillis;
  if (!Number.isFinite(diffMs) || diffMs < 0) {
    return formatEpochMillis(epochMillis);
  }
  const minute = 60_000;
  const hour = 60 * minute;
  const day = 24 * hour;
  if (diffMs < minute) return '刚刚';
  if (diffMs < hour) return `${Math.floor(diffMs / minute)} 分钟前`;
  if (diffMs < day) return `${Math.floor(diffMs / hour)} 小时前`;
  if (diffMs < 30 * day) return `${Math.floor(diffMs / day)} 天前`;
  return formatEpochMillis(epochMillis);
}

/**
 * 导出文件名的日期戳（`YYYY-MM-DD`）。四处导出（配置中心/连接/资源定位/分组对比）
 * 各自手写 `toISOString().slice(0,10)`——UTC 口径，跨时区导出会把「今天」写成昨天。
 * 这里统一成本地时区日期：导出动作发生在用户本地，「今天的导出」应按本地日历算。
 */
export function exportDateStamp(date = new Date()): string {
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}`;
}

/** UTC 日（`YYYY-MM-DD`）：只给数据面**明确以 UTC 聚合**的日桶/小时桶用，别当通用日期。 */
export function utcDay(epochMillis: number): string {
  return new Date(epochMillis).toISOString().slice(0, 10);
}

/** UTC 时分（`HH:mm`）：同上，仅用于标注「该桶是 UTC 小时」的场景。 */
export function utcHourMinute(epochMillis: number): string {
  return new Date(epochMillis).toISOString().slice(11, 16);
}

/** UTC 完整时间（`YYYY-MM-DD HH:mm:ss`）：仅供**明确标注 UTC** 的头部注释/归档用。 */
export function formatUtcDateTime(value: Date | number | null | undefined): string {
  if (value === null || value === undefined) {
    return '-';
  }
  const date = value instanceof Date ? value : new Date(value);
  if (Number.isNaN(date.getTime())) {
    return '-';
  }
  return date.toISOString().replace('T', ' ').slice(0, 19);
}

/** 本地墙上时钟（`HH:mm:ss`）：给「抓取时刻/快照时刻」这类有时间无日期的标注用。 */
export function formatClock(epochMillis: number | null | undefined): string {
  if (epochMillis === null || epochMillis === undefined || !Number.isFinite(epochMillis)) {
    return '-';
  }
  const date = new Date(epochMillis);
  if (Number.isNaN(date.getTime())) {
    return '-';
  }
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${pad(date.getHours())}:${pad(date.getMinutes())}:${pad(date.getSeconds())}`;
}

/** 短日期（当年省年份）：`MM-DD HH:mm` / `YYYY-MM-DD HH:mm`。 */
export function formatShortDateTime(value: string | number | null | undefined, now = new Date()): string {
  if (value === null || value === undefined || value === '') return '';
  const time = new Date(value);
  if (Number.isNaN(time.getTime())) return '';
  const pad = (n: number) => String(n).padStart(2, '0');
  const mdHm = `${pad(time.getMonth() + 1)}-${pad(time.getDate())} ${pad(time.getHours())}:${pad(time.getMinutes())}`;
  return time.getFullYear() === now.getFullYear() ? mdHm : `${time.getFullYear()}-${mdHm}`;
}
