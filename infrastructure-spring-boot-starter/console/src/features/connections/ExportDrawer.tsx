import { useCallback, useEffect, useMemo, useState } from 'react';
import { ConsolePager } from '../../components/console/tableKit';
import EmptyState from '../../components/EmptyState';
import { Alert, Button, Drawer, Space, Table, Typography, Skeleton } from 'antd';
import { DrawerFooter } from '../../components/DrawerFooter';
import { useResizableDrawer } from '../../hooks/useResizableDrawer';
// R159-C2：明细表列宽拖拽+记忆（useColumnWidths，资源中心 def 表同范式）
import { useColumnWidths } from '../../hooks/useColumnWidths';
import { createHeaderResizeCell } from '../../components/table/HeaderResizeCell';
import { beginTableColumnResize } from '../../utils/tableColumnResize';
import { yieldedRowWidths, yieldedPanelWidths } from '../../utils/panelColumnYield';
import { widthOf } from '../tablePrefs';
import { PANEL_COL_MAX_WIDTH, PANEL_COL_MIN_WIDTH } from '../resource-locator/panelTableView.ts';
import {
  connectionEnvironmentLabel,
  connectionProviderLabel,
  connectionReasonText,
  connectionGenericReasonText,
} from './connectionCapabilities.ts';
import { previewConnectionTemplate } from '../../api/infrastructure';
import type { InfrastructureExportPreflightCategory, InfrastructureExportPreflightVO, InfrastructureTemplateKey, InfrastructureExportTemplatePreviewVO } from '../../api/infrastructure';
import { jsonHighlightTokens } from '../resource-locator/resourceLocatorView.ts';
import { connectionTemplateLabel } from './connectionTemplateView.ts';
import { connectionProductLabel } from './connectionsView.ts';
import { connectionSourceCoordinate } from './connectionsView.ts';
import { localDebugProviderStrategyDescription } from './connectionLocalDebugPlan.ts';
import SemanticTag from '../../components/SemanticTag';
// 2026-11-22 波14 W-A5：DDL 预览 420px 固定高的「展开」偏好 hook
import { useExpandedPreference } from './expandedPreference.ts';
import { DrawerResizeHandle } from '../../components/DrawerResizeHandle';

/**
 * Plan2-E1：导出预检抽屉（自 1040px 巨弹窗降级而来的右侧抽屉），自 ConnectionsPage
 * 拆出的自包含区块。派生聚合（summary/reasons/providerBreakdown 等）由宿主页
 * useMemo 传入；transition 类型标注待后续收紧。
 */
/* eslint-disable @typescript-eslint/no-explicit-any */
export interface ExportDrawerProps {
  preflightOpen: boolean;
  setPreflightOpen: (open: boolean) => void;
  preflight: InfrastructureExportPreflightVO | null;
  setPreflight: (preflight: InfrastructureExportPreflightVO | null) => void;
  /** 预检往返失败——抽屉内就地呈现（toast 转瞬即逝，骨架不能替失败撒谎） */
  preflightError?: boolean;
  /** 失败重试入口：不关抽屉原地重跑 */
  runPreflight?: () => void;
  exporting: boolean;
  /** 2026-11-23 v3.4：导出进行中可取消（不再只能干等）。 */
  cancelExport: () => void;
  /** 2026-09-02：预览用所选模板键（首键；空=不提供预览入口） */
  selectedTemplateKey?: InfrastructureTemplateKey | null;
  includeCredentials: boolean;
  snapshotExpired: boolean;
  confirmAndExport: () => void;
  preflightSummary?: any;
  preflightReasons?: any[] | null;
  preflightProviderBreakdown: any;
  preflightProviderExclusionGuidance?: string | null;
  selectedTemplateTargets?: any[] | null;
  PREFLIGHT_CATEGORIES: string[];
  PREFLIGHT_CATEGORY_LABELS: Record<string, string>;
}

/* R159-C2：预检明细表 7 列默认宽注册表（widthOf 键 = onHeaderCell 拖拽键）。
 * 此前 7 列全固定宽（合计 908=scroll.x），「连接」列长名被 268px 截到两行 tooltip
 * 也只能看一半——列宽交用户拖（热区 th[data-panel-resizable]，detail-drawer.css
 * 全局伪元素手柄），记忆键独立于抽屉宽度。 */
