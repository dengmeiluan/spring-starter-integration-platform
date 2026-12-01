import type { ReactNode, RefObject } from 'react';
import { useCallback, useEffect, useRef } from 'react';
import { ConfigProvider } from 'antd';
import type { TableProps } from 'antd';
import { useNavigate } from 'react-router';
import type { InfrastructureConnectionVO } from '../../api/infrastructure';
import { ConnectionsTable } from './ConnectionsTable';
import { BackToTop } from '../../components/BackToTop';
import { ConsolePager } from '../../components/console/tableKit';
import LoadingTopline from '../../components/LoadingTopline';
import { TableContextMenu } from '../../components/TableContextMenu';
import { TableSearchBar } from '../../components/TableSearchBar';
import { pageToParams } from '../../hooks/useServerPagination';
import { useTableFind } from '../../hooks/useTableFind';
import { connectionHealthRowPresentation, connectionProductLabel, type ConnectionEmptyState } from './connectionsView';
// 2026-11-21 R161 B5 mcp-args 预填统一构造器：跨板块跳 MCP 接入页并预填工具+参数的
// 深链此前只有 McpAccessPage 内部一处手拼（05 审计「带参重试」），各消费点自拼迟早
// 编码口径漂移——收口为 crossModuleNav.buildMcpQueryUrl 唯一构造器（URL 形态与接收端
// consumeMcpDeepLink 的 mcp-tool/mcp-args/mcp-args-trunc 三键对齐）。features→pages 的
// crossModuleNav import 与 ConnectionCommandPalette / PlatformLinkCard 同款先例。
import { buildMcpQueryUrl, postCrossModuleNavToHost } from '../../pages/crossModuleNav';

/**
 * 连接表的**区域壳**（2026-11-13 自 4k 行页面下沉）。
 *
 * <h3>它负责什么</h3>
 * 一张表周围还有五样东西，此前和表格本体混在页面 JSX 里：
 * 结果内查找条 / 后台刷新细条 / 行右键菜单 / 列头右键菜单 / 独立分页器 + 回到顶部。
 * 这些东西的共同点是**都锚定在表区**——抽成一块之后，「表区是什么」有了一个可指的名字。
 *
 * <h3>四条随实现搬走的硬约束</h3>
 * <ol>
 *   <li>**表体高度交给 CSS flex 链，不写 `scroll.y`**：JS 量高在 iframe 嵌入形态下会把分页器
 *       挤出/遮挡（产线实测踩坑两轮）。分页器是 Table 的**兄弟节点**，flex 末尾自然占位，
 *       任何视口/iframe 高度下都可见。</li>
 *   <li>**`componentSize="small"` 只作用于 Table 子树**（含展开行）；列渲染器里 8 处显式 `size`
 *       已删。**勿把域扩到 region 容器**——那会联动筛选行的 Select/Input。</li>
 *   <li>**换页长要显式传参重载**（`changePageSize` 已回第 1 页）：`setState` 排队后 ref 尚未同步。
 *       同时写 localStorage、清 URL page 参数、`size` 非默认才写——保持 URL 干净。</li>
 *   <li>**右键菜单必须 `preventDefault`**：浏览器原生菜单盖住自定义菜单时，用户会以为「右键没反应」。</li>
 * </ol>
 */
export interface ConnectionTableRegionProps {
  /** 表区容器的 ref（页面用它做锚定滚动）。 */
  regionRef: RefObject<HTMLDivElement | null>;
  loading: boolean;
  listLoadedOnce: boolean;
  listLoadFailed: boolean;
  keepTableVisible: boolean;

  // ── 结果内查找 ──────────────────────────────────────────────────────────
  searchOpen: boolean;
  searchKw: string;
  searchActive: boolean;
  searchHitCount: number;
  searchOnlyMatches: boolean;
  searchCapped: boolean;
  hitIndex: number;
  onSearchKwChange: (value: string) => void;
  onSearchOnlyMatchesChange: (value: boolean) => void;
  onSearchPrev: () => void;
  onSearchNext: () => void;
  onSearchClose: () => void;

