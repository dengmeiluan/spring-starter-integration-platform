/**
 * 连接中心表格列装配（深拆自 ConnectionsPage 的内联 useMemo）：纯工厂，
 * 只读入参 deps（列渲染注册表/列偏好/排序/拖拽接线/内容宽），无 hook、无副作用。
 * 页面用 useMemo 包裹以保持原记忆语义——列定义与文案逐字沿用原内联实现。
 */
import type { TdHTMLAttributes } from 'react';
import type { InfrastructureConnectionVO } from '../../api/infrastructure';
import type { ConsoleSortState, ConsoleTableColumn } from '../../components/table/ConsoleTable';
import ColumnTitle from '../../components/ColumnTitle';
import { computeLastColumnFill } from '../table/lastColumnFill';
import { applyColumnOrder } from '../tablePrefs';
import { ANT_TABLE_INJECTED_COLUMN_WIDTH } from './connectionPagePresentation';
import { compactColumns, visibleColumns, widthOf } from './connectionTablePrefs';
import type { TablePrefs } from './connectionTablePrefs';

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

/** 服务端排序字段 → 表格列 key（与 ConsoleTable 受控 sort.value 双向映射）。 */
export const CONNECTION_SORT_COLUMN_KEY_BY_FIELD: Record<ConnectionSortField, string> = {
  name: 'name',
  verifiedAt: 'health',
  latency: 'latency',
};

export function connectionSortToConsoleSort(
  sort: ConnectionColumnSortState | null,
): ConsoleSortState | null {
  if (!sort) return null;
  return {
    key: CONNECTION_SORT_COLUMN_KEY_BY_FIELD[sort.field] ?? sort.field,
    direction: sort.order === 'ascend' ? 'asc' : 'desc',
  };
}

/** 列头右键菜单落点（页面 colMenu 状态的结构镜像）。 */
export interface ConnectionColumnMenuTarget {
  x: number;
  y: number;
  colKey: string;
}

type ConnectionColumn = ConsoleTableColumn<InfrastructureConnectionVO>;

export interface ConnectionColumnDeps {
  /** 按列 key 注册的渲染逻辑（dataIndex/render/sortKind 由页面就地闭包）。 */
  columnRenderers: Record<string, ConnectionColumn>;
  /** 列序/显隐/宽度/冻结偏好（widths 是列宽的单一事实源）。 */
  tablePrefs: TablePrefs;
  /** 保留可选签名向后兼容（受控排序由 ConsoleTable 的 sort prop 承载）。 */
  tableSort?: ConnectionColumnSortState | null;
  /** 表内容实测宽——宽屏列填充（连接名列吃差值）。 */
  tableContentWidth: number;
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
): ConsoleTableColumn<InfrastructureConnectionVO>[] {
  const {
    columnRenderers,
    tablePrefs,
    tableContentWidth,
    compact = false,
  } = deps;

  // 二百四十四批（E 批）：用户列序 + 前 N 列冻结（连接名列恒冻结=行身份，有效值=max(n,1)）
  const freezeCount = Math.max(tablePrefs.freezeN ?? 0, 1);
  const ordered = compactColumns(applyColumnOrder(visibleColumns(tablePrefs), tablePrefs.order), compact);
  const base: ConsoleTableColumn<InfrastructureConnectionVO>[] = ordered.map((def, index) => ({
    ...columnRenderers[def.key],
    title: <ColumnTitle title={def.title} hint={CONNECTION_COLUMN_HINTS[def.key]} />,
    key: def.key,
    // 微信级扁平 v3（2026-11-23）：给每个单元格挂中文列名，≤640 时 CSS 把它
    // 变成卡片行的左侧标签。桌面端该属性无视觉影响，仅作为移动语义来源。
    onCell: () => ({ 'data-label': def.title } as unknown as TdHTMLAttributes<HTMLTableCellElement>),
    // 列宽拖拽记忆（2026-09-06）：用户拖拽值优先于注册表默认值；窄档名称列收窄，
    // 与注入的勾选/展开列（92px）合计不超 310 内容宽，身份列才完整可见。
    width: compact && def.key === 'name' ? Math.min(widthOf(def, tablePrefs.widths), 210) : widthOf(def, tablePrefs.widths),
    fixed: index < freezeCount ? 'left' as const : def.fixed,
  }));
  const hasUserWidths = Boolean(tablePrefs.widths && Object.keys(tablePrefs.widths).length > 0);
  if (!hasUserWidths && base.length >= 2 && tableContentWidth > 0) {
    const fill = computeLastColumnFill(
      tableContentWidth,
      [
        ...base.map((column) => (typeof column.width === 'number' ? column.width : 0)),
        ANT_TABLE_INJECTED_COLUMN_WIDTH,
      ],
    );
    const fillTargetIndex = base.findIndex(
      (column) => column.dataIndex === 'displayName',
    );
    if (fill > 0 && fillTargetIndex >= 0) {
      const target = base[fillTargetIndex];
      base[fillTargetIndex] = {
        ...target,
        width: (typeof target.width === 'number' ? target.width : 0) + fill,
      };
    }
  }
  return base;
}
