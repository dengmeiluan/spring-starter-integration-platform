/**
 * 名称可读性引擎：连接中心与资源定位共用的纯函数。
 * 数据依据（2026-08-06 实测）：52% 资源名超 24 字符、单前缀聚集 26%，
 * 尾部截断恰好隐藏差异部分，因此一律保头尾/保关键词。
 */

export interface NameSegment {
  text: string;
  matched: boolean;
}

export interface ShardBadgeInfo {
  label: string;
  tone: 'default' | 'warning';
}

const ELLIPSIS = '…';
const ENV_ORDER = ['prod', 'uat', 'qa', 'dev'];
const SHARD_LABELS: Record<string, string> = {
  DAY: '按日',
  MONTH: '按月',
  NUMERIC_SLOT: '哈希槽',
  PARTITION: '分区',
  PHYSICAL_ONLY: '物理分片',
};

/** 超长名称保头尾截中间；不超过 max 时原样返回。 */
export function middleTruncate(name: string, max = 28): string {
  if (!name) return '';
  if (name.length <= max) return name;
  const head = Math.ceil((max - 1) * 0.55);
  const tail = max - 1 - head;
  return `${name.slice(0, head)}${ELLIPSIS}${name.slice(name.length - tail)}`;
}

/** 按关键词（大小写不敏感）把文本切成 matched 分段，供高亮渲染。 */
export function splitKeywordSegments(name: string, keyword?: string | null): NameSegment[] {
  const needle = (keyword ?? '').trim().toLowerCase();
  if (!name) return [{ text: '', matched: false }];
  if (!needle) return [{ text: name, matched: false }];
  const lower = name.toLowerCase();
  const segments: NameSegment[] = [];
  let cursor = 0;
  for (;;) {
    const hit = lower.indexOf(needle, cursor);
    if (hit < 0) break;
    if (hit > cursor) segments.push({ text: name.slice(cursor, hit), matched: false });
    segments.push({ text: name.slice(hit, hit + needle.length), matched: true });
    cursor = hit + needle.length;
  }
  if (cursor < name.length) segments.push({ text: name.slice(cursor), matched: false });
  return segments.length ? segments : [{ text: name, matched: false }];
}

/**
 * 关键词感知截断：保证关键词始终可见——
 * 关键词靠近头部保头、靠近尾部保尾、居中则两侧省略号，随后再做高亮分段。
 */
export function truncateAroundKeyword(
  name: string,
  keyword?: string | null,
  max = 28,
): NameSegment[] {
  const kw = (keyword ?? '').trim();
  if (!name) return [{ text: '', matched: false }];
  if (name.length <= max) return splitKeywordSegments(name, kw);
  const idx = kw ? name.toLowerCase().indexOf(kw.toLowerCase()) : -1;
  if (idx < 0) return splitKeywordSegments(middleTruncate(name, max), kw);
  const room = max - 1;
  let start: number;
  if (idx <= room / 2) {
    start = 0;
  } else if (idx + kw.length >= name.length - room / 2) {
    start = name.length - room;
  } else {
    start = idx - Math.max(0, Math.floor((room - kw.length) / 2));
  }
  // 钳制：关键词长度超过 room/2 时，头/尾分支可能把关键词切掉，强制窗口覆盖完整关键词。
  start = Math.min(start, idx);
  start = Math.max(start, idx + kw.length - room);
  start = Math.max(0, Math.min(start, name.length - room));
  const end = Math.min(name.length, start + room);
  const display = (start > 0 ? ELLIPSIS : '') + name.slice(start, end) + (end < name.length ? ELLIPSIS : '');
  return splitKeywordSegments(display, kw);
}

/** 分片形态徽章：56% 的表有分片，形态是用户判断「几张物理表」的第一信号。多形态时取首个。 */
export function shardBadge(
  patterns: Array<string | null | undefined> | null | undefined,
  memberCount?: number | null,
): ShardBadgeInfo | null {
  const list = (patterns ?? []).filter((p): p is string => Boolean(p));
  const count = memberCount ?? 0;
  if (!list.length) return null;
  const pattern = list[0];
  if (pattern === 'PHYSICAL_ONLY') {
    return { label: `×${count} ${SHARD_LABELS.PHYSICAL_ONLY}`, tone: 'default' };
  }
  const base = SHARD_LABELS[pattern] ?? pattern;
  return { label: `${base} ×${count}`, tone: count > 1 ? 'warning' : 'default' };
}

/** 环境徽章：去重、小写化、按 prod > uat > qa > dev 排序，未知环境排最后。 */
export function envBadges(environments: Array<string | null | undefined>): string[] {
  const seen = new Set(
    (environments ?? []).filter((e): e is string => Boolean(e)).map((e) => e.toLowerCase()),
  );
  const known = ENV_ORDER.filter((e) => seen.has(e));
  const extra = [...seen].filter((e) => !ENV_ORDER.includes(e)).sort();
  return [...known, ...extra];
}