  // ── 右键菜单 ────────────────────────────────────────────────────────────
  rowMenu: { x: number; y: number; record: InfrastructureConnectionVO } | null;
  onRowMenuClose: () => void;
  columnMenu: { x: number; y: number; colKey: string } | null;
  onColumnMenuClose: () => void;
  columnMenuItems: (colKey: string) => Array<{ key: string; label: ReactNode; onClick?: () => void }>;
  resolveRowIdentity: (record: InfrastructureConnectionVO) => { primary: string; secondary: string };
  copySafeDetailValue: (value: string, label: string) => Promise<void>;
  onOpenFromMenu: (record: InfrastructureConnectionVO) => void;
  /* R148 连接→MCP 对称入口的旧接线 onOpenMcpQuery 已删（2026-11-22 波14 W-A5 死接线
     清理）：R161 B5 起区域壳自持 navigate + buildMcpQueryUrl 构造带 connectionId 预填
     深链（见 open-mcp 菜单项注释），页面侧无参回调两侧均无消费。 */

  // ── 表格本体 ────────────────────────────────────────────────────────────
  columns: TableProps<InfrastructureConnectionVO>['columns'];
  /** 全量可见集（筛选后当前页）——窗口切片由 ConnectionsTable 自治（W22）。 */
  dataSource: InfrastructureConnectionVO[];
  rowSelection: TableProps<InfrastructureConnectionVO>['rowSelection'];
  density: string;
  refetching: boolean;
  // 页面在「未搜索/无命中」时给的是 undefined（不是 null），两种空值都要能接
  hitCurrentRow: InfrastructureConnectionVO | null | undefined;
  sortLabel: string | null;
  emptyState: ConnectionEmptyState;
  keyword: string | null;
  selectionCount: number;
  onReload: () => void;
  onResetFilters: () => void;
  onSearchInResourceLocator: (keyword: string) => void;
  /* ── 2026-11-22 波14 W-A5 空态指路：no-snapshot 空态「刷新来源」出口（页面注入，
     undefined=无权限隐藏；disabled/hint 同 ConnectionHealthBand 口径）——经 ...table
     rest 透传，下方 ConnectionsTable 显式转发。 */
  onRefreshSources?: () => void;
  refreshSourcesDisabled?: boolean;
  refreshSourcesHint?: string | null;
  // order 的真实取值来自 antd sorter：只有三态，声明成 string 会让页面的窄类型回调接不上
  onSortChange: (columnKey: string | undefined, order: 'ascend' | 'descend' | undefined) => void;
  onOpenDetails: (record: InfrastructureConnectionVO) => void;
  onOpenDiagnostics: (record: InfrastructureConnectionVO) => void;
  onContextMenu: (event: React.MouseEvent, record: InfrastructureConnectionVO) => void;
  onCopyRowJson: (record: InfrastructureConnectionVO) => void;
  onClearSelection: () => void;
  /* 2026-12-01 统一表格引擎：列宽提交/复位 + 列头右键菜单（列管理组）。 */
  onWidthsChange: (widths: Record<string, number>) => void;
  onWidthReset: (key: string) => void;
  onHeaderContextMenu: (target: { x: number; y: number; colKey: string }) => void;

  // ── 分页器 ──────────────────────────────────────────────────────────────
  total: number;
  pageNum: number;
  pageSize: number;
  pageSizeOptions: readonly number[];
  pageSizeStorageKey: string;
  onPageSizeChange: (pageSize: number) => void;
  onPageChange: (page: number) => void;
}

