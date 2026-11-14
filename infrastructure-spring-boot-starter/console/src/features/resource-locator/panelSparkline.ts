import type { InfrastructureResourcePanelSectionVO, InfrastructureResourcePanelVO } from '../../api/infrastructure';

/**
 * 2026-09-07 第四十二轮（可视化轴第二批）：面板堆积趋势 sparkline 纯函数层。
 * 采样在渲染器 TTL/手动刷新成功时统一记录（同一次打开会话内的最近 N 次快照，
 * 不做 localStorage 持久化——刷新页面即从零积累，与「会话内趋势」语义一致）。
 * 这里只做：堆积条目提取（label 含「堆积」的 KV 条目，与 41 轮内联条形同关键词）、
 * 序列截断、坐标归一化。纯函数禁 window.localStorage（node 测试环境纪律）。
 */

export const SPARKLINE_LAG_KEYWORD = '堆积';
export const SPARKLINE_MAX_SAMPLES = 60;
export const SPARKLINE_MAX_RESOURCES = 40;

/** 千分位/纯数值解析（服务端格式化值的唯一客户端解码口径，41 轮同款）。 */
export function parsePanelNumber(raw: string | undefined): number | null {
  if (!raw) {
    return null;
  }
  const text = raw.replace(/,/g, '').trim();
  return /^\d+(\.\d+)?$/.test(text) ? Number(text) : null;
}

/** 确定性千分位（避免 toLocaleString 的 ICU 环境差异，形态与服务端口径一致）。 */
export function formatCountText(value: number): string {
  const sign = value < 0 ? '-' : '';
  return sign + String(Math.abs(Math.round(value))).replace(/\B(?=(\d{3})+(?!\d))/g, ',');
}

/** 提取本面板中可采样的堆积条目（KV_TABLE 限定——堆积是概览级量，子表行不进趋势）。 */
export function sampleLagEntries(
  sections: InfrastructureResourcePanelSectionVO[],
): { label: string; value: number }[] {
  const samples: { label: string; value: number }[] = [];
  (sections || []).forEach((section) => {
    if (section.type !== 'KV_TABLE') {
      return;
    }
    (section.entries || []).forEach((entry) => {
      if (!entry.label || !entry.label.includes(SPARKLINE_LAG_KEYWORD)) {
        return;
      }
      const value = parsePanelNumber(entry.value);
      if (value !== null) {
        samples.push({ label: entry.label, value });
      }
    });
  });
  return samples;
}

export type SparklineHistory = Map<string, Map<string, number[]>>;

/**
 * 把一次成功拉取的面板写入历史（原地修改 ref 持有的 Map，渲染由随后的
 * setPanels 驱动）。资源桶 FIFO 上限防长会话无界增长；单序列样本数截断。
 */
export function recordLagSamples(
  history: SparklineHistory,
  resourceKey: string,
  panels: Pick<InfrastructureResourcePanelVO, 'sections'>,
): void {
  const samples = sampleLagEntries(panels.sections || []);
  if (samples.length === 0) {
    return;
  }
  let bucket = history.get(resourceKey);
  if (!bucket) {
    bucket = new Map();
    while (history.size >= SPARKLINE_MAX_RESOURCES) {
      const oldest = history.keys().next();
      if (oldest.done) {
        break;
      }
      history.delete(oldest.value);
    }
    history.set(resourceKey, bucket);
  }
  samples.forEach(({ label, value }) => {
    const series = bucket.get(label) || [];
    series.push(value);
    if (series.length > SPARKLINE_MAX_SAMPLES) {
      series.splice(0, series.length - SPARKLINE_MAX_SAMPLES);
    }
    bucket.set(label, series);
  });
}

/**
 * 值序列 → 折线坐标（x 均匀分布、y 按 [min,max] 归一化到 [pad, height-pad]；
 * 全等值画水平中线——「无变化」的正确编码）。少于 2 点返回空（单点无趋势）。
 */
export function sparklinePoints(
  values: number[],
  width: number,
  height: number,
  pad = 2,
): [number, number][] {
  if (values.length < 2 || width <= pad * 2 || height <= pad * 2) {
    return [];
  }
  const min = Math.min(...values);
  const max = Math.max(...values);
  const span = max - min;
  const stepX = (width - pad * 2) / (values.length - 1);
  return values.map((value, index) => {
    const x = pad + index * stepX;
    const y = span === 0
      ? height / 2
      : pad + (1 - (value - min) / span) * (height - pad * 2);
    return [x, y];
  });
}

/** 悬停文案：次数+当前值+区间（调用方保证 length >= 2）。 */
export function sparklineTitle(values: number[]): string {
  const min = Math.min(...values);
  const max = Math.max(...values);
  const current = values[values.length - 1];
  return `最近 ${values.length} 次采样 · 当前 ${formatCountText(current)}`
    + ` · 区间 ${formatCountText(min)} ~ ${formatCountText(max)}`;
}
