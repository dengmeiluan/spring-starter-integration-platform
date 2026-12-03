import React from 'react';
import { Tag } from 'antd';

/**
 * 语义色调：与自研色板一一对应，不接受任意字符串。
 *
 * 2026-11-19 刀1 追加**分类色三档**（cyan / violet / purple）：承载「身份」而非「状态」
 * ——产品族/资源类型标签扫一眼分清哪家产品（同值恒同色，映射见 productFamilyTone /
 * resourceTypeTone 纯函数）。与语义五档正交：分类档不得用于 success/warning/error
 * 表达的状态（含「生产」红线——生产语义仍由 warning 琥珀独占，分类色不参与）。
 */
export type SemanticTagTone =
  | 'success'
  | 'warning'
  | 'error'
  | 'info'
  | 'neutral'
  | 'cyan'
  | 'violet'
  | 'purple';

/**
 * **语义徽标（2026-11-14 v3）** —— 替代 `<Tag color="warning|success|error|processing">`。
 *
 * <h3>为什么必须替换</h3>
 * antd 的预设色名会让组件走 **antd 调色板**：它给的背景是「主色 10% 透明」，
 * 叠加到表格行底后变成浑浊的中间灰，而文字是「主色深 6 档」——两者叠出来的
 * 真实对比度只有 **2.68:1**（success）/ **3.45:1**（warning），
 * 低于 WCAG AA 对小字要求的 4.5:1。
 *
 * 这不是审美偏好，是可访问性缺陷：低视力用户在浅色表格里读不清
 * 「结构一致 / 结构漂移 / 只读观测」这些判断依据。
 *
 * 量化审计实测：全站 170 处不达标 → 改用本组件的不透明淡底后降到 29 处。
 *
 * <h3>用法</h3>
 * ```tsx
 * <SemanticTag tone="warning" title="...">旧快照</SemanticTag>
 * ```
 * 色值由 `.infra-semantic-tag--<tone>` 决定（见 polish.css），全部是
 * `--qh-*` 变量 + 不透明背景，实测对比度均 ≥ 4.5:1。
 */
export default function SemanticTag({
  tone,
  title,
  className,
  role,
  tabIndex,
  onClick,
  onKeyDown,
  ariaLabel,
  children,
}: {
  tone: SemanticTagTone;
  title?: string;
  /** 布局类透传（语义色仍由 tone 决定，防宿主持有调色板类）。 */
  className?: string;
  /** 可交互徽标（如「结构漂移」可点进抽屉）：透传读屏/键盘语义，避免宿主手拼调色板类。 */
  role?: string;
  tabIndex?: number;
  onClick?: React.MouseEventHandler<HTMLElement>;
  onKeyDown?: React.KeyboardEventHandler<HTMLElement>;
  ariaLabel?: string;
  children: React.ReactNode;
}) {
  return (
    <Tag
      bordered={false}
      title={title}
      role={role}
      tabIndex={tabIndex}
      onClick={onClick as React.MouseEventHandler<HTMLSpanElement> | undefined}
      onKeyDown={onKeyDown as React.KeyboardEventHandler<HTMLSpanElement> | undefined}
      aria-label={ariaLabel}
      className={`infra-semantic-tag infra-semantic-tag--${tone}${className ? ` ${className}` : ''}`}
    >
      {children}
    </Tag>
  );
}
