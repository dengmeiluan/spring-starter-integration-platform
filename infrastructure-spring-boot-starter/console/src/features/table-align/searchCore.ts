/* 二百三十八批 I2：结果内查找纯核心（es useGridSearch「所见即所搜」口径的 infra 版）。
   扫描范围由调用方钉死（当前页 records × 可见列）；匹配=显示文本小写包含；
   过滤模式（只看命中行）直接消费返回的行数组。 */

export function normalizeKw(kw: string): string {
  return kw.trim();
}

export function isSearching(kw: string): boolean {
  return normalizeKw(kw).length > 0;
}

/** 返回命中行（保持原序）；kw 空白=不过滤（返回原数组引用） */
export function computeMatchedRows<R>(
  rows: R[],
  cols: string[],
  getText: (row: R, col: string) => unknown,
  kw: string,
): R[] {
  const k = normalizeKw(kw).toLowerCase();
  if (!k) return rows;
  return rows.filter(row => cols.some(c => String(getText(row, c) ?? '').toLowerCase().includes(k)));
}

/** 命中格摘要（供命中列表/详情展示）：首个命中列与文本位置 */
export function firstHitCell<R>(
  row: R,
  cols: string[],
  getText: (row: R, col: string) => unknown,
  kw: string,
): { col: string; text: string } | null {
  const k = normalizeKw(kw).toLowerCase();
  if (!k) return null;
  for (const c of cols) {
    const text = String(getText(row, c) ?? '');
    if (text.toLowerCase().includes(k)) return { col: c, text };
  }
  return null;
}

/** 命中过多护栏：超过 maxShown 截断（防千行全命中全渲染拖垮窗口化） */
export function capMatched<R>(matched: R[], maxShown: number): { rows: R[]; capped: boolean } {
  return matched.length > maxShown
    ? { rows: matched.slice(0, maxShown), capped: true }
    : { rows: matched, capped: false };
}
