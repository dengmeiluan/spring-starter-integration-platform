import type { ReactNode } from 'react';
import { Input } from 'antd';

/**
 * 内联检索框：console 里所有「在一个局部区域里搜文本」的统一外观与行为。
 *
 * <h3>为什么抽出来（2026-11-18）</h3>
 * 到这一轮为止，全 console 有三处各自手写的检索框：
 *   · 配置原文抽屉（在配置里搜 key / 值，带命中计数与上下跳转）
 *   · 资源字段表（在 N 行里搜字段 / 值）
 *   · 定义映射（在定义 / 映射里搜字段或值，带命中计数）
 * 三处的宽度（200 / 280 / 300）、外边距、清除行为都是各写一遍，改一处风格要改三处，
 * 而且容易漂移。这里统一为：
 *
 *   - 尺寸：`size="small"` + 固定宽度（默认 280，可按场地收窄）
 *   - 行为：`allowClear` 一致；值受控（`value` + `onChange`）
 *   - 右侧可挂 `extra`：命中计数、上/下一个跳转这类「检索附属物」放在同一行
 *   - 无障碍：`aria-label` 必填，避免只剩 placeholder 作为唯一可访问名
 *
 * 刻意**不做**的事：不内置防抖、不内置高亮。检索的数据范围（几行 vs 几千行）与
 * 高亮方式（`<mark>` / token 分色）在各场地差别很大，内置只会让某一处变差。
 */
export function InlineSearch({
  value,
  onChange,
  ariaLabel,
  placeholder,
  width = 280,
  extra,
  marginBottom = 8,
}: {
  value: string;
  onChange: (next: string) => void;
  ariaLabel: string;
  placeholder: string;
  width?: number;
  extra?: ReactNode;
  marginBottom?: number;
}) {
  return (
    <div style={{ marginBottom, display: 'flex', alignItems: 'center', gap: 8, flexWrap: 'wrap' }}>
      <Input
        allowClear
        size="small"
        style={{ width }}
        value={value}
        onChange={(event) => onChange(event.target.value)}
        placeholder={placeholder}
        aria-label={ariaLabel}
      />
      {extra}
    </div>
  );
}

export default InlineSearch;
