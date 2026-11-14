import { summarize } from '../../utils/table-core/summarize.ts';

/* 二百四十四批（I3 尾巴）：表底聚合条的文本口径——summarize 纯核心的首个消费方。
   所析铁律：聚合基座=调用方传入的过滤后行集（visibleSource），所见即所析；
   数值列给 Σ/均/极差，类目列给 distinct 种数（单一取值不展示=零噪音）。 */

export type AggMode = 'numeric' | 'distinct';

const fmt = (n: number) => n.toLocaleString('zh-CN');

export function rowCountText(n: number): string {
  return `${fmt(n)} 行`;
}

/** 数值列：numCount=0（列不可聚合/全空）返回 null，调用方该格留空 */
export function aggCellText(mode: AggMode, values: unknown[]): string | null {
  const s = summarize(values);
  if (mode === 'numeric') {
    if (s.numCount === 0 || s.avg === null || s.min === null || s.max === null) return null;
    const avg = Number.isInteger(s.avg) ? s.avg.toFixed(0) : s.avg.toFixed(1);
    return `Σ ${fmt(s.sum)} · 均 ${avg} · ${fmt(s.min)}~${fmt(s.max)}`;
  }
  return s.distinct > 1 ? `${s.distinct} 种` : null;
}
