import type { ReactNode } from 'react';
import { CopyButton } from './CopyButton';
import { copyWithToast } from '../utils/manualCopy';
import { chunkHorizontalColumns } from '../features/resource-locator/kvPresentation';

/**
 * 键值详情列表单源（2026-12-08 全面升级为横向列头表格）。
 *
 * <p>以水平列头网格表（`role="table"`：顶部列头行 + 下方值行）替代传统竖向 2 列堆叠，
 * 自动按均衡列数分带（默认每带 ≤4 列；`span: 'full'` 独占整行带），100% 铺满容器宽、
 * 零挤压、零右侧大片空白，亮暗双主题全走 `--infra-*` 语义令牌，悬停按需显影复制按钮；
 * 同时严格遵守全站唯一 `<table>` 单源守卫（不引入引擎外裸 `<table>` 标签）。</p>
 */
export interface KeyValueItem {
  key: string;
  label: ReactNode;
  value: ReactNode;
  /** 等宽字体（ID / 主机 / 哈希 / 路径）。 */
  mono?: boolean;
  /** 跨满整行（横向列头模式下独占整行带，避免超长坐标被挤窄）。 */
  span?: 'full' | number;
  /** 提供即在值右侧挂统一样式的 CopyButton（经 copyWithToast 走兜底链）。 */
  copyText?: string | null;
  copyLabel?: string;
  /** 复制动作覆盖（如需要特殊凭据拷贝流程）。 */
  onCopy?: () => void;
  /** 次级补充说明（显示在值下方）。 */
  hint?: ReactNode;
  /** 条件隐藏条目，避免调用方写一堆三元 filter。 */
  hidden?: boolean;
}

export interface KeyValueListProps {
  items: KeyValueItem[];
  /** 桌面每带列数参考（横向列头表格下自动按内容均衡排布，窄视口平滑横滚）。 */
  columns?: 1 | 2 | 3 | 4;
  density?: 'default' | 'compact';
  /** 是否呈现表格状发丝外框与单元格底色。 */
  bordered?: boolean;
  ariaLabel?: string;
  className?: string;
}

/** 将条目按顺序拆为横向表格带：span='full' 独占一行带，其余连续项按每带最多 maxCols 列均衡排布。 */
function buildHorizontalBands(items: KeyValueItem[], maxCols: number): KeyValueItem[][] {
  const bands: KeyValueItem[][] = [];
  let buffer: KeyValueItem[] = [];
  const flush = () => {
    if (buffer.length > 0) {
      bands.push(...chunkHorizontalColumns(buffer, maxCols));
      buffer = [];
    }
  };
  for (const item of items) {
    const isFull = item.span === 'full';
    if (isFull) {
      flush();
      bands.push([item]);
    } else {
      buffer.push(item);
    }
  }
  flush();
  return bands;
}

export function KeyValueList({
  items,
  columns = 2,
  density = 'default',
  bordered = false,
  ariaLabel,
  className,
}: KeyValueListProps) {
  const visible = items.filter((item) => !item.hidden);
  if (visible.length === 0) {
    return null;
  }
  const maxCols = columns === 3 ? 5 : 4;
  const bands = buildHorizontalBands(visible, maxCols);
  const classes = [
    'infra-kv-list',
    `infra-kv-list--cols-${columns}`,
    `infra-kv-list--${density}`,
    bordered ? 'infra-kv-list--bordered' : '',
    className ?? '',
  ].filter(Boolean).join(' ');

  return (
    <div className={classes} role="region" aria-label={ariaLabel}>
      {bands.map((band, bandIdx) => (
        <div
          key={band.map((entry) => entry.key).join('|') || String(bandIdx)}
          className={`infra-kv-band${bandIdx > 0 ? ' is-continued' : ''}`}
        >
          <div
            className="infra-kv-table"
            role="table"
            style={{ gridTemplateColumns: `repeat(${band.length}, minmax(120px, 1fr))` }}
          >
            <div className="infra-kv-rowgroup" role="rowgroup">
              <div className="infra-kv-row" role="row">
                {band.map((item) => (
                  <div key={item.key} role="columnheader" className="infra-kv-label">
                    {item.label}
                  </div>
                ))}
              </div>
            </div>
            <div className="infra-kv-rowgroup" role="rowgroup">
              <div className="infra-kv-row" role="row">
                {band.map((item) => {
                  const copyLabel = item.copyLabel ?? (typeof item.label === 'string' ? `复制${item.label}` : '复制');
                  const hasCopy = Boolean(item.onCopy || (item.copyText && item.copyText.trim()));
                  const spanFull = item.span === 'full' || band.length === 1;
                  return (
                    <div key={item.key} role="cell" className={`infra-kv-item${spanFull ? ' is-full' : ''}`}>
                      <div className={`infra-kv-value${item.mono ? ' is-mono' : ''}`}>
                        <span className="infra-kv-value-main">{item.value}</span>
                        {hasCopy ? (
                          <CopyButton
                            className="infra-kv-copy"
                            label={copyLabel}
                            size="small"
                            onCopy={item.onCopy ?? (() => {
                              void copyWithToast(item.copyText, typeof item.label === 'string' ? item.label : '值');
                            })}
                          />
                        ) : null}
                        {item.hint ? <span className="infra-kv-hint">{item.hint}</span> : null}
                      </div>
                    </div>
                  );
                })}
              </div>
            </div>
          </div>
        </div>
      ))}
    </div>
  );
}

export default KeyValueList;
