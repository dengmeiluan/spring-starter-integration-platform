/**
 * 命令面板 fuzzy 打分（CMP R14 单源，2026-11-19）：
 * 直接子串按 indexOf 位次计分（越靠前越优）；子序列按间隔数罚（gap 越大越差）。
 * 打分只做排序不做过滤（-1=落选）。配置中心 ⌘K 与 PageQuickPalette 共用同一手感。
 */
export const paletteScore = (texts: Array<string | undefined>, needle: string): number => {
  let best = -1;
  for (const raw of texts) {
    const text = (raw ?? '').toLowerCase();
    const direct = text.indexOf(needle);
    if (direct >= 0) {
      const score = 10000 - direct * 10;
      if (score > best) {
        best = score;
      }
      continue;
    }
    let cursor = -1;
    let gap = 0;
    let ok = true;
    for (const ch of needle) {
      const at = text.indexOf(ch, cursor + 1);
      if (at < 0) {
        ok = false;
        break;
      }
      gap += at - cursor - 1;
      cursor = at;
    }
    if (ok) {
      const score = 5000 - gap * 25;
      if (score > best) {
        best = score;
      }
    }
  }
  return best;
};
