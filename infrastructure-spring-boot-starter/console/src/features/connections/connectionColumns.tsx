/**
 * 连接中心表格列装配（深拆自 ConnectionsPage 的内联 useMemo）：纯工厂，
 * 只读入参 deps（列渲染注册表/列偏好/排序/拖拽接线/内容宽），无 hook、无副作用。
 * 页面用 useMemo 包裹以保持原记忆语义——列定义与文案逐字沿用原内联实现。
 */
import type { TableProps } from 'antd';
import type { TdHTMLAttributes } from 'react';
import type { InfrastructureConnectionVO } from '../../api/infrastructure';
import ColumnTitle from '../../components/ColumnTitle';
import { HeaderResizeGrip } from '../../components/table/HeaderResizeGrip';
import { handleResizeKeydown } from '../../utils/resizeKeydown';
import { computeLastColumnFill } from '../windowedTable';
import { applyColumnOrder } from '../tablePrefs';
import { ANT_TABLE_INJECTED_COLUMN_WIDTH } from './connectionPagePresentation';
import { compactColumns, visibleColumns, widthOf } from './connectionTablePrefs';
import type { TablePrefs } from './connectionTablePrefs';

/** 服务端排序态（页面 TableSortState 的结构镜像，只读 field/order 两项）。 */
/** 服务端排序字段白名单（页面 TableSortState 同源）。 */
export type ConnectionSortField = 'name' | 'verifiedAt' | 'latency';

export interface ConnectionColumnSortState {
  field: ConnectionSortField;
  order: 'ascend' | 'descend';
}

/**
 * 列 key → 服务端排序字段（白名单 name/verifiedAt/latency）。
 *
 * 健康列的排序入口挂在 `health` 列上，但服务端键是 `verifiedAt`——受控 sortOrder 的
 * 点亮比较必须经此映射（2026-11-27 实测缺陷：直接用 field===def.key 比较时，点「健康」
 * URL 已写 c-sort=verifiedAt，表头却永不点亮、三态第三下也没法回到默认）。
 */
export const CONNECTION_SORT_FIELD_BY_COLUMN_KEY: Record<string, ConnectionSortField> = {
  name: 'name',
  verified: 'verifiedAt',
  health: 'verifiedAt',
};

/** 列头右键菜单落点（页面 colMenu 状态的结构镜像）。 */
export interface ConnectionColumnMenuTarget {
  x: number;
  y: number;
  colKey: string;
}

type ConnectionColumn = NonNullable<TableProps<InfrastructureConnectionVO>['columns']>[number];

export interface ConnectionColumnDeps {
  /** 按列 key 注册的渲染逻辑（dataIndex/render/sorter 由页面就地闭包）。 */
  columnRenderers: Record<string, ConnectionColumn>;
  /** 列序/显隐/宽度/冻结偏好（widths 是列宽的单一事实源）。 */
  tablePrefs: TablePrefs;
  /** 受控排序态：表头 sortOrder 点亮与 URL 恢复一致。 */
  tableSort: ConnectionColumnSortState | null;
  /** 列头右缘拖拽启动（页面 startColumnResize，含 8px 热区判定）。 */
  startColumnResize: (event: React.MouseEvent<HTMLElement>, key: string, baseWidth: number) => void;
  /** 单列设定（键盘/双击复位）：偏好空间的右侧让位（不叠加宽屏填充）。 */
  applyColumnWidth: (key: string, px: number) => void;
  /** 表内容实测宽——宽屏列填充（连接名列吃差值）。 */
  tableContentWidth: number;
  /** 打开列头右键菜单（列管理组）。 */
  setColMenu: (target: ConnectionColumnMenuTarget) => void;
  /** 窄档（≤600）：隐藏 Provider/产品列，身份列完整可见；两项信息并入名称行。 */
  compact?: boolean;
}

// 2.0.30 列头字义表：连接中心核心列的黑话解释（悬停 ? 图标可见）
const CONNECTION_COLUMN_HINTS: Record<string, string> = {
  health: '健康结论：正常行保持沉默；异常行给出一句人话与单个修复按钮（结论由后端下推）',
  credential: '凭据交付能力：可直接复用（可显示/复制）/仅元数据/待验证（生产连接先做只读验证解锁）',
  architecture: '部署形态：单实例或集群（影响连接配置中的多地址写法）',
  instance: '连接声明来源的 Nacos 实例坐标（安全脱敏展示）',
  namespace: '连接声明所在的 Nacos Namespace',
  dataId: '连接声明对应的 Nacos Data ID（配置文件标识）',
};

