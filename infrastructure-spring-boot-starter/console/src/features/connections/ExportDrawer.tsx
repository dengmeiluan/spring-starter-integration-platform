import { useEffect, useMemo, useState } from 'react';
import { PanelSkeleton } from '../../components/console/PanelSkeleton';
import { LoadFailureAlert } from '../../components/LoadFailureAlert';
import EmptyState from '../../components/EmptyState';
import { Alert, Button, Space, Typography } from 'antd';
import { ConsoleDrawer } from '../../components/ConsoleDrawer';
import { ReadoutBand } from '../../components/ReadoutBand';
import { KeyValueList } from '../../components/KeyValueList';
import {
  PRODUCTION_SECRET_BLOCKED_CODE,
  WRITABLE_SECRET_UI_FORBIDDEN_CODE,
  WRITABLE_SECRET_UI_FORBIDDEN_REASON,
  connectionEnvironmentLabel,
  connectionProviderLabel,
  connectionReasonText,
  connectionGenericReasonText,
} from './connectionCapabilities.ts';
import { previewConnectionTemplate } from '../../api/infrastructure';
import type { InfrastructureExportPreflightCategory, InfrastructureExportPreflightItemVO, InfrastructureExportPreflightVO, InfrastructureTemplateKey, InfrastructureExportTemplatePreviewVO } from '../../api/infrastructure';
import { jsonHighlightTokens } from '../resource-locator/resourceLocatorView.ts';
import { connectionTemplateLabel } from './connectionTemplateView.ts';
import { connectionProductLabel } from './connectionsView.ts';
import { connectionSourceCoordinate } from './connectionsView.ts';
import { localDebugProviderStrategyDescription } from './connectionLocalDebugPlan.ts';
import SemanticTag from '../../components/SemanticTag';
import { CopyButton } from '../../components/CopyButton';
import { copyWithToast } from '../../utils/manualCopy';
import { ConsoleTable } from '../../components/table/ConsoleTable';
import { useExpandedPreference } from '../../hooks/useExpandedPreference';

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
  const { expanded: ddlExpanded, toggle: toggleDdlExpanded } =
    useExpandedPreference('infra.conn.ddlExpanded.v1');
  const [prePage, setPrePage] = useState(1);
  const [prePageSize, setPrePageSize] = useState(8);
  const preItems = useMemo(() => preflight?.items ?? [], [preflight]);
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
    <ConsoleDrawer
      rootClassName="infra-console-layer"
      storageKey="infra.connections.exportDrawer.width.v1"
      defaultWidth="min(1040px, 100vw)"
      title="本地调试方案 · 导出预检"
      open={preflightOpen}
      footer={(
        <>
          <Button onClick={() => { setPreflightOpen(false); setPreflight(null); }} disabled={exporting}>
            返回调整
          </Button>
          {exporting ? (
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
        </>
      )}
      onClose={() => {
        if (!exporting) {
          setPreflightOpen(false);
          setPreflight(null);
        }
      }}
    >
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
        <ReadoutBand
          compact
          className="connection-preflight-counts"
          ariaLabel="预检分类统计"
          items={PREFLIGHT_CATEGORIES.map((category) => ({
            key: category,
            label: PREFLIGHT_CATEGORY_LABELS[category],
            value: ((preflight.counts as Record<string, number>)[category] || 0).toLocaleString(),
          }))}
        />
        <section className="connection-preflight-items" aria-label="唯一连接明细">
          <div className="infra-detail-section-heading">
            <Typography.Text strong>唯一连接明细</Typography.Text>
            <Typography.Text type="secondary">
              每行只代表一个最终连接；来源引用显示它被多少个 Nacos 配置复用
            </Typography.Text>
          </div>
          <ConsoleTable<InfrastructureExportPreflightItemVO>
            tableId="connections|export-preflight"
            density="compact"
            rowKey="connectionId"
            data={preItems}
            storageKey="infra.connections.exportPreflightColWidths.v1"
            findTextOf={(row) => [
              row.displayName, row.connectionId, row.providerType, row.productType,
              row.environment, row.category, row.reasonCode, row.reasonText,
            ].map((v) => String(v ?? '')).join(' ')}
            scroll={{ x: 'max-content', y: 240 }}
            emptyText={<EmptyState compact description="暂无数据" />}
            columns={[
              {
                key: 'displayName',
                widthKey: 'pre|connection',
                title: '连接',
                dataIndex: 'displayName',
                width: 268,
                sortKind: 'text',
                sortValue: (item) => item.displayName || item.connectionId,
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
                key: 'providerType',
                widthKey: 'pre|provider',
                title: 'Provider',
                dataIndex: 'providerType',
                width: 160,
                sortKind: 'text',
                sortValue: (item) => connectionProviderLabel(item.providerType),
                render: (value: string | null) => connectionProviderLabel(value),
              },
              {
                key: 'productType',
                widthKey: 'pre|product',
                title: '产品',
                dataIndex: 'productType',
                width: 130,
                sortKind: 'text',
                sortValue: (item) => connectionProductLabel(item.productType || ''),
                render: (value: string | null) => connectionProductLabel(value || ''),
              },
              {
                key: 'sourceReferenceCount',
                widthKey: 'pre|refs',
                title: '来源引用',
                dataIndex: 'sourceReferenceCount',
                width: 110,
                sortKind: 'number',
                sortValue: (item) => item.sourceReferenceCount,
                render: (value: number) => <SemanticTag tone={value > 1 ? 'info' : 'neutral'}>{value}</SemanticTag>,
              },
              {
                key: 'templateCompatibility',
                widthKey: 'pre|compat',
                title: '适配工具',
                width: 150,
                render: (_, item) => (
                  <Typography.Text>
                    {item.compatibleTemplateCount.toLocaleString()} 可用
                    {item.skippedTemplateCount ? ` · ${item.skippedTemplateCount} 跳过` : ''}
                  </Typography.Text>
                ),
              },
              {
                key: 'templatePreview',
                widthKey: 'pre|preview',
                title: '内容',
                width: 90,
                searchable: false,
                resizable: false,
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
                key: 'category',
                widthKey: 'pre|category',
                title: '预检结果',
                dataIndex: 'category',
                width: 280,
                sortKind: 'status',
                sortValue: (item) => PREFLIGHT_CATEGORY_LABELS[item.category] ?? item.category,
                render: (value: InfrastructureExportPreflightCategory, item) => {
                  const isWritableBlocked = item.reasonCode === WRITABLE_SECRET_UI_FORBIDDEN_CODE
                    || item.reasonCode === PRODUCTION_SECRET_BLOCKED_CODE;
                  const reasonCopy = isWritableBlocked
                    ? (item.reasonText || WRITABLE_SECRET_UI_FORBIDDEN_REASON)
                    : '';
                  return (
                    <Space size={4} wrap>
                      <SemanticTag tone={isWritableBlocked ? 'warning' : 'neutral'}>
                        {PREFLIGHT_CATEGORY_LABELS[value]}
                      </SemanticTag>
                      {isWritableBlocked ? (
                        <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                          {reasonCopy}
                        </Typography.Text>
                      ) : null}
                    </Space>
                  );
                },
              },
            ]}
            pagination={{
              page: prePage,
              pageSize: prePageSize,
              showSizeChanger: true,
              onChange: (nextPage, nextSize) => {
                setPrePage(nextPage);
                setPrePageSize(nextSize);
              },
            }}
          />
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
            <KeyValueList
              columns={1}
              density="compact"
              bordered
              ariaLabel="受限原因明细"
              items={(preflightReasons || []).map((reason) => ({
                key: `${reason.category}:${reason.reasonCode}`,
                label: (
                  <Space size={6} wrap>
                    <SemanticTag tone="neutral">{PREFLIGHT_CATEGORY_LABELS[reason.category]}</SemanticTag>
                    <strong>{reason.count.toLocaleString()}</strong>
                  </Space>
                ),
                value: reason.reasonText || connectionReasonText(reason.reasonCode) || connectionGenericReasonText,
                hint: `环境：${reason.environments.length
                  ? reason.environments.map(connectionEnvironmentLabel).join('、')
                  : '未标注'} · 产品：${reason.productTypes.length
                  ? reason.productTypes.map(connectionProductLabel).join('、')
                  : '未标注'}`,
              }))}
            />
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
        {/* 2026-12-03 复制通道收编：antd 自带 copyable 在产线 HTTP iframe（非安全上下文）
            下 navigator.clipboard 不存在，点了静默无操作——改走全站 manualCopy 兜底链。 */}
        <Space size={6} wrap>
          <Typography.Text code>审计回执：{preflight.auditReceiptId}</Typography.Text>
          <CopyButton
            label={`复制审计回执 ${preflight.auditReceiptId}`}
            tooltip="复制审计回执"
            onCopy={() => void copyWithToast(preflight.auditReceiptId, '审计回执')}
          />
        </Space>
      </div>
    ) : preflightError ? (
      <LoadFailureAlert
        title="预检生成失败"
        description="实时通道往返失败（超时或连接断开）——不是选择有问题。可原地重试，或返回调整后再试。"
        onRetry={runPreflight ? () => void runPreflight() : undefined}
      />
    ) : (
      <div className="connection-preflight-loading" aria-label="导出预检加载中">
        <PanelSkeleton rows={6} />
        <Typography.Text type="secondary">正在按当前选择生成预检…</Typography.Text>
      </div>
    )}

    </ConsoleDrawer>
  );
}
