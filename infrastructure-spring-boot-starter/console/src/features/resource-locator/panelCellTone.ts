/**
 * 面板单元格的语义色调（2026-11-18）。
 *
 * <h3>为什么需要</h3>
 * 资源详情里的结构表（ES 的 shards/segments、关系型的字段表）此前所有单元格同权：
 * 「主/副」「状态」「文档数 1,234」「—」都长一个样。用户点名过「扁平化不代表没有区分」，
 * 而这类表格恰恰是信息最密集的地方——**值和值之间要有层次**，但不需要边框和底色块。
 *
 * <h3>为什么按「列名 + 值」双判据，而不是只按列名</h3>
 * 列名由各 provider 决定（关系型是「字段/类型/可空/主键」，ES 是「分片/主/副/状态/文档数」），
 * 列名会随 provider 漂移；但**值的形态稳定**（数字、占位符、主副角色）。所以：
 * 值形态优先，列名只用于「主键」这类语义补充。判据写在纯函数里，可单测、不看 UI 也能验。
 */
export type PanelCellTone = 'strong' | 'muted' | 'numeric' | 'plain';

/** 空值占位符：这些值不该有存在感（不是数据，是"没有"）。 */
const PLACEHOLDER_VALUES = new Set(['', '-', '—', '--', 'n/a', 'null', '无']);

/** 带单位的数字：1,234 / 12.5 / 30% / 1.2GB / 300ms / 5s。 */
const NUMERIC_PATTERN = /^[-+]?[\d,]*\d(\.\d+)?\s*(%|[kKmMgGtT][bB]?|[bB]|[mM][sS]|[sS]|[mM]|[hH])?$/;

/** 语义上更强的列（身份类），值要更醒目。 */
const STRONG_COLUMN_KEYWORDS = ['主键', 'PK', '键'];

export function panelCellTone(columnTitle: string, rawValue: string | null | undefined): PanelCellTone {
  const value = (rawValue ?? '').trim();
  if (PLACEHOLDER_VALUES.has(value.toLowerCase()) || value === '—') {
    return 'muted';
  }
  if (STRONG_COLUMN_KEYWORDS.some((keyword) => (columnTitle || '').includes(keyword))) {
    return 'strong';
  }
  if (NUMERIC_PATTERN.test(value)) {
    return 'numeric';
  }
  return 'plain';
}

/**
 * 语义色调 → 需要的呈现属性（字重/次级色/等宽数字走 antd prop，色彩档走内联 token）。
 *
 * <h3>2026-11-19 补色彩档</h3>
 * 首版刻意只有字重（扁平 v2「行线归零」时期的最小实现），用户实报
 * 「扁平化不代表所有信息都没有高亮区分」，斥候对标 ES 控制台后定位结构表
 * 「一片灰」——数字是面板里最该扫读的信息，光靠等宽不够，补色彩档：
 * numeric/strong 给主色（值从文本行里跳出来），muted 弱到三级灰（比正文更退后）。
 * 色值只允许 --qh-* token（禁 antd 调色板），亮暗主题随 token 自动适配；
 * muted 保留 secondary prop 作 antd 层兜底（内联色被剥离时仍弱化）。
 */
export function panelCellStyle(tone: PanelCellTone): {
  strong?: boolean;
  secondary?: boolean;
  fontVariantNumeric?: 'tabular-nums';
  color?: 'var(--qh-primary)' | 'var(--qh-text-tertiary)';
} {
  switch (tone) {
    case 'strong':
      return { strong: true, color: 'var(--qh-primary)' };
    case 'muted':
      return { secondary: true, color: 'var(--qh-text-tertiary)' };
    case 'numeric':
      return { fontVariantNumeric: 'tabular-nums', color: 'var(--qh-primary)' };
    default:
      return {};
  }
}
