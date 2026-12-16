import { connectionsImplementationSource } from './helpers/connectionsSource.ts';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import type { InfrastructureConnectionVO } from '../src/api/infrastructure.ts';
import {
  DBX_EXPORT_IP_DENIED_MESSAGE,
  dbxRequirementMessage,
  formatDbxIpDeniedNotice,
  isDbxExportDeniedByIp,
  isDbxScopeBlockedByIp,
  resolveDbxAuthorizationIpAllowed,
  resolveDbxErrorIpAllowed,
} from '../src/api/dbxExportPolicy.ts';
import {
  publishBlockNotice,
  resolveMaskedConfigBadge,
} from '../src/features/config-center/configPublishFlow.ts';
import { importFailureText } from '../src/features/config-center/configImport.ts';
import {
  PRODUCTION_SECRET_BLOCKED_CODE,
  WRITABLE_SECRET_UI_FORBIDDEN_REASON,
  connectionClientConfigBlockedReason,
  connectionProfileLines,
  connectionReasonText,
  isWritableSecretUiBlocked,
} from '../src/features/connections/connectionCapabilities.ts';
import {
  buildWritableSecretAuditUrl,
  writableSecretIsolationNotice,
} from '../src/features/connections/connectionDrawerView.ts';
import { connectionCredentialPresentation } from '../src/features/connections/connectionsView.ts';
import {
  MCP_IP_ALLOWLIST_POSTURE_NOTE,
  ipAllowlistPostureMeta,
} from '../src/features/mcp/ipAllowlistPosture.ts';
import { stripComments } from './helpers/sourceText.ts';
import { mcpAccessImplementationSource } from './helpers/mcpAccessSource.ts';

const read = (rel: string) => stripComments(
  readFileSync(new URL(rel, import.meta.url), 'utf8'),
).replace(/\r\n/g, '\n');

const sampleConnection = (
  overrides: Partial<InfrastructureConnectionVO> = {},
): InfrastructureConnectionVO => ({
  connectionId: 'conn-1',
  regionId: 'cn-sh',
  instanceId: 'inst-1',
  instanceName: 'qa-mysql-01',
  namespace: 'qa',
  group: 'DEFAULT_GROUP',
  dataId: 'mysql.properties',
  configFormat: 'properties',
  category: 'DATABASE',
  productType: 'MYSQL',
  displayName: 'QA MySQL',
  endpointSummary: '10.0.0.10:3306',
  principalSummary: 'rw_user',
  secretState: 'AVAILABLE',
  parseStatus: 'SUCCESS',
  warning: null,
  parserType: 'mysql',
  observedFieldNames: ['url', 'username'],
  detailFields: {},
  allowedRevealFields: [],
  allowedCopyFormats: [],
  environment: 'qa',
  providerType: 'SELF_HOSTED',
  nacosServerAddress: 'nacos.internal:8848',
  namespaceId: 'qa',
  namespaceName: 'QA',
  architectureType: 'DATABASE',
  accessMode: 'RESTRICTED',
  connectivityStatus: 'REACHABLE',
  permissionProofStatus: 'PROVEN_READ_WRITE',
  platformActionProfile: 'OBSERVE_ONLY',
  credentialHandoffProfile: 'WRITABLE_UI_BLOCKED',
  reasonCode: 'WRITABLE_SECRET_UI_FORBIDDEN',
  healthState: 'BLOCKED',
  healthReasonCode: 'WRITABLE_SECRET_UI_FORBIDDEN',
  healthReasonText: null,
  healthNextAction: 'NONE',
  healthNextActionLabel: null,
  resourceCount: 2,
  lastVerifiedAt: null,
  verificationReusableUntil: null,
  latencyMs: 12,
  snapshotVersion: 'snap-1',
  sourceUpdatedAt: null,
  stale: false,
  allowedExportFormats: ['SAFE_METADATA_JSON'],
  allowedActions: ['EXPORT_SAFE_METADATA', 'COPY_NACOS_COORDINATES'],
  ...overrides,
});

/* ── ① 纯函数行为断言（连接隔离 / 审计深链 / 脱敏禁写） ────────────────────── */

