/*
 * 配置历史展示的纯格式化函数（2026-11-20 W19）。
 *
 * 为什么是独立 .ts 而不是塞进组件：node --test 直跑 .ts（strip-types），
 * 但 import 链不能碰 .tsx（JSX 解析不了）——ConfigHistoryPanel.tsx import 了
 * api/configCenter → request → axios，组件内函数无法被单测钉住。格式化错一个
 * pad 就会让「2026-11-20 9:5:3」这类时间误导排障，所以放这里可直测。
 */

/**
 * 归一历史时间戳：epoch millis → `YYYY-MM-DD HH:mm:ss`（本地时区，手写 pad）；
 * 纯数字字符串（后端序列化丢类型）先转 number 再格式化；其它字符串原样返回
 * （已是服务端格式化好的展示串，不二次解析编造）。
 */
export function formatHistoryTimestamp(value: number | string): string {
  const millis = typeof value === 'number' ? value : (/^\d{10,}$/.test(value.trim()) ? Number(value) : null);
  if (millis === null || !Number.isFinite(millis)) {
    return typeof value === 'string' ? value : String(value);
  }
  const date = new Date(millis);
  if (Number.isNaN(date.getTime())) {
    return String(value);
  }
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}`
    + ` ${pad(date.getHours())}:${pad(date.getMinutes())}:${pad(date.getSeconds())}`;
}

/**
 * 短 md5：截前 8 位做行内展示（32 位全串放 title 悬停）。
 * 不足 8 位（脏数据/空）原样返回——不补零编造。
 */
export function shortMd5(md5: string): string {
  return md5.length > 8 ? md5.slice(0, 8) : md5;
}

/**
 * 相对时间（2026-11-21 最近变更列）：「3 分钟前 / 2 小时前 / 5 天前」。
 * <60s 给「刚刚」；>=30 天转绝对日期（相对跨度太长失去「最近」语感，绝对日期更诚实）。
 * 非法/未来时间（时钟漂移）回落 formatHistoryTimestamp 的绝对格式，不编造相对值。
 */
export function formatRelativeTime(epochMillis: number): string {
  const delta = Date.now() - epochMillis;
  if (!Number.isFinite(delta) || delta < 0) {
    return formatHistoryTimestamp(epochMillis);
  }
  if (delta < 60_000) {
    return '刚刚';
  }
  if (delta < 3_600_000) {
    return `${Math.floor(delta / 60_000)} 分钟前`;
  }
  if (delta < 86_400_000) {
    return `${Math.floor(delta / 3_600_000)} 小时前`;
  }
  if (delta < 30 * 86_400_000) {
    return `${Math.floor(delta / 86_400_000)} 天前`;
  }
  return formatHistoryTimestamp(epochMillis);
}

/**
 * 历史条目的操作人段（2026-11-20 C3）：`操作人 srcUser（srcIp） · opType`。
 *
 * 诚实降级口径：三字段**全空返回空串**（展示层据此不渲染该段，不编造
 * 「系统/未知」充当操作人）；单边缺失只降级对应片段（srcUser 缺给 —、
 * srcIp 缺省括号、只有 opType 时只给 opType），绝不硬凑全形。
 */
export function historyActorText(entry: {
  srcUser?: string | null;
  srcIp?: string | null;
  opType?: string | null;
}): string {
  const segments: string[] = [];
  if (entry.srcUser || entry.srcIp) {
    const user = entry.srcUser || '—';
    segments.push(entry.srcIp ? `操作人 ${user}（${entry.srcIp}）` : `操作人 ${user}`);
  }
  if (entry.opType) {
    segments.push(entry.opType);
  }
  return segments.join(' · ');
}
