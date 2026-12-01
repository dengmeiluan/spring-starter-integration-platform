import type { CSSProperties, ReactNode, RefObject } from 'react';
import { useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react';
import { Button, Skeleton, Space, Tooltip, Typography } from 'antd';
import type { TableProps } from 'antd';
import { ApiOutlined, ClearOutlined, ReloadOutlined, SearchOutlined } from '@ant-design/icons';
import type { RowNavKey } from '../table-align/rowNav';
import { findRowElement, targetRowIndex } from '../table-align/rowNav';
import type { InfrastructureConnectionVO } from '../../api/infrastructure';
import {
  connectionConnectivityLabel,
  connectionHealthReasonText,
} from './connectionCapabilities';
import { connectionProductLabel, type ConnectionEmptyState } from './connectionsView';
import { EmptyState } from '../../components/EmptyState';
import { connectionHealthRowPresentation } from './connectionsView';
import SemanticTag from '../../components/SemanticTag';
import { VERIFICATION_FAILED_CONNECTIVITY_STATUSES, productFamilyTone } from './connectionPagePresentation';
import { formatDateTime } from '../../utils/datetime';
import { useTableWindowSync } from '../../hooks/useTableWindowSync';
import { ConsoleTableSurface } from '../../components/table/ConsoleTable';
import { hitRowDataAttr } from '../../hooks/useTableFind';
import { calculateWindowSpacers, type WindowedRenderView } from '../windowedTable';
import { mapMeasureRowKey } from '../../utils/measureRowChildren';
import { shouldWindowTable } from './connectionWindowing';
// 2026-11-22 波14 W-A5 空态指路：'open-sources' 动作是纯跳转，不注入回调——组件自持
// 导航（connectionColumnRenderers 的模块级 navigateInConsole 同款先例：shim 的
// useNavigate 非 React hook、0 参调用取导航闭包）+ postMessage 双轨（IAB 嵌入下
// iframe shim 跳转 query 会丢，SOURCES_PATH 在 postCrossModuleNavToHost 白名单内）。
import { useNavigate as navigateConsoleRoute } from '../../shell/reactRouterShim';
import { buildSourcesUrl, postCrossModuleNavToHost } from '../../pages/crossModuleNav';

const navigateInConsole = navigateConsoleRoute();

/** 空态「去接入与规则确认来源」：空态手里没有具体 sourceId，buildSourcesUrl('') 降级
 *  裸 SOURCES_PATH（跳来源目录自选），与 buildSourcesUrl 既有空值语义一致。 */
function openSourcesPageFromEmptyState(): void {
  const url = buildSourcesUrl('');
  postCrossModuleNavToHost(url);
  navigateInConsole(url);
}

/**
 * 连接表本体（坐标台 2026-11-13 自 4k 行页面下沉）。
 *
 * 边界：本组件只管「表格怎么画」——列、行选择、行激活、空态/加载态、行内诊断展开，
 * 以及**窗口化渲染自治**（W22 性能根治，2026-11-20 自页面下沉，见下方专节）。
 * 数据、筛选、导出、分页状态由页面与 hooks 提供，不在这里产生。
 *
 * 三条不变量（逐条来自踩坑，搬出来必须保住）：
 * 1. **让位规则**：行激活必须放过行内交互元素（按钮/复选框/展开图标/链接）——
 *    此前重复 onRow 覆盖后，点行内按钮也会开抽屉；
 * 2. **键盘语义对位**：Enter/Space 开详情，↑↓/Home/End 行导航，Ctrl+C 复制行，
 *    Esc 清勾选；但按键来自行内可聚焦子元素时不触发行激活，否则会吞掉原生激活；
 * 3. **空态三态不撒谎**：加载中给骨架、失败给「未加载 + 重新加载」、真空给引导，
 *    三种状态绝不能互相冒充。
 *
 * <h3>W22 窗口化自治（renderWindow 状态为何在表内）</h3>
 * 2026-11-18 生产实测结论（windowedTable.ts 判例）：滚动长帧成本几乎全在
 * 「滑移触发整表重渲」，微调阈值无效，需结构性收敛。此前 renderWindow 住在
 * 3600 行的页面里——每滑一次移整页（含筛选栏/KPI/抽屉宿主等全部分支）重执行；
 * 下沉到本组件后滑移只重渲表格子树，columns/rowSelection 等 props 引用在
 * 滑移期间恒定（页面不重渲），rc-table 内部 memo 得以生效。
 * dataSource 约定：入参是**全量可见集**（筛选后当前页），窗口切片在本组件内完成。
 */
export interface ConnectionsTableProps {
  columns: TableProps<InfrastructureConnectionVO>['columns'];
  /** 全量可见集（筛选后当前页）——窗口切片在表内自治完成，调用方不再预切片。 */
  dataSource: InfrastructureConnectionVO[];
  rowSelection: TableProps<InfrastructureConnectionVO>['rowSelection'];
  density: string;
  /** 表区宿主 ref：窗口同步/行高量测/行导航以它为锚 querySelector 滚动容器。 */
  scrollHostRef: RefObject<HTMLElement | null>;
  refetching: boolean;
  hitCurrentRow: InfrastructureConnectionVO | null | undefined;
  sortLabel: string | null;
  /** R5 表内查找：表头行右端挂载点（查找条由区域壳注入，全内联样式）。 */
  headerExtra?: ReactNode;
  /** R5 表内查找：行高亮判定（'hit-current'=当前命中，'hit'=命中）——类名映射成 find-hit*。
   * 入参是 dataSource（全量可见集）内序号——窗口切片的序号还原由表内完成。 */
  findRowState?: (index: number) => 'hit-current' | 'hit' | null;
  /** 三态：首次加载中 / 加载失败 / 已加载。 */
  listLoadedOnce: boolean;
  listLoadFailed: boolean;
  loading: boolean;
  /** 空态引导（仅已加载且无失败时使用）。 */
  emptyState: ConnectionEmptyState;
  keyword: string | null;
  onReload: () => void;
  onResetFilters: () => void;
  onSearchInResourceLocator: (keyword: string) => void;
  onSortChange: (columnKey: string | undefined, order: 'ascend' | 'descend' | undefined) => void;
  onOpenDetails: (record: InfrastructureConnectionVO) => void;
  onOpenDiagnostics: (record: InfrastructureConnectionVO) => void;
  onContextMenu: (event: React.MouseEvent, record: InfrastructureConnectionVO) => void;
  onCopyRowJson: (record: InfrastructureConnectionVO) => void;
  onClearSelection: () => void;
  selectionCount: number;
  /* ── 2026-11-22 波14 W-A5 空态指路：no-snapshot 空态「刷新来源」出口（三件与
     ConnectionHealthBand 同口径：无回调=隐藏（页面按权限门控传 undefined）、
     disabled=会话断/通道断/任务中、hint=禁用原因说明）。'open-sources' 动作不走
     注入——纯跳转由本组件自持导航（下方模块级 navigateInConsole）。 */
  onRefreshSources?: () => void;
  refreshSourcesDisabled?: boolean;
  refreshSourcesHint?: string | null;
  /* 2026-12-01 统一表格引擎接线：列宽提交/复位与列头右键菜单由页面单口提供
     （偏好空间让位在页面侧，宽度单一事实源仍是 tablePrefs）。 */
  onWidthsChange: (widths: Record<string, number>) => void;
  onWidthReset: (key: string) => void;
  onHeaderContextMenu: (target: { x: number; y: number; colKey: string }) => void;
}

export function ConnectionsTable(props: ConnectionsTableProps): ReactNode {
  const {
    columns, dataSource, rowSelection, density, scrollHostRef, refetching,
    hitCurrentRow, sortLabel, headerExtra, findRowState, listLoadedOnce, listLoadFailed, loading,
    emptyState, keyword, selectionCount,
    onWidthsChange, onWidthReset, onHeaderContextMenu,
  } = props;
  const isEmpty = dataSource.length === 0;

  /* ══ W22 窗口化自治（2026-11-20 自页面下沉；语义与页面版逐条等价）══════════
     开关（connectionWindowing）：≤80 行直渲——切片/占位/滚动监听/导航锚点全部
     让路，dataSource 原引用直通，小表零成本。 */
  const windowingEnabled = shouldWindowTable(dataSource.length);
  const [renderWindow, setRenderWindow] = useState<WindowedRenderView>({ start: 0, count: 0 });
  // 行高：窗口算术用实测首行高（双行内容列，产线实测 87px），未测前用名义值兜底
  const [measuredRowHeight, setMeasuredRowHeight] = useState(0);
  const effectiveRowHeight = measuredRowHeight || 87;
  useLayoutEffect(() => {
    if (dataSource.length === 0) {
      setMeasuredRowHeight(0);
      return;
    }
    const row = scrollHostRef.current
      ?.querySelector<HTMLElement>('.connection-table-region .ant-table-tbody > tr.ant-table-row');
    if (!row) return;
    const h = row.offsetHeight;
    setMeasuredRowHeight((current) => (current === h ? current : h));
  }, [dataSource.length, density, scrollHostRef]);

  /* 键盘导航锚点：窗口是滚动驱动的，重算会把正在聚焦的行移出渲染范围，行节点
     卸载后 activeElement 退化成 <body>（2026-11-19 实测 264ms 时发生）。窗口计算
     时强制包含锚点；600ms 后清空，不影响后续正常滚动。 */
  const [navAnchorIndex, setNavAnchorIndex] = useState<number | null>(null);
  const navAnchorTimerRef = useRef<number | null>(null);
  const markNavAnchor = useCallback((index: number | null) => {
    setNavAnchorIndex(index);
    if (navAnchorTimerRef.current !== null) {
      window.clearTimeout(navAnchorTimerRef.current);
    }
    navAnchorTimerRef.current = window.setTimeout(() => setNavAnchorIndex(null), 600);
  }, []);
  useTableWindowSync({
    regionRef: scrollHostRef,
    scrollerSelector: '.connection-table-region .ant-table-content',
    // 窗口化关闭时传 0：hook 不挂滚动监听（小表零成本路径的一部分）
    total: windowingEnabled ? dataSource.length : 0,
    rowHeight: effectiveRowHeight,
    renderWindow,
    setRenderWindow,
    anchorIndex: navAnchorIndex,
  });

  // 窗口切片：未初始化（count=0）或直渲时原引用直通——挂载首帧不闪空表。
  // 窗口滑移的位置稳定交给浏览器原生 scroll anchoring（Chromium 对占位行高度
  // 变化自动调 scrollTop，按真实锚节点而非名义行高——拖动滚动条/非均匀行高都
  // 正确；69 轮实证手动补偿在高宽拖拽下会过/欠补偿造成「自动滚到顶/底」）。
  const windowedRecords = useMemo(
    () => (windowingEnabled && renderWindow.count > 0
      ? dataSource.slice(renderWindow.start, renderWindow.start + renderWindow.count)
      : dataSource),
    [dataSource, renderWindow, windowingEnabled],
  );
  // 上下占位行高：撑起滚动条真实比例
  const windowSpacers = useMemo(
    () => (windowingEnabled && renderWindow.count > 0
      ? calculateWindowSpacers(renderWindow.start, renderWindow.count, effectiveRowHeight, dataSource.length)
      : { top: 0, bottom: 0 }),
    [renderWindow, windowingEnabled, dataSource.length, effectiveRowHeight],
  );
  // antd 行回调给的 index 是切片内序——全量序 = 窗口起点 + index（直渲时起点恒 0）
  const rowIndexBase = windowingEnabled && renderWindow.count > 0 ? renderWindow.start : 0;

  // 占位 tr 经 components.body.wrapper 注入——dataSource 只见真实记录，行选择/
  // 展开/onRow 零守卫扩散。spacers 与列宽签名走 ref 镜像：wrapper 身份恒定
  // （deps 全空），否则每次滑移产生新函数身份 → antd 视作换组件 → 整表 tbody
  // 重挂载 → 聚焦行被卸载（2026-11-19 实测事件链：focusout→focusin→focusout）。
  const windowSpacersRef = useRef(windowSpacers);
  windowSpacersRef.current = windowSpacers;
  // 声明列宽签名：antd6 MeasureCell 仅挂载时上报一次列宽，签名变更重挂测量行，
  // 表头 colgroup 才能随列宽拖拽/填充收敛（二百四十六批机制，随 wrapper 一起下沉）
  const declaredWidthSignature = useMemo(
    () => (columns ?? []).map((column) => `${(column as { key?: string }).key ?? ''}:${column.width}`).join('|'),
    [columns],
  );
  const declaredWidthSignatureRef = useRef(declaredWidthSignature);
  declaredWidthSignatureRef.current = declaredWidthSignature;
  const windowTbodyComponents = useMemo<TableProps<InfrastructureConnectionVO>['components']>(() => ({
    body: {
      wrapper: function ConnectionWindowTbody({ children, className, style }: {
        children?: ReactNode; className?: string; style?: CSSProperties;
      }) {
        return (
          <tbody className={className} style={style}>
            {windowSpacersRef.current.top > 0 ? (
              <tr aria-hidden="true" className="infra-window-spacer">
                <td colSpan={999} style={{ height: windowSpacersRef.current.top, padding: 0, border: 'none' }} />
              </tr>
            ) : null}
            {mapMeasureRowKey(children, declaredWidthSignatureRef.current)}
            {windowSpacersRef.current.bottom > 0 ? (
              <tr aria-hidden="true" className="infra-window-spacer">
                <td colSpan={999} style={{ height: windowSpacersRef.current.bottom, padding: 0, border: 'none' }} />
              </tr>
            ) : null}
          </tbody>
        );
      },
    },
  }), []);

  /* 键盘行导航（↑↓/Home/End）：目标行在渲染窗外时先滑窗（直推 scrollTop，
     滚动监听随后滑移窗口），pendingFocus 在重渲后落焦——navAnchor 保窗口必含目标行。 */
  const rowKeys = useMemo(() => dataSource.map((row) => row.connectionId), [dataSource]);
  const pendingFocusKeyRef = useRef<string | null>(null);
  useEffect(() => {
    const key = pendingFocusKeyRef.current;
    if (key === null) return;
    const el = findRowElement(scrollHostRef.current, key);
    if (el) {
      pendingFocusKeyRef.current = null;
      el.focus({ preventScroll: true });
      el.scrollIntoView({ block: 'nearest' });
    }
  }, [windowedRecords, scrollHostRef]);
  const handleRowNavigate = useCallback((record: InfrastructureConnectionVO, navKey: RowNavKey) => {
    const current = rowKeys.indexOf(record.connectionId);
    const target = targetRowIndex(current, rowKeys.length, navKey);
    if (target === null) return;
    const targetKey = rowKeys[target];
    markNavAnchor(target);
    const rowEl = findRowElement(scrollHostRef.current, targetKey);
    if (rowEl) {
      rowEl.focus({ preventScroll: true });
      rowEl.scrollIntoView({ block: 'nearest' });
      return;
    }
    pendingFocusKeyRef.current = targetKey;
    const scroller = scrollHostRef.current
      ?.querySelector<HTMLElement>('.connection-table-region .ant-table-content');
    if (!scroller) return;
    const rowH = effectiveRowHeight || 87;
    scroller.scrollTop = Math.max(0, rowH * target - scroller.clientHeight / 2);
  }, [rowKeys, effectiveRowHeight, markNavAnchor, scrollHostRef]);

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
        <EmptyState description="没有匹配当前筛选的连接">
          <Space size={8} wrap>
            <Button icon={<ClearOutlined />} onClick={props.onResetFilters}>清除全部筛选</Button>
            {keyword ? (
              <Button type="primary" icon={<SearchOutlined />} onClick={() => props.onSearchInResourceLocator(keyword)}>
                去资源中心搜索“{keyword}”
              </Button>
            ) : null}
          </Space>
        </EmptyState>
      );
    }
    return (
      <EmptyState
        description={<Typography.Text strong>{emptyState.title}</Typography.Text>}
        hint={<Typography.Text type="secondary">{emptyState.description}</Typography.Text>}
      >
        {emptyState.canReset ? (
          <Button icon={<ClearOutlined />} onClick={props.onResetFilters}>清除全部筛选</Button>
        ) : emptyState.actions?.length ? (
          /* 2026-11-22 波14 W-A5 空态指路：文字说「刷新来源/确认来源配置」，但概览区收起时
             页面上没有任何入口落在这个动作上——空态就地补钮（actions 纯数据来自
             connectionsView.connectionEmptyState，渲染落点在此）。刷新钮的禁用原因走
             Tooltip+guard span（disabled 按钮不派发鼠标事件，DetailDrawer 验证钮同款范式）。 */
          <Space size={8} wrap>
            {emptyState.actions.includes('refresh-sources') && props.onRefreshSources ? (
              <Tooltip title={props.refreshSourcesHint || undefined} trigger={['hover', 'focus']}>
                <span
                  className="connection-quick-action-guard"
                  tabIndex={props.refreshSourcesDisabled ? 0 : -1}
                  aria-label={props.refreshSourcesDisabled
                    ? `刷新来源不可用：${props.refreshSourcesHint ?? ''}`
                    : undefined}
                >
                  <Button
                    icon={<ReloadOutlined />}
                    disabled={props.refreshSourcesDisabled}
                    onClick={props.onRefreshSources}
                  >
                    刷新来源
                  </Button>
                </span>
              </Tooltip>
            ) : null}
            {emptyState.actions.includes('open-sources') ? (
              <Button icon={<ApiOutlined />} onClick={openSourcesPageFromEmptyState}>
                去接入与规则确认来源
              </Button>
            ) : null}
          </Space>
        ) : null}
      </EmptyState>
    );
  })();

  return (
    <ConsoleTableSurface<InfrastructureConnectionVO>
      tableId="connections"
      // 2026-12-01：列宽偏好由页面 tablePrefs 托管（widthsFromColumns），引擎只补
      // 手柄/列序锚/整格拖拽/键盘与列头右键菜单——不再由列工厂各造一套。
      widthsFromColumns
      hostRendersTitle
      minColumnWidth={40}
      maxColumnWidth={1200}
      widths={{}}
      onWidthsChange={onWidthsChange}
      onWidthReset={onWidthReset}
      widthKeyOf={(key) => key}
      onHeaderContextMenu={(key, event) => {
        event.preventDefault();
        onHeaderContextMenu({ x: event.clientX, y: event.clientY, colKey: key });
      }}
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
        // R5 表内查找：游标命中行原地高亮。antd 的 index 是窗口切片内序，
        // +rowIndexBase 还原成全量可见集序——与 useTableFind 的 rows 同源
        const findState = findRowState?.(rowIndexBase + index);
        if (findState) {
          classes.push(findState === 'hit-current' ? 'find-hit-current' : 'find-hit');
        }
        return classes.join(' ');
      }}
      rowSelection={rowSelection}
      columns={columns}
      dataSource={windowedRecords}
      components={windowTbodyComponents}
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
      onRow={(record, index) => ({
        className: 'infrastructure-table-row',
        // R29 窗口化协议（2026-11-19，资源中心先例）：行挂 data-find-row=全量可见集序，
        // useTableFind 由此判定「行不在 DOM 是窗外」→ 回调区域壳滑窗补偿
        ...hitRowDataAttr(rowIndexBase + (index ?? 0)),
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
            handleRowNavigate(record, event.key);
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