export function ConnectionTableRegion(props: ConnectionTableRegionProps): ReactNode {
  const {
    regionRef,
    loading,
    listLoadedOnce,
    listLoadFailed,
    keepTableVisible,
    searchOpen,
    searchKw,
    searchActive,
    searchHitCount,
    searchOnlyMatches,
    searchCapped,
    hitIndex,
    onSearchKwChange,
    onSearchOnlyMatchesChange,
    onSearchPrev,
    onSearchNext,
    onSearchClose,
    rowMenu,
    onRowMenuClose,
    columnMenu,
    onColumnMenuClose,
    columnMenuItems,
    resolveRowIdentity,
    copySafeDetailValue,
    onOpenFromMenu,
    ...table
  } = props;
  // B5：区域壳自持 navigate（DetailDrawer / PlatformLinkCard 同款先例）——带参深链的
  // URL 在本块构造（行上下文 connectionId 在 rowMenu.record 手里），不再绕页面侧无参回调。
  const navigate = useNavigate();

  /* R5 表内查找（游标模式，es 法则 15/16 对位）：区域壳自持状态，与页面旧
     「结果内查找」（过滤模式，searchOpen 体系）互不干扰。cellText 取整行
     JSON——列文本器是页面私有闭包，区域壳拿不到；JSON 覆盖全部原始字段
     （名称/端点/命名空间/枚举码），数值/日期归一由 normalizeTableMatch 兜。 */
  const findContainerRef = useRef<HTMLElement | null>(null);
  // 滚动容器是 Table 内部的 .ant-table-content（region 自己不滚动），渲染后同步
  useEffect(() => {
    findContainerRef.current = regionRef.current?.querySelector<HTMLElement>('.ant-table-content') ?? null;
  });
  const findCellText = useCallback(
    /*
     * R32（2026-11-19）：整行 JSON 之上追加「人话标签」语料——健康判定的人话
     * （connectionHealthRowPresentation().text，如"已降级"）与产品标签
     * （connectionProductLabel，如 MYSQL→MySQL 集群）。此前搜「降级」命中不了
     * DEGRADED 行（JSON 里只有枚举码），中文排障词整列漏检。
     * 与资源中心的页面列文本器同思路，落点在区域壳（同 feature 可 import）。
     */
    (row: InfrastructureConnectionVO) => `${JSON.stringify(row)} `
      + `${connectionHealthRowPresentation(row).text ?? ''} `
      + `${connectionProductLabel(row.productType) ?? ''} `
      + `${row.healthReasonText ?? ''}`,
    [],
  );
  const tableFind = useTableFind<InfrastructureConnectionVO>({
    // rows=全量可见集（W22 后 dataSource 不再预切片）：命中计数覆盖整页所见集，
    // 窗外行也能命中；行是否在 DOM 由 R29 协议（data-find-row）判定
    rows: table.dataSource,
    rowKey: (row) => row.connectionId,
    cellText: findCellText,
    containerRef: findContainerRef,
    enabled: table.dataSource.length > 0,
    // R29 窗外补偿（资源中心先例同款）：命中行不在 DOM（窗口化窗外）时直推
    // scrollTop，滚动监听随后滑窗渲染出该行——落点按 clientHeight/2 预居中。
    // 行高现场量首行实高（导航频率低，一次同步读可接受），失败兜底名义值 87。
    onCursorOutOfView: (rowIndex) => {
      const scroller = findContainerRef.current;
      if (!scroller) return;
      const rowH = scroller.querySelector<HTMLElement>('tr.ant-table-row')?.offsetHeight || 87;
      scroller.scrollTop = Math.max(0, rowH * rowIndex - scroller.clientHeight / 2);
    },
  });
  // 查找条（全内联样式，样式预算零开销）：input + N/M 计数 + ↑↓ + ✕，Enter/Shift+Enter 游标
  const findBar = tableFind.findOpen ? (
    <div
      style={{ display: 'inline-flex', alignItems: 'center', gap: 2 }}
      onKeyDown={(event) => event.stopPropagation()}
    >
      <input
        ref={tableFind.findInputRef}
        value={tableFind.findQuery}
        placeholder="表内查找…"
        aria-label="表内查找"
        onChange={(event) => tableFind.setFindQuery(event.target.value)}
        onKeyDown={(event) => {
          if (event.key === 'Enter') {
            event.preventDefault();
            if (event.shiftKey) tableFind.prev();
            else tableFind.next();
          }
          if (event.key === 'Escape') {
            event.preventDefault();
            tableFind.close();
          }
        }}
        style={{
          width: 140, fontSize: 12, padding: '1px 6px', borderRadius: 4,
          border: '1px solid var(--qh-border)', outline: 'none',
        }}
      />
      <span style={{ fontSize: 11, whiteSpace: 'nowrap', minWidth: 44, textAlign: 'center' }}>
        {tableFind.hitIndex}/{tableFind.hitCount}
      </span>
      {([
        ['上一个命中', '↑', tableFind.prev],
        ['下一个命中', '↓', tableFind.next],
        ['关闭查找', '✕', tableFind.close],
      ] as const).map(([label, glyph, onClick]) => (
        <button
          key={label}
          type="button"
          aria-label={label}
          onClick={onClick}
          style={{
            border: 'none', background: 'transparent', cursor: 'pointer',
            fontSize: 12, lineHeight: '20px', padding: '0 4px', borderRadius: 4,
          }}
        >
          {glyph}
        </button>
      ))}
    </div>
  ) : null;


  return (
    <div
      className={`connection-table-region${!loading && table.dataSource.length === 0 && !listLoadFailed ? ' is-empty' : ''}`}
      ref={regionRef}
    >
      {/* 2.0.31 实时交互：后台刷新在途细条（首载有骨架屏不参与） */}
      {/* 二百四十四批：导出/自动刷新两 Dropdown 迁入列表控制行（ConnectionListControls）——
          此前挂在表格区 flex 纵向容器里被拉伸成两行整宽按钮（用户截图痛斥） */}
      {/* 二百三十八批 I3/I4：结果内查找条 + 行右键菜单 */}
      {searchOpen ? (
        <TableSearchBar
          value={searchKw}
          onChange={onSearchKwChange}
          count={searchActive ? searchHitCount : 0}
          onlyMatches={searchOnlyMatches}
          onOnlyMatchesChange={onSearchOnlyMatchesChange}
          capped={searchCapped}
          current={hitIndex}
          onPrev={onSearchPrev}
          onNext={onSearchNext}
          onClose={onSearchClose}
        />
      ) : null}
      <LoadingTopline active={loading && listLoadedOnce && !keepTableVisible} />
      {rowMenu ? (
        <TableContextMenu
          x={rowMenu.x}
          y={rowMenu.y}
          onClose={onRowMenuClose}
          items={[
            // 二百四十四批·修复：复制走 manualCopy 兜底通道（产线 HTTP 嵌 iframe
            // 下 navigator.clipboard 不存在，裸 ?.writeText 是静默无操作）；
            // onContextMenu 同批补挂——此前菜单渲染了却无触发面（死接线）
            {
              key: 'copy-name',
              label: '复制连接名',
              onClick: () => {
                const identity = resolveRowIdentity(rowMenu.record);
                void copySafeDetailValue(String(identity.primary ?? ''), '连接名');
              },
            },
            {
              key: 'copy-json',
              label: '复制行 JSON',
              onClick: () => void copySafeDetailValue(JSON.stringify(rowMenu.record, null, 2), '行 JSON'),
            },
            { key: 'open-detail', label: '打开详情', onClick: () => onOpenFromMenu(rowMenu.record) },
            /*
             * R148 连接→MCP 对称入口；2026-11-21 R161 B5 升级为「带 connectionId 预填」
             * 的接线示范：buildMcpQueryUrl('infra_connections', { connectionId }) 产出
             * `/mcp?mcp-tool=infra_connections&mcp-args=<enc json>`——接收端 McpAccessPage
             * 的 consumeMcpDeepLink 预选工具 + 把 args 落进 02 重放框（get 动作按
             * connectionId 单查，参数名与 McpToolRegistry 注册的 schema 一致）。跳转走
             * postMessage 双轨（MCP_ACCESS_PATH 在 postCrossModuleNavToHost 白名单内，
             * IAB 嵌入下 iframe shim 跳转 query 会丢）+ shim navigate 兜底。
             * ConfigCenterPage / ResourceLocatorPage 两处消费点的接线归后续工蚁
             * （构造器本波已就位，届时各一行 buildMcpQueryUrl 调用即可）。
             * title 挂在 label 的 span 上——TableCellMenuItem 无 title 位，label 本就是 ReactNode。
             */
            {
              key: 'open-mcp',
              label: <span title="在 MCP 接入页打开 infra_connections 工具，并预填该连接的 connectionId">用 MCP 查询</span>,
              onClick: () => {
                const url = buildMcpQueryUrl('infra_connections', {
                  connectionId: rowMenu.record.connectionId,
                });
                postCrossModuleNavToHost(url);
                navigate(url);
              },
            },
          ]}
        />
      ) : null}
      {/* 二百四十四批（E 批）：列头右键菜单（列管理组：复制列名/隐藏/置首/移位/冻结） */}
      {columnMenu ? (
        <TableContextMenu
          x={columnMenu.x}
          y={columnMenu.y}
          onClose={onColumnMenuClose}
          items={columnMenuItems(columnMenu.colKey)}
        />
      ) : null}
      {/* 1.0.18：删 scroll.y——JS 量高在 iframe 嵌入形态下会把分页器挤出/遮挡（产线实测踩坑两轮）；
          表体高度交给 CSS flex 链（.connection-table-region flex column + 表体 flex:1）；
          分页器已独立于 Table（flex 末尾自然占位），任何视口/iframe 高度下都可见。
          W3：横向滚动宽由可见列注册表推导（scrollXOf），不再硬编码。 */}
      {/* 2.0.53：表格区 small 域——componentSize 作用于 Table 子树（含展开行），
          列渲染器 8 处显式 size 已删；分页器是 Table 兄弟节点不受影响。
          注意边界：勿把域扩到 region 容器（会联动筛选行 Select/Input）。 */}
      <ConfigProvider componentSize="small">
        <ConnectionsTable
          columns={table.columns}
          dataSource={table.dataSource}
          rowSelection={table.rowSelection}
          density={table.density}
          scrollHostRef={regionRef}
          refetching={table.refetching}
          hitCurrentRow={table.hitCurrentRow}
          sortLabel={table.sortLabel}
          headerExtra={findBar}
          findRowState={tableFind.rowState}
          listLoadedOnce={listLoadedOnce}
          listLoadFailed={listLoadFailed}
          loading={loading}
          emptyState={table.emptyState}
          keyword={table.keyword}
          onReload={table.onReload}
          onResetFilters={table.onResetFilters}
          onSearchInResourceLocator={table.onSearchInResourceLocator}
          onRefreshSources={table.onRefreshSources}
          refreshSourcesDisabled={table.refreshSourcesDisabled}
          refreshSourcesHint={table.refreshSourcesHint}
          onSortChange={table.onSortChange}
          onOpenDetails={table.onOpenDetails}
          onOpenDiagnostics={table.onOpenDiagnostics}
          onContextMenu={table.onContextMenu}
          onCopyRowJson={table.onCopyRowJson}
          onClearSelection={table.onClearSelection}
          selectionCount={table.selectionCount}
          onWidthsChange={props.onWidthsChange}
          onWidthReset={props.onWidthReset}
          onHeaderContextMenu={props.onHeaderContextMenu}
        />
      </ConfigProvider>
      {/* 2.0.19 交互：表体深滚超一屏时右下角出现"回到顶部"（表体内滚架构，锚定表区） */}
      <BackToTop resolveScrollContainer={() => document.querySelector(
        '.connection-table-region .ant-table-content',
      )} />

      {/* W3（Task 10 根因的架构级规避）：独立分页器——不再作为 Table 内嵌属性，
          翻页/换页长只改 page 参数不动筛选；页码写回 URL 由 goPage 承担。 */}
      {/* 2026-11-26：分页条改用共享 ConsolePager（与资源/审计同一组件）——
          行为（页长记忆、URL 同步、快速跳页）原样保留，只是结构与视觉归一。 */}
      <ConsolePager
        className="connection-table-pager"
        total={table.total}
        page={table.pageNum}
        pageSize={table.pageSize}
        pageSizeOptions={table.pageSizeOptions as unknown as number[]}
        summary={
          <>
            共 {table.total.toLocaleString()} 条
            {table.total > 0
              ? ` · 第 ${table.pageNum}/${Math.max(1, Math.ceil(table.total / table.pageSize))} 页 · 每页 ${table.pageSize.toLocaleString()} 条`
              : ''}
          </>
        }
        onChange={(page, nextPageSize) => {
          if (nextPageSize !== table.pageSize) {
            // 换页长：changePageSize 已回第 1 页，显式传参重载（setState 排队后 ref 未同步）。
            table.onPageSizeChange(nextPageSize);
            window.localStorage.setItem(table.pageSizeStorageKey, String(nextPageSize));
            // URL 同步：回第 1 页清 page 参数，size 非默认才写（保持 URL 干净）
            const params = new URLSearchParams(window.location.search);
            pageToParams(params, 1);
            const search = withPageSizeParam(params.toString(), nextPageSize);
            window.history.replaceState(
              null,
              '',
              search ? `${window.location.pathname}?${search}` : window.location.pathname,
            );
            return;
          }
          table.onPageChange(page);
        }}
      />
    </div>
  );
}

/** 与页面同名实现保持一致：size 等于默认值时不写进 URL。 */
// R51a：_size 本版未消费（此简化实现暂不把页长写回 URL），保留是为与页面同名
/*
 * R54（2026-11-19，债清战役记档 bug 裁决）：此前是空转实现——注释承诺「补齐写回
 * 逻辑时直接可用」但从未补，换页长后 URL 不带 size，刷新/分享回落默认页长。
 * 对齐页面版语义补齐：非默认页长写 size 进 search,默认值不写(保持 URL 干净)。
 */
function withPageSizeParam(search: string, size: number): string {
  if (size === 20) {
    // 与页面版 CONNECTION_DEFAULT_PAGE_SIZE 同值;模块级导入页面常量会造成
    // pages→features 反向耦合,字面量+注释锚定(改默认页长时两处同步)。
    return search;
  }
  const params = new URLSearchParams(search);
  params.set('size', String(size));
  return params.toString();
}

/** 分页跳转（页面注入）：把「换页长之后重载」留在页面，区域壳只管交互。 */
export type ConnectionTablePagerHandlers = Pick<
  ConnectionTableRegionProps,
  'onPageChange' | 'onPageSizeChange' | 'pageSizeStorageKey'
>;

