import type { ReactNode } from 'react';
import { ReadoutCell, type ReadoutCellProps } from './ReadoutCell';

/**
 * 指标 / 读数带唯一容器（2026-12-07 合并重复实现）。
 *
 * <p>此前全站同一套读数格（ReadoutCell）有 7 种外层容器与自绘格：
 * `infra-readout-band`、`connection-kpi-row`、`mcp-kpi-row`、`mcp-doctor-readouts`、
 * `connection-preflight-counts`、`sources-posture-counts`、`InfoCard`。
 * 现在收编为这一个容器：桌面单行/等高卡片带，窄视口横向滚动且右缘渐隐，
 * 支持传入声明式 `items` 或自由组合的 `children`（含带 Popover 的 ReadoutCell），
 * 右侧可选口径标签 `scope`。</p>
 */
export interface ReadoutBandItem extends ReadoutCellProps {
  key: string;
}

export interface ReadoutBandProps {
  items?: ReadoutBandItem[];
  children?: ReactNode;
  /** 右侧口径说明（如「筛选范围」「全量」「本页」）。 */
  scope?: ReactNode;
  /** 紧凑模式（抽屉/子面板内使用）。 */
  compact?: boolean;
  ariaLabel?: string;
  className?: string;
}

export function ReadoutBand({
  items,
  children,
  scope,
  compact = false,
  ariaLabel,
  className,
}: ReadoutBandProps) {
  const classes = [
    'infra-readout-band',
    compact ? 'infra-readout-band--compact' : '',
    className ?? '',
  ].filter(Boolean).join(' ');

  return (
    <div className={classes} role="region" aria-label={ariaLabel} tabIndex={0}>
      {items?.map(({ key, ...cellProps }) => (
        <ReadoutCell key={key} {...cellProps} />
      ))}
      {children}
      {scope ? <div className="infra-readout-band-scope">{scope}</div> : null}
    </div>
  );
}

export default ReadoutBand;