test('生产可写凭据安全隔离：profile/reason 判定（含 BLOCKED+PRODUCTION_SECRET_BLOCKED）、展示标签与流向原因映射', () => {
  const writable = sampleConnection({
    environment: 'prd',
    namespace: 'prd',
    namespaceId: 'prd',
    namespaceName: 'PRD',
    displayName: 'PRD MySQL',
  });
  assert.equal(isWritableSecretUiBlocked(writable), true);
  assert.equal(isWritableSecretUiBlocked(sampleConnection({
    environment: 'prd',
    credentialHandoffProfile: 'BLOCKED',
    reasonCode: PRODUCTION_SECRET_BLOCKED_CODE,
  })), true);
  assert.equal(isWritableSecretUiBlocked(sampleConnection({
    environment: 'qa',
    credentialHandoffProfile: 'TEST_READ_WRITE',
    reasonCode: null,
  })), false);
  assert.equal(isWritableSecretUiBlocked(sampleConnection({
    credentialHandoffProfile: 'TEST_READ_ONLY',
    reasonCode: null,
  })), false);

  const lines = connectionProfileLines(writable);
  assert.match(lines.handoffLine, /生产环境可写连接/);
  assert.match(lines.handoffLine, /安全隔离保护/);

  const cred = connectionCredentialPresentation(writable);
  assert.equal(cred.status, 'POLICY_BLOCKED');
  assert.equal(cred.label, '生产可写隔离');

  assert.match(connectionClientConfigBlockedReason(writable), /生产环境可写连接/);
  assert.match(connectionClientConfigBlockedReason(writable), /安全隔离保护/);
  assert.equal(
    connectionReasonText('WRITABLE_SECRET_UI_FORBIDDEN'),
    WRITABLE_SECRET_UI_FORBIDDEN_REASON,
  );
  assert.equal(WRITABLE_SECRET_UI_FORBIDDEN_REASON, '生产可写凭据隔离：仅导出安全元数据，不含密码');

  // 无凭据能力的只元数据连接保持原有 METADATA_ONLY 展示，不被误标为可写隔离
  const missingSecret = sampleConnection({
    credentialHandoffProfile: 'NONE',
    accessMode: 'METADATA_ONLY',
    secretState: 'UNSUPPORTED',
    reasonCode: 'CREDENTIAL_CAPABILITY_NOT_AVAILABLE',
    healthReasonCode: null,
    healthState: 'HEALTHY',
  });
  assert.equal(connectionCredentialPresentation(missingSecret).status, 'METADATA_ONLY');
});

test('连接详情抽屉隔离条纯函数（覆盖 WRITABLE_UI_BLOCKED 与 BLOCKED+PRODUCTION_SECRET_BLOCKED）+ 审计深链构造', () => {
  const noticeWritable = writableSecretIsolationNotice(sampleConnection({ environment: 'prd' }));
  assert.ok(noticeWritable);
  assert.equal(noticeWritable.badge, '生产可写隔离');
  assert.match(noticeWritable.description, /生产环境可写连接/);
  assert.match(noticeWritable.description, /超级管理员/);
  assert.equal(noticeWritable.guardTriggered, 'WRITABLE_SECRET_UI_FORBIDDEN');

  const noticeProdBlocked = writableSecretIsolationNotice(sampleConnection({
    environment: 'prd',
    credentialHandoffProfile: 'BLOCKED',
    reasonCode: 'PRODUCTION_SECRET_BLOCKED',
  }));
  assert.ok(noticeProdBlocked);
  assert.equal(noticeProdBlocked.badge, '生产可写隔离');
  assert.equal(noticeProdBlocked.guardTriggered, 'WRITABLE_SECRET_UI_FORBIDDEN');

  // 非生产测试可写/只读连接不触发生产可写隔离条
  assert.equal(writableSecretIsolationNotice(sampleConnection({
    environment: 'qa',
    credentialHandoffProfile: 'TEST_READ_WRITE',
    reasonCode: null,
  })), null);
  assert.equal(writableSecretIsolationNotice(sampleConnection({
    credentialHandoffProfile: 'TEST_READ_ONLY',
    reasonCode: null,
  })), null);

  assert.equal(
    buildWritableSecretAuditUrl('/mcp'),
    '/mcp?mcp-tab=audit&guardTriggered=WRITABLE_SECRET_UI_FORBIDDEN',
  );
});

