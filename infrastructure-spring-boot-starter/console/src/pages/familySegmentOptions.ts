import type { InfrastructureConnectionVO } from '../api/infrastructure';
import { connectionArchitectureLabel } from '../features/connections/connectionCapabilities.ts';

export const ALL_FAMILY_VALUE = 'ALL';
// architectureType 为 null 的记录归入空串桶（「待识别」）。不能用 UNKNOWN 之类的字符串哨兵键：
// 它不在 ARCHITECTURE_LABELS 里，label 会渲染成 "undefined (N)"；且后端 facet 匹配
// （normalize(null)=""）也查不出这个桶，选中必得空列表。
export const UNRECOGNIZED_FAMILY_VALUE = '';

export interface ConnectionFamilyBaseline {
  counts: Map<string, number>;
  total: number;
}

export interface ConnectionFamilySegmentOption {
  value: string;
  label: string;
  disabled?: boolean;
  title?: string;
}

// 由基线构建 Segmented 选项（基线由页面从后端 facets 快照全量口径转换，Task 15 起
// 前端不再自行聚合）：
// - 「全部 (N)」的 N 是基线总量（未按族筛选的口径），选中某族后不坍缩；
// - 「待识别」桶只展示计数、渲染为 disabled（后端 facet 不支持按待识别筛选），
//   其计数仍计入「全部」。
export const buildConnectionFamilySegmentOptions = (
  baseline: ConnectionFamilyBaseline,
): ConnectionFamilySegmentOption[] => {
  const familyOptions = Array.from(baseline.counts.entries())
    .sort((left, right) => right[1] - left[1])
    .map(([value, count]): ConnectionFamilySegmentOption => {
      if (value === UNRECOGNIZED_FAMILY_VALUE) {
        return {
          value: UNRECOGNIZED_FAMILY_VALUE,
          label: `${connectionArchitectureLabel(null)} (${count.toLocaleString()})`,
          disabled: true,
          title: '暂不支持按待识别筛选',
        };
      }
      return {
        value,
        label: `${connectionArchitectureLabel(value as InfrastructureConnectionVO['architectureType'])} (${count.toLocaleString()})`,
      };
    });
  return [
    { value: ALL_FAMILY_VALUE, label: `全部 (${baseline.total.toLocaleString()})` },
    ...familyOptions,
  ];
};
