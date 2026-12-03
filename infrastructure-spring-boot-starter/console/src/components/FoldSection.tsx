import type { CSSProperties, ReactNode } from 'react';

/**
 * 可折叠分节（原生 details/summary）的唯一实现（2026-12-02 收编）。
 *
 * <h3>为什么收编</h3> 「点标题开合」此前三族各写一套：MCP 的 .mcp-details（无指示符、
 * 单行省略、无 focus 处理）、Sources 的 .sources-guide-fold（› 自绘指示 + focus 环）、
 * 资源面板的 .infra-panel-section-fold（内嵌 DownOutlined caret + 受控 preventDefault）——
 * 同一个交互三种指示语言。现在指示符（›，open 转 90°）、光标、字阶与 focus-visible
 * 内描边只有这一份（polish.css .infra-fold*）；host 只表达内容与布局差异。
 *
 * <h3>受控/非受控</h3>
 * 传 onToggle 即受控：summary 点击被 preventDefault，`open` 完全由外部状态驱动
 * （ResourceDetailPanels 的折叠记忆范式）；不传则原生 details 自管开合（MCP 场景）。
 * 静态 `open`（如 Sources 的 open={false}）原样下传，行为与手写一致。
 */
export function FoldSection({
  summary,
  open,
  onToggle,
  summaryTitle,
  summaryClassName,
  bodyClassName,
  className,
  style,
  dataNote,
  children,
}: {
  summary: ReactNode;
  /** 受控开合值（受控档必传）；非受控档可作静态默认态下传。 */
  open?: boolean;
  /** 受控开合：给出即接管 summary 点击（内部 preventDefault）。 */
  onToggle?: (next: boolean) => void;
  /** 悬停说明（如「展开「负责人 / 备注」」）。 */
  summaryTitle?: string;
  summaryClassName?: string;
  bodyClassName?: string;
  className?: string;
  style?: CSSProperties;
  dataNote?: string;
  children: ReactNode;
}): React.JSX.Element {
  return (
    <details
      className={`infra-fold${className ? ` ${className}` : ''}`}
      open={open}
      style={style}
      data-note={dataNote}
    >
      <summary
        className={`infra-fold-summary${summaryClassName ? ` ${summaryClassName}` : ''}`}
        title={summaryTitle}
        aria-expanded={onToggle ? open : undefined}
        onClick={onToggle
          ? (event) => {
            event.preventDefault();
            onToggle(!open);
          }
          : undefined}
      >
        {summary}
      </summary>
      <div className={`infra-fold-body${bodyClassName ? ` ${bodyClassName}` : ''}`}>{children}</div>
    </details>
  );
}

export default FoldSection;
