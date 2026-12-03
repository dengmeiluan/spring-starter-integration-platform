import type { CSSProperties, KeyboardEvent, ReactNode } from 'react';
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
 *   - 尺寸：默认 `size="small"` + 固定宽度（默认 280，可按场地收窄）
 *   - 行为：`allowClear` 一致；值受控（`value` + `onChange`）
 *   - 右侧可挂 `extra`：命中计数、上/下一个跳转这类「检索附属物」放在同一行
 *   - 无障碍：`aria-label` 必填，避免只剩 placeholder 作为唯一可访问名
 *
 * 刻意**不做**的事：不内置防抖、不内置高亮。检索的数据范围（几行 vs 几千行）与
 * 高亮方式（`<mark>` / token 分色）在各场地差别很大，内置只会让某一处变差。
 *
 * <h3>2026-12-03 二次收编：布局形态也归一</h3>
 * MCP 三处过滤框、资源来源搜索、列漏斗、配置中心主搜索仍是手写 `<Input>`。
 * 它们与 InlineSearch 差在「怎么占宽」：有的在 flex 行里吃满剩余宽度，有的
 * 带前缀图标、有的默认尺寸。为不让宿主改布局，这里补齐 `size` / `prefix` /
 * `width` / `inputStyle` / `inputClassName` / `wrapperStyle`：
 * 宿主传 `wrapperStyle={{ display: 'contents' }}` 时输入框仍直接参与宿主 flex 布局
 * （盒子消失，宽度语义与手写时逐字节相同），宿主无需为「统一」重排工具栏。
 */
/**
 * 局部子表启用检索框的最小行数（单一阈值）：小表多一个输入框只是噪音。
 * 资源字段表（ResourceDetailPanels.ChildTable）与实时卡子表
 * （ResourceCloudLiveSection.LiveChildTable）共用此常量，避免两处阈值漂移。
 */
export const TABLE_SEARCH_MIN_ROWS = 20;

export function InlineSearch({
  value,
  onChange,
  ariaLabel,
  placeholder,
  width = 280,
  extra,
  marginBottom = 8,
  onPressEnter,
  size = 'small',
  prefix,
  inputStyle,
  inputClassName,
  wrapperStyle,
  onKeyDown,
}: {
  value: string;
  onChange: (next: string) => void;
  ariaLabel: string;
  placeholder: string;
  width?: number | string;
  extra?: ReactNode;
  marginBottom?: number;
  /** 回车提交（服务端两段式过滤用：draft 随键更新、回车才应用 applied）。 */
  onPressEnter?: () => void;
  size?: 'small' | 'middle';
  prefix?: ReactNode;
  /** 输入框附加样式：需要吃满/参与宿主 flex 时与 wrapperStyle: display:contents 搭配。 */
  inputStyle?: CSSProperties;
  /** 输入框类名（调试/门禁的 querySelector 锚点从手写 Input 迁来时保留）。 */
  inputClassName?: string;
  /** 外层容器样式；`display: 'contents'` 让输入框直接做宿主的 flex 子项。 */
  wrapperStyle?: CSSProperties;
  onKeyDown?: (event: KeyboardEvent<HTMLInputElement>) => void;
}) {
  return (
    <div
      style={{
        marginBottom, display: 'flex', alignItems: 'center', gap: 8, flexWrap: 'wrap', ...wrapperStyle,
      }}
    >
      <Input
        allowClear
        size={size}
        prefix={prefix}
        style={{ width, ...inputStyle }}
        className={inputClassName}
        value={value}
        onChange={(event) => onChange(event.target.value)}
        onPressEnter={onPressEnter}
        onKeyDown={onKeyDown}
        placeholder={placeholder}
        aria-label={ariaLabel}
      />
      {extra}
    </div>
  );
}

export default InlineSearch;
