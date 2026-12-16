import type { ReactNode } from 'react';
import { Tooltip } from 'antd';

/**
 * 读数格（2026-12-02 单源）。
 *
 * <h3>为什么有它</h3>
 * console 里「大数字 + 小标签」这种读数至少存在三套手写实现：
 *   · 连接中心 `.connection-kpi-card / -value / -label`（另有迷你占比条）
 *   · 服务配置 `.config-center-readout-cell / -value / -label`
 *   · MCP 总览 `.mcp-kpi / -value / -label`
 * 而 polish.css 里**早就有**一套跨页原语 `.infra-readout-cell/value/label`
 * （ScanTimeline 在用）——三套新页各自另起炉灶绕开了它，并且已经漂移：
 * 配置的标签是 group 档、MCP 是 tag 档、连接还带占比条。同一类读数在不同页
 * 字号不等，正是用户说的「不统一」。
 *
 * <h3>它做什么</h3>
 * 唯一渲染「`值` + `标签`」结构，类名固定走既有原语 `.infra-readout-*`；
 * 把三个宿主的内联结构收编到这里，样式只保留 polish.css 那一份。
 * 宿主仍决定：外壳（读数带布局/收起态）、值口径（已如实化的字符串）、
 * 是否可点（传 onClick）、是否编码占比（传 sharePct）。
 */
export interface ReadoutCellProps {
  /** 已格式化的读数（「—」= 暂停/未加载，别传 0 假数据）。 */
  value: ReactNode;
  label: string;
  /** 悬停/聚焦说明。给了才挂 Tooltip，并同时补 tabIndex + 读数 aria-label。 */
  tooltip?: string;
  /** 占比 0–100；>0 才渲染迷你条（空轨道会被读成数据）。 */
  sharePct?: number | null;
  /** 语义色：默认正文；warn 用于需要人处理的读数。 */
  tone?: 'default' | 'warn';
  /** 词语型读数（「全部/登记」）降一档字号，避免与数字抢基线。 */
  textual?: boolean;
  /** 作为筛选入口时传：值变按钮、可键盘激活。 */
  onClick?: () => void;
  /** 可点读数当前是否「已按下」（筛选生效中）。仅 onClick 时有意义。 */
  pressed?: boolean;
  /**
   * 宿主外壳渲染（如 Popover 的触发器必须是能挂 ref 的元素）。
   * 给时原语只交出**读数结构**（值/标签/占比条）与它该带的类名，
   * 宿主自己渲染唯一的外壳元素并套上 `classes`——读数结构仍只有这一份，
   * 也不会出现「格套格」导致 padding/格距翻倍。
   */
  wrap?: (parts: { body: ReactNode; classes: string; label: string; title?: string }) => ReactNode;
  /**
   * 原生 title（纯读数格的补充说明）。与 tooltip 二选一：tooltip 走 antd Tooltip
   * 且补可聚焦 aria；title 只给悬停提示、不进 tab 序（与资源页既有行为一致）。
   */
  title?: string;
  className?: string;
}

export function ReadoutCell({
  value,
  label,
  tooltip,
  sharePct = null,
  tone = 'default',
  textual = false,
  onClick,
  pressed = false,
  wrap,
  title,
  className,
}: ReadoutCellProps) {
  const interactive = typeof onClick === 'function';
  const classes = [
    'infra-readout-cell',
    tone === 'warn' ? 'is-warn' : '',
    textual ? 'is-textual' : '',
    interactive ? 'is-interactive' : '',
    interactive && pressed ? 'is-pressed' : '',
    className ?? '',
  ].filter(Boolean).join(' ');

  const body = (
    <>
      <span className="infra-readout-value">{value}</span>
      <span className="infra-readout-label">{label}</span>
      {sharePct != null && sharePct > 0 ? (
        <span
          className="infra-readout-share"
          role="img"
          aria-label={`占总量 ${sharePct}%`}
          title={`占总量 ${sharePct}%`}
        >
          <span className="infra-readout-share-fill" style={{ width: `${sharePct}%` }} />
        </span>
      ) : null}
    </>
  );

  // wrap：宿主自装外壳（Popover 触发器须能挂 ref / 接管事件）。原语只交出读数
  // 结构与它该带的类名，宿主渲染唯一的外壳元素——不产生「格套格」，格距不变。
  if (wrap) {
    return wrap({ body, classes, label, title });
  }

  const node = interactive ? (
    <button
      type="button"
      className={classes}
      onClick={onClick}
      aria-label={`${typeof value === 'string' || typeof value === 'number' ? `${value} ` : ''}${label}`}
      aria-pressed={pressed}
      title={title}
    >
      {body}
    </button>
  ) : (
    <div
      className={classes}
      tabIndex={tooltip ? 0 : undefined}
      role={tooltip ? 'group' : undefined}
      title={title}
      aria-label={tooltip
        ? `${label}：${typeof value === 'string' ? value : ''}（读数，不可点击；可聚焦查看说明）`
        : undefined}
    >
      {body}
    </div>
  );

  if (!tooltip) {
    return node;
  }
  return (
    <Tooltip title={tooltip} trigger={['hover', 'focus']} placement="bottom">
      {node}
    </Tooltip>
  );
}
