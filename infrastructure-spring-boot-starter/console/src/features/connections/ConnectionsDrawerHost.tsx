import { DownloadOutlined, EyeOutlined, ReloadOutlined } from '@ant-design/icons';
import { Alert, Button, Segmented, Space, Tooltip, Typography } from 'antd';
import { useMemo } from 'react';
import type { InfrastructureConnectionVerificationHistoryVO } from '../../api/infrastructure';
import PermissionButton from '../../components/PermissionButton';
import { ConfirmButton } from '../../components/confirmAction';
import { CopyButton } from '../../components/CopyButton';
import { EmptyState } from '../../components/EmptyState';
import { KeyValueList, type KeyValueItem } from '../../components/KeyValueList';
import { ConsoleTable } from '../../components/table/ConsoleTable';
import { StatusDot } from '../../components/StatusDot';
import { ConnectionDrawerHost } from './ConnectionDrawerHost';
import { formatDateTime, formatDuration } from '../../utils/datetime.ts';
import { connectionAccessLabel, connectionAllowedActionSummary, connectionAllowedActions, connectionArchitectureLabel, connectionBatchActionBlockedReason, connectionClientConfigBlockedReason, connectionConnectivityLabel, connectionProfileLines, connectionHealthReasonText, isProductionEnvironment } from './connectionCapabilities';
import { currentPageVerificationTarget } from './connectionWorkbenchGuidance';
import { CONNECTION_TEMPLATE_FAMILY_LABELS, ConnectionTemplateFamily } from './connectionTemplateView';
import { canCopy, canReveal, connectionCredentialPresentation, connectionDetailLabel, connectionProductLabel, connectionPrincipalSummary, connectionRecordStatusLabel, connectionResolutionGuidance, connectionVerificationPresentation, connectionVerificationSummary, preferredConnectionCopyFormat, verificationHistoryPresentation } from './connectionsView';
import { MCP_ACCESS_PATH, postCrossModuleNavToHost } from '../../pages/crossModuleNav';
import { buildWritableSecretAuditUrl, drawerStateOf } from './connectionDrawerView';
import { MASKED_SECRET } from '../../pages/secretVisibility';
import { safeEndpointSummary } from './connectionColumnRenderers';
import { PREFLIGHT_CATEGORIES, PREFLIGHT_CATEGORY_LABELS, connectivityTone, copyLabel, displayValue, revealLabel, statusAlertType } from './connectionPagePresentation';
import { SecretTtlText } from './SecretTtlText';
import SemanticTag from '../../components/SemanticTag';
import { InlineLoading } from '../../components/console/InlineLoading';
import {
  CONFIG_PERMISSION,
  CONNECTION_COPY_FIELD_OPTIONS,
  REFRESH_PERMISSION,
  connectivityDotTone,
  maskedDetailValue,
} from './connectionPageModel';
import type { ConnectionsPageModel } from './useConnectionsPage';

