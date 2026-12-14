import dayjs from 'dayjs';
import relativeTime from 'dayjs/plugin/relativeTime.js';
import utc from 'dayjs/plugin/utc.js';
import 'dayjs/locale/zh-cn.js';

dayjs.extend(relativeTime);
dayjs.extend(utc);
dayjs.locale('zh-cn');

const DATETIME_FORMAT = 'YYYY-MM-DD HH:mm:ss';
const MINUTE_FORMAT = 'YYYY-MM-DD HH:mm';

export function formatDateTime(value: string | null | undefined): string {
  const date = dayjs(value);
  return value && date.isValid() ? date.format(DATETIME_FORMAT) : '-';
}

export function formatDateTimeMinute(value: string | null | undefined): string {
  const date = dayjs(value);
  return value && date.isValid() ? date.format(MINUTE_FORMAT) : '-';
}

export function formatRelativeTime(value: string | null | undefined, now = Date.now()): string {
  const date = dayjs(value);
  if (!value || !date.isValid()) {
    return '-';
  }
  if (date.valueOf() > now) {
    return formatDateTime(value);
  }
  const elapsed = now - date.valueOf();
  if (elapsed < 60_000) {
    return '刚刚';
  }
  if (elapsed < 30 * 24 * 60 * 60 * 1000) {
    if (date.isSame(dayjs(now).subtract(1, 'day'), 'day')) {
      return '昨天';
    }
    return date.from(dayjs(now));
  }
  return date.format('MM-DD HH:mm');
}

export function formatDuration(milliseconds: number | null | undefined): string {
  if (milliseconds === null || milliseconds === undefined || !Number.isFinite(milliseconds)) {
    return '-';
  }
  return milliseconds < 1000
    ? `${Math.round(milliseconds)} ms`
    : `${(milliseconds / 1000).toFixed(2)} s`;
}

export function formatEpochMillis(epochMillis: number | null | undefined): string {
  const date = dayjs(epochMillis);
  return epochMillis !== null && epochMillis !== undefined && date.isValid()
    ? date.format(DATETIME_FORMAT)
    : '-';
}

export function formatRelativeFromEpoch(epochMillis: number, now = Date.now()): string {
  const date = dayjs(epochMillis);
  if (!date.isValid()) {
    return '-';
  }
  const elapsed = now - epochMillis;
  if (elapsed < 0 || elapsed >= 30 * 24 * 60 * 60 * 1000) {
    return formatEpochMillis(epochMillis);
  }
  return formatRelativeTime(date.toISOString(), now);
}

export function exportDateStamp(date = new Date()): string {
  return dayjs(date).format('YYYY-MM-DD');
}

export function utcDay(epochMillis: number): string {
  const date = dayjs.utc(epochMillis);
  return date.isValid() ? date.format('YYYY-MM-DD') : '-';
}

export function utcHourMinute(epochMillis: number): string {
  const date = dayjs.utc(epochMillis);
  return date.isValid() ? date.format('HH:mm') : '-';
}

export function formatUtcDateTime(value: Date | number | null | undefined): string {
  if (value === null || value === undefined) {
    return '-';
  }
  const date = dayjs.utc(value);
  return date.isValid() ? date.format(DATETIME_FORMAT) : '-';
}

export function formatClock(epochMillis: number | null | undefined): string {
  const date = dayjs(epochMillis);
  return epochMillis !== null && epochMillis !== undefined && date.isValid()
    ? date.format('HH:mm:ss')
    : '-';
}

export function formatShortDateTime(
  value: string | number | null | undefined,
  now = new Date(),
): string {
  const date = dayjs(value);
  if (value === null || value === undefined || value === '' || !date.isValid()) {
    return '';
  }
  const format = date.year() === dayjs(now).year() ? 'MM-DD HH:mm' : MINUTE_FORMAT;
  return date.format(format);
}
