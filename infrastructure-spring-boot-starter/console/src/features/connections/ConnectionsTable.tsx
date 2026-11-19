import type { ReactNode } from 'react';
import { Button, Empty, Skeleton, Space, Table, Typography } from 'antd';
import type { TableProps } from 'antd';
import { ClearOutlined, ReloadOutlined, SearchOutlined } from '@ant-design/icons';
import type { RowNavKey } from '../table-align/rowNav';
import type { InfrastructureConnectionVO } from '../../api/infrastructure';
import {
  connectionConnectivityLabel,
  connectionHealthReasonText,
} from './connectionCapabilities';
import { connectionProductLabel } from './connectionsView';
import { connectionHealthRowPresentation } from './connectionsView';
import SemanticTag from '../../components/SemanticTag';
import { VERIFICATION_FAILED_CONNECTIVITY_STATUSES, productFamilyTone } from './connectionPagePresentation';
import { formatDateTime } from '../../utils/datetime';

/**
 * 连接表本体（坐标台 2026-11-13 自 4.2k 行页面下沉）。
 *
 * 边界：本组件只管「表格怎么画」——列、行选择、行激活、空态/加载态、行内诊断展开。
 * 数据、筛选、窗口化、导出、分页状态全部由页面与 hooks 提供，不在这里产生。
 *
 * 三条不变量（逐条来自踩坑，搬出来必须保住）：
 * 1. **让位规则**：行激活必须放过行内交互元素（按钮/复选框/展开图标/链接）——
 *    此前重复 onRow 覆盖后，点行内按钮也会开抽屉；
 * 2. **键盘语义对位**：Enter/Space 开详情，↑↓/Home/End 行导航，Ctrl+C 复制行，
 *    Esc 清勾选；但按键来自行内可聚焦子元素时不触发行激活，否则会吞掉原生激活；
 * 3. **空态三态不撒谎**：加载中给骨架、失败给「未加载 + 重新加载」、真空给引导，
 *    三种状态绝不能互相冒充。
 */
export interface ConnectionsTableProps {
  columns: TableProps<InfrastructureConnectionVO>['columns'];
  dataSource: InfrastructureConnectionVO[];
  rowSelection: TableProps<InfrastructureConnectionVO>['rowSelection'];
  components: TableProps<InfrastructureConnectionVO>['components'];
  density: string;
  refetching: boolean;
  hitCurrentRow: InfrastructureConnectionVO | null | undefined;
  sortLabel: string | null;
  /** R5 表内查找：表头行右端挂载点（查找条由区域壳注入，全内联样式）。 */
  headerExtra?: ReactNode;
  /** R5 表内查找：行高亮判定（'hit-current'=当前命中，'hit'=命中）——类名映射成 find-hit*。 */
  findRowState?: (index: number) => 'hit-current' | 'hit' | null;
  /** 三态：首次加载中 / 加载失败 / 已加载。 */
  listLoadedOnce: boolean;
  listLoadFailed: boolean;
  loading: boolean;
  /** 空态引导（仅已加载且无失败时使用）。 */
  emptyState: { title: string; description: string; canReset: boolean };
  keyword: string | null;
  onReload: () => void;
  onResetFilters: () => void;
  onSearchInResourceLocator: (keyword: string) => void;
  onSortChange: (columnKey: string | undefined, order: 'ascend' | 'descend' | undefined) => void;
  onOpenDetails: (record: InfrastructureConnectionVO) => void;
  onOpenDiagnostics: (record: InfrastructureConnectionVO) => void;
  onContextMenu: (event: React.MouseEvent, record: InfrastructureConnectionVO) => void;
  onRowNavigate: (record: InfrastructureConnectionVO, key: RowNavKey) => void;
  onCopyRowJson: (record: InfrastructureConnectionVO) => void;
  onClearSelection: () => void;
  selectionCount: number;
}

