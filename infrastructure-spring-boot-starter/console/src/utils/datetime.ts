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

/** 短日期（当年省年份）：`MM-DD HH:mm` / `YYYY-MM-DD HH:mm`。 */
export function formatShortDateTime(value: string | number | null | undefined, now = new Date()): string {
  if (value === null || value === undefined || value === '') return '';
  const time = new Date(value);
  if (Number.isNaN(time.getTime())) return '';
  const pad = (n: number) => String(n).padStart(2, '0');
  const mdHm = `${pad(time.getMonth() + 1)}-${pad(time.getDate())} ${pad(time.getHours())}:${pad(time.getMinutes())}`;
  return time.getFullYear() === now.getFullYear() ? mdHm : `${time.getFullYear()}-${mdHm}`;
}
