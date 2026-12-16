import React from 'react';
import { Tooltip } from 'antd';
import { ConsoleTable, type ConsoleTableColumn } from '../components/table/ConsoleTable';

/**
 * 产品结构健康热力格（统一收编进 ConsoleTable）：
 * 行=产品（总量降序），列=结构状态固定序（一致/漂移/未指纹/不适用），
 * 格=计数+语义色（漂移=红可关注、一致=绿健康、未指纹=灰待补、不适用=中性），
 * 0 显「·」不可点。点击格=onPick(productType, structureStatus) 联动筛选。
 */
export interface HealthHeatGridProps {
  counts: Array<{ productType: string; structureStatus: string; logicalCount: number }>;
  onPick: (productType: string, structureStatus: string) => void;
}

interface HealthHeatRow {
  productType: string;
  total: number;
  cells: Map<string, number>;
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
  const productRows = React.useMemo<HealthHeatRow[]>(() => {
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

  const columns = React.useMemo<ConsoleTableColumn<HealthHeatRow>[]>(() => [
    {
      key: 'productType',
      dataIndex: 'productType',
      title: '产品',
      width: 120,
      fixed: 'left',
      ellipsis: true,
      sortKind: 'text',
      sortValue: (row) => row.productType,
      render: (_value: unknown, row) => (
        <span className="infra-health-grid-product" title={row.productType}>{row.productType}</span>
      ),
    },
    ...STATUS_ORDER.map((status): ConsoleTableColumn<HealthHeatRow> => ({
      key: status,
      title: (
        <span className="infra-health-grid-legend-item">
          <i className={`infra-health-grid-dot ${STRUCTURE_TONES[status] || 'is-na'}`} />
          {STRUCTURE_LABELS[status] || status}
        </span>
      ),
      width: 84,
      align: 'right',
      sortKind: 'number',
      sortValue: (row) => row.cells.get(status) || 0,
      render: (_value: unknown, row) => {
        const count = row.cells.get(status) || 0;
        const pct = row.total > 0 ? Math.round((count / row.total) * 100) : 0;
        const label = `${STRUCTURE_LABELS[status] || status} ${count.toLocaleString()} · 占 ${row.productType} 的 ${pct}%`;
        return (
          <Tooltip title={label}>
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
      },
    })),
  ], [onPick]);

  return (
    <ConsoleTable<HealthHeatRow>
      tableId="resources|health-heat-grid"
      density="compact"
      search={false}
      data={productRows}
      rowKey="productType"
      columns={columns}
      toolbar={<span className="infra-health-grid-title">各产品结构状态</span>}
      emptyDescription="暂无结构状态数据"
      scroll={{ x: 'max-content' }}
    />
  );
};

export default HealthHeatGrid;