export function ConnectionsTable(props: ConnectionsTableProps): ReactNode {
  const {
    columns, dataSource, rowSelection, components, density, refetching,
    hitCurrentRow, sortLabel, headerExtra, findRowState, listLoadedOnce, listLoadFailed, loading,
    emptyState, keyword, selectionCount,
  } = props;
  const isEmpty = dataSource.length === 0;

  /* 表格横向溢出的根因与修法（2026-11-16 已修，勿回退）：
     症状：表格区出现垂直滚动条时，横向多出正好一个滚动条宽，横滚动条常显却几乎不能滚。

     根因（试了五次才定位）：页面把「填充基准」取成 `.connection-table-region` 的
     clientWidth —— 而 region **自己不滚动**，滚动条槽在内部的 `.ant-table-content` 上，
     所以 region.clientWidth 含槽（1600 视口 1452），真正的可用宽度只有 1437。
     填充（computeLastColumnFill）按 1452 铺列 → 列宽合计 1452；rc-table 又给
     `<table>` 打 `min-width:100%`（基数同样含槽）→ 必然溢出 15px。
     ⚠ 这也是为什么此前所有只在 CSS 层动手的方案都无效：表格宽度实际由 colgroup
     合计决定，`width`/`min-width`/`scrollbar-gutter` 改它不动（四次实测）。

     修法（两处，缺一不可）：
       ① ConnectionsPage 的基准改用 `.ant-table-content` 的 clientWidth（已扣槽）；
       ② connections.css 把 table 的 `min-width` 压成 0。
     实测 1600/1440：scrollWidth === clientWidth（溢出 0）；1280：仍正常横滚。
     守卫：verify-visual-quality.mjs「表格无幽灵横向溢出」。 */


  const emptyNode = (() => {
    if (!listLoadedOnce) {
      if (listLoadFailed) {
        // 首载失败此前是 null——表体一片空白，只剩「共 0 条」。
        // 空白等于「这里本来就没有东西」，而事实是「没拿到」。
        return (
          <div className="connection-empty-state">
            <Typography.Text strong>连接数据未加载</Typography.Text>
            <Typography.Text type="secondary">
              列表请求失败（网络或服务异常）；筛选与操作不受影响，可重新加载。
            </Typography.Text>
            <Button icon={<ReloadOutlined />} loading={loading} onClick={props.onReload}>
              重新加载
            </Button>
          </div>
        );
      }
      // 首载（含翻页前）不播报空态结论：骨架行让「正在加载」可见（不遮分页器/工具栏）
      return (
        <div className="connection-table-loading">
          <Skeleton active title={false} paragraph={{ rows: 8 }} />
        </div>
      );
    }
    if (emptyState.canReset && !listLoadFailed) {
      return (
        <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="没有匹配当前筛选的连接">
          <Space size={8} wrap>
            <Button icon={<ClearOutlined />} onClick={props.onResetFilters}>清除全部筛选</Button>
            {keyword ? (
              <Button type="primary" icon={<SearchOutlined />} onClick={() => props.onSearchInResourceLocator(keyword)}>
                去资源中心搜索“{keyword}”
              </Button>
            ) : null}
          </Space>
        </Empty>
      );
    }
    return (
      <Empty
        image={Empty.PRESENTED_IMAGE_SIMPLE}
        description={(
          <div className="connection-empty-state">
            <Typography.Text strong>{emptyState.title}</Typography.Text>
            <Typography.Text type="secondary">{emptyState.description}</Typography.Text>
          </div>
        )}
      >
        {emptyState.canReset
          ? <Button icon={<ClearOutlined />} onClick={props.onResetFilters}>清除全部筛选</Button>
          : null}
      </Empty>
    );
  })();

  return (
    <Table<InfrastructureConnectionVO>
      className={`infrastructure-table connection-density-${density}${refetching ? ' is-refetching' : ''}`}
      size="small"
      rowKey="connectionId"
      rowClassName={(record, index) => {
        const presentation = connectionHealthRowPresentation(record);
        const classes: string[] = [];
        // quiet（UNKNOWN 未验证/不适用，主导状态）不参与染色——色带只属于真异常
        if (!(presentation.silent || presentation.quiet)) {
          classes.push('connection-row-unhealthy');
        }
        if (hitCurrentRow && record === hitCurrentRow) {
          classes.push('infra-hit-cur');
        }
        // R5 表内查找：游标命中行原地高亮（index 即 dataSource 行序，与 rows 同源）
        const findState = findRowState?.(index);
        if (findState) {
          classes.push(findState === 'hit-current' ? 'find-hit-current' : 'find-hit');
        }
        return classes.join(' ');
      }}
      rowSelection={rowSelection}
      columns={columns}
      dataSource={dataSource}
      components={components}
      expandable={{
        // 验证失败终态的行可展开行内诊断（来源类型 + 最近错误摘要 + 诊断入口），
        // 无需先开抽屉；其他状态行不渲染展开图标。
        rowExpandable: (record) => VERIFICATION_FAILED_CONNECTIVITY_STATUSES.includes(
          record.connectivityStatus,
        ),
        expandedRowRender: (record) => (
          <div className="infra-connection-row-diagnosis">
            <Space size={6} wrap>
              {/* 2026-11-19 刀1取舍：诊断展开区把产品从 secondary 纯文本升为分类档
                  SemanticTag（与产品列/抽屉同一 productFamilyTone 口径）。两个候选里
                  选了胶囊而非「文本+inline color 走 token」：tone 三族动态，inline 方案
                  得在这里重造一遍 tone→token 映射，绕开 SemanticTag 这个受控枚举出口
                  （designTokenContracts 守的就是它）；且验证失败诊断场景里「哪个产品
                  连不上」正是要一眼认出的身份，上色利大于弊——展开区占整行宽度，
                  胶囊不破形。旁边的连接态仍是状态语义，保持文本（分类档与语义档正交）。 */}
              <SemanticTag tone={productFamilyTone(record.productType)}>{connectionProductLabel(record.productType)}</SemanticTag>
              <Typography.Text type="secondary">
                {connectionConnectivityLabel(record.connectivityStatus)}
              </Typography.Text>
            </Space>
            <Typography.Text type="secondary" className="infra-connection-row-diagnosis-reason">
              {connectionHealthReasonText(record) || '验证未通过，来源未返回具体原因'}
              {record.lastVerifiedAt ? ` · 最近验证 ${formatDateTime(record.lastVerifiedAt)}` : ''}
            </Typography.Text>
            <Button
              size="small"
              onClick={(event) => {
                event.stopPropagation();
                props.onOpenDiagnostics(record);
              }}
            >
              打开来源诊断
            </Button>
          </div>
        ),
      }}
      loading={false}
      scroll={{ x: (columns ?? []).reduce((sum, column) => sum + (Number(column.width) || 0), 0) }}
      title={sortLabel || headerExtra ? () => (
        <div style={{ display: 'flex', alignItems: 'center', gap: 8 }}>
          {sortLabel ? (
            <Typography.Text type="secondary" style={{ fontSize: 12 }}>
              {sortLabel}
            </Typography.Text>
          ) : null}
          {/* R5 表内查找条：表头行右端（flex 尾部自然靠右） */}
          <div style={{ marginLeft: 'auto' }}>{headerExtra}</div>
        </div>
      ) : undefined}
      pagination={false}
      onChange={(_pagination, _filters, sorter) => {
        const next = Array.isArray(sorter) ? sorter[0] : sorter;
        props.onSortChange(next?.columnKey as string | undefined, next?.order ?? undefined);
      }}
      locale={{ emptyText: isEmpty || !listLoadedOnce || listLoadFailed ? emptyNode : emptyNode }}
      onRow={(record) => ({
        className: 'infrastructure-table-row',
        tabIndex: 0,
        onContextMenu: (event: React.MouseEvent) => props.onContextMenu(event, record),
        onClick: (event) => {
          // 让位规则：按钮/复选框/展开图标/链接等交互元素命中时不触发行激活
          const target = event.target as HTMLElement;
          if (target.closest(
            'button, a, input, .ant-checkbox, .ant-table-row-expand-icon, .ant-table-row-expand-icon-cell, [role="button"]',
          )) {
            return;
          }
          props.onOpenDetails(record);
        },
        onKeyDown: (event) => {
          if (event.key === 'Enter' || event.key === ' ') {
            // 按键来自行内可聚焦子元素时不触发行激活，否则吞掉原生激活
            if (event.target !== event.currentTarget) return;
            event.preventDefault();
            props.onOpenDetails(record);
            return;
          }
          if (event.target !== event.currentTarget) return;
          if (event.key === 'ArrowDown' || event.key === 'ArrowUp'
            || event.key === 'Home' || event.key === 'End') {
            event.preventDefault();
            props.onRowNavigate(record, event.key);
            return;
          }
          if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 'c') {
            event.preventDefault();
            props.onCopyRowJson(record);
            return;
          }
          if (event.key === 'Escape' && selectionCount > 0) {
            event.preventDefault();
            props.onClearSelection();
          }
        },
      })}
    />
  );
}