export function ConnectionsDrawerHost({ model }: { model: ConnectionsPageModel }) {
  const {
    cancelExport,
    closeDetails,
    closeRedisKeyProbe,
    confirmAndExport,
    copySafeCoordinates,
    copySafeDetailValue,
    copySafeFields,
    copySecret,
    copyingFields,
    drawerNotifyApi,
    drawerOpen,
    exportFamily,
    exportOne,
    exporting,
    fieldCopyFields,
    fieldCopyOpen,
    fieldCopyRecords,
    historyLoadFailed,
    historyLoading,
    includeCredentials,
    jobStarting,
    loadVerificationHistory,
    longJobActive,
    navigateRef,
    openConnectionInResourceLocator,
    openRedisKeyProbe,
    preflight,
    preflightError,
    preflightOpen,
    preflightProviderBreakdown,
    preflightProviderExclusionGuidance,
    preflightReasons,
    preflightSummary,
    probeElapsedMs,
    probeError,
    probeKey,
    probeLoading,
    probePresentation,
    probeResult,
    probeTarget,
    revealSecret,
    revealed,
    runPreflight,
    runRedisKeyProbe,
    secretActionKey,
    secretActions,
    secretFailureByField,
    selected,
    selectedTemplateTargets,
    selectionCount,
    sessionExpired,
    setExportFamily,
    setFieldCopyFields,
    setFieldCopyOpen,
    setFieldCopyRecords,
    setPreflight,
    setPreflightOpen,
    setProbeElapsedMs,
    setProbeError,
    setProbeKey,
    setProbeResult,
    snapshotExpired,
    snapshotVersion,
    socketConnected,
    startLongJob,
    verificationHistory,
    verifyOne,
  } = model;
  const safeDetailKvItem = (
    key: string,
    label: string,
    value: string | null | undefined,
    opts?: { fallback?: string; mono?: boolean },
  ): KeyValueItem => {
    const fallback = opts?.fallback ?? '-';
    const mono = opts?.mono ?? false;
    const normalized = value?.trim();
    const rendered = normalized || fallback;
    const copyable = Boolean(normalized) && normalized !== MASKED_SECRET;
    const numericValue = !mono && Boolean(normalized) && Number.isFinite(Number(normalized));
    return {
      key,
      label,
      mono,
      value: numericValue
        ? <span className="connection-detail-number">{rendered}</span>
        : rendered,
      copyText: copyable ? rendered : null,
      copyLabel: `复制${label}`,
      onCopy: copyable ? () => void copySafeDetailValue(rendered, label) : undefined,
    };
  };

  const detailEntries = selected ? Object.entries(selected.detailFields) : [];
  const revealFields = selected ? [...new Set(selected.allowedRevealFields)] : [];
  const copyFormats = selected ? [...new Set(selected.allowedCopyFormats)] : [];
  const selectedCredentialPresentation = selected
    ? connectionCredentialPresentation(selected)
    : null;
  const preferredSelectedCopyFormat = selected
    ? preferredConnectionCopyFormat(selected)
    : null;
  const historyPresentation = verificationHistory
    ? verificationHistoryPresentation(
      verificationHistory.status,
      verificationHistory.reasonCode,
      verificationHistory.records.length,
    )
    : null;
  // 抽屉顶部状态行：原先 client tab 与 diagnostics tab 各展示一条验证状态 alert（未验证时
  // 文案近乎重复），合并为一条「状态结论 + 验证动作」行动行，跨 tab 常驻可见。
  const drawerVerificationSummary = selected ? connectionVerificationSummary(selected) : null;
  const drawerVerificationTarget = useMemo(
    () => (selected ? currentPageVerificationTarget([selected], snapshotVersion) : null),
    [selected, snapshotVersion],
  );
  // 抽屉内两个验证入口（顶部状态行与底部固定动作区）与批量按钮共用同一禁用原因解释：
  // 快照过期 / 通道断开 / 任务运行中 / 该连接不支持验证。注意：注释与 aria 文案均不复述
  // 状态行按钮的文案，其全页唯一性由契约测试锁定。
  const drawerVerifyBlockedReason = connectionBatchActionBlockedReason({
    action: 'VERIFY',
    sessionExpired,
    snapshotExpired,
    socketConnected,
    longJobActive,
    hasVerifiableTarget: Boolean(drawerVerificationTarget),
    context: 'single',
  });
  const drawerStatusText = useMemo(() => {
    if (!selected) return '';
    const presentation = connectionVerificationPresentation(selected);
    if (presentation) {
      return presentation.description
        ? `${presentation.label} · ${presentation.description}`
        : presentation.label;
    }
    const verifiedAt = selected.lastVerifiedAt
      ? `${formatDateTime(selected.lastVerifiedAt)}${selected.latencyMs === null ? '' : ` · ${formatDuration(selected.latencyMs)}`}`
      : '等待只读验证';
    // 可疑点 7 透明化（2026-09-06）：「策略阻断」说的是验证通道（生产环境不做端点
    // 探测），不代表凭据不可交付——文案自解释，双通道细节见标题带 Tooltip。
    if (selected.connectivityStatus === 'POLICY_BLOCKED') {
      return `策略阻断（验证通道未执行：生产环境不做端点探测） · ${verifiedAt}`;
    }
    return `${connectionConnectivityLabel(selected.connectivityStatus)} · ${verifiedAt}`;
  }, [selected]);
  // 可疑点 7 透明化：徽标悬停说明验证与交付是两条独立通道（「策略禁止」徽标与
  // 「显示只读密码」按钮并存不是矛盾——交付以点击时后端判定为准）。
  const drawerStatusTooltip = selected?.connectivityStatus === 'POLICY_BLOCKED'
    ? '该徽标来自只读验证通道：生产环境按策略不做端点探测（VERIFICATION_POLICY_BLOCKED），不代表凭据不可交付。显示/复制/导出凭据走独立的交付通道，可用性以「已授权动作」面板与点击时的原位提示为准。'
    : undefined;
  const drawerStatusTone: 'success' | 'warning' | 'danger' | undefined =
    drawerVerificationSummary?.tone === 'error'
      ? 'danger'
      : drawerVerificationSummary?.tone === 'info'
        ? undefined
        : drawerVerificationSummary?.tone;
  // Plan2-D1 两态判定：畅通=可拿首选客户端配置；受阻沿用既有文案契约。
  const drawerDecision = drawerStateOf({
    hasCopyableConfig: Boolean(preferredSelectedCopyFormat),
    blockedReason: selected ? connectionClientConfigBlockedReason(selected) : '',
  });
  // Plan2-D1 畅通态顶部：连接串预览+复制动作；受阻时同位呈现原因与解锁通道。
  const drawerPrimaryAction = selected ? (
            preferredSelectedCopyFormat ? (
            <div className="connection-detail-primary-action">
              <CopyButton
                label="复制首选客户端配置"
                permission="infra:connection:config"
                type="primary"
                size="middle"
                loading={secretActionKey === `copy:${selected.connectionId}:${preferredSelectedCopyFormat}`}
                disabled={Boolean(secretActionKey) || snapshotExpired}
                onCopy={() => void copySecret(selected, preferredSelectedCopyFormat)}
                text={copyLabel(preferredSelectedCopyFormat)}
              />
            </div>
          ) : (
            <Alert
              className="connection-detail-blocked-reason"
              type={selectedCredentialPresentation?.status === 'PENDING_PROOF' ? 'warning' : 'info'}
              showIcon
              title={selectedCredentialPresentation?.status === 'PENDING_PROOF'
                ? '执行只读验证后即可显示/复制'
                : '暂不能复制客户端配置'}
              description={(() => {
                // 2.0.21（用户决策：生产只读凭证可复制）：未证明的生产连接给出
                // 一键通道——单连接只读验证（verifyOne）建立只读证明后解锁；
                // 证实写权限则维持不交付红线。
                if (selectedCredentialPresentation?.status === 'PENDING_PROOF') {
                  return '该生产连接尚未建立只读证明。点击下方「只读验证并解锁」完成一次验证（审计记录），凭据即为可显示/复制状态；若检测到写权限，按红线不交付写凭据。';
                }
                const blockedReason = connectionClientConfigBlockedReason(selected);
                const isProdBlocked = isProductionEnvironment(selected.environment);
                if (isProdBlocked) {
                  return `${blockedReason}。如需获取生产连接配置到本地调试，请展开下方「客户端属性」折叠区选择目标框架，然后执行预检——预检通过并完成生产只读二次确认后，可导出安全调试包`;
                }
                return blockedReason;
              })()}
              action={selectedCredentialPresentation?.status === 'PENDING_PROOF' ? (
                <PermissionButton
                  permission={CONFIG_PERMISSION}
                  size="small"
                  loading={jobStarting === 'VERIFY'}
                  onClick={() => selected && verifyOne(selected)}
                >
                  只读验证并解锁
                </PermissionButton>
              ) : undefined}
            />
          )
  ) : null;

  const drawerTabs = selected ? [
    {
      key: 'nacos',
      label: 'Spring Boot / Nacos',
      children: (
        <div className="infrastructure-tab-content">
          <KeyValueList
            columns={1}
            density="compact"
            className="infrastructure-detail-list"
            ariaLabel="连接坐标"
            items={[
              safeDetailKvItem('nacosServerAddress', 'Nacos 地址', safeEndpointSummary(selected.nacosServerAddress), { mono: true }),
              safeDetailKvItem('instance', '实例', selected.instanceName || selected.instanceId, { mono: true }),
              safeDetailKvItem('namespaceId', 'Namespace ID', selected.namespaceId, { mono: true }),
              safeDetailKvItem('namespaceName', 'Namespace 名称', selected.namespaceName || selected.namespace),
              safeDetailKvItem('group', 'Group', selected.group, { mono: true }),
              safeDetailKvItem('dataId', 'Data ID', selected.dataId, { mono: true }),
              safeDetailKvItem('configFormat', '配置格式', selected.configFormat),
            ]}
          />
          {selected.allowedActions.includes('COPY_NACOS_COORDINATES') ? (
            <CopyButton
              label="复制 Nacos 安全坐标"
              size="middle"
              onCopy={() => void copySafeCoordinates([selected])}
              text="复制 Nacos 安全坐标"
            />
          ) : null}
        </div>
      ),
    },
    {
      key: 'client',
      label: '数据库与客户端',
      children: (
        <div className="infrastructure-tab-content">
          <KeyValueList
            columns={2}
            density="compact"
            className="infrastructure-detail-grid"
            ariaLabel="客户端属性"
            items={[
              { key: 'product', label: '产品', value: connectionProductLabel(selected.productType) },
              { key: 'architecture', label: '架构', value: connectionArchitectureLabel(selected.architectureType) },
              safeDetailKvItem('endpointSummary', '安全端点', safeEndpointSummary(selected.endpointSummary), { mono: true }),
              safeDetailKvItem('principalSummary', '账号摘要', selected.principalSummary, {
                fallback: connectionPrincipalSummary(selected),
                mono: true,
              }),
              { key: 'accessMode', label: '访问模式', value: connectionAccessLabel(selected.accessMode) },
              { key: 'credentialStatus', label: '凭据状态', value: selectedCredentialPresentation?.label || '-' },
            ]}
          />

          <section className="infrastructure-detail-section">
            <Typography.Title level={5}>行为边界</Typography.Title>
            <Typography.Paragraph type="secondary" style={{ marginBottom: 4 }}>
              {connectionProfileLines(selected).platformLine}
            </Typography.Paragraph>
            <Typography.Paragraph type="secondary" style={{ marginBottom: 0 }}>
              {connectionProfileLines(selected).handoffLine}
            </Typography.Paragraph>
          </section>

          {revealFields.some((field) => canReveal(selected, field)) ? (
            <section className="infrastructure-detail-section">
              <Typography.Title level={5}>临时显示</Typography.Title>
              <div className="infrastructure-secret-actions">
                {revealFields.map((field) => (
                  canReveal(selected, field) ? (
                    <div className="infrastructure-secret-row" key={field}>
                      <div>
                        <Typography.Text type="secondary">{field}</Typography.Text>
                        {/* 2026-11-21 波9 W-F3 双档语言（与平台链接卡片同款收口）：
                            明文=警示档（infrastructure-secret-plain，warning 对——与下方
                            「允许显示的凭据字段」SemanticTag tone="warning" 同族语义：凭据
                            =琥珀，明文不是错误），掩码=降权档（infrastructure-secret-masked，
                            opacity .55）。档位定义在 detail-drawer.css 的 secret-row 区。 */}
                        <Typography.Text
                          code
                          className={revealed[field] ? 'infrastructure-secret-plain' : 'infrastructure-secret-masked'}
                        >
                          {revealed[field] ? revealed[field].value : MASKED_SECRET}
                        </Typography.Text>
                        {revealed[field] ? (
                          <SecretTtlText
                            expiresAt={revealed[field].expiresAt}
                            onHide={() => secretActions.hide(field)}
                          />
                        ) : null}
                        {secretFailureByField[field] ? (
                          <Typography.Text type="danger" className="infrastructure-secret-failure">
                            {secretFailureByField[field]}
                          </Typography.Text>
                        ) : null}
                      </div>
                      <PermissionButton
                        permission="infra:connection:config"
                        size="small"
                        icon={<EyeOutlined />}
                        loading={secretActionKey === `reveal:${selected.connectionId}:${field}`}
                        disabled={Boolean(secretActionKey) || snapshotExpired || !canReveal(selected, field)}
                        onClick={() => void revealSecret(selected, field)}
                      >
                        {revealLabel(field)}
                      </PermissionButton>
                    </div>
                  ) : null
                ))}
              </div>
            </section>
          ) : null}

          {copyFormats.some((format) => canCopy(selected, format)) ? (
            <section className="infrastructure-detail-section">
              <Typography.Title level={5}>受控复制</Typography.Title>
              <Space size={[8, 8]} wrap>
                {copyFormats.map((format) => (
                  canCopy(selected, format) ? (
                    <CopyButton
                      key={format}
                      label={copyLabel(format)}
                      permission="infra:connection:config"
                      loading={secretActionKey === `copy:${selected.connectionId}:${format}`}
                      disabled={Boolean(secretActionKey) || snapshotExpired || !canCopy(selected, format)}
                      onCopy={() => void copySecret(selected, format)}
                      text={copyLabel(format)}
                    />
                  ) : null
                ))}
              </Space>
            </section>
          ) : null}
        </div>
      ),
    },
    {
      key: 'framework',
      label: '语言与框架',
      children: (
        <div className="infrastructure-tab-content">
          <section className="infrastructure-detail-section">
            <Typography.Title level={5}>单条导出到</Typography.Title>
            <Segmented
              aria-label="单条导出格式"
              size="small"
              value={exportFamily}
              onChange={(value) => {
                setExportFamily(value as ConnectionTemplateFamily);
                setPreflight(null);
              }}
              options={(Object.keys(CONNECTION_TEMPLATE_FAMILY_LABELS) as ConnectionTemplateFamily[])
                .map((family) => ({
                  label: CONNECTION_TEMPLATE_FAMILY_LABELS[family],
                  value: family,
                }))}
            />
            <Typography.Text type="secondary">
              选择后点击“设为单条导出”，再在底部导出栏执行预检。
            </Typography.Text>
            {/* 无已选项时替换无损 → 直接执行（旧 Popconfirm disabled 时按钮无 onClick，点了没反应） */}
            <ConfirmButton
              confirmTitle="替换导出范围"
              confirmDescription={`当前已选 ${selectionCount} 条连接，设为单条导出会清空已有选择并仅保留当前连接。确定替换？`}
              skipConfirm={selectionCount === 0}
              onConfirm={() => exportOne(selected)}
              okText="替换"
              icon={<DownloadOutlined />}
            >
              设为单条导出
            </ConfirmButton>
          </section>
          <section className="infrastructure-detail-section">
            <Typography.Title level={5}>已授权动作</Typography.Title>
            {/* 可疑点 4 透明化（2026-09-05）：下列三段能力来自快照时点下发，
                reveal/copy 请求按实时策略再判定——对账时须知道口径存在时窗差，
                不能把快照清单当实时承诺（用户实测「按钮在、点击被拒」的根因之一） */}
            <Typography.Text type="secondary" style={{ display: 'block', marginBottom: 6 }}>
              <Tooltip title="能力清单来自最近一次快照的下发结果；reveal/copy/export 请求会按实时策略再判定。配置轮转、权限证明（proof）过期或翻转后，可能出现按钮在而点击被拒（或反之），以点击时的原位错误提示为准。">
                <span>
                  能力口径：快照时点{selected.lastVerifiedAt
                    ? `（${formatDateTime(selected.lastVerifiedAt)}）` : '（时间未知）'}，与实时判定可能存在时窗差（悬停看说明）
                </span>
              </Tooltip>
            </Typography.Text>
            <Typography.Text type="secondary">
              {connectionAllowedActionSummary(selected.allowedActions)}
            </Typography.Text>
            <Space size={[6, 6]} wrap>
              {connectionAllowedActions(selected.allowedActions).map((item) => (
                <Tooltip key={item.action} title={item.action}>
                  <SemanticTag tone={item.carriesCredential ? 'warning' : 'neutral'}>
                    {item.label}
                  </SemanticTag>
                </Tooltip>
              ))}
            </Space>
            {/* 用户要求权限穷举可对账（2026-09-04）：allowedRevealFields/allowedCopyFormats
                是后端策略下推的完整判定集，逐项原始枚举值展示——发现误判可直接拿清单对账 */}
            <Typography.Title level={5} style={{ marginTop: 12 }}>允许显示的凭据字段</Typography.Title>
            {(selected.allowedRevealFields || []).length ? (
              <Space size={[6, 6]} wrap>
                {(selected.allowedRevealFields || []).map((field) => (
                  <Tooltip key={field} title={`后端枚举：${field}`}>
                    <SemanticTag tone="warning">{revealLabel(field)}</SemanticTag>
                  </Tooltip>
                ))}
              </Space>
            ) : (
              <Typography.Text type="secondary">无（该账号不允许显示任何凭据字段）</Typography.Text>
            )}
            <Typography.Title level={5} style={{ marginTop: 12 }}>允许复制的格式</Typography.Title>
            {(selected.allowedCopyFormats || []).length ? (
              <Space size={[6, 6]} wrap>
                {(selected.allowedCopyFormats || []).map((format) => (
                  <Tooltip key={format} title={`后端枚举：${format}`}>
                    <SemanticTag tone="neutral">{copyLabel(format)}</SemanticTag>
                  </Tooltip>
                ))}
              </Space>
            ) : (
              <Typography.Text type="secondary">无（该账号不允许复制任何格式）</Typography.Text>
            )}
          </section>
        </div>
      ),
    },
    {
      key: 'diagnostics',
      label: '来源、诊断与审计',
      children: (
        <div className="infrastructure-tab-content">
          {/* 验证状态由抽屉顶部状态行单点呈现，本 alert 只讲解析结论，避免两处重复。 */}
          <Alert
            className="connection-detail-alert"
            type={statusAlertType(selected.parseStatus)}
            showIcon
            title={connectionRecordStatusLabel(selected)}
            description={connectionResolutionGuidance(selected)}
          />
          <KeyValueList
            columns={2}
            density="compact"
            className="infrastructure-detail-grid"
            ariaLabel="来源与解析元信息"
            items={[
              safeDetailKvItem('snapshotVersion', '快照版本', selected.snapshotVersion || snapshotVersion, { mono: true }),
              { key: 'sourceUpdatedAt', label: '来源更新', value: formatDateTime(selected.sourceUpdatedAt || '') },
              { key: 'lastVerifiedAt', label: '最近验证', value: formatDateTime(selected.lastVerifiedAt || '') },
              { key: 'latencyMs', label: '验证耗时', value: formatDuration(selected.latencyMs) },
              { key: 'parseStatus', label: '解析状态', value: connectionRecordStatusLabel(selected) },
              { key: 'stale', label: '来源状态', value: selected.stale ? '最近成功快照' : '当前快照' },
              { key: 'parserType', label: '解析器', value: selected.parserType, hidden: !selected.parserType },
              {
                key: 'observedFields',
                label: '已检测字段',
                value: `${selected.observedFieldNames.length} 个`,
                hidden: !selected.observedFieldNames.length,
              },
            ]}
          />
          {selected.parseStatus === 'ERROR' && selected.observedFieldNames.length ? (
            <section className="infrastructure-detail-section">
              <Typography.Title level={5}>已检测字段名</Typography.Title>
              <Typography.Text type="secondary">
                仅展示配置键名，不读取或显示对应值；用于判断字段别名和配置结构是否已适配。
              </Typography.Text>
              <Space size={[4, 4]} wrap>
                {selected.observedFieldNames.map((field) => (
                  <span key={field} className="infra-code-chip">{field}</span>
                ))}
              </Space>
            </section>
          ) : null}
          <section className="infrastructure-detail-section">
            <Typography.Title level={5}>安全解析结果</Typography.Title>
            {detailEntries.length ? (
              <KeyValueList
                columns={1}
                density="compact"
                className="infrastructure-detail-list"
                ariaLabel="安全解析结果"
                items={detailEntries.map(([field, value]) => safeDetailKvItem(
                  field,
                  connectionDetailLabel(field),
                  maskedDetailValue(selected, field, value),
                  { mono: true },
                ))}
              />
            ) : (
              <EmptyState
                compact
                description={selected.parseStatus === 'METADATA_ONLY'
                  ? '该连接只返回安全元数据'
                  : '没有可安全展示的解析字段'}
              />
            )}
          </section>
          <section className="infrastructure-detail-section connection-verification-history">
            <div className="connection-verification-history-heading">
              <div>
                <Typography.Title level={5}>验证记录</Typography.Title>
                <Typography.Text type="secondary">
                  历史结论用于识别近期变化，不替代本轮实时只读验证。
                </Typography.Text>
              </div>
              <Button
                aria-label="刷新验证记录"
                type="text"
                size="small"
                icon={<ReloadOutlined />}
                loading={historyLoading}
                onClick={() => void loadVerificationHistory(selected.connectionId)}
              />
            </div>
            {historyLoading ? (
              <InlineLoading className="connection-verification-history-loading" text="正在加载验证记录" />
            ) : null}
            {!historyLoading && historyLoadFailed ? (
              <Alert
                type="warning"
                showIcon
                title="验证记录加载失败"
                description="实时只读验证不受影响，可稍后重试历史查询。"
                action={(
                  <Button
                    size="small"
                    onClick={() => void loadVerificationHistory(selected.connectionId)}
                  >
                    重试
                  </Button>
                )}
              />
            ) : null}
            {/* 2.0.41 空态瘦身(用户实测"暂无验证历史不知道有什么用"):
                无记录不再渲染大块 Alert——单行次要文字即可,把空间还给真正的内容 */}
            {!historyLoading && !historyLoadFailed && historyPresentation ? (
              historyPresentation.kind === 'empty' ? (
                <Typography.Text type="secondary">
                  尚未执行过只读验证——验证结论会在此沉淀为历史记录
                </Typography.Text>
              ) : (
                <Alert
                  type={historyPresentation.kind === 'ready' ? 'info' : 'warning'}
                  showIcon
                  title={historyPresentation.title}
                  description={historyPresentation.description}
                />
              )
            ) : null}
            {!historyLoading && Array.isArray(verificationHistory?.records) && verificationHistory.records.length ? (
              <ConsoleTable<InfrastructureConnectionVerificationHistoryVO>
                tableId="connections|verification-history"
                density="compact"
                fitToContainer
                rowKey={(record, index) => `${record.verifiedAt}-${index ?? 0}`}
                data={verificationHistory.records}
                pagination={{ pageSize: 10 }}
                columns={[
                  {
                    key: 'status',
                    title: '状态',
                    dataIndex: 'connectivityStatus',
                    width: 112,
                    sortKind: 'status',
                    searchText: (record) => connectionConnectivityLabel(record.connectivityStatus),
                    render: (_: unknown, record) => (
                      <SemanticTag tone={connectivityTone(record.connectivityStatus)}>
                        <StatusDot tone={connectivityDotTone(record.connectivityStatus)} />
                        {connectionConnectivityLabel(record.connectivityStatus)}
                      </SemanticTag>
                    ),
                  },
                  {
                    key: 'verifiedAt',
                    title: '时间',
                    dataIndex: 'verifiedAt',
                    width: 160,
                    sortKind: 'time',
                    searchText: (record) => formatDateTime(record.verifiedAt),
                    render: (_: unknown, record) => formatDateTime(record.verifiedAt),
                  },
                  {
                    key: 'reason',
                    title: '结论',
                    width: 'auto',
                    searchText: (record) => connectionHealthReasonText(record) || '验证通过',
                    render: (_: unknown, record) => connectionHealthReasonText(record) || '验证通过',
                  },
                  {
                    key: 'latencyMs',
                    title: '耗时',
                    dataIndex: 'latencyMs',
                    width: 88,
                    align: 'right',
                    sortKind: 'number',
                    sortValue: (record) => record.latencyMs ?? -1,
                    searchText: (record) => formatDuration(record.latencyMs),
                    render: (_: unknown, record) => formatDuration(record.latencyMs),
                  },
                  {
                    key: 'sourceLabel',
                    title: '来源',
                    dataIndex: 'sourceLabel',
                    width: 130,
                    searchText: (record) => displayValue(record.sourceLabel),
                    render: (_: unknown, record) => displayValue(record.sourceLabel),
                  },
                ]}
              />
            ) : null}
          </section>
        </div>
      ),
    },
  ] : [];


  return (
      <ConnectionDrawerHost
        detail={{
          refreshPermission: REFRESH_PERMISSION,
          closeDetails,
          copySafeCoordinates,
          copySafeDetailValue,
          drawerDecision,
          drawerOpen,
          drawerPrimaryAction,
          drawerStatusText,
          drawerStatusTooltip,
          drawerStatusTone,
          drawerTabs,
          drawerVerificationTarget,
          drawerVerifyBlockedReason,
          exportFamily,
          exportOne,
          jobStarting,
          longJobActive,
          // 2026-11-19 R36：DetailDrawer（锁外）仍按 messageApi.info 形态消费，
          // 这里换成按 notify 实现的适配对象（见组件顶部 drawerNotifyApi）。
          messageApi: drawerNotifyApi,
          openConnectionInResourceLocator,
          openRedisKeyProbe,
          onOpenWritableSecretAudit: () => {
            const url = buildWritableSecretAuditUrl(MCP_ACCESS_PATH);
            postCrossModuleNavToHost(url);
            navigateRef.current(url);
          },
          preflight,
          safeEndpointSummary,
          selected,
          selectionCount,
          snapshotExpired,
          socketConnected,
          startLongJob,
          verifyOne,
        }}
        redisProbe={{
          closeRedisKeyProbe,
          probeElapsedMs,
          probeError,
          probeKey,
          probeLoading,
          probePresentation,
          probeResult,
          probeTarget,
          runRedisKeyProbe,
          safeEndpointSummary,
          setProbeElapsedMs,
          setProbeError,
          setProbeKey,
          setProbeResult,
        }}
        fieldCopy={{
          copyFieldOptions: CONNECTION_COPY_FIELD_OPTIONS,
          copySafeFields,
          fieldCopyFields,
          fieldCopyOpen,
          fieldCopyRecords,
          setFieldCopyFields,
          setFieldCopyOpen,
          setFieldCopyRecords,
          copyingFields,
        }}
        exportPanel={{
          preflightOpen,
          setPreflightOpen,
          preflight,
          setPreflight,
          preflightError,
          runPreflight,
          exporting,
          cancelExport,
          includeCredentials,
          snapshotExpired,
          confirmAndExport,
          preflightSummary,
          preflightReasons,
          preflightProviderBreakdown,
          preflightProviderExclusionGuidance,
          selectedTemplateTargets,
          preflightCategories: PREFLIGHT_CATEGORIES,
          preflightCategoryLabels: PREFLIGHT_CATEGORY_LABELS,
        }}
      />
  );
}
