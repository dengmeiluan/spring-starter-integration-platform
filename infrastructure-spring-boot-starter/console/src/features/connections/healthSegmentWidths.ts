/** Largest-remainder allocation keeps all three rounded segments within a 100% track. */
export function healthSegmentWidths(reachable: number, failed: number, total: number): number[] {
  const safeTotal = Math.max(0, total);
  const counts = [Math.max(0, reachable), Math.max(0, failed), Math.max(0, safeTotal - reachable - failed)];
  const sum = counts.reduce((value, count) => value + count, 0);
  if (sum === 0) return [0, 0, 100];
  const exact = counts.map((count) => count / sum * 100);
  const widths = exact.map(Math.floor);
  const order = exact.map((value, index) => ({ index, fraction: value - widths[index] }))
    .sort((a, b) => b.fraction - a.fraction);
  const remainder = Math.max(0, 100 - widths.reduce((value, width) => value + width, 0));
  for (let index = 0; index < remainder; index += 1) widths[order[index].index] += 1;
  return widths;
}
