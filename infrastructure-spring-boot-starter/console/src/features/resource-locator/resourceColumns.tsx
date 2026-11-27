/**
 * 资源目录表格列装配（深拆自 ResourceLocatorPage 的内联 useMemo）：纯工厂，
 * 只读入参 deps（列偏好/结果集/查询排序/搜索态/页面回调），无 hook、无副作用。
 * 页面用 useMemo 包裹以保持原记忆语义——列定义与文案逐字沿用原内联实现。
 */
import { CopyOutlined } from '@ant-design/icons';
import { Button, Space, Tag, Tooltip, Typography } from 'antd';
import type { TableProps } from 'antd';
import type { MouseEvent as ReactMouseEvent, TdHTMLAttributes } from 'react';
import SemanticTag from '../../components/SemanticTag';
import type {
  InfrastructureResourceGroupVO,
  InfrastructureResourceQuery,
  InfrastructureStructureStatus,
} from '../../api/infrastructure';
import ColumnTitle from '../../components/ColumnTitle';
import { HeaderResizeGrip } from '../../components/table/HeaderResizeGrip';
import { handleResizeKeydown } from '../../utils/resizeKeydown';
import EnvTag from '../../components/EnvTag';
import HitSegments from '../../components/HitSegments';
import { HighlightText } from '../../components/HighlightText';
import { RelativeTime } from '../../utils/RelativeTime';
import { computeLastColumnFill } from '../windowedTable';
import type { TablePrefs } from '../tablePrefs';
import { displayValue } from './resourcePagePresentation';
import { EMPTY_VALUE } from '../../utils/emptyValue.ts';
import {
  catalogStatusPresentation,
  databaseColumnText,
  productTypeLabel,
  resourceDisplayName,
  resourceIdentitySubtitle,
  resourceTypeLabel,
  resourceTypeTone,
  structureStatusPresentation,
} from './resourceLocatorView.ts';
// 2026-11-19 刀1：产品列色与连接中心同 hash 口径——productFamilyTone 是连接侧
// connectionPagePresentation 的导出纯函数（无 React/运行时依赖，仅类型 import），
// 资源侧直接消费它，保证「同产品跨页同色」不需要两处各写一份映射。
import { productFamilyTone } from '../connections/connectionPagePresentation';
import { shardBadge, truncateAroundKeyword } from './resourceNameView';
import { widthOf } from './resourceTablePrefs';
import { consoleSortIcon, sortCycleLabel } from '../../components/console/tableKit';

/** onHeaderCell 工厂的返回值形状（页面 resourceColumnResize 同构）。 */
export interface ResourceColumnHeaderCell {
  'data-resizable': string;
  onMouseDown: (event: ReactMouseEvent<HTMLTableCellElement>) => void;
  onContextMenu: (event: ReactMouseEvent<Element>) => void;
}

export interface ResourceColumnDeps {
  /** 列宽记忆/显隐偏好（widths 是列宽的单一事实源）。 */
  tablePrefs: TablePrefs;
  /** 当前页结果集：「库/Schema」列按它是否含 parentPaths 条件出列。 */
  records: InfrastructureResourceGroupVO[];
  /** 列渲染只读 keyword/sortBy/sortOrder 三项。 */
  query: Pick<InfrastructureResourceQuery, 'keyword' | 'sortBy' | 'sortOrder'>;
  /** 结果内查找激活态与生效关键词（逐格 <mark> 高亮）。 */
  searchActive: boolean;
  searchAppliedKw: string;
  /** 表内容实测宽——宽屏列填充（资源名列吃差值）。 */
  tableContentWidth: number;
  /** 列头拖拽/右键菜单工厂。 */
  resourceColumnResize: (key: string, baseWidth: number) => ResourceColumnHeaderCell;
  /** 单列设定（键盘/双击复位）：页面 applyColumnWidth（右侧让位）。 */
  applyColumnWidth: (key: string, px: number) => void;
  /** 打开详情抽屉（结构漂移 Tag 直达 structure tab）。 */
  openDetail: (
    record: Pick<InfrastructureResourceGroupVO, 'resourceKey'>,
    tabKey?: 'structure',
  ) => void;
  /** 资源名内联复制（共享兜底 toast）。 */
  copySafeIdentifier: (value: string, label: string) => Promise<void>;
  /**
   * 窄档（≤640）：只留「身份 + 状态」的列集。
   * 390 实测：7 列 1140px 在 390 里只剩名称半截 + 操作列，中间全要横滚——
   * 等于把桌面布局裁掉一半。窄档按信息优先级折叠：名称、环境、目录状态、最近发现。
   */
  compact?: boolean;
}

