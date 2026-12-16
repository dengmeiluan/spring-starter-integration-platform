/**
 * 「无值」展示的唯一口径（2026-11-27 全站展示统一）。
 *
 * 此前同一概念三套写法：连接侧 `value || '-'`（顺带把数字 0 也画成占位符）、
 * 资源侧显式空判 `'-'`，而抽屉面板用全角 `'—'`。同一种数据必须同一种形式：
 * 一律 `—`（U+2014）。数据诚实口径：`—` 只表示「没有样本/没有值」，
 * 「没读到/没解析出」必须另有说明，不得用占位符伪装。
 */
export const EMPTY_VALUE = '—';

export function displayValue(value: string | number | null | undefined): string {
  return value === null || value === undefined || value === '' ? EMPTY_VALUE : String(value);
}