const PREFLIGHT_ITEM_COLUMN_BASE: Record<string, number> = {
  'pre|connection': 268,
  'pre|provider': 160,
  'pre|product': 130,
  'pre|refs': 110,
  'pre|compat': 150,
  'pre|preview': 90,
  'pre|category': 180,
};

export function ExportDrawer(props: ExportDrawerProps) {
  const {
    preflightOpen, setPreflightOpen, preflight, setPreflight, preflightError, runPreflight, exporting, cancelExport,
    includeCredentials, snapshotExpired,
    confirmAndExport, preflightSummary, preflightReasons, preflightProviderBreakdown,
    preflightProviderExclusionGuidance, selectedTemplateTargets,
    PREFLIGHT_CATEGORIES, PREFLIGHT_CATEGORY_LABELS,
  } = props;
  // 2026-09-02「先看后拿」：行内预览所选模板的渲染产物（safeFields 渲染，无凭据）
  const [previewState, setPreviewState] = useState<{
    open: boolean;
    loading: boolean;
    result: InfrastructureExportTemplatePreviewVO | null;
  }>({ open: false, loading: false, result: null });
  // 2026-09-03 行级 loading：点中的「预览」钮转圈，其余行不受影响
  const [previewLoadingId, setPreviewLoadingId] = useState<string | null>(null);
  // 2026-11-20 W3：抽屉宽度拖拽+记忆（连接详情抽屉同款三行接线；键为 Lead 预登记）
  const { drawerWidth, startDrawerResize, resetDrawerWidth } = useResizableDrawer('infra.connections.exportDrawer.width.v1');
  // R159-C2：明细表列宽拖拽+记忆（与资源中心 def 表同一 hook/热区范式，独立命名空间）。
  // widthOf 白拿 40..1200 合法值钳制；scroll.x 随记忆联动（拖宽后横向滚动范围同步）。
  const {
    colWidths: preColWidths,
    resetColumnWidth: resetPreColWidth,
    setColumnWidths: setPreColumnWidths,
  } = useColumnWidths('infra.connections.exportPreflightColWidths.v1');
  /* 2026-11-22 波14 W-A5：模板内容预览（.infra-ddl-text）max-height 420 内滚的展开
   * 出口。键裁决——**独立键** infra.conn.ddlExpanded.v1，不与验证历史的
   * infra.conn.verificationHistoryExpanded.v1 共用：两处在不同抽屉（导出预检 vs
   * 详情·诊断 tab），诉求互不相关（想常开 DDL 预览的人不该被迫也常开历史内滚），
   * 同 2026-11-22 资源分布抽屉三列表「各自记键」判例。 */
  const { expanded: ddlExpanded, toggle: toggleDdlExpanded } =
    useExpandedPreference('infra.conn.ddlExpanded.v1');
  /* 2026-11-27 分页统一：预检明细表原 ad-hoc antd Pagination（每页 8）→ ConsolePager（同全站语言）。 */
  const [prePage, setPrePage] = useState(1);
  const [prePageSize, setPrePageSize] = useState(8);
  const preItems = useMemo(() => preflight?.items ?? [], [preflight]);
  const pagedPreItems = useMemo(
    () => preItems.slice((prePage - 1) * prePageSize, prePage * prePageSize),
    [preItems, prePage, prePageSize],
  );
  const preColWidth = useCallback(
    (key: keyof typeof PREFLIGHT_ITEM_COLUMN_BASE) =>
      widthOf({ key, width: PREFLIGHT_ITEM_COLUMN_BASE[key] }, preColWidths),
    [preColWidths],
  );
  /* R168 键盘可达性补齐：拖拽热区此前纯鼠标（onMouseDown）——照 PlatformLinksPage
   * 分组手柄范式给 th 挂 ←/→ ±8、Shift ±24、Home 复位（与双击同语义）；钳制与
   * 鼠标拖拽同界（PANEL_COL_MIN/MAX_WIDTH 60..800，nudgeColumnWidth 内收敛）。 */
  /* 2026-11-27 收编：th 只带列序锚（data-resizable），可见手柄/键盘/ARIA 走统一组件；
   * 拖拽与 ←/→ 均按表头行实测列序做「右侧让位」（不再是只改本列）。 */
  const preResizeProps = (key: keyof typeof PREFLIGHT_ITEM_COLUMN_BASE) => ({
    'data-panel-resizable': key,
    'data-resizable': key,
  } as unknown as React.TdHTMLAttributes<HTMLTableCellElement>);
  const preResizeCell = useMemo(() => createHeaderResizeCell({
    min: PANEL_COL_MIN_WIDTH,
    max: PANEL_COL_MAX_WIDTH,
    widthOf: (key) => preColWidth(key as keyof typeof PREFLIGHT_ITEM_COLUMN_BASE),
    onDragStart: (key, event) => beginTableColumnResize({
      event,
      key,
      baseWidth: preColWidth(key as keyof typeof PREFLIGHT_ITEM_COLUMN_BASE),
      minWidth: PANEL_COL_MIN_WIDTH,
      maxWidth: PANEL_COL_MAX_WIDTH,
      onCommit: (widths) => setPreColumnWidths(widths),
    }),
    onReset: (key) => resetPreColWidth(key),
    onKeyDown: (key, event) => {
      const cell = (event.currentTarget as HTMLElement).closest('th');
      if (event.key === 'Home') {
        event.preventDefault();
        resetPreColWidth(key);
        return;
      }
      if (event.key !== 'ArrowLeft' && event.key !== 'ArrowRight') {
        return;
      }
      event.preventDefault();
      const base = cell
        ? Math.round(cell.getBoundingClientRect().width)
        : preColWidth(key as keyof typeof PREFLIGHT_ITEM_COLUMN_BASE);
      const step = event.shiftKey ? 24 : 8;
      const { next, changed } = yieldedRowWidths({
        row: cell?.parentElement ?? null,
        key,
        px: base + (event.key === 'ArrowRight' ? step : -step),
        min: PANEL_COL_MIN_WIDTH,
        max: PANEL_COL_MAX_WIDTH,
      });
      if (changed) {
        setPreColumnWidths(next);
      }
    },
  }), [preColWidth, resetPreColWidth, setPreColumnWidths]);
  void yieldedPanelWidths;
  const preScrollX = Object.entries(PREFLIGHT_ITEM_COLUMN_BASE)
    .reduce((sum, [key, base]) => sum + widthOf({ key, width: base }, preColWidths), 0);
  const previewTemplateKey = selectedTemplateTargets?.[0]?.key ?? null;
  useEffect(() => {
    setPrePage(1);
  }, [preflight]);
  const runItemPreview = async (connectionId: string) => {
    if (!previewTemplateKey || !preflight) {
      return;
    }
    setPreviewState({ open: true, loading: true, result: null });
    try {
      const result = await previewConnectionTemplate(
        connectionId, preflight.snapshotVersion, previewTemplateKey);
      setPreviewState({ open: true, loading: false, result });
    } catch {
      setPreviewState({
        open: true, loading: false,
        result: { renderable: false, blockReason: 'PREVIEW_REQUEST_FAILED', filename: null, content: null, truncated: false },
      });
    } finally {
      setPreviewLoadingId(null);
    }
  };
  return (
    <>
  {/* 2.0.36 交互产品化：预检从 1040px 巨弹窗改为右侧抽屉——点遮罩/ESC 即关，
      弹窗遮挡全表且关闭路径单一的"关闭很麻烦"根治（用户指令：不要弹窗）。
      2.0.53：宽度钳制 100vw——窄视口/iframe 下固定 1040px 溢出出横向滚动。
      2026-11-20 W3：宽度可拖（左缘手柄，双击复位），记忆 infra.connections.exportDrawer.width.v1。 */}
  <Drawer
      rootClassName="infra-console-layer"
    width={drawerWidth ?? 'min(1040px, 100vw)'}
    title="本地调试方案 · 导出预检"
    open={preflightOpen}
    footer={(
      <DrawerFooter>
        <Button onClick={() => { setPreflightOpen(false); setPreflight(null); }} disabled={exporting}>
          返回调整
        </Button>
        {exporting ? (
          // 进行中：主位换成「取消导出」——用户必须能看见进度并可停下，
          // 而不是对着一个转圈按钮无从下手（v3.4）。
          <Button danger onClick={cancelExport}>
            取消导出
          </Button>
        ) : (
        <Button
          type="primary"
          disabled={!preflight
            || snapshotExpired
            || preflight.status !== 'READY'
            || preflightSummary.downloadable === 0
            || preflightSummary.snapshotChanged}
          onClick={() => void confirmAndExport()}

        >
          {preflight?.productionConfirmationRequired ? '进入生产只读确认' : '生成调试包'}
        </Button>
        )}
      </DrawerFooter>
    )}
    onClose={() => {
      if (!exporting) {
        setPreflightOpen(false);
        setPreflight(null);
      }
    }}
  >
    <DrawerResizeHandle onMouseDown={startDrawerResize} onDoubleClick={resetDrawerWidth} />
    {preflight ? (
      <div className="connection-preflight">
        <Alert
          type={preflight.status === 'READY' ? 'info' : 'warning'}
          showIcon
          title={preflight.status === 'READY'
            ? `可生成 ${preflightSummary.downloadable.toLocaleString()} 条，受限 ${preflightSummary.blocked.toLocaleString()} 条`
            : '连接快照已再次变化，本次预检不可用于导出，请重新预检'}
          description={preflight.productionConfirmationRequired
            ? '包含生产只读记录，导出前还会校验一次权限、快照、格式和只读策略。'
            : localDebugProviderStrategyDescription(
              preflight.providerSelectionMode,
              preflight.preferredProvider
                ? connectionProviderLabel(preflight.preferredProvider)
                : undefined,
            )}
        />
        <div className="connection-preflight-template">
          <Typography.Text type="secondary">目标工具与模板</Typography.Text>
          <Space size={[4, 4]} wrap>
            {(selectedTemplateTargets || []).map((target) => (
              // R159：裸 antd Tag 收编语义族——与下一行凭据档 SemanticTag 同语言，
              // 走自研不透明底（antd 预设色底对比度不达标，见 SemanticTag 组件注释）
              <SemanticTag key={target.id} tone="neutral">{connectionTemplateLabel(target.key)}</SemanticTag>
            ))}
          </Space>
          <SemanticTag tone="neutral">{includeCredentials ? '权限范围内凭据' : '安全元数据与环境变量引用'}</SemanticTag>
        </div>
        <div className="connection-preflight-dedup" aria-label="去重预览">
          <div>
            <Typography.Text type="secondary">配置引用</Typography.Text>
            <strong>{preflight.inputReferenceCount}</strong>
          </div>
          <div>
            <Typography.Text type="secondary">Provider 候选</Typography.Text>
            <strong>{preflight.candidateReferenceCount}</strong>
          </div>
          <div>
            <Typography.Text type="secondary">唯一连接</Typography.Text>
            <strong>{preflight.uniqueConnectionCount}</strong>
          </div>
          <div>
            <Typography.Text type="secondary">重复引用</Typography.Text>
            <strong>{preflight.duplicateReferenceCount}</strong>
          </div>
          <div>
            <Typography.Text type="secondary">Provider 排除</Typography.Text>
            <strong>{preflight.providerExcludedReferenceCount}</strong>
          </div>
          <div>
            <Typography.Text type="secondary">目标 Provider 连接</Typography.Text>
            <strong>{preflight.preferredProviderConnectionCount}</strong>
          </div>
          <div>
            <Typography.Text type="secondary">其他 Provider 回退</Typography.Text>
            <strong>{preflight.fallbackProviderConnectionCount}</strong>
          </div>
        </div>
        {preflightProviderExclusionGuidance ? (
          <Alert
            className="connection-provider-exclusion-guidance"
            type="warning"
            showIcon
            title={`Provider 策略已排除 ${preflight.providerExcludedReferenceCount} 条配置引用`}
            description={preflightProviderExclusionGuidance}
          />
        ) : null}
        <div className="connection-provider-breakdown" aria-label="Provider 分布">
          <Typography.Text type="secondary">去重后 Provider 分布</Typography.Text>
          <Space size={[4, 4]} wrap>
            {preflightProviderBreakdown.map((item: any) => (
              // R159：裸 antd Tag 收编 SemanticTag 语义族；「唯一 N / 来源引用 N」的
              // 计数是数值读法——tabular-nums 内联档（资源分布抽屉同判例），两位数
              // 变三位数时不再整串抖动
              <SemanticTag key={item.providerType} tone="neutral">
                {connectionProviderLabel(item.providerType)}
                {' · 唯一 '}
                <span style={{ fontVariantNumeric: 'tabular-nums' }}>{item.uniqueConnections}</span>
                {' / 来源引用 '}
                <span style={{ fontVariantNumeric: 'tabular-nums' }}>{item.sourceReferences}</span>
              </SemanticTag>
            ))}
          </Space>
        </div>
        <div className="connection-preflight-counts">
          {PREFLIGHT_CATEGORIES.map((category) => (
            <div key={category}>
              <Typography.Text type="secondary">
                {PREFLIGHT_CATEGORY_LABELS[category]}
              </Typography.Text>
              <strong>{(preflight.counts as Record<string, number>)[category] || 0}</strong>
            </div>
          ))}
        </div>
        <section className="connection-preflight-items" aria-label="唯一连接明细">
          <div className="infra-detail-section-heading">
            <Typography.Text strong>唯一连接明细</Typography.Text>
            <Typography.Text type="secondary">
              每行只代表一个最终连接；来源引用显示它被多少个 Nacos 配置复用
            </Typography.Text>
          </div>
          <Table
            size="small"
            rowKey="connectionId"
            components={{ header: { cell: preResizeCell } }}
            dataSource={pagedPreItems}
            scroll={{ x: preScrollX, y: 240 }}
            pagination={false}
            locale={{ emptyText: <EmptyState compact description="暂无数据" /> }}
            columns={[
              {
                title: '连接',
                dataIndex: 'displayName',
                width: preColWidth('pre|connection'),
                onHeaderCell: () => preResizeProps('pre|connection'),
                render: (value: string | null, item) => {
                  // 这张表没有 Data ID / Namespace 列，又是确认导出凭据的最后一道关口：
                  // 只写“配置名 + 环境”会把同一环境下不同实例的同名配置渲染成一模一样的几行。
                  const source = [
                    connectionEnvironmentLabel(item.environment),
                    connectionSourceCoordinate(item),
                  ].filter(Boolean).join(' · ');
                  return (
                    <div className="connection-compact-cell">
                      <Typography.Text strong ellipsis={{ tooltip: value || item.connectionId }}>
                        {value || item.connectionId}
                      </Typography.Text>
                      <Typography.Text type="secondary" ellipsis={{ tooltip: source }}>
                        {source}
                      </Typography.Text>
                    </div>
                  );
                },
              },
              {
                title: 'Provider',
                dataIndex: 'providerType',
                width: preColWidth('pre|provider'),
                onHeaderCell: () => preResizeProps('pre|provider'),
                render: (value: string | null) => connectionProviderLabel(value),
              },
              {
                title: '产品',
                dataIndex: 'productType',
                width: preColWidth('pre|product'),
                onHeaderCell: () => preResizeProps('pre|product'),
                render: (value: string | null) => connectionProductLabel(value || ''),
              },
              {
                title: '来源引用',
                dataIndex: 'sourceReferenceCount',
                width: preColWidth('pre|refs'),
                onHeaderCell: () => preResizeProps('pre|refs'),
                render: (value: number) => <SemanticTag tone={value > 1 ? 'info' : 'neutral'}>{value}</SemanticTag>,
              },
              {
                title: '适配工具',
                key: 'templateCompatibility',
                width: preColWidth('pre|compat'),
                onHeaderCell: () => preResizeProps('pre|compat'),
                render: (_, item) => (
                  <Typography.Text>
                    {item.compatibleTemplateCount.toLocaleString()} 可用
                    {item.skippedTemplateCount ? ` · ${item.skippedTemplateCount} 跳过` : ''}
                  </Typography.Text>
                ),
              },
              {
                title: '内容',
                key: 'templatePreview',
                width: preColWidth('pre|preview'),
                onHeaderCell: () => preResizeProps('pre|preview'),
                render: (_, item) => (
                  <Button
                    size="small"
                    loading={previewLoadingId === item.connectionId}
                    disabled={!previewTemplateKey || (item.category !== 'EXPORTABLE' && item.category !== 'METADATA_ONLY')}
                    onClick={() => void runItemPreview(item.connectionId)}
                  >
                    预览
                  </Button>
                ),
              },
              {
                title: '预检结果',
                dataIndex: 'category',
                width: preColWidth('pre|category'),
                onHeaderCell: () => preResizeProps('pre|category'),
                render: (value: InfrastructureExportPreflightCategory) => (
                  <SemanticTag tone="neutral">{PREFLIGHT_CATEGORY_LABELS[value]}</SemanticTag>
                ),
              },
            ]}
          />
          {preItems.length > 8 ? (
            <ConsolePager
              size="small"
              total={preItems.length}
              page={prePage}
              pageSize={prePageSize}
              onChange={(nextPage, nextSize) => {
                setPrePage(nextPage);
                setPrePageSize(nextSize);
              }}
            />
          ) : null}
        </section>
        {previewState.open && (
          <section className="connection-preflight-reasons" aria-label="模板内容预览">
            <Typography.Text strong>
              模板内容预览{previewState.loading ? '（加载中…）' : previewState.result?.renderable ? '' : '（当前不可预览）'}
            </Typography.Text>
            {previewState.result?.renderable ? (
              <>
                <pre className={`infra-ddl-text${ddlExpanded ? ' is-expanded' : ''}`}>
                  {jsonHighlightTokens(previewState.result.content || '').map((token, index) => (
                    <span key={index} className={`infra-ddl-token-${token.kind}`}>{token.text}</span>
                  ))}
                </pre>
                {/* 420px 写死高度的展开出口（同页验证历史 max-height 280 同款双限：条数
                    已全量在手、纯排版裁切必须给出口）。is-expanded 是连接域私有修饰类，
                    其它 .infra-ddl-text 消费点（平台链接/资源页 DDL 卡片）不受影响。
                    波15 W-B4：出口钮换范式 B（ResourceDistributionDrawers 矩阵行基准，
                    antd Button text/small + 双向 title）——mcp-link-button 是 MCP 页主色
                    的跨域借用，退役；「（内滚预览）」括注进 title，文案归一
                    「展开全文（不限高）/ 收起」。 */}
                <Button
                  type="text"
                  size="small"
                  aria-expanded={ddlExpanded}
                  title={ddlExpanded ? '收起，恢复 420px 内滚预览' : '展开全文，高度不限（随抽屉整体滚动）'}
                  onClick={toggleDdlExpanded}
                >
                  {ddlExpanded ? '收起' : '展开全文（不限高）'}
                </Button>
              </>
            ) : previewState.result ? (
              <Typography.Text type="secondary">
                不可预览：{previewState.result.blockReason === 'PREVIEW_REQUEST_FAILED' || previewState.result.blockReason === 'REQUEST_FAILED'
                  ? '预览请求失败，可点「预览」重试'
                  : previewState.result.blockReason}
              </Typography.Text>
            ) : null}
          </section>
        )}
        {(preflightReasons || []).length ? (
          <section className="connection-preflight-reasons" aria-label="受限原因">
            <Typography.Text strong>受限原因</Typography.Text>
            <div>
              {(preflightReasons || []).map((reason) => (
                <div
                  className="connection-preflight-reason"
                  key={`${reason.category}:${reason.reasonCode}`}
                >
                  <SemanticTag tone="neutral">{PREFLIGHT_CATEGORY_LABELS[reason.category]}</SemanticTag>
                  <div>
                    <Typography.Text strong>
                      {reason.reasonText || connectionReasonText(reason.reasonCode) || connectionGenericReasonText}
                    </Typography.Text>
                    <Typography.Text type="secondary">
                      环境：{reason.environments.length
                        ? reason.environments.map(connectionEnvironmentLabel).join('、')
                        : '未标注'}
                      {' · '}
                      产品：{reason.productTypes.length
                        ? reason.productTypes.map(connectionProductLabel).join('、')
                        : '未标注'}
                    </Typography.Text>
                  </div>
                  <strong>{reason.count.toLocaleString()}</strong>
                </div>
              ))}
            </div>
          </section>
        ) : null}
        {preflight.productionConfirmationRequired ? (
          <Alert
            type="warning"
            showIcon
            title={`生产只读 ${preflightSummary.productionConfirmationCount} 条待二次确认`}
            description="确认令牌短时有效且仅可使用一次；不会导出生产写权限或权限未知账号。"
          />
        ) : null}
        <Typography.Text code copyable>
          审计回执：{preflight.auditReceiptId}
        </Typography.Text>
      </div>
    ) : preflightError ? (
      <Alert
        type="error"
        showIcon
        title="预检生成失败"
        description="实时通道往返失败（超时或连接断开）——不是选择有问题。可原地重试，或返回调整后再试。"
        action={runPreflight ? (
          <Button size="small" onClick={() => void runPreflight()}>重试</Button>
        ) : undefined}
      />
    ) : (
      <div className="connection-preflight-loading" aria-label="导出预检加载中">
        <Skeleton active title={false} paragraph={{ rows: 6 }} />
        <Typography.Text type="secondary">正在按当前选择生成预检…</Typography.Text>
      </div>
    )}

  </Drawer>
    </>
  );
}
