import React from 'react';
import { Tooltip } from 'antd';

/**
 * 第四十九轮（2026-09-07 可视化轴收官）：产品结构健康热力格。
 * 行=产品（总量降序），列=结构状态固定序（一致/漂移/未指纹/不适用），
 * 格=计数+语义色（漂移=红可关注、一致=绿健康、未指纹=灰待补、不适用=中性），
 * 0 显「·」不可点。点击格=onPick(productType, structureStatus) 联动筛选
 * （setState 原子双 key，由页面层注入）。挂载于「结构漂移」chip 的 Popover
 * ——常驻入口零纵向成本。
 */
export interface HealthHeatGridProps {
  counts: Array<{ productType: string; structureStatus: string; logicalCount: number }>;
  onPick: (productType: string, structureStatus: string) => void;
}

const STRUCTURE_LABELS: Record<string, string> = {
  CONSISTENT: '一致',
  STRUCTURE_DRIFT: '结构漂移',
  UNFINGERPRINTED: '未指纹',
  NOT_APPLICABLE: '无需比对',
};

const STRUCTURE_TONES: Record<string, string> = {
  CONSISTENT: 'is-ok',
  STRUCTURE_DRIFT: 'is-drift',
  UNFINGERPRINTED: 'is-unknown',
  NOT_APPLICABLE: 'is-na',
};

const STATUS_ORDER = ['CONSISTENT', 'STRUCTURE_DRIFT', 'UNFINGERPRINTED', 'NOT_APPLICABLE'];

const HealthHeatGrid: React.FC<HealthHeatGridProps> = ({ counts, onPick }) => {
  const productRows = React.useMemo(() => {
    const byProduct = new Map<string, { total: number; cells: Map<string, number> }>();
    (counts || []).forEach((item) => {
      let row = byProduct.get(item.productType);
      if (!row) {
        row = { total: 0, cells: new Map() };
        byProduct.set(item.productType, row);
      }
      row.total += item.logicalCount;
      row.cells.set(item.structureStatus, item.logicalCount);
    });
    return Array.from(byProduct.entries())
      .map(([productType, row]) => ({ productType, total: row.total, cells: row.cells }))
      .sort((a, b) => b.total - a.total);
  }, [counts]);

  if (productRows.length === 0) {
    return <span className="infra-health-grid-empty">暂无结构状态数据</span>;
  }

  return (
    <div className="infra-health-grid" aria-label="产品结构健康热力格">
      <div className="infra-health-grid-head">
        <span className="infra-health-grid-title">各产品结构状态</span>
        <span className="infra-health-grid-legend">
          {STATUS_ORDER.map((status) => (
            <span key={status} className="infra-health-grid-legend-item">
              <i className={`infra-health-grid-dot ${STRUCTURE_TONES[status] || 'is-na'}`} />
              {STRUCTURE_LABELS[status] || status}
            </span>
          ))}
        </span>
      </div>
      {productRows.map((row) => (
        <div key={row.productType} className="infra-health-grid-row">
          <span className="infra-health-grid-product" title={row.productType}>{row.productType}</span>
          <span className="infra-health-grid-cells">
            {STATUS_ORDER.map((status) => {
              const count = row.cells.get(status) || 0;
              const pct = row.total > 0 ? Math.round((count / row.total) * 100) : 0;
              const label = `${STRUCTURE_LABELS[status] || status} ${count.toLocaleString()} · 占 ${row.productType} 的 ${pct}%`;
              return (
                <Tooltip key={status} title={label}>
                  <button
                    type="button"
                    className={`infra-health-grid-cell ${STRUCTURE_TONES[status] || 'is-na'}${count === 0 ? ' is-empty' : ''}`}
                    aria-label={`${row.productType} ${label}`}
                    onClick={() => count > 0 && onPick(row.productType, status)}
                  >
                    {count === 0 ? '·' : count.toLocaleString()}
                  </button>
                </Tooltip>
              );
            })}
          </span>
        </div>
      ))}
    </div>
  );
};

export default HealthHeatGrid;
