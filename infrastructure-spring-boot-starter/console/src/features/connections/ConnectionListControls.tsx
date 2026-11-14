import { Button, Checkbox, Dropdown, Popover, Segmented, Space, Tooltip, Typography } from 'antd';
import { ClearOutlined, ClockCircleOutlined, DownloadOutlined, SettingOutlined } from '@ant-design/icons';
import { DENSITIES } from './connectionTablePrefs.ts';
import type { Density } from './connectionTablePrefs';
/* eslint-disable @typescript-eslint/no-explicit-any */

/**
 * Plan2-E1 壳瘦身：列表控制行（密度/列设置/重置筛选/冻结选择提示/计数），
 * 自 ConnectionsPage 拆出。
 * 二百四十四批：表格域动作（表数据导出族/自动刷新档位）收编入本行——
 * 此前两个 Dropdown 挂在表格区 flex 纵向容器里被拉伸成两行整宽按钮（用户截图痛斥）。
 */
export interface ConnectionListControlsProps {
  applyTableDensity: (density: any) => void;
  columns: any;
  dispatchSelection: (a: any) => void;
  frozenFilterChanged: boolean;
  hasActiveFilters: boolean;
  resetFilters: () => void;
  resetTablePrefs: () => void;
  resetColumnWidths: () => void;
  selection: any;
  selectionCount: number;
  tablePrefs: any;
  toggleColumnVisibility: (key: any) => void;
  visibleColumnKeys: any;
  /* 二百四十四批：表格域动作 */
  exportTable: (fmt: 'csv' | 'json' | 'md' | 'xlsx') => void;
  autoRefreshSec: number;
  setAutoRefreshSec: (sec: number) => void;
}

export function ConnectionListControls(props: ConnectionListControlsProps) {
  const {
    applyTableDensity,
    columns,
    dispatchSelection,
    exportTable,
    autoRefreshSec,
    setAutoRefreshSec,
    frozenFilterChanged,
    hasActiveFilters,
    resetFilters,
    resetTablePrefs,
    resetColumnWidths,
    selection,
    selectionCount,
    tablePrefs,
    toggleColumnVisibility,
    visibleColumnKeys,
  } = props;
  return (
        <div className="connection-list-controls">
          <Space size={8} wrap>
            {/* 无筛选时不渲染（云控制台惯例）——非常驻置灰占位。
                2.0.53：全站同一动作同一词——与资源中心 chips 行、空态引导统一为「清除全部筛选」 */}
            {hasActiveFilters ? (
              <Button
                icon={<ClearOutlined />}
                onClick={resetFilters}
              >
                清除全部筛选
              </Button>
            ) : null}
            {selectionCount ? (
              <Button
                type="text"
                icon={<ClearOutlined />}
                onClick={() => dispatchSelection({ type: 'CLEAR' })}
              >
                清空选择
              </Button>
            ) : null}
          </Space>
          <Space size={8} wrap>
            {/* 二百七十八批（两板块统一设计）：控件行升默认 32px 档——与资源中心
                控件行同构（此前 size="small" 24px 造成跨页控件高度梯度）；弹层内
                重置类次级钮保留 small（按钮档位纪律：工具栏=默认/弹层次级=small） */}
            {/* W3 规格D6：密度切换（紧凑 36px / 标准 48px 行高，CSS 类驱动）与列设置。 */}
            <Segmented
              aria-label="表格密度"
              value={tablePrefs.density}
              onChange={(value) => applyTableDensity(value as Density)}
              options={DENSITIES.map((density) => ({ label: density.label, value: density.key }))}
            />
            <Popover
              trigger="click"
              placement="bottomRight"
              content={(
                <div className="connection-column-settings">
                  <Checkbox.Group
                    aria-label="表格列"
                    value={visibleColumnKeys}
                    onChange={(values) => toggleColumnVisibility(values as string[])}
                    options={tablePrefs.columns.map((column: any) => ({
                      label: column.title,
                      value: column.key,
                      // 冻结列（环境/连接名）不可隐藏：sticky 定位依赖列存在，也是行身份的最小集。
                      disabled: column.fixed === 'left',
                    }))}
                  />
                  <Button size="small" onClick={resetTablePrefs}>
                    重置列
                  </Button>
                  {tablePrefs.widths && Object.keys(tablePrefs.widths).length ? (
                    <Button size="small" onClick={resetColumnWidths}>
                      恢复默认列宽
                    </Button>
                  ) : null}
                </div>
              )}
            >
              <Button icon={<SettingOutlined />}>列设置</Button>
            </Popover>
            {/* 二百四十四批：表格域动作入列（与资源中心工具行同构）——导出族下拉
                （所见即所导：可见列 × 当前过滤集）+ 自动刷新档位（0=关不默认开）。 */}
            <Dropdown
              trigger={['click']}
              menu={{ items: [
                { key: 'csv', label: '导出 CSV' },
                { key: 'json', label: '导出 JSON' },
                { key: 'md', label: '导出 Markdown' },
                { key: 'xlsx', label: '导出 XLSX' },
              ], onClick: (info) => exportTable(info.key as 'csv' | 'json' | 'md' | 'xlsx') }}
            >
              <Button icon={<DownloadOutlined />}>导出</Button>
            </Dropdown>
            <Dropdown
              trigger={['click']}
              menu={{ items: [
                { key: '0', label: '关闭自动刷新' },
                { key: '10', label: '每 10 秒' },
                { key: '30', label: '每 30 秒' },
                { key: '60', label: '每 60 秒' },
              ], selectable: true, selectedKeys: [String(autoRefreshSec)],
                onClick: (info) => setAutoRefreshSec(Number(info.key)) }}
            >
              <Button icon={<ClockCircleOutlined />} title="自动刷新：按档位静默重拉当前列表">
                自动刷新{autoRefreshSec ? ` · ${autoRefreshSec}s` : ''}
              </Button>
            </Dropdown>
            {/* 2.0.28：常规计数三处已有（KPI tooltip/分段器/底部分页器），此处只保留
                条件性的冻结态提示——常驻"共 N 条 · 第 x/y 页"是重复信息占地。 */}
            {selection.mode === 'FILTER_ALL' ? (
              <Typography.Text type="secondary">
                {frozenFilterChanged ? '已按原筛选冻结选择' : '已冻结筛选范围'}
              </Typography.Text>
            ) : null}
          </Space>
        </div>
  );
}