export function buildConnectionColumns(
  deps: ConnectionColumnDeps,
): TableProps<InfrastructureConnectionVO>['columns'] {
  const {
    columnRenderers,
    tablePrefs,
    tableSort,
    startColumnResize,
    applyColumnWidth,
    tableContentWidth,
    setColMenu,
    compact = false,
  } = deps;

  // 二百四十四批（E 批）：用户列序 + 前 N 列冻结（连接名列恒冻结=行身份，有效值=max(n,1)）
  const freezeCount = Math.max(tablePrefs.freezeN ?? 0, 1);
  const ordered = compactColumns(applyColumnOrder(visibleColumns(tablePrefs), tablePrefs.order), compact);
  const base = ordered.map((def, index) => ({
    ...columnRenderers[def.key],
    // 2.0.30 列头字段含义：hint 按 key 挂在装配层（prefs 的 title 是列设置勾选框
    // 用的纯文案，真正渲染列头的是这里）；无 hint 的列零噪音。
    title: (
      <span className="ant-col-title-wrap">
        <ColumnTitle title={def.title} hint={CONNECTION_COLUMN_HINTS[def.key]} />
        <HeaderResizeGrip
          label={def.title}
          min={40}
          max={1200}
          defaultWidth={def.width}
          onMouseDown={(event) => startColumnResize(event, def.key, widthOf(def, tablePrefs.widths))}
          onNudge={(width) => applyColumnWidth(def.key, width)}
          onKeyDown={(event) => handleResizeKeydown(event, {
            currentWidth: widthOf(def, tablePrefs.widths),
            defaultWidth: def.width,
            step: 8,
            shiftStep: 24,
            minWidth: 40,
            maxWidth: 1200,
            onChange: (width) => applyColumnWidth(def.key, width),
          })}
        />
      </span>
    ),
    key: def.key,
    // 微信级扁平 v3（2026-11-23）：给每个单元格挂中文列名，≤640 时 CSS 把它
    // 变成卡片行的左侧标签。桌面端该属性无视觉影响，仅作为移动语义来源。
    onCell: () => ({ 'data-label': def.title } as unknown as TdHTMLAttributes<HTMLTableCellElement>),
    // 列宽拖拽记忆（2026-09-06）：用户拖拽值优先于注册表默认值；窄档名称列收窄，
    // 与注入的勾选/展开列（92px）合计不超 310 内容宽，身份列才完整可见。
    width: compact && def.key === 'name' ? Math.min(widthOf(def, tablePrefs.widths), 210) : widthOf(def, tablePrefs.widths),
    fixed: index < freezeCount ? 'left' as const : def.fixed,
    // 拖拽接线：右缘 8px 热区 mousedown 启动（startColumnResize 内判定+拦截），
    // data-resizable 供 CSS 手柄热区视觉（col-resize 光标+右缘竖条）；
    // 二百四十四批（E 批）：同工厂挂列头右键菜单（列管理组）
    onHeaderCell: () => ({
      'data-resizable': def.key,
      onMouseDown: (event: React.MouseEvent<HTMLTableCellElement>) => {
        startColumnResize(event, def.key, widthOf(def, tablePrefs.widths));
      },
      onContextMenu: (event: React.MouseEvent) => {
        event.preventDefault();
        setColMenu({ x: event.clientX, y: event.clientY, colKey: def.key });
      },
    }),
    // 2.0.53 排序受控：URL 恢复排序（c-sort/c-order）时表头必须点亮——
    // 此前数据有序而表头灰态，排序状态只活在表上方一行 12px 灰字里。
    sortOrder: tableSort && CONNECTION_SORT_FIELD_BY_COLUMN_KEY[def.key] === tableSort.field ? tableSort.order : null,
  }));
  // 71 轮续（宽屏列填充·React 状态驱动）：容器宽于列宽和时差值并入列——
  // 列定义直接携带最终宽度（rc-table 重渲自带，无 DOM mutation 漂移）。
  // 213 批审计#7：填充靶从末列（操作列）改为连接名列——宽屏下 24px 图标钮
  // 飘在超宽单元格里观感即「坏掉」；名称列吃填充后长名截断显著减少。
  // 213 批伴生修复：fill 输入列宽和必须含 antd 注入列（rowSelection 44 +
  // expandable 展开图标列 48，本地实测 92px）——此前只统计业务列，注入列宽度
  // 被当成可填充空隙灌进靶列，表格恒溢出容器 92px（旧实现溢出被操作列空尾
  // 吞掉不可见，填充靶改到名称列后以横滚+操作列出视口暴露）。
  if (base.length >= 2 && tableContentWidth > 0) {
    const fill = computeLastColumnFill(
      tableContentWidth,
      [
        ...base.map((column) => Number(column.width) || 0),
        ANT_TABLE_INJECTED_COLUMN_WIDTH,
      ],
    );
    const fillTargetIndex = base.findIndex(
      (column) => (column as { dataIndex?: string }).dataIndex === 'displayName',
    );
    if (fill > 0 && fillTargetIndex >= 0) {
      const target = base[fillTargetIndex];
      base[fillTargetIndex] = { ...target, width: Number(target.width) + fill };
    }
  }
  return base;
}