export function buildResourceColumns(
  deps: ResourceColumnDeps,
): NonNullable<TableProps<InfrastructureResourceGroupVO>['columns']> {
  const {
    openDetail,
    query,
    records,
    tablePrefs,
    resourceColumnResize,
    applyColumnWidth,
    tableContentWidth,
    searchActive,
    searchAppliedKw,
    copySafeIdentifier,
    compact = false,
  } = deps;

  /** 默认宽单源：偏好注册表（RESOURCE_DEFAULT_COLUMNS）为真值，字面量只作兜底。 */
  const widthFor = (key: string, fallback: number): number =>
    widthOf(tablePrefs.columns.find((def) => def.key === key) ?? { key, width: fallback }, tablePrefs.widths);

  // 2026-11-23 v3.2：本页「库/Schema」是否值得占一列，看的是**这一页有多少行
  // 真读得出库名**。此前「任一 parentPaths 非空」的判据会被一条隐藏行满足，
  // 15 行里 14 行「-」仍占 150px——正是用户实报的「毫无意义的一列」。
  // 少于 **3** 行有值即整列退场（单行例外仍在详情抽屉/资源身份副行可查）。
  // v3.3：门槛 2 → 3——实拍 15 行里仅 1 行有库名时该列仍占 150px，与用户
  // 「多了一列毫无意义字段」判据同源；≥3 行才说明本页真有跨库信息量。
  const databaseColumnRowCount = records.filter((r) => Boolean(databaseColumnText(r))).length;
  const base: NonNullable<TableProps<InfrastructureResourceGroupVO>['columns']> = [
    {
      title: '资源名称', dataIndex: 'resourceName', width: widthFor('resourceName', 220), fixed: 'left', ellipsis: true,
      onHeaderCell: () => resourceColumnResize('resourceName', widthFor('resourceName', 220)),
      render: (_value: string, record) => {
        // 主显剥后缀逻辑名（合并分片组不再显示组内字典序最小的物理名），高亮/截断/复制仍用主显名
        const name = displayValue(resourceDisplayName(record));
        // Task 14：keyword-aware 截断保留（长名围绕关键词开窗口，Tooltip 给全名），
        // 命中高亮交给共享 HighlightText（<mark>，与连接中心同款视觉）
        const truncatedName = truncateAroundKeyword(name, query.keyword, 32)
          .map((segment) => segment.text)
          .join('');
        const shard = shardBadge(record.shardPatterns ?? [], record.physicalResourceCount);
        const copyable = Boolean(name) && name !== EMPTY_VALUE && name.length > 0;
        // 二百四十四批：搜索态下名称命中段 <mark> 切分（splitMark），非搜索态沿用页面关键词高亮
        const nameText = searchActive
          ? <HitSegments text={truncatedName} kw={searchAppliedKw} active />
          : <HighlightText text={truncatedName} keyword={query.keyword} />;
        return (
          <div className="infra-resource-name-cell">
            <div className="infra-resource-name-line">
              <Tooltip title={name}>
                <Typography.Text strong>
                  {nameText}
                </Typography.Text>
              </Tooltip>
              {copyable ? (
                <Tooltip title="复制资源名">
                  <Button
                    aria-label={`复制资源名 ${name}`}
                    className="infra-resource-name-copy"
                    type="text"
                    size="small"
                    icon={<CopyOutlined />}
                    onClick={(event) => {
                      event.stopPropagation();
                      void copySafeIdentifier(name, '资源名');
                    }}
                  />
                </Tooltip>
              ) : null}
            </div>
            <span className="infra-resource-name-meta">
              <Typography.Text type="secondary" ellipsis={{ tooltip: true }}>
                {resourceIdentitySubtitle(record)}
              </Typography.Text>
              <span className="infra-resource-name-badges">
                {/* 1.0.13 信息去重：环境徽标不再随名字区重复（环境列已承担），名字副行只留身份辅助 */}
                {shard ? (
                  <Tag bordered={false} className={shard.tone === 'warning' ? 'infra-tag-warn' : 'infra-tag-neutral'}>{shard.label}</Tag>
                ) : null}
              </span>
            </span>
          </div>
        );
      },
    },
    // 2026-11-19 刀1：资源类型/产品是「身份」字段，从纯文本（2026-11-13 坐标台的
    // 「文字不用胶囊」决策）升为分类档 SemanticTag——身份色让同类资源一眼成组。
    // 外层 span.infra-resource-kind 保留：一是不透明 tag 底之外的字号/nowrap/ellipsis
    // 兜底仍由它承担，二是该 CSS 类不在本次可改清单内、失去消费者会被死样式守卫
    // 抓红；tag 自身字色/底色由 .infra-semantic-tag--* 规则（更高特异性）接管。
    { title: '资源类型', dataIndex: 'resourceType', width: widthFor('resourceType', 110),
      // R159-R1：胶囊在窄列被 CSS 截断时，title 供悬停看全名（连接页 connectionColumnRenderers 同判例）
      onHeaderCell: () => resourceColumnResize('resourceType', widthFor('resourceType', 110)), render: (_, record) => <span className="infra-resource-kind"><SemanticTag tone={resourceTypeTone(record.resourceType)} title={resourceTypeLabel(record.resourceType)}><HitSegments text={resourceTypeLabel(record.resourceType)} kw={searchAppliedKw} active={searchActive} /></SemanticTag></span> },
    { title: '产品', dataIndex: 'productType', width: widthFor('productType', 120),
      onHeaderCell: () => resourceColumnResize('productType', widthFor('productType', 120)), render: (value) => <span className="infra-resource-kind"><SemanticTag tone={productFamilyTone(value)} title={productTypeLabel(value)}><HitSegments text={productTypeLabel(value)} kw={searchAppliedKw} active={searchActive} /></SemanticTag></span> },
    {
      title: '环境', dataIndex: 'environments', width: widthFor('environments', 150),
      onHeaderCell: () => resourceColumnResize('environments', widthFor('environments', 150)),
      // 213 批审计#2：环境徽标与连接中心同一口径（生产=琥珀、测试=蓝），
      // 此前资源表环境列无色 Tag，同一概念两页两套视觉
      render: (values: string[]) => <Space size={[4, 4]} wrap>{values.map((value) => <EnvTag key={value} environment={value} />)}</Space>,
    },
    // 2026-11-23 用户裁决：负责人是「用户标注」而非目录固有字段，默认目录 15 行全为
    // 「—」——主表不再给它一列（详情抽屉的「负责人 / 备注」分节仍可查看与编辑）。
    // 2.0.53：当前页全空（如纯 ES 索引目录）时「库/Schema」零信息量，整列剔除省出
    // 170px 给被 fixed 操作列遮挡的「最近发现」。
    // 2026-11-23 v3.2：判据从「有没有一行 parentPaths 非空」收紧为「本页至少两行
    // 读得出库名」——预发合成数据里只有一条隐藏行有值，整列 15 行都是「-」，
    // 正是用户实报的「毫无意义的一列」；同名表跨库三行的核心场景不受影响。
    ...((databaseColumnRowCount >= 3) ? [{
      // 1.0.17：「库/Schema」独立列——同名表跨库多行必须可区分（v5 三行同名实测痛点），
      // 截断不再藏住区分信息；多库 tooltip 展示全量归属
      title: '库/Schema', dataIndex: 'parentPaths', width: widthFor('parentPaths', 150),
      onHeaderCell: () => resourceColumnResize('parentPaths', widthFor('parentPaths', 150)),
      render: (_: unknown, record: InfrastructureResourceGroupVO) => {
        const text = databaseColumnText(record);
        if (!text) {
          return <Typography.Text type="secondary">-</Typography.Text>;
        }
        // Task 14：父级路径命中同样高亮（parentPath 关键词检索的反馈闭环）
        const paths = (record.parentPaths || []).filter(Boolean);
        const pathText = searchActive
          ? <HitSegments text={text} kw={searchAppliedKw} active />
          : <HighlightText text={text} keyword={query.keyword} />;
        return paths.length > 1 ? (
          <Tooltip title={paths.join(' / ')}>
            <Typography.Text>{pathText}</Typography.Text>
          </Tooltip>
        ) : (
          <Typography.Text>{pathText}</Typography.Text>
        );
      },
    }] : []),
    { title: <ColumnTitle title="实例数" hint="该逻辑资源跨环境/实例的物理成员总数；同名分片表并入合并组后按逻辑口径计数" />, dataIndex: 'instanceCount', width: widthFor('instanceCount', 90), align: 'right',
      // 二百四十四批 F：服务端跨页排序下推（客户端 sorter 在窗口化切片上是假排序，已摘除）；
      // sortOrder 受控由 query.sortBy/sortOrder 驱动，URL r-sort/dir 往返
      sorter: true,
      sortIcon: consoleSortIcon,
      sortDirections: ['descend', 'ascend', null] as ('descend' | 'ascend' | null)[],
      sortOrder: query.sortBy === 'instanceCount' ? (query.sortOrder === 'desc' ? 'descend' : 'ascend') : null,
      showSorterTooltip: { title: sortCycleLabel('实例数', 'number') },
      onHeaderCell: () => resourceColumnResize('instanceCount', widthFor('instanceCount', 90)), render: (value: number) => value.toLocaleString() },
    /* 2026-11-21 波8 B3（排序白名单扩 memberCount）：物理成员数列（physicalResourceCount
       = 投影表 member_count，与「实例数」不同维——成员数=活跃物理行，实例数=distinct
       instance_id）。服务端排序键是 memberCount（投影列名），applyResourceSort 做列键
       映射；structureVariantCount 排序未解锁（投影表无该列，见任务报告）。列不在
       RESOURCE_DEFAULT_COLUMNS 偏好集内=结构必显列（visibleColumns 的偏好过滤对
       未登记列原样放行，操作列同款先例）。 */
    { title: <ColumnTitle title="成员数" hint="该逻辑资源名下的活跃物理成员行数（分片表合并组的成员规模）；服务端跨页排序" />, dataIndex: 'physicalResourceCount', width: widthFor('physicalResourceCount', 90), align: 'right',
      sorter: true,
      sortIcon: consoleSortIcon,
      sortDirections: ['descend', 'ascend', null] as ('descend' | 'ascend' | null)[],
      sortOrder: query.sortBy === 'memberCount' ? (query.sortOrder === 'desc' ? 'descend' : 'ascend') : null,
      showSorterTooltip: { title: sortCycleLabel('成员数', 'number') },
      onHeaderCell: () => resourceColumnResize('physicalResourceCount', widthFor('physicalResourceCount', 90)), render: (value: number) => value.toLocaleString() },
    // 2026-11-23 用户裁决：目录状态在数据面回的是未收录枚举（如 'OK'）时整列 15 行
    // 都是「未知状态（OK）」——与「负责人」同类的零信息列。仅当本页至少一行命中
    // 已收录生命周期（ACTIVE/PENDING/PENDING_DISCOVERY/RETIRED）时渲染；
    // 无条件保留代码（catalogStatusPresentation 仍服务详情与未来数据面）。
    ...((records.some((r) => ['ACTIVE', 'PENDING_DISCOVERY', 'PENDING', 'RETIRED']
      .includes(String(r.catalogStatus)))) ? [{
      title: <ColumnTitle title="目录状态" hint="资源在目录中的生命周期：目录已发现（扫描入册）/待发现/已退场" />, dataIndex: 'catalogStatus', width: widthFor('catalogStatus', 110),
      onHeaderCell: () => resourceColumnResize('catalogStatus', widthFor('catalogStatus', 110)),
      render: (value: string | null) => {
        const presentation = catalogStatusPresentation(value);
        const tag = <SemanticTag tone={presentation.tone === 'default' ? 'neutral' : presentation.tone as 'success' | 'warning' | 'error' | 'info'} title={presentation.hint}><HitSegments text={presentation.label} kw={searchAppliedKw} active={searchActive} /></SemanticTag>;
        return presentation.hint ? <Tooltip title={presentation.hint}>{tag}</Tooltip> : tag;
      } }] : []),
    {
      title: <ColumnTitle title="结构状态" hint="物理表结构与已采集指纹的比对结果：无需比对（非表类）/一致/结构漂移（字段或索引发生变化）/未指纹" />, dataIndex: 'structureStatus', width: widthFor('structureStatus', 110),
      onHeaderCell: () => resourceColumnResize('structureStatus', widthFor('structureStatus', 110)),
      render: (value: string | null, record) => {
        if (value === 'STRUCTURE_DRIFT') {
          return (
            <Tag
              bordered={false}
              className="infra-structure-tag-action infra-semantic-tag infra-semantic-tag--warning"
              aria-label="查看结构变体"
              role="button"
              tabIndex={0}
              onClick={() => openDetail(record, 'structure')}
              onKeyDown={(event) => {
                // 2.0.53：阻断冒泡——否则 Enter/Space 会二次触发行 onKeyDown 的
                // openDetail，把已切到 structure 的 tabKey 重置回 locations
                event.stopPropagation();
                if (event.key === 'Enter' || event.key === ' ') {
                  event.preventDefault();
                  openDetail(record, 'structure');
                }
              }}
            >
              结构漂移
            </Tag>
          );
        }
        if (!value) {
          return <SemanticTag tone="warning">状态未上报</SemanticTag>;
        }
        const presentation = structureStatusPresentation(value as InfrastructureStructureStatus);
        return <SemanticTag tone={presentation.tone === 'default' ? 'neutral' : presentation.tone as 'success' | 'warning' | 'error' | 'info'}><HitSegments text={presentation.label} kw={searchAppliedKw} active={searchActive} /></SemanticTag>;
      },
    },
    {
      title: <ColumnTitle title="最近发现" hint="最近一轮扫描确认到该资源的时间；超时未再见会按目录策略退场" />, dataIndex: 'lastSeenAt', width: widthFor('lastSeenAt', 160),
      onHeaderCell: () => resourceColumnResize('lastSeenAt', widthFor('lastSeenAt', 160)),
      // 213 批审计#5：相对时间为主文案（多久没见了一眼即得），绝对时间进 Tooltip；
      // 二百四十四批 F：服务端跨页排序下推（窗口化切片上的客户端假排序已摘除）
      sorter: true,
      sortIcon: consoleSortIcon,
      sortDirections: ['descend', 'ascend', null] as ('descend' | 'ascend' | null)[],
      sortOrder: query.sortBy === 'lastSeenAt' ? (query.sortOrder === 'desc' ? 'descend' : 'ascend') : null,
      showSorterTooltip: { title: sortCycleLabel('最近发现', 'time') },
      render: (value: string | null) => <RelativeTime value={value} />,
    },
    {
      // 坐标台（2026-11-13）：操作列不再右边的冻结列。行点击本身开抽屉（既有行为），
      // 按钮只是给键盘/读屏的显式入口；固定 110px 在 390 下要吃掉近三分之一的视口，
      // 只为了让用户点一个「点行也能完成」的动作。改为随表滚动、窄档整列让位给身份。
      title: '操作', key: 'actions', width: 96,
      render: (_, record) => (
        <Button size="small" className="infra-resource-row-action" onClick={() => openDetail(record)}>查看定位</Button>
      ),
    },
    // records 必须入依赖：「库/Schema」是按当前结果集条件出列的——漏掉会把列集
    // 冻结在上次 keyword 时刻（新结果有 parentPaths 也不出列，scroll.x 同步脱节）
  ];

  // 窄档折叠（坐标台 2026-11-13）：只留身份与状态四列，其余进抽屉——
  // 「一屏能读完四行」比「七列全在但每列都被裁」有用得多。
  const COMPACT_KEYS = new Set(['resourceName', 'environments', 'catalogStatus', 'lastSeenAt']);
  let columns = compact
    ? base.filter((column) => COMPACT_KEYS.has(
      String((column as { dataIndex?: string; key?: string }).dataIndex
        ?? (column as { key?: string }).key ?? ''),
    ))
    : base;
  // 71 轮续（宽屏列填充·React 状态驱动）：容器宽于列宽和时差值并入列——
  // 列定义直接携带最终宽度，scroll.y 双表结构的 header/body colgroup 由同一
  // 列定义渲染，天然对齐（无 DOM mutation/观察器竞争）。
  // 213 批审计#7：填充靶从末列（操作列）改为资源名列——宽屏下 88px 按钮悬在
  // 300-400px 大空格里、fixed 右列拖出长 sticky 阴影；资源名列吃填充后长名
  // 截断显著减少，操作列回归紧凑本宽。
  if (columns.length >= 2 && tableContentWidth > 0) {
    // scroll.y 恒定 → 垂直滚动条恒占 ~16px；填充必须扣掉它，否则列宽和=容器宽时
    // 表体多出滚动条宽度，横向滚动条出现且固定操作列右缘被裁（1440 实测）。
    const available = Math.max(0, tableContentWidth - 16);
    const widths = columns.map((column) => Number(column.width) || 0);
    const sum = widths.reduce((total, width) => total + width, 0);
    // 2026-11-23：只在宽屏（≥1280 容器）做等比收缩——1440 档宁可横滚，
    // 也不要把资源名压到 13 个字符；1600 档才能在不牺牲可读性的前提下收进一屏。
    if (sum > available && sum > 0 && tableContentWidth >= 1280) {
      // 2026-11-23 微信级扁平 v3：208px 侧栏让内容区变窄，旧的「只扩不缩」在
      // 1600 宽下让 12 列资源表溢出 204px（幽灵横滚）。宽屏可容纳时按比例收缩，
      // 下限 72px；窄屏仍交给抽屉/横滚，不在这里压成不可读。
      const scale = available / sum;
      columns = columns.map((column) => {
        const width = Number(column.width) || 0;
        return width > 0
          ? { ...column, width: Math.max(72, Math.floor(width * scale)) }
          : column;
      });
    } else {
      const fill = computeLastColumnFill(available, widths);
      const fillTargetIndex = columns.findIndex(
        (column) => (column as { dataIndex?: string }).dataIndex === 'resourceName',
      );
      if (fill > 0 && fillTargetIndex >= 0) {
        const target = columns[fillTargetIndex];
        columns[fillTargetIndex] = { ...target, width: Number(target.width) + fill };
      }
    }
  }
  // 微信级扁平 v3（2026-11-23）：给每个单元格挂中文列名，≤640 时 CSS 把表格行
  // 变成卡片（label/value 两列），桌面端无视觉影响。
  const MOBILE_LABELS: Record<string, string> = {
    resourceName: '资源名称',
    resourceType: '资源类型',
    productType: '产品',
    environments: '环境',
    parentPaths: '库/Schema',
    instanceCount: '实例数',
    physicalResourceCount: '成员数',
    catalogStatus: '目录状态',
    structureStatus: '结构状态',
    lastSeenAt: '最近发现',
    actions: '操作',
  };
  return columns.map((column) => {
    const key = String(
      (column as { dataIndex?: string; key?: string }).dataIndex
        ?? (column as { key?: string }).key
        ?? '',
    );
    const resizeFactory = key !== 'actions'
      ? ((column as unknown as { onHeaderCell?: () => { onMouseDown?: (e: React.MouseEvent<HTMLElement>) => void } }).onHeaderCell)
      : undefined;
    return {
      ...column,
      // 2026-11-27 可见右缘手柄（冻结列右缘会被滚动表头覆盖，坐标热区不可达）；
      // 手柄点击抑制列排序（拖完不触发 sort）。
      title: resizeFactory ? (
        <span className="ant-col-title-wrap">
          {column.title as React.ReactNode}
          <HeaderResizeGrip
            label={MOBILE_LABELS[key] ?? key}
            min={40}
            max={1200}
            defaultWidth={tablePrefs.columns.find((def) => def.key === key)?.width ?? 120}
            onMouseDown={(event) => resizeFactory().onMouseDown?.(event)}
            onNudge={(width) => applyColumnWidth(key, width)}
            onKeyDown={(event) => handleResizeKeydown(event, {
              currentWidth: widthOf(
                tablePrefs.columns.find((def) => def.key === key) ?? { key, width: 120 },
                tablePrefs.widths,
              ),
              defaultWidth: tablePrefs.columns.find((def) => def.key === key)?.width ?? 120,
              step: 8,
              shiftStep: 24,
              minWidth: 40,
              maxWidth: 1200,
              onChange: (width) => applyColumnWidth(key, width),
            })}
          />
        </span>
      ) : column.title,
      onCell: () => ({ 'data-label': MOBILE_LABELS[key] ?? key } as unknown as TdHTMLAttributes<HTMLTableCellElement>),
    };
  });
}