test('配置中心脱敏写拦截：isMaskedConfigWriteForbidden + publishBlockNotice', () => {
  const api = read('../src/api/configCenter.ts');
  assert.match(
    api,
    /export function isMaskedConfigWriteForbidden\(error: unknown\): boolean \{\s*return error instanceof ApiError && error\.domainCode === 'MASKED_CONFIG_WRITE_FORBIDDEN';/,
    'isMaskedConfigWriteForbidden 必须精准判定 domainCode === MASKED_CONFIG_WRITE_FORBIDDEN',
  );

  const notice = publishBlockNotice('MASKED_CONFIG_WRITE_FORBIDDEN');
  assert.match(notice.title, /含已脱敏密钥 · 控制台锁定只读/);
  assert.match(notice.description, /含已脱敏密钥 · 控制台锁定只读（防 \*\*\*\*\*\* 覆盖或误删真实凭据）/);
  assert.equal(notice.refetchable, false);
});

/* ── ② Connections & DBX Export 源码接线与交互契约 ───────────────────────── */

test('连接抽屉与导出预检：隔离说明条 + 一键跳转安全审计 + WRITABLE_SECRET_UI_FORBIDDEN 预检明细', () => {
  const drawerHost = read('../src/features/connections/ConnectionDrawerHost.tsx');
  const detailDrawer = read('../src/features/connections/DetailDrawer.tsx');
  const exportDrawer = read('../src/features/connections/ExportDrawer.tsx');

  // ConnectionDrawerHost 纯转发 onOpenWritableSecretAudit（无 state/effect/fetch）
  assert.match(drawerHost, /onOpenWritableSecretAudit\?: \(\) => void;/);
  assert.match(drawerHost, /onOpenWritableSecretAudit=\{detail\.onOpenWritableSecretAudit\}/);
  assert.doesNotMatch(drawerHost, /\buseState\(|\buseEffect\(|\bfetch\(/);

  // DetailDrawer 紧凑单行隔离说明条 + 一键直达统一安全审计 + 仅用语义令牌
  assert.match(detailDrawer, /data-testid="connection-writable-secret-isolation-bar"/);
  assert.match(detailDrawer, /查看安全审计/);
  assert.match(detailDrawer, /var\(--qh-warning-bg\)/);
  assert.match(detailDrawer, /var\(--qh-warning-border\)/);

  // ExportDrawer 对 WRITABLE_SECRET_UI_FORBIDDEN / PRODUCTION_SECRET_BLOCKED 显示清晰原因文案
  assert.match(exportDrawer, /WRITABLE_SECRET_UI_FORBIDDEN_CODE/);
  assert.match(exportDrawer, /PRODUCTION_SECRET_BLOCKED_CODE/);
  assert.match(exportDrawer, /WRITABLE_SECRET_UI_FORBIDDEN_REASON/);
});

test('DBX 导出授权策略纯函数：enabled=false + productionExport.ipAllowed=false 不误锁；顶层 ipAllowed=false / DBX_EXPORT_IP_DENIED 才阻断', () => {
  const disabledButAllowedByIp = {
    allowed: false,
    ipAllowed: true,
    reason: 'PRODUCTION_EXPORT_DISABLED',
    productionExport: {
      enabled: false,
      permission: 'infra:connection:export:production',
      permissionGranted: true,
      ipAllowed: false,
      allowedCidrCount: 0,
      requireSignature: false,
    },
  };
  assert.equal(resolveDbxAuthorizationIpAllowed(disabledButAllowedByIp), true);
  assert.equal(
    dbxRequirementMessage(disabledButAllowedByIp),
    '宿主未开启生产导出（infrastructure.connection-export.enabled=false）',
  );
  assert.doesNotMatch(dbxRequirementMessage(disabledButAllowedByIp), /服务器 IP/);
  assert.equal(resolveDbxErrorIpAllowed('PRODUCTION_EXPORT_DISABLED', undefined), undefined);
  assert.equal(
    isDbxExportDeniedByIp({
      code: 'PRODUCTION_EXPORT_DISABLED',
      ipAllowed: resolveDbxErrorIpAllowed('PRODUCTION_EXPORT_DISABLED', true),
    }),
    false,
  );
  assert.equal(
    isDbxExportDeniedByIp({
      code: 'PRODUCTION_EXPORT_DISABLED',
      ipAllowed: resolveDbxErrorIpAllowed('PRODUCTION_EXPORT_DISABLED', undefined),
    }),
    false,
  );

  // 未传顶层 ipAllowed 且 enabled=false 时，仍不误锁仅测试环境导出
  assert.equal(
    resolveDbxAuthorizationIpAllowed({
      ...disabledButAllowedByIp,
      ipAllowed: undefined,
    }),
    true,
  );

  // 顶层 ipAllowed=false 或 DBX_EXPORT_IP_DENIED：即使 enabled=false 也立即判定 IP 被拒
  const ipDeniedWhenDisabled = {
    ...disabledButAllowedByIp,
    ipAllowed: false,
    reason: 'DBX_EXPORT_IP_DENIED',
  };
  assert.equal(resolveDbxAuthorizationIpAllowed(ipDeniedWhenDisabled), false);
  assert.equal(dbxRequirementMessage(ipDeniedWhenDisabled), DBX_EXPORT_IP_DENIED_MESSAGE);
  assert.equal(isDbxExportDeniedByIp({ code: 'DBX_EXPORT_IP_DENIED', ipAllowed: false }), true);

  // 生产导出已开启且 IP 被拒：提示已配置网段数，并判定为 IP 拒绝
  const ipDeniedWhenEnabled = {
    allowed: false,
    ipAllowed: false,
    reason: 'DBX_EXPORT_IP_DENIED',
    productionExport: {
      enabled: true,
      permission: 'infra:connection:export:production',
      permissionGranted: true,
      ipAllowed: false,
      allowedCidrCount: 2,
      requireSignature: false,
    },
  };
  assert.equal(resolveDbxAuthorizationIpAllowed(ipDeniedWhenEnabled), false);
  assert.equal(
    dbxRequirementMessage(ipDeniedWhenEnabled),
    `${DBX_EXPORT_IP_DENIED_MESSAGE}（已配置 2 个允许网段）`,
  );

  // 缺失顶层 ipAllowed，但 PRODUCTION_EXPORT_FORBIDDEN_IP + enabled=true
  const prodForbiddenByIp = {
    allowed: false,
    reason: 'PRODUCTION_EXPORT_FORBIDDEN_IP',
    productionExport: {
      enabled: true,
      permission: 'infra:connection:export:production',
      permissionGranted: true,
      ipAllowed: false,
      allowedCidrCount: 2,
      requireSignature: false,
    },
  };
  assert.equal(resolveDbxAuthorizationIpAllowed(prodForbiddenByIp), false);
  assert.equal(
    dbxRequirementMessage(prodForbiddenByIp),
    `${DBX_EXPORT_IP_DENIED_MESSAGE}（已配置 2 个允许网段）`,
  );
  assert.equal(resolveDbxErrorIpAllowed('PRODUCTION_EXPORT_FORBIDDEN_IP', undefined), false);
  assert.equal(isDbxExportDeniedByIp({ code: 'PRODUCTION_EXPORT_FORBIDDEN_IP' }), true);

  // enabled=true 且缺超管权限时，permissionGranted 优先级高于 productionExport.ipAllowed
  assert.equal(
    dbxRequirementMessage({
      allowed: false,
      ipAllowed: true,
      reason: 'PERMISSION_DENIED',
      productionExport: {
        enabled: true,
        permission: 'infra:connection:export:production',
        permissionGranted: false,
        ipAllowed: false,
        allowedCidrCount: 1,
        requireSignature: false,
      },
    }),
    '缺少超级管理员权限 infra:connection:export:production',
  );

  // 任意 403 响应顶层显式 inner.ipAllowed === false 也识别为 IP 拒绝
  assert.equal(resolveDbxErrorIpAllowed('EXPORT_FORBIDDEN', false), false);
  assert.equal(isDbxExportDeniedByIp({ code: 'EXPORT_FORBIDDEN', ipAllowed: false }), true);
});

test('DBX 导出 IP 白名单门禁（口径 1）：ipAllowed=false 仅禁用全量含生产导出，保持仅测试环境可用', () => {
  const api = read('../src/api/infrastructure.ts');
  const dbxPolicy = read('../src/api/dbxExportPolicy.ts');
  const controls = read('../src/features/connections/ConnectionListControls.tsx');
  const page = connectionsImplementationSource();

  assert.match(api, /ipAllowed\?: boolean;/);
  assert.match(api, /resolveDbxErrorIpAllowed/);
  assert.match(api, /resolveDbxAuthorizationIpAllowed/);
  assert.match(dbxPolicy, /含生产连接的 DBX 导出仅限已登记生产服务器 IP 调用/);

  // 菜单项：仅全量（含生产）受 !dbxExportIpAllowed 置灰；仅测试环境保持常亮可点击
  const allStart = controls.indexOf("key: 'dbx-config',");
  const testStart = controls.indexOf("key: 'dbx-config-test',");
  assert.ok(allStart > 0 && testStart > allStart);
  assert.match(controls.slice(allStart, testStart), /disabled: !dbxExportIpAllowed,/);
  assert.match(controls.slice(allStart, testStart), /含生产连接的 DBX 导出仅限已登记生产服务器 IP 调用/);
  assert.doesNotMatch(controls.slice(testStart, testStart + 220), /disabled:\s*!dbxExportIpAllowed/);

  // ConnectionsPage 权威解析顶层 ipAllowed，仅拦截 scope=all，且提示可改用「仅测试环境」
  assert.match(page, /fetchDbxExportAuthorization\(\{ suppressGlobalError: true/);
  assert.match(page, /setDbxExportIpAllowed\(resolveDbxAuthorizationIpAllowed\(status\)\)/);
  assert.match(page, /exportDbxConfig=\{\(scope\) => void exportDbxConfig\(scope\)\}/);
  assert.match(page, /isDbxScopeBlockedByIp\(scope, dbxExportIpAllowed\)/);
  assert.match(page, /formatDbxIpDeniedNotice\(scope, error\.message\)/);
  assert.equal(isDbxScopeBlockedByIp('all', false), true);
  assert.equal(isDbxScopeBlockedByIp('non-production', false), false);
  assert.match(formatDbxIpDeniedNotice('all'), /仅测试环境/);
});

/* ── ③ Config Center 仅生产默认脱敏 + 显式 masked=true 写锁 ─────────────────── */

test('配置中心脱敏徽标纯函数：qa/uat 未脱敏不锁不标；生产标「生产密钥脱敏」；显式 maskAllSecrets 标「含脱敏密钥·只读」', () => {
  assert.equal(resolveMaskedConfigBadge({ masked: false, isProduction: false }), null);
  assert.equal(resolveMaskedConfigBadge({ masked: undefined, isProduction: false }), null);
  assert.equal(resolveMaskedConfigBadge({ masked: false, isProduction: true }), null);

  const prodBadge = resolveMaskedConfigBadge({ masked: true, isProduction: true });
  assert.ok(prodBadge);
  assert.equal(prodBadge.badge, '生产密钥脱敏');
  assert.match(prodBadge.alertTitle, /生产密钥已脱敏/);
  assert.match(prodBadge.alertDescription, /含已脱敏密钥 · 控制台锁定只读（防 \*\*\*\*\*\* 覆盖或误删真实凭据）/);

  const explicitAllEnvBadge = resolveMaskedConfigBadge({ masked: true, isProduction: false });
  assert.ok(explicitAllEnvBadge);
  assert.equal(explicitAllEnvBadge.badge, '含脱敏密钥·只读');
  assert.match(explicitAllEnvBadge.alertTitle, /含脱敏密钥/);
  assert.match(explicitAllEnvBadge.alertDescription, /含已脱敏密钥 · 控制台锁定只读（防 \*\*\*\*\*\* 覆盖或误删真实凭据）/);
});

test('配置中心：移除硬编码「全环境密钥脱敏」；qa/uat 未脱敏保持可编删回滚，masked=true 继续全量锁定只读', () => {
  const api = read('../src/api/configCenter.ts');
  const contentDrawer = read('../src/features/config-center/ConfigContentDrawer.tsx');
  const diffDrawer = read('../src/features/config-center/ConfigDiffDrawer.tsx');
  const historyPanel = read('../src/features/config-center/ConfigHistoryPanel.tsx');
  const editDrawer = read('../src/features/config-center/ConfigEditDrawer.tsx');
  const importModal = read('../src/features/config-center/ConfigImportModal.tsx');
  const page = read('../src/pages/ConfigCenterPage.tsx');

  // 绝不再出现过时的「全环境密钥脱敏」文案
  for (const [name, src] of [
    ['ConfigCenterPage', page],
    ['ConfigContentDrawer', contentDrawer],
    ['ConfigDiffDrawer', diffDrawer],
    ['ConfigEditDrawer', editDrawer],
  ] as const) {
    assert.doesNotMatch(src, /全环境密钥脱敏/, `${name} 不得再硬编码过时的「全环境密钥脱敏」`);
  }

  assert.match(api, /export function isMaskedConfigWriteForbidden/);
  assert.match(contentDrawer, /resolveMaskedConfigBadge\(/);
  assert.match(contentDrawer, /含已脱敏密钥 · 控制台锁定只读（防 \*\*\*\*\*\* 覆盖或误删真实凭据）/);
  // 修复 #6：当前版含脱敏密钥时，预览旧的无密钥历史版也不得重新放开历史回滚按钮
  assert.match(contentDrawer, /masked=\{content\?\.masked === true \|\| displayed\.masked === true\}/);

  // 修复 #9：批量导入弹窗必须显式识别 isMaskedConfigWriteForbidden 并优先于通用 403 生产禁发拦截
  assert.equal(
    importFailureText('masked'),
    '含已脱敏密钥配置禁止控制台覆盖发布（MASKED_CONFIG_WRITE_FORBIDDEN）',
  );
  const maskedIdx = importModal.indexOf('isMaskedConfigWriteForbidden(error)');
  const prodIdx = importModal.indexOf('isProductionPublishForbidden(error)');
  assert.ok(maskedIdx > 0 && prodIdx > 0 && maskedIdx < prodIdx, 'ConfigImportModal 必须先判 isMaskedConfigWriteForbidden 再判 isProductionPublishForbidden');
  assert.match(importModal, /isMaskedConfigWriteForbidden\(error\)[\s\S]{0,80}?'masked'/);

  assert.match(diffDrawer, /resolveMaskedConfigBadge\(/);
  assert.match(diffDrawer, /diffMasked/);
  assert.match(diffDrawer, /含已脱敏密钥 · 控制台锁定只读（防 \*\*\*\*\*\* 覆盖或误删真实凭据）/);

  assert.match(historyPanel, /const lockedByMask = masked === true;/);
  assert.match(historyPanel, /disabled=\{lockedByMask\}/);
  assert.match(historyPanel, /含已脱敏密钥 · 控制台锁定只读（防 \*\*\*\*\*\* 覆盖或误删真实凭据）/);

  assert.match(editDrawer, /resolveMaskedConfigBadge\(/);
  assert.match(editDrawer, /isMaskedConfigWriteForbidden\(error\)/);
  assert.match(editDrawer, /含已脱敏密钥 · 控制台锁定只读（防 \*\*\*\*\*\* 覆盖或误删真实凭据）/);

  assert.match(page, /resolveMaskedConfigBadge\(/);
  assert.match(page, /isEntryMasked\(entry\)/);
  assert.match(page, /isMaskedConfigWriteForbidden\(error\)/);
  // 非生产未脱敏（activeNamespaceIsPublic=false, activeNamespaceIsProduction=false, isEntryMasked=false）保持可编辑/删除
  assert.match(page, /disabled: activeNamespaceIsPublic \|\| activeNamespaceIsProduction \|\| isEntryMasked\(entry\),/);
});

/* ── ④ MCP Overview IP 边界态势条 + 统一安全审计 ─────────────────────────── */

test('MCP 接入总览：分层 IP 边界态势纯函数 + 紧凑单行布局 + 403 MCP_IP_DENIED 排障文案 + 零裸 IP 泄露', () => {
  const mcpApi = read('../src/api/mcp.ts');
  const mcpPage = mcpAccessImplementationSource();
  const postureSrc = read('../src/features/mcp/ipAllowlistPosture.ts');

  assert.match(mcpApi, /ipAllowlist\?: McpIpAllowlistStatus;/);
  assert.match(mcpPage, /data-testid="mcp-ip-allowlist-posture"/);
  assert.match(mcpPage, /ipAllowlistPostureMeta\(overview\?\.ipAllowlist\)/);
  assert.match(mcpPage, /MCP_IP_ALLOWLIST_POSTURE_NOTE/);
  assert.match(mcpPage, /MCP_IP_DENIED/);
  assert.doesNotMatch(mcpPage, /办公网直连 403/, '2.0.446 办公网可调 /mcp，不得再误报「办公网直连 403」');

  // 运行时纯函数断言三档态势 + 零裸 IP/CIDR
  assert.equal(ipAllowlistPostureMeta(undefined), null);
  const enforced = ipAllowlistPostureMeta({ enabled: true, mode: 'ENFORCED', allowedCount: 6, failClosed: false });
  assert.ok(enforced);
  assert.equal(enforced.tone, 'success');
  assert.equal(enforced.tag, 'ENFORCED · 已启用');
  assert.match(enforced.summary, /共 6 条规则/);
  assert.match(enforced.summary, /办公网段体验与页面一致/);
  assert.match(enforced.summary, /生产导出与内部同步仍仅限双生产机/);

  const failClosed = ipAllowlistPostureMeta({ enabled: true, mode: 'FAIL_CLOSED_EMPTY', allowedCount: 0, failClosed: true });
  assert.ok(failClosed);
  assert.equal(failClosed.tone, 'error');
  assert.equal(failClosed.tag, 'FAIL-CLOSED · 全部拦截');

  const disabled = ipAllowlistPostureMeta({ enabled: false, mode: 'DISABLED', allowedCount: 0, failClosed: false });
  assert.ok(disabled);
  assert.equal(disabled.tone, 'warning');
  assert.equal(disabled.tag, 'DISABLED · 未限制 IP');

  // 修复 #8：IP 态势摘要在 1280px 换行时保持左对齐（不得被 .mcp-card-note 的 margin-left: auto 推到右侧）
  const postureBannerStart = mcpPage.indexOf('data-testid="mcp-ip-allowlist-posture"');
  assert.ok(postureBannerStart > 0);
  const postureBannerSlice = mcpPage.slice(postureBannerStart, postureBannerStart + 900);
  assert.match(
    postureBannerSlice,
    /(?:style=\{\{\s*marginLeft:\s*0\s*\}\}|className="mcp-muted")[^>]*>\{ipPostureMeta\.summary\}/,
    'ipPostureMeta.summary 必须覆盖 .mcp-card-note 的 margin-left: auto 或改用 .mcp-muted',
  );

  // 绝不在 MCP 边界态势模块、态势条、排障区或运行时输出中泄露任何裸 IPv4 / CIDR
  const troubleAt = mcpPage.indexOf('const TROUBLESHOOTING');
  const troubleSlice = mcpPage.slice(troubleAt, troubleAt + 1500);
  const ipv4CidrPattern = /\b(?:\d{1,3}\.){3}\d{1,3}(?:\/\d{1,2})?\b/;
  for (const [section, chunk] of [
    ['ipAllowlistPosture.ts', postureSrc],
    ['postureBannerSlice', postureBannerSlice],
    ['TROUBLESHOOTING', troubleSlice],
    ['enforced.summary', enforced.summary],
    ['failClosed.summary', failClosed.summary],
    ['disabled.summary', disabled.summary],
    ['MCP_IP_ALLOWLIST_POSTURE_NOTE', MCP_IP_ALLOWLIST_POSTURE_NOTE],
  ]) {
    assert.doesNotMatch(
      chunk,
      ipv4CidrPattern,
      `${section} 不得硬编码或展示任何裸 IP/CIDR`,
    );
  }
});

test('统一安全审计：7 守卫快筛 + 仅疑似伪造 XFF 开关 + 红标 + URL guardTriggered 深链消费', () => {
  const auditApi = read('../src/api/securityAudit.ts');
  const auditPanel = read('../src/features/audit/UnifiedSecurityAuditPanel.tsx');

  assert.match(auditApi, /xffSpoofSuspected\?: boolean;/);
  assert.equal(
    (auditApi.match(/params\.guardTriggered && params\.guardTriggered !== 'ALL'/g) ?? []).length,
    2,
    'listSecurityAuditEvents 与 exportSecurityAuditCsv 均须透传 guardTriggered',
  );
  assert.equal(
    (auditApi.match(/params\.xffSpoofOnly \? \{ xffSpoofOnly: true \} : \{\}/g) ?? []).length,
    2,
    'listSecurityAuditEvents 与 exportSecurityAuditCsv 均须透传 xffSpoofOnly',
  );

  for (const guardCode of [
    'WRITABLE_SECRET_UI_FORBIDDEN',
    'PROD_PLATFORM_LINK_SECRET_FORBIDDEN',
    'MASKED_CONFIG_WRITE_FORBIDDEN',
    'MCP_IP_DENIED',
    'INTERNAL_SYNC_IP_DENIED',
    'DBX_EXPORT_IP_DENIED',
    'PROD_WRITE_BAN',
  ]) {
    assert.ok(auditPanel.includes(guardCode), `统一安全审计缺少守卫筛选项/译文 ${guardCode}`);
  }
  assert.match(auditPanel, /生产可写凭据拦截 \(WRITABLE_SECRET_UI_FORBIDDEN\)/);
  assert.match(auditPanel, /aria-label="按守卫拦截类型筛选统一安全审计"/);
  assert.match(auditPanel, /仅疑似伪造 XFF/);
  assert.match(auditPanel, /aria-label="仅看疑似伪造 XFF 的事件"/);
  assert.match(auditPanel, /<SemanticTag tone="error"[^>]*>疑似伪造 XFF<\/SemanticTag>/);
  assert.match(auditPanel, /key: 'clientIp',\s*title: '来源 IP',\s*width: 164,/);
  assert.match(auditPanel, /flexDirection: 'column', alignItems: 'flex-start', gap: 2, width: '100%', minWidth: 0/);
  assert.match(auditPanel, /maxWidth: '100%', overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap'/);
  assert.match(auditPanel, /readGuardFilterFromLocation/);
  assert.match(auditPanel, /window\.addEventListener\('hashchange', syncGuardFromLocation\)/);
  // 修复 #7：守卫下拉切回 ALL 时必须清除 URL 中的 ?guardTriggered=...，防止 KeepAlive hashchange / 刷新后回弹
  const guardSelectStart = auditPanel.indexOf('aria-label="按守卫拦截类型筛选统一安全审计"');
  assert.ok(guardSelectStart > 0);
  const guardSelectSlice = auditPanel.slice(guardSelectStart, guardSelectStart + 350);
  assert.match(
    guardSelectSlice,
    /if \(next === 'ALL'\) \{\s*clearGuardFilterFromLocation\(\);\s*\}/,
    '守卫筛选切回 ALL 时必须调用 clearGuardFilterFromLocation()',
  );
});

/* ── ⑤ 全局布局与 Light/Dark 语义规范守卫 ───────────────────────────────── */

test('改动组件全量遵守横向表 / 语义标签 / Light-Dark 语义令牌（零裸白底与 Preset Color Tag）', () => {
  const modifiedUiFiles = [
    '../src/features/connections/DetailDrawer.tsx',
    '../src/features/connections/ExportDrawer.tsx',
    '../src/features/connections/ConnectionListControls.tsx',
    '../src/features/config-center/ConfigContentDrawer.tsx',
    '../src/features/config-center/ConfigDiffDrawer.tsx',
    '../src/features/config-center/ConfigHistoryPanel.tsx',
    '../src/features/config-center/ConfigEditDrawer.tsx',
    '../src/features/audit/UnifiedSecurityAuditPanel.tsx',
    '../src/pages/McpAccessPage.tsx',
  ];
  for (const rel of modifiedUiFiles) {
    const src = read(rel);
    assert.doesNotMatch(src, /<Tag\b[^>]*\bcolor=/, `${rel} 不得使用 <Tag color=...>，请用 SemanticTag`);
    assert.doesNotMatch(src, /#(?:fff(?:fff)?|f5f5f5)\b/i, `${rel} 不得硬编码浅色背景色值`);
  }
});
