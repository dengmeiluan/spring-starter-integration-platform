import type { CSSProperties } from 'react';

/**
 * 调色板（⌘K 面板）结果区的展开/收起出口 + 版面常量（2026-12-03 收编）。
 *
 * 此前 PageQuickPalette 与配置中心 ⌘K 面板各写一份：三个常量（320/960/9）、
 * 按钮样式、title 文案、`展开全部 N 条 ›`/`收起 ‹` 逐字相同。改判例要改两处。
 * 现单源：常量与出口只在这里，两处面板传 testId / expanded / count 与少量
 * 场地样式（页内滚动区内的出口 padding 不同）。
 *
 * 阈值语义：≤9 行 320px 装得下，开关是噪点——count 不超过阈值时本组件不渲染。
 */
export const PALETTE_LIST_MAX_COLLAPSED = 320;
export const PALETTE_LIST_MAX_EXPANDED = 960;
export const PALETTE_EXPAND_THRESHOLD = 9;

export function PaletteExpandButton({
  expanded,
  count,
  onToggle,
  testId,
  style,
}: {
  expanded: boolean;
  count: number;
  onToggle: () => void;
  testId: string;
  /** 场地差异（容器内/容器外的 padding、外边距）。 */
  style?: CSSProperties;
}) {
  if (count <= PALETTE_EXPAND_THRESHOLD) {
    return null;
  }
  return (
    <button
      type="button"
      data-testid={testId}
      aria-expanded={expanded}
      onClick={onToggle}
      title={expanded ? '收起结果区，回到前几条' : `展开全部 ${count} 条（当前区高度受限于弹窗内滚动）`}
      style={{
        display: 'block',
        width: '100%',
        marginTop: 8,
        padding: '4px 0',
        background: 'transparent',
        border: 0,
        cursor: 'pointer',
        textAlign: 'left',
        fontSize: 12,
        color: 'var(--qh-text-secondary)',
        ...style,
      }}
    >
      {expanded ? '收起 ‹' : `展开全部 ${count} 条 ›`}
    </button>
  );
}

export default PaletteExpandButton;
