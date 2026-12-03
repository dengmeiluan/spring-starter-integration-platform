import type { CSSProperties, ReactNode } from 'react';

/**
 * 「显示更多 / 加载更多」页脚（2026-11-27「同类数据同一组件」）。
 *
 * 此前同一件事有 3 套实现：配置中心三面板各抄一份**手写 `<button>` + 内联样式**
 * （全宽、顶部分隔线、8px 8px、opacity .75，其中一份多写了 fontSize 12，导致同款
 * 控件字阶不一致），来源页 / 平台链接页 / 跨源抽屉用 antd `Button type="text"`，
 * 间距、字阶、悬停态（手写版没有 hover）、加载语义（antd 转圈 vs 文案替换）全不同。
 *
 * 统一口径（微信扁平）：
 * - **block**（默认）：列表页脚整行——顶部分隔线、左对齐、12px、次级色 .75 透明度，
 *   hover/focus 提亮；用于列表容器末尾。
 * - **inline**：随文排布的小出口——无分隔线、自适应宽；用于目录/卡片组内。
 * - 加载中：`busy` 置位时按钮禁用、文案替换为 `busyLabel`、带 `aria-busy`；
 *   hover/焦点/禁用态走 .console-show-more 类（深色主题自动跟随令牌，内联样式做不到）。
 *
 * 文案与条件渲染留在宿主（「还有 N 条」的 N 由各页自己算），本组件只管形态。
 */
export interface ShowMoreRowProps {
  label: ReactNode;
  onClick: () => void;
  /** 加载中：禁用 + 文案换 busyLabel（默认「加载中…」）。 */
  busy?: boolean;
  busyLabel?: string;
  disabled?: boolean;
  /** 无分隔线、自适应宽的随文出口。 */
  inline?: boolean;
  ariaLabel?: string;
  /** 展开/收起两态出口：语义随状态翻转（显示更多类步进出口不需要）。 */
  ariaExpanded?: boolean;
  title?: string;
  style?: CSSProperties;
  className?: string;
}

export function ShowMoreRow({
  label,
  onClick,
  busy = false,
  busyLabel = '加载中…',
  disabled = false,
  inline = false,
  ariaLabel,
  ariaExpanded,
  title,
  style,
  className,
}: ShowMoreRowProps) {
  const classes = ['console-show-more'];
  if (inline) {
    classes.push('is-inline');
  }
  if (className) {
    classes.push(className);
  }
  return (
    <button
      type="button"
      className={classes.join(' ')}
      disabled={disabled || busy}
      aria-label={ariaLabel}
      aria-expanded={ariaExpanded}
      aria-busy={busy || undefined}
      title={title}
      style={style}
      onClick={onClick}
    >
      {busy ? busyLabel : label}
    </button>
  );
}
