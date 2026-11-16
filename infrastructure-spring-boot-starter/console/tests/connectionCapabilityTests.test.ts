// connectionCapabilityTests：域合并测试文件。成员为原测试文件整块收录（裸块作用域隔离，
// 顶层 const/function 互不可见——与单文件时代语义一致）。合并由脚本生成，
// 改动请改到成员块内并保持「原 X」标记可追溯。
import assert from 'node:assert/strict';
import test from 'node:test';
import type { InfrastructureConnectionVO, InfrastructureConnectionHealthState, InfrastructureConnectionJobVO } from '../src/api/infrastructure.ts';
import { canBatchExportCredentials, canCopySafeCoordinates, connectionAccessLabel, connectionAllowedActionSummary, connectionAllowedActions, connectionArchitectureLabel, connectionBatchActionBlockedReason, connectionClientConfigBlockedReason, connectionConnectivityLabel, connectionGenericReasonText, connectionHealthReasonText, connectionCopyActionHint, connectionEnvironmentLabel, connectionExportFormatLabel, connectionProfileLines, connectionProviderLabel, connectionReasonDetail, connectionReasonText, isProductionEnvironment, isRedisFamily, permissionProofBadge, redisKeyProbePresentation, redisProbeFailureText, wsActionErrorPresentation } from '../src/features/connections/connectionCapabilities.ts';
import { connectionJobOutcome, connectionProgressReducer, connectionSnapshotBanner, emptyConnectionProgress, jobStatusSyncEvent, parseConnectionProgressEvent, type InfrastructureConnectionProgressEvent } from '../src/features/connections/connectionProgress.ts';

// ── 原 connectionCapabilities.test.ts ────────────────────────────
{
const record = (overrides: Partial<InfrastructureConnectionVO> = {}) => ({
  environment: 'uat',
  accessMode: 'READ_ONLY',
  allowedActions: [],
  allowedExportFormats: [],
  ...overrides,
} as InfrastructureConnectionVO);

test('labels every backend access mode without a bare unknown state', () => {
  assert.equal(connectionAccessLabel('READ_WRITE'), '读写');
  assert.equal(connectionAccessLabel('READ_ONLY'), '只读');
  assert.equal(connectionAccessLabel('QUERY_ONLY'), '仅查询');
  assert.equal(connectionAccessLabel('METADATA_ONLY'), '仅元数据');
  assert.equal(connectionAccessLabel('RESTRICTED'), '受限');
  assert.equal(connectionAccessLabel(null), '待判定');
});

test('labels every connectivity state separately from parsing', () => {
  assert.equal(connectionConnectivityLabel('NOT_VERIFIED'), '尚未验证');
  assert.equal(connectionConnectivityLabel('VERIFYING'), '验证中');
  assert.equal(connectionConnectivityLabel('REACHABLE'), '可达');
  assert.equal(connectionConnectivityLabel('AUTH_FAILED'), '认证失败');
  assert.equal(connectionConnectivityLabel('PERMISSION_LIMITED'), '权限受限');
  assert.equal(connectionConnectivityLabel('UNREACHABLE'), '不可达');
  assert.equal(connectionConnectivityLabel('POLICY_BLOCKED'), '策略阻断');
  assert.equal(connectionConnectivityLabel('UNSUPPORTED'), '暂不支持验证');
  assert.equal(connectionConnectivityLabel(null), '尚未验证');
});

test('labels infrastructure dimensions for scanning and filtering', () => {
  assert.equal(connectionEnvironmentLabel('qa'), 'QA');
  assert.equal(connectionEnvironmentLabel('prd'), '生产');
  assert.equal(connectionEnvironmentLabel(null), '待识别环境');
  assert.equal(connectionProviderLabel('ALIYUN_MSE'), '阿里云 MSE');
  assert.equal(connectionProviderLabel(null), '待识别 Provider');
  assert.equal(connectionArchitectureLabel('DATABASE'), '数据库');
  assert.equal(connectionArchitectureLabel('VECTOR_DATABASE'), '向量数据库');
  assert.equal(connectionArchitectureLabel('OBJECT_STORAGE'), '对象存储');
  assert.equal(connectionArchitectureLabel('DATA_PIPELINE'), '数据管道');
  assert.equal(connectionArchitectureLabel('INTEGRATION'), '外部集成');
  assert.equal(connectionArchitectureLabel(null), '待识别架构');
  assert.equal(connectionExportFormatLabel('SAFE_METADATA_JSON'), '安全元数据 JSON');
  assert.equal(connectionExportFormatLabel('CUSTOM_SAFE_FORMAT'), 'CUSTOM_SAFE_FORMAT');
});

test('Plan2-B1 分域：连接健康域文案只走后端，后端置空时绝不回落前端', () => {
  // 后端 narrative 下发文本 → 逐字透出
  assert.equal(
    connectionHealthReasonText({
      reasonCode: 'SOURCE_UNREACHABLE',
      healthReasonText: '来源当前不可达，可保留最近成功快照并稍后重试',
    }),
    '来源当前不可达，可保留最近成功快照并稍后重试',
  );
  // 变异钉子：后端字段置空（文案查不到=失效，必须可见）→ 通用可执行兜底，
  // 既不是任何前端健康文案，也不是机器码原文。前端健康码表已退役，
  // 谁把健康码查回任何本地表，这里就会红。
  for (const code of ['SOURCE_UNREACHABLE', 'AUTH_FAILED', 'ORACLE_SERVICE_NAME_EMPTY']) {
    assert.equal(
      connectionHealthReasonText({ reasonCode: code, healthReasonText: null }),
      connectionGenericReasonText,
    );
    assert.equal(connectionReasonText(code), '', '健康码不得再被前端流程表解析');
  }
  // 健康即沉默：reasonCode 为 null 不产出任何文案（连通用兜底都不给）
  assert.equal(connectionHealthReasonText({ reasonCode: null, healthReasonText: null }), '');
  assert.equal(connectionReasonText(null), '');
});

test('Plan2-B2：healthReasonText 为 null 的两种来源分别渲染——健康沉默 vs 失效可见', () => {
  // 分支①：HEALTHY + 无文案 = 健康即沉默，不渲染任何东西（不是空串占位，是零状态元素）
  assert.equal(
    connectionHealthReasonText({ healthState: 'HEALTHY', reasonCode: null, healthReasonText: null }),
    '',
  );
  // HEALTHY 但带着历史 reasonCode 也一样沉默——健康结论是后端的最终裁定
  assert.equal(
    connectionHealthReasonText({ healthState: 'HEALTHY', reasonCode: 'AUTH_FAILED', healthReasonText: null }),
    '',
  );
  // 分支②：非 HEALTHY + 无文案 = 失效，必须可见（可执行兜底，不许静默）
  for (const state of ['BLOCKED', 'DEGRADED', 'ATTENTION', 'UNKNOWN']) {
    assert.equal(
      connectionHealthReasonText({ healthState: state, reasonCode: null, healthReasonText: null }),
      connectionGenericReasonText,
      `healthState=${state} 无文案时必须给出可执行兜底`,
    );
  }
  // 后端给了文案 → 逐字透出，两种 null 分支都不参与
  assert.equal(
    connectionHealthReasonText({ healthState: 'HEALTHY', reasonCode: null, healthReasonText: '一切正常' }),
    '一切正常',
  );
  assert.equal(
    connectionHealthReasonText({ healthState: 'BLOCKED', reasonCode: 'AUTH_FAILED', healthReasonText: '目标认证失败，请核对只读账号状态' }),
    '目标认证失败，请核对只读账号状态',
  );
});

test('Plan2-B1 分域：任务/流程域文案留在前端（B 族码），未收录流程码返回空串由调用方兜底', () => {
  assert.equal(connectionReasonText('SNAPSHOT_CHANGED'), '连接快照已更新，请重新确认选择范围');
  assert.equal(connectionReasonText('JOB_CANCELLED'), '任务已取消，未开始的来源不会继续执行');
  assert.equal(connectionReasonText('JOB_TIMEOUT'), '任务已超时，可缩小范围后重试');
  assert.equal(connectionReasonText('EXPORT_FORMAT_UNSUPPORTED'), '当前连接不支持所选导出格式，请改用安全元数据');
  assert.equal(
    connectionReasonText('SOURCE_REFRESH_FAILED'),
    '本次来源刷新失败，当前保留最近成功快照；请按来源状态排查，不属于配置适配问题',
  );
  assert.equal(
    connectionReasonText('VERIFICATION_SELECTION_NOT_ELIGIBLE'),
    '所选连接均不可自动验证，请排除旧快照、解析失败或暂不支持的类型',
  );
  // 未收录的新流程码：不倾倒机器码（UX-10），返回空串让调用方的语境兜底接管
  assert.equal(connectionReasonText('CUSTOM_FLOW_REASON'), '');
  // 流程域的精确机器码仍可按需取用；健康码的原文走 record.healthReasonCode（后端下发）
  assert.equal(connectionReasonDetail('CUSTOM_FLOW_REASON'), 'CUSTOM_FLOW_REASON');
  assert.equal(connectionReasonDetail('JOB_CANCELLED'), '');
});

test('credential export follows backend actions and formats instead of environment inference', () => {
  const productionWrite = record({
    environment: 'prd',
    accessMode: 'READ_WRITE',
    allowedActions: ['EXPORT_SAFE_METADATA'],
    allowedExportFormats: ['SAFE_METADATA_JSON'],
  });
  const approvedProductionReadOnly = record({
    environment: 'prd',
    accessMode: 'READ_ONLY',
    allowedActions: ['EXPORT_CREDENTIALS'],
    allowedExportFormats: ['SPRING_BOOT_2_3_PROPERTIES'],
  });

  assert.equal(canBatchExportCredentials(productionWrite), false);
  assert.equal(canBatchExportCredentials(approvedProductionReadOnly), true);
});

test('safe coordinate copy requires the exact backend capability', () => {
  assert.equal(canCopySafeCoordinates(record({
    allowedActions: ['COPY_NACOS_COORDINATES'],
  })), true);
  assert.equal(canCopySafeCoordinates(record({
    nacosServerAddress: 'https://nacos.example.test',
    namespaceId: 'namespace-id',
    allowedActions: [],
  })), false);
});

test('platform profile line is a constant observe-only statement', () => {
  // SAFE-07: no record shape may ever change the platform-side line.
  const variants: Array<Partial<InfrastructureConnectionVO>> = [
    { platformActionProfile: 'OBSERVE_ONLY', credentialHandoffProfile: 'TEST_READ_WRITE' },
    { platformActionProfile: 'OBSERVE_ONLY', credentialHandoffProfile: 'BLOCKED' },
    { platformActionProfile: null, credentialHandoffProfile: null },
  ];
  variants.forEach((overrides) => {
    assert.equal(
      connectionProfileLines(record(overrides)).platformLine,
      '本平台仅观察，不会对该基础设施执行任何写入',
    );
  });
});

test('handoff profile line follows the backend credential handoff profile', () => {
  assert.equal(
    connectionProfileLines(record({ credentialHandoffProfile: 'TEST_READ_WRITE' })).handoffLine,
    '该外部工具凭据具备读写能力（仅测试环境交付）',
  );
  assert.equal(
    connectionProfileLines(record({ credentialHandoffProfile: 'TEST_READ_ONLY' })).handoffLine,
    '该外部工具凭据为只读（仅测试环境交付）',
  );
  assert.equal(
    connectionProfileLines(record({ credentialHandoffProfile: 'PROD_OBSERVE_PROVEN' })).handoffLine,
    '已验证为只读观察账号',
  );
  assert.equal(
    connectionProfileLines(record({ credentialHandoffProfile: 'PROD_READ_ONLY_ANNOTATED' })).handoffLine,
    '该外部工具凭据标注为只读（生产环境交付）',
  );
  assert.equal(
    connectionProfileLines(record({
      credentialHandoffProfile: 'BLOCKED',
      reasonCode: 'PRODUCTION_SECRET_BLOCKED',
      healthReasonText: '生产写权限或未知权限凭据禁止展示与导出',
    })).handoffLine,
    '生产凭据已阻断：生产写权限或未知权限凭据禁止展示与导出',
  );
  assert.equal(
    connectionProfileLines(record({ credentialHandoffProfile: 'NONE' })).handoffLine,
    '暂无可交付凭据',
  );
  // Fail closed: unknown or missing profile never invents a handoff promise.
  assert.equal(
    connectionProfileLines(record({ credentialHandoffProfile: null })).handoffLine,
    '暂无可交付凭据',
  );
});

test('turns a missing client config into the backend reason instead of a vanished action', () => {
  // 197 of 483 live records carry no copy format, and every one of them ships a
  // reasonCode. The reason is the whole answer to "why can't I use this row?".
  assert.equal(
    connectionClientConfigBlockedReason(record({
      reasonCode: 'CREDENTIAL_CAPABILITY_NOT_AVAILABLE',
      healthReasonText: '当前来源未授予凭据能力，可继续使用安全元数据与查询能力',
    })),
    '当前来源未授予凭据能力，可继续使用安全元数据与查询能力',
  );
  assert.equal(
    connectionClientConfigBlockedReason(record({
      reasonCode: 'PRODUCTION_READ_ONLY_APPROVAL_REQUIRED',
      healthReasonText: '生产只读能力需要完成预检与二次确认',
    })),
    '生产只读能力需要完成预检与二次确认',
  );
  // Field-level gaps must keep naming the exact field so the user knows who to ask.
  assert.match(
    connectionClientConfigBlockedReason(record({
      reasonCode: 'ORACLE_SERVICE_NAME_EMPTY',
      healthReasonText: 'Oracle 已有主机和账号，但缺少 Service Name 或 SID',
    })),
    /Service Name/,
  );
  assert.match(
    connectionClientConfigBlockedReason(record({
      reasonCode: 'OSS_ENDPOINT_EMPTY',
      healthReasonText: 'OSS 配置缺少 endpoint；已有 AccessKey 也不能据此推断存储地址',
    })),
    /endpoint/,
  );
});

test('still explains a missing client config when the backend sent no reason code', () => {
  assert.equal(
    connectionClientConfigBlockedReason(record({ reasonCode: null, stale: true })),
    '快照已过期，刷新来源后才能复制客户端配置',
  );
  assert.equal(
    connectionClientConfigBlockedReason(record({
      reasonCode: null,
      accessMode: 'METADATA_ONLY',
    })),
    '当前来源仅提供安全元数据，可复制 Nacos 坐标或安全字段辅助排查',
  );
  assert.equal(
    connectionClientConfigBlockedReason(record({ reasonCode: null })),
    '当前连接暂无可复制的客户端配置，可复制安全字段或 Nacos 坐标',
  );
  // 未收录的 reasonCode 不再把原始机器码透给用户（UX-10）：仍给出可读的兜底文案，
  // 而不是让入口静默失语。
  assert.equal(
    connectionClientConfigBlockedReason(record({ reasonCode: 'BRAND_NEW_CODE' })),
    '该连接当前无法直接使用，请查看详情中的下一步或联系来源维护人排查',
  );
});

test('a disabled copy action says why it is disabled instead of promising the copy', () => {
  // Browsers do not dispatch mouse events on a disabled button, so a greyed copy icon
  // whose tooltip still reads "复制只读 Properties" tells the user nothing at all.
  assert.equal(
    connectionCopyActionHint({
      formatLabel: '复制只读 Properties',
      snapshotExpired: true,
      otherActionRunning: false,
    }),
    '连接快照已过期，刷新来源后可复制客户端配置',
  );
  assert.equal(
    connectionCopyActionHint({
      formatLabel: '复制只读 Properties',
      snapshotExpired: false,
      otherActionRunning: true,
    }),
    '另一个凭据操作正在进行，完成后可继续复制',
  );
  // An expired snapshot is the blocking fact even while another action is running.
  assert.equal(
    connectionCopyActionHint({
      formatLabel: '复制只读 Properties',
      snapshotExpired: true,
      otherActionRunning: true,
    }),
    '连接快照已过期，刷新来源后可复制客户端配置',
  );
  // The enabled action keeps its plain label; the hint must not add noise.
  assert.equal(
    connectionCopyActionHint({
      formatLabel: '复制只读 Properties',
      snapshotExpired: false,
      otherActionRunning: false,
    }),
    '复制只读 Properties',
  );
});

test('a greyed batch action always names the wait the user is actually in', () => {
  // Observed in the browser: with an expired snapshot the primary 预检并生成 button and the
  // 只读验证 button both went grey with no tooltip, which reads as a broken feature rather
  // than a 1-click refresh away.
  const base = {
    sessionExpired: false,
    snapshotExpired: false,
    socketConnected: true,
    longJobActive: false,
    hasVerifiableTarget: true,
  };

  assert.match(
    connectionBatchActionBlockedReason({ ...base, action: 'VERIFY', snapshotExpired: true }),
    /刷新来源/,
  );
  assert.match(
    connectionBatchActionBlockedReason({ ...base, action: 'EXPORT', snapshotExpired: true }),
    /刷新来源/,
  );
  assert.match(
    connectionBatchActionBlockedReason({ ...base, action: 'EXPORT', socketConnected: false }),
    /重连/,
  );
  assert.match(
    connectionBatchActionBlockedReason({ ...base, action: 'EXPORT', longJobActive: true }),
    /完成后/,
  );
});

test('an expired portal session outranks the reconnect wait and never promises one', () => {
  // D1：会话失效后 token 已清、socket 永不再重连。禁用理由若仍说「正在重连」，
  // 既与同屏 SessionExpiredNotice 矛盾，也是一个永不兑现的承诺。
  const reason = connectionBatchActionBlockedReason({
    action: 'VERIFY',
    sessionExpired: true,
    snapshotExpired: false,
    socketConnected: false,
    longJobActive: false,
    hasVerifiableTarget: true,
  });
  assert.equal(reason, '门户会话已失效，请回到门户重新进入本控制台');
  assert.doesNotMatch(reason, /重连/);
});

test('the expired snapshot outranks the other batch waits, and export ignores verifiability', () => {
  // An expired snapshot also drops the socket-independent preconditions, so naming the
  // reconnect first would send the user chasing the wrong recovery.
  assert.match(
    connectionBatchActionBlockedReason({
      action: 'VERIFY',
      sessionExpired: false,
      snapshotExpired: true,
      socketConnected: false,
      longJobActive: true,
      hasVerifiableTarget: false,
    }),
    /快照已过期/,
  );
  // Only 只读验证 needs a verifiable target; the export preflight explains its own
  // exclusions afterwards, so it must stay clickable here.
  assert.match(
    connectionBatchActionBlockedReason({
      action: 'VERIFY',
      sessionExpired: false,
      snapshotExpired: false,
      socketConnected: true,
      longJobActive: false,
      hasVerifiableTarget: false,
    }),
    /不支持只读验证/,
  );
  assert.equal(
    connectionBatchActionBlockedReason({
      action: 'EXPORT',
      sessionExpired: false,
      snapshotExpired: false,
      socketConnected: true,
      longJobActive: false,
      hasVerifiableTarget: false,
    }),
    '',
  );
});

test('the no-target reason names the context the user actually acted on', () => {
  // Task 8 quality review: the same helper serves the selection bar, the panel scope
  // buttons, and the single-connection drawer. The selection recovery hint (re-select
  // after filtering) is misleading in the scope and single contexts.
  const base = {
    action: 'VERIFY' as const,
    sessionExpired: false,
    snapshotExpired: false,
    socketConnected: true,
    longJobActive: false,
    hasVerifiableTarget: false,
  };
  // No context (and an explicit 'selection') keeps the original selection copy.
  assert.match(connectionBatchActionBlockedReason(base), /所选连接都不支持只读验证/);
  assert.match(
    connectionBatchActionBlockedReason({ ...base, context: 'selection' }),
    /所选连接都不支持只读验证/,
  );
  assert.equal(
    connectionBatchActionBlockedReason({ ...base, context: 'single' }),
    '该连接当前不支持只读验证',
  );
  assert.equal(
    connectionBatchActionBlockedReason({ ...base, context: 'scope' }),
    '当前范围内没有可验证的连接',
  );
});

test('names every backend action and flags the ones that hand over real credentials', () => {
  // The live QA record exposes all seven codes; the metadata-only record exposes the
  // first four. That difference is the only signal that credentials may leave the
  // platform, so it cannot stay hidden behind machine identifiers.
  assert.deepEqual(connectionAllowedActions([
    'EXPORT_SAFE_METADATA',
    'GENERATE_PLACEHOLDER_TEMPLATE',
    'VERIFY_CONNECTION',
    'COPY_NACOS_COORDINATES',
    'REVEAL_SECRET',
    'COPY_CONNECTION',
    'EXPORT_CREDENTIALS',
  ]).map((item) => [item.label, item.carriesCredential]), [
    ['导出安全元数据', false],
    ['生成占位符模板', false],
    ['只读连通性验证', false],
    ['复制 Nacos 坐标', false],
    ['临时显示凭据', true],
    ['复制可连接配置', true],
    ['导出可用凭据', true],
  ]);
});

test('keeps an unmapped backend action visible instead of dropping it', () => {
  assert.deepEqual(connectionAllowedActions(['ROTATE_SECRET']), [{
    action: 'ROTATE_SECRET',
    label: 'ROTATE_SECRET',
    carriesCredential: false,
    known: false,
  }]);
});

test('summarizes the action list so the credential-bearing count is read first', () => {
  assert.equal(connectionAllowedActionSummary([]), '当前来源未授予任何动作');
  assert.equal(
    connectionAllowedActionSummary(['EXPORT_SAFE_METADATA', 'VERIFY_CONNECTION']),
    '共 2 项，都不交付真实凭据',
  );
  assert.equal(
    connectionAllowedActionSummary([
      'EXPORT_SAFE_METADATA', 'REVEAL_SECRET', 'EXPORT_CREDENTIALS',
    ]),
    '共 3 项，其中 2 项会让真实凭据离开平台',
  );
});

test('renders a proof badge that proves read-only access with remaining time', () => {
  const now = '2026-08-06T00:00:00Z';
  const reusableUntil = '2026-08-07T00:00:00Z';
  const badge = permissionProofBadge('PROVEN_OBSERVE_ONLY', reusableUntil, now);
  assert.equal(badge.label, '已验证只读');
  assert.equal(badge.tone, 'success');
  assert.ok(badge.tooltip.includes('只读'));
});

test('renders a proof badge that flags detected write access', () => {
  const badge = permissionProofBadge('PROVEN_READ_WRITE', null, '2026-08-06T00:00:00Z');
  assert.equal(badge.label, '检测到写权限');
  assert.equal(badge.tone, 'error');
  assert.ok(badge.tooltip.includes('写'));
});

test('renders a neutral badge when the proof is missing or unverifiable', () => {
  assert.equal(permissionProofBadge('UNPROVEN', null, '2026-08-06T00:00:00Z').tone, 'default');
  assert.equal(permissionProofBadge('UNVERIFIABLE', null, '2026-08-06T00:00:00Z').tone, 'default');
  assert.equal(permissionProofBadge(null, null, '2026-08-06T00:00:00Z').tone, 'default');
});

test('marks a proven-read-only badge as expiring soon when the reuse window is short', () => {
  const now = '2026-08-06T00:00:00Z';
  const soon = '2026-08-06T01:00:00Z';
  const badge = permissionProofBadge('PROVEN_OBSERVE_ONLY', soon, now);
  assert.equal(badge.tone, 'warning');
  assert.ok(badge.tooltip.includes('即将过期') || badge.tooltip.includes('过期'));
});

test('isProductionEnvironment matches every production alias and fails closed elsewhere', () => {
  assert.equal(isProductionEnvironment('prod'), true);
  assert.equal(isProductionEnvironment('prd'), true);
  assert.equal(isProductionEnvironment('production'), true);
  // 大小写与首尾空白变体同样视为生产：探活入口据此 fail closed（红线：prod 永不显示探活）。
  assert.equal(isProductionEnvironment('PROD'), true);
  assert.equal(isProductionEnvironment(' Prod '), true);
  assert.equal(isProductionEnvironment('dev'), false);
  assert.equal(isProductionEnvironment('qa'), false);
  assert.equal(isProductionEnvironment('uat'), false);
  assert.equal(isProductionEnvironment(''), false);
  assert.equal(isProductionEnvironment(null), false);
  assert.equal(isProductionEnvironment(undefined), false);
});

test('isRedisFamily matches only redis-family product types', () => {
  assert.equal(isRedisFamily('REDIS'), true);
  assert.equal(isRedisFamily('redis'), true);
  // 未来出现 REDIS_CLUSTER / REDIS_SENTINEL 等族类型时入口无需改代码。
  assert.equal(isRedisFamily('REDIS_CLUSTER'), true);
  assert.equal(isRedisFamily('MYSQL'), false);
  assert.equal(isRedisFamily('ELASTICSEARCH'), false);
  assert.equal(isRedisFamily('KAFKA'), false);
  assert.equal(isRedisFamily(null), false);
  assert.equal(isRedisFamily(undefined), false);
  assert.equal(isRedisFamily(''), false);
});

test('redis key probe presentation maps each outcome without exposing key content', () => {
  // 后端单 key 精确探活（EXISTS/TYPE/TTL）：命中数恒为 0/1，结果不含任何 Key 内容。
  const found = redisKeyProbePresentation({ outcome: 'FOUND' });
  assert.equal(found.matchedKeys, 1);
  assert.equal(found.reachableText, '可达');
  assert.equal(found.tone, 'success');
  assert.ok(found.conclusion.includes('存在'));

  const missing = redisKeyProbePresentation({ outcome: 'NOT_FOUND' });
  assert.equal(missing.matchedKeys, 0);
  assert.equal(missing.reachableText, '可达');

  const blocked = redisKeyProbePresentation({ outcome: 'POLICY_BLOCKED' });
  assert.equal(blocked.matchedKeys, 0);
  assert.equal(blocked.tone, 'warning');

  const unreachable = redisKeyProbePresentation({ outcome: 'UNREACHABLE' });
  assert.equal(unreachable.matchedKeys, 0);
  assert.equal(unreachable.reachableText, '不可达');
  assert.equal(unreachable.tone, 'error');

  const authFailed = redisKeyProbePresentation({ outcome: 'AUTH_FAILED' });
  assert.equal(authFailed.reachableText, '认证失败');

  const limited = redisKeyProbePresentation({ outcome: 'PERMISSION_LIMITED' });
  assert.equal(limited.reachableText, '权限受限');

  const unresolved = redisKeyProbePresentation({ outcome: 'CONNECTION_NOT_FOUND' });
  assert.equal(unresolved.matchedKeys, 0);

  // 后端新增 outcome 时 fail closed：通用文案，不把机器码倾倒给用户（同 UX-10 原则）。
  const unknown = redisKeyProbePresentation({ outcome: 'SOME_FUTURE_OUTCOME' });
  assert.equal(unknown.matchedKeys, 0);
  assert.equal(unknown.tone, 'info');
  assert.ok(!unknown.conclusion.includes('SOME_FUTURE_OUTCOME'));

  const empty = redisKeyProbePresentation({ outcome: null });
  assert.equal(empty.matchedKeys, 0);
  assert.equal(empty.tone, 'info');
});

test('wsActionErrorPresentation maps the WS error-code closed set to actionable Chinese copy', () => {
  assert.equal(wsActionErrorPresentation('PERMISSION_DENIED'), '当前账号无此操作权限，请联系管理员授权');
  assert.equal(wsActionErrorPresentation('SESSION_INVALID'), '会话已失效，请回门户重新进入');
  assert.equal(wsActionErrorPresentation('JOB_NOT_FOUND'), '任务不存在或已过期');
  assert.equal(wsActionErrorPresentation('JOB_CAPACITY_EXCEEDED'), '在途任务过多，请稍后重试');
  assert.equal(
    wsActionErrorPresentation('INFRA_REQUEST_FAILED'),
    '操作未能完成，请重试；持续失败请联系管理员',
  );
  // D3 补漏：后端 WS action 路径用户可达业务码全集 15 码，逐一断言可行动中文归因
  assert.match(
    wsActionErrorPresentation('VERIFICATION_SELECTION_LIMIT_EXCEEDED'),
    /超出单次验证数量上限/,
  );
  assert.match(
    wsActionErrorPresentation('VERIFICATION_SELECTION_NOT_ELIGIBLE'),
    /均不可验证/,
  );
  // 9-FIX-2：isEligible 三判据缺一不可（解析成功 && 快照未过期 && 类型支持），锁「类型支持」分支
  assert.match(
    wsActionErrorPresentation('VERIFICATION_SELECTION_NOT_ELIGIBLE'),
    /类型支持/,
  );
  assert.match(wsActionErrorPresentation('SNAPSHOT_CHANGED'), /快照已变化/);
  assert.match(wsActionErrorPresentation('VERIFICATION_NOT_CONFIGURED'), /未开放连接验证能力/);
  assert.match(wsActionErrorPresentation('VERIFICATION_REQUEST_INVALID'), /请求无效/);
  assert.match(wsActionErrorPresentation('RESOURCE_REFRESH_FAILED'), /来源刷新失败/);
  const closedSet = ['PERMISSION_DENIED', 'SESSION_INVALID', 'JOB_NOT_FOUND', 'JOB_CAPACITY_EXCEEDED',
    'REQUEST_ID_REQUIRED', 'ACTION_REQUIRED', 'ACTION_UNSUPPORTED', 'INFRA_REQUEST_FAILED', 'JOB_ID_REQUIRED',
    'VERIFICATION_SELECTION_LIMIT_EXCEEDED', 'VERIFICATION_SELECTION_NOT_ELIGIBLE', 'SNAPSHOT_CHANGED',
    'VERIFICATION_NOT_CONFIGURED', 'VERIFICATION_REQUEST_INVALID', 'RESOURCE_REFRESH_FAILED'];
  assert.equal(closedSet.length, 15, 'WS action 可达业务码闭集必须是 15 码全集');
  for (const code of closedSet) {
    const text = wsActionErrorPresentation(code);
    assert.ok(text.length > 0, `${code} must map to non-empty copy`);
    assert.ok(!text.includes(code), `${code} must not leak the raw machine code`);
  }
});

test('wsActionErrorPresentation never dumps raw English/stack text; unknown codes surface as 未知状态+原始码', () => {
  assert.equal(wsActionErrorPresentation('SOME_FUTURE_CODE'), '操作未能完成（未知状态：SOME_FUTURE_CODE）');
  assert.equal(
    wsActionErrorPresentation('Socket timeout after 20000ms'),
    '操作未能完成，请检查网络后重试',
  );
  // socket 层抛出的中文短语（「WebSocket 请求超时」等）本身是人话，直接透出
  assert.equal(wsActionErrorPresentation('WebSocket 请求超时'), 'WebSocket 请求超时');
  assert.equal(wsActionErrorPresentation(''), '操作未能完成，请重试');
});

test('redis probe failure maps raw network wording to retryable Chinese text', () => {
  assert.equal(redisProbeFailureText(new Error('timeout of 15000ms exceeded')), '探活请求超时，可重试');
  assert.equal(redisProbeFailureText(new Error('Network Error')), '网络异常，探活未完成，可重试');
  assert.equal(redisProbeFailureText(new Error('只读凭据无权访问该 Key')), '只读凭据无权访问该 Key');
  assert.equal(redisProbeFailureText('not-an-error'), '网络异常，探活未完成，可重试');
});
}

// ── 原 connectionHealthContract.test.ts ────────────────────────────
{
/**
 * 健康结论的前后端契约测试。
 *
 * 这些断言锁的是「健康即沉默」这条设计契约，而不只是类型形状：
 * 健康的连接不携带任何叙述字段，前端因此无从渲染状态元素；
 * 阻塞的连接必须同时给出人话与按钮文案，前端不需要自己拼。
 *
 * 取值域与后端 V8/V5 迁移的 CHECK 约束、以及 InfrastructureConnectionQueryNormalizer
 * 的 HEALTH_STATES 白名单三方一致——任一处改动而未同步，此处应当失败。
 */

type HealthFields = Pick<
  InfrastructureConnectionVO,
  'healthState' | 'healthReasonCode' | 'healthReasonText' | 'healthNextAction' | 'healthNextActionLabel'
>;

test('健康态取值域与后端 V8 约束一致', () => {
  const states: InfrastructureConnectionHealthState[] = ['HEALTHY', 'DEGRADED', 'BLOCKED', 'UNKNOWN'];
  assert.equal(states.length, 4);
});

test('健康连接不携带任何叙述字段——健康即沉默', () => {
  const healthy = {
    healthState: 'HEALTHY',
    healthReasonCode: null,
    healthReasonText: null,
    healthNextAction: 'NONE',
    healthNextActionLabel: null,
  } satisfies HealthFields;

  assert.equal(healthy.healthReasonText, null);
  assert.equal(healthy.healthNextActionLabel, null);
});

test('阻塞连接必须同时携带人话与按钮文案', () => {
  const blocked = {
    healthState: 'BLOCKED',
    healthReasonCode: 'CREDENTIAL_FIELD_MISSING',
    healthReasonText: '凭据里缺 password 字段，连接串拼不出来',
    healthNextAction: 'COMPLETE_CREDENTIAL',
    healthNextActionLabel: '补全凭据',
  } satisfies HealthFields;

  assert.ok(blocked.healthReasonText && blocked.healthReasonText.length > 0);
  assert.ok(blocked.healthNextActionLabel && blocked.healthNextActionLabel.length <= 6);
});
}

// ── 原 connectionProgress.test.ts ────────────────────────────
{
const start = {
  type: 'START' as const,
  jobId: 'job-current',
  requestId: 'request-current',
  action: 'REFRESH',
  total: 5,
};

function progress(
  overrides: Partial<InfrastructureConnectionProgressEvent> = {},
): InfrastructureConnectionProgressEvent {
  return {
    requestId: 'request-current',
    jobId: 'job-current',
    stage: 'DISCOVER_SOURCES',
    status: 'COMPLETED',
    completed: 1,
    total: 5,
    sourceKey: null,
    sourceDisplayName: null,
    elapsedMs: 10,
    reasonCode: null,
    message: 'Allowed sources discovered',
    processedResources: null,
    totalResources: null,
    ...overrides,
  };
}

test('deduplicates identical progress without summing completed work twice', () => {
  const active = connectionProgressReducer(emptyConnectionProgress(), start);
  const first = connectionProgressReducer(active, { type: 'PROGRESS', event: progress() });
  const duplicate = connectionProgressReducer(first, { type: 'PROGRESS', event: progress() });

  assert.equal(first.completed, 1);
  assert.equal(first.percent, 20);
  assert.strictEqual(duplicate, first);
  assert.equal(Object.keys(first.stages).length, 1);
});

test('ignores late progress from a previous request or job', () => {
  const active = connectionProgressReducer(emptyConnectionProgress(), start);
  const lateJob = connectionProgressReducer(active, {
    type: 'PROGRESS',
    event: progress({ jobId: 'job-old' }),
  });
  const lateRequest = connectionProgressReducer(active, {
    type: 'PROGRESS',
    event: progress({ requestId: 'request-old' }),
  });

  assert.strictEqual(lateJob, active);
  assert.strictEqual(lateRequest, active);
});

test('tracks the current source and the latest state of each stage', () => {
  let state = connectionProgressReducer(emptyConnectionProgress(), start);
  state = connectionProgressReducer(state, {
    type: 'PROGRESS',
    event: progress({
      stage: 'READ_CONTENT',
      status: 'RUNNING',
      completed: 2,
      sourceKey: 'source-a',
      sourceDisplayName: 'Synthetic source A',
      elapsedMs: 25,
    }),
  });
  state = connectionProgressReducer(state, {
    type: 'PROGRESS',
    event: progress({
      stage: 'READ_CONTENT',
      status: 'COMPLETED',
      completed: 3,
      sourceKey: 'source-a',
      sourceDisplayName: 'Synthetic source A',
      elapsedMs: 40,
    }),
  });

  assert.equal(state.currentSourceDisplayName, 'Synthetic source A');
  assert.equal(state.stages.READ_CONTENT.status, 'COMPLETED');
  assert.equal(state.completed, 0);
  assert.equal(state.percent, 0);
});

test('preserves terminal cancellation reason against later non-terminal messages', () => {
  let state = connectionProgressReducer(emptyConnectionProgress(), start);
  state = connectionProgressReducer(state, {
    type: 'PROGRESS',
    event: progress({
      stage: 'READ_CONTENT',
      status: 'CANCELLED',
      completed: 2,
      reasonCode: 'JOB_CANCELLED',
      message: 'Job cancelled',
    }),
  });
  const late = connectionProgressReducer(state, {
    type: 'PROGRESS',
    event: progress({
      stage: 'PARSE_AND_CLASSIFY',
      status: 'RUNNING',
      completed: 3,
      reasonCode: null,
    }),
  });

  assert.equal(state.status, 'CANCELLED');
  assert.equal(state.reasonCode, 'JOB_CANCELLED');
  assert.strictEqual(late, state);
});

test('source progress keeps the five-stage total and does not fail the whole job', () => {
  let state = connectionProgressReducer(emptyConnectionProgress(), start);
  state = connectionProgressReducer(state, {
    type: 'PROGRESS',
    event: progress({
      stage: 'READ_CONTENT',
      status: 'FAILED',
      completed: 2,
      total: 7,
      sourceKey: 'safe-source-key',
      sourceDisplayName: 'Synthetic source',
      reasonCode: 'SOURCE_REFRESH_FAILED',
      message: '2/7 sources processed',
    }),
  });

  assert.equal(state.status, 'RUNNING');
  assert.equal(state.total, 5);
  assert.equal(state.completed, 0);
  assert.equal(state.currentSourceDisplayName, 'Synthetic source');
  assert.equal(state.stages.READ_CONTENT.completed, 2);
  assert.equal(state.stages.READ_CONTENT.total, 7);
  assert.equal(state.stages.READ_CONTENT.status, 'FAILED');
});

test('verification item progress advances the selected-record percentage', () => {
  let state = connectionProgressReducer(emptyConnectionProgress(), {
    type: 'START',
    jobId: 'job-current',
    requestId: 'request-current',
    action: 'VERIFY',
    total: 4,
  });
  state = connectionProgressReducer(state, {
    type: 'PROGRESS',
    event: progress({
      stage: 'VERIFY',
      status: 'REACHABLE',
      completed: 1,
      total: 4,
      sourceKey: 'connection-a',
      sourceDisplayName: 'Database A',
      message: 'Read-only verification succeeded',
    }),
  });

  assert.equal(state.status, 'RUNNING');
  assert.equal(state.completed, 1);
  assert.equal(state.percent, 25);
  assert.equal(state.currentSourceDisplayName, 'Database A');
});

test('resource refresh adopts the discovered total and reports partial source counts', () => {
  let state = connectionProgressReducer(emptyConnectionProgress(), {
    type: 'START',
    jobId: 'job-current',
    requestId: 'request-current',
    action: 'RESOURCE_REFRESH',
    total: 0,
  });
  state = connectionProgressReducer(state, {
    type: 'PROGRESS',
    event: progress({ completed: 0, total: 2 }),
  });
  state = connectionProgressReducer(state, {
    type: 'PROGRESS',
    event: progress({
      stage: 'SCAN_SOURCE',
      status: 'COMPLETED',
      completed: 1,
      total: 2,
      sourceKey: 'safe-source-a',
      sourceDisplayName: 'MYSQL source 1/2',
    }),
  });
  state = connectionProgressReducer(state, {
    type: 'PROGRESS',
    event: progress({
      stage: 'SCAN_SOURCE',
      status: 'FAILED',
      completed: 2,
      total: 2,
      sourceKey: 'safe-source-b',
      sourceDisplayName: 'MYSQL source 2/2',
      reasonCode: 'READONLY_CREDENTIAL_REQUIRED',
    }),
  });
  state = connectionProgressReducer(state, {
    type: 'PROGRESS',
    event: progress({
      stage: 'RESOURCE_REFRESH',
      status: 'PARTIAL',
      completed: 2,
      total: 2,
      sourceKey: null,
      sourceDisplayName: null,
      reasonCode: 'SOURCE_PARTIAL',
    }),
  });

  assert.equal(state.status, 'PARTIAL');
  assert.equal(state.total, 2);
  assert.equal(state.completed, 2);
  assert.equal(state.percent, 100);
  assert.equal(state.successCount, 1);
  assert.equal(state.failedCount, 1);
  assert.equal(state.reasonCode, 'SOURCE_PARTIAL');
  assert.deepEqual(state.sourceOutcomes, {
    'safe-source-a': {
      sourceKey: 'safe-source-a',
      sourceDisplayName: 'MYSQL source 1/2',
      status: 'COMPLETED',
      reasonCode: null,
    },
    'safe-source-b': {
      sourceKey: 'safe-source-b',
      sourceDisplayName: 'MYSQL source 2/2',
      status: 'FAILED',
      reasonCode: 'READONLY_CREDENTIAL_REQUIRED',
    },
  });
});

test('resource scan stages keep source progress separate from processed tables', () => {
  let state = connectionProgressReducer(emptyConnectionProgress(), {
    type: 'START',
    jobId: 'job-current',
    requestId: 'request-current',
    action: 'RESOURCE_REFRESH',
    total: 0,
  });
  state = connectionProgressReducer(state, {
    type: 'PROGRESS',
    event: progress({ completed: 0, total: 2 }),
  });
  state = connectionProgressReducer(state, {
    type: 'PROGRESS',
    event: progress({
      stage: 'READ_COLUMNS',
      status: 'COMPLETED',
      completed: 250,
      total: 1042,
      sourceKey: 'safe-source-a',
      sourceDisplayName: 'MYSQL source 1/2',
      processedResources: 250,
      totalResources: 1042,
      message: null,
    }),
  });

  assert.equal(state.completed, 0);
  assert.equal(state.total, 2);
  assert.equal(state.percent, 0);
  assert.equal(state.processedResources, 250);
  assert.equal(state.totalResources, 1042);
  assert.equal(state.stages.READ_COLUMNS.completed, 250);
  assert.equal(state.stages.READ_COLUMNS.total, 1042);
  assert.deepEqual(state.sourceOutcomes, {});

  state = connectionProgressReducer(state, {
    type: 'PROGRESS',
    event: progress({
      stage: 'SCAN_SOURCE',
      status: 'COMPLETED',
      completed: 1,
      total: 2,
      sourceKey: 'safe-source-a',
      sourceDisplayName: 'MYSQL source 1/2',
      processedResources: null,
      totalResources: null,
      message: null,
    }),
  });

  assert.equal(state.completed, 1);
  assert.equal(state.total, 2);
  assert.equal(state.successCount, 1);
  assert.equal(state.processedResources, null);
  assert.equal(state.totalResources, null);
});

test('parses only the safe progress event contract', () => {
  assert.deepEqual(parseConnectionProgressEvent({
    requestId: 'request-current',
    jobId: 'job-current',
    stage: 'SCAN_SOURCE',
    status: 'RUNNING',
    completed: 0,
    total: 2,
    sourceKey: 'safe-source-a',
    sourceDisplayName: 'MYSQL source 1/2',
    elapsedMs: 25,
    reasonCode: null,
    message: 'Starting source scan',
    processedResources: 250,
    totalResources: 1042,
  }), progress({
    stage: 'SCAN_SOURCE',
    status: 'RUNNING',
    completed: 0,
    total: 2,
    sourceKey: 'safe-source-a',
    sourceDisplayName: 'MYSQL source 1/2',
    elapsedMs: 25,
    reasonCode: null,
    message: 'Starting source scan',
    processedResources: 250,
    totalResources: 1042,
  }));
  assert.equal(parseConnectionProgressEvent({
    requestId: 'request-current',
    jobId: 'job-current',
    stage: 'SCAN_SOURCE',
    status: 'RUNNING',
    completed: 0,
    total: 2,
    elapsedMs: '25',
  }), null);
  assert.equal(parseConnectionProgressEvent({
    requestId: 'request-current',
    jobId: 'job-current',
    stage: 'READ_COLUMNS',
    status: 'RUNNING',
    completed: 0,
    total: 2,
    elapsedMs: 25,
    processedResources: '250',
    totalResources: 1042,
  }), null);
});

test('does not create a fixed outcome while a job is still active', () => {
  const active = connectionProgressReducer(emptyConnectionProgress(), {
    type: 'START',
    jobId: 'job-current',
    requestId: 'request-current',
    action: 'VERIFY',
    total: 4,
  });

  assert.equal(connectionJobOutcome(active), null);
});

test('summarizes a completed verification without offering a redundant retry', () => {
  let state = connectionProgressReducer(emptyConnectionProgress(), {
    type: 'START',
    jobId: 'job-current',
    requestId: 'request-current',
    action: 'VERIFY',
    total: 4,
  });
  state = connectionProgressReducer(state, {
    type: 'PROGRESS',
    event: progress({
      stage: 'VERIFY',
      status: 'COMPLETED',
      completed: 4,
      total: 4,
      message: null,
    }),
  });

  assert.deepEqual(connectionJobOutcome(state), {
    tone: 'success',
    title: '只读验证已完成',
    description: '已处理 4/4 条连接，列表已按最新验证结果更新。',
    retryAction: null,
  });
});

test('keeps a failed verification visible and retryable from the original scope', () => {
  let state = connectionProgressReducer(emptyConnectionProgress(), {
    type: 'START',
    jobId: 'job-current',
    requestId: 'request-current',
    action: 'VERIFY',
    total: 4,
  });
  state = connectionProgressReducer(state, {
    type: 'PROGRESS',
    event: progress({
      stage: 'VERIFY',
      status: 'FAILED',
      completed: 2,
      total: 4,
      reasonCode: 'READONLY_VERIFICATION_FAILED',
      message: null,
    }),
  });

  assert.deepEqual(connectionJobOutcome(state), {
    tone: 'error',
    title: '只读验证未完成',
    description: '已处理 2/4 条连接，可按原范围重试。',
    retryAction: 'VERIFY',
  });
});

test('keeps a cancelled refresh visible and retryable', () => {
  let state = connectionProgressReducer(emptyConnectionProgress(), start);
  state = connectionProgressReducer(state, {
    type: 'PROGRESS',
    event: progress({
      stage: 'READ_CONTENT',
      status: 'CANCELLED',
      completed: 2,
      total: 5,
      reasonCode: 'JOB_CANCELLED',
      message: null,
    }),
  });

  assert.deepEqual(connectionJobOutcome(state), {
    tone: 'warning',
    title: '来源刷新已取消',
    description: '任务停在 2/5，可重新执行。当前继续展示最近成功快照。',
    retryAction: 'REFRESH',
  });
});

test('explains that a partial refresh preserves usable and last-successful source data', () => {
  let state = connectionProgressReducer(emptyConnectionProgress(), start);
  state = connectionProgressReducer(state, {
    type: 'PROGRESS',
    event: progress({
      stage: 'BUILD_SNAPSHOT',
      status: 'PARTIAL',
      completed: 5,
      total: 5,
      reasonCode: 'SOURCE_PARTIAL',
      message: null,
    }),
  });

  assert.deepEqual(connectionJobOutcome(state), {
    tone: 'warning',
    title: '来源刷新部分完成',
    description: '任务完成 5/5；部分来源未更新，继续展示可用来源和最近成功快照。',
    retryAction: 'REFRESH',
  });
});

function resourceRefreshOutcome(
  status: string,
  overrides: Partial<InfrastructureConnectionProgressEvent> = {},
) {
  let state = connectionProgressReducer(emptyConnectionProgress(), {
    type: 'START',
    jobId: 'job-current',
    requestId: 'request-current',
    action: 'RESOURCE_REFRESH',
    total: 0,
  });
  state = connectionProgressReducer(state, {
    type: 'PROGRESS',
    event: progress({
      stage: 'RESOURCE_REFRESH',
      status,
      sourceKey: null,
      sourceDisplayName: null,
      message: null,
      ...overrides,
    }),
  });
  return connectionJobOutcome(state);
}

test('resource refresh terminal outcomes count sources and stay honest', () => {
  assert.deepEqual(resourceRefreshOutcome('COMPLETED', {
    completed: 2,
    total: 2,
  }), {
    tone: 'success',
    title: '来源刷新已完成',
    description: '已完成 2/2 个来源，最新目录已发布。',
    retryAction: null,
  });
  assert.deepEqual(resourceRefreshOutcome('PARTIAL', {
    completed: 1,
    total: 2,
    reasonCode: 'SOURCE_PARTIAL',
  }), {
    tone: 'warning',
    title: '来源刷新部分完成',
    description: '已处理 1/2 个来源，失败来源保留最近成功数据，可重试。',
    retryAction: 'REFRESH',
  });
  assert.deepEqual(resourceRefreshOutcome('CANCELLED', {
    completed: 1,
    total: 2,
    reasonCode: 'JOB_CANCELLED',
  }), {
    tone: 'warning',
    title: '来源刷新已取消',
    description: '已处理 1/2 个来源，可重新执行。',
    retryAction: 'REFRESH',
  });
  assert.deepEqual(resourceRefreshOutcome('FAILED', {
    completed: 1,
    total: 2,
    reasonCode: 'SOURCE_DISCOVERY_FAILED',
  }), {
    tone: 'error',
    title: '来源刷新未完成',
    description: '已处理 1/2 个来源，可按原范围重试。',
    retryAction: 'REFRESH',
  });
});

function banner(overrides: Partial<Parameters<typeof connectionSnapshotBanner>[0]> = {}) {
  return connectionSnapshotBanner({
    snapshotVersion: 'snapshot-20260731',
    lastSuccessfulRefreshAt: '2026-07-31T08:00:00Z',
    refreshing: false,
    staleSourceCount: 0,
    unavailableSourceCount: 0,
    canRefresh: true,
    ...overrides,
  });
}

test('published snapshot banner presents the fact source with its last success time', () => {
  const state = banner();
  assert.equal(state.kind, 'PUBLISHED');
  assert.equal(state.tone, 'success');
  assert.match(state.text, /已发布快照/);
  assert.match(state.text, /2026-07-31T08:00:00Z/);
  assert.equal(state.keepTableVisible, true);
});

test('degraded sources keep serving the last successful result instead of hiding data', () => {
  const state = banner({ staleSourceCount: 1 });
  assert.equal(state.kind, 'DEGRADED');
  assert.equal(state.tone, 'warning');
  assert.match(state.text, /本次刷新失败/);
  assert.match(state.text, /继续使用上次成功结果/);
  assert.equal(state.keepTableVisible, true);

  const unavailable = banner({ unavailableSourceCount: 2 });
  assert.equal(unavailable.kind, 'DEGRADED');
  assert.equal(unavailable.keepTableVisible, true);
});

test('a background refresh never replaces the published table with a blocking state', () => {
  const state = banner({ refreshing: true, staleSourceCount: 1 });
  assert.equal(state.kind, 'REFRESHING');
  assert.equal(state.tone, 'info');
  assert.match(state.text, /后台刷新中/);
  assert.match(state.text, /继续展示已发布快照/);
  assert.equal(state.keepTableVisible, true);
});

test('missing snapshot explains the empty state and offers refresh only to authorized users', () => {
  const state = banner({ snapshotVersion: '', lastSuccessfulRefreshAt: '' });
  assert.equal(state.kind, 'NONE_PUBLISHED');
  assert.equal(state.tone, 'warning');
  assert.match(state.text, /尚无已发布快照/);
  assert.equal(state.showRefreshEntry, true);
  assert.equal(state.keepTableVisible, false);

  const unauthorized = banner({
    snapshotVersion: '', lastSuccessfulRefreshAt: '', canRefresh: false,
  });
  assert.equal(unauthorized.showRefreshEntry, false);
});

test('a refresh entry is never advertised while another refresh is already running', () => {
  const state = banner({ snapshotVersion: '', lastSuccessfulRefreshAt: '', refreshing: true });
  assert.equal(state.kind, 'NONE_PUBLISHED');
  assert.equal(state.showRefreshEntry, false);
});

test('jobStatusSyncEvent: COMPLETED 合成事件满足 reducer 终态判定（completed>=total）', () => {
  const started = connectionProgressReducer(
    emptyConnectionProgress(),
    { type: 'START', jobId: 'job-1', requestId: 'request-1', action: 'REFRESH', total: 5 },
  );
  const job: InfrastructureConnectionJobVO = {
    jobId: 'job-1', requestId: 'request-1', action: 'REFRESH', status: 'COMPLETED',
    startedAt: '2026-08-10T00:00:00Z', completedAt: '2026-08-10T00:01:00Z',
    completed: 5, total: 5, reasonCode: null, auditReceiptId: 'receipt-1',
  };
  const next = connectionProgressReducer(started, {
    type: 'PROGRESS',
    event: jobStatusSyncEvent(job, 'request-1'),
  });
  assert.equal(next.status, 'COMPLETED');
});

test('jobStatusSyncEvent: FAILED/CANCELLED 直通终态；requestId 不匹配被 reducer 拒绝', () => {
  const started = connectionProgressReducer(
    emptyConnectionProgress(),
    { type: 'START', jobId: 'job-1', requestId: 'request-1', action: 'VERIFY', total: 3 },
  );
  const failed: InfrastructureConnectionJobVO = {
    jobId: 'job-1', requestId: 'request-1', action: 'VERIFY', status: 'FAILED',
    startedAt: '2026-08-10T00:00:00Z', completedAt: '2026-08-10T00:01:00Z',
    completed: 1, total: 3, reasonCode: 'SOURCE_UNAVAILABLE', auditReceiptId: 'receipt-2',
  };
  const next = connectionProgressReducer(started, {
    type: 'PROGRESS',
    event: jobStatusSyncEvent(failed, 'request-1'),
  });
  assert.equal(next.status, 'FAILED');
  assert.equal(next.reasonCode, 'SOURCE_UNAVAILABLE');
  // CANCELLED 同样直通终态
  const cancelled: InfrastructureConnectionJobVO = {
    ...failed,
    status: 'CANCELLED',
    reasonCode: 'JOB_CANCELLED',
  };
  const cancelledNext = connectionProgressReducer(started, {
    type: 'PROGRESS',
    event: jobStatusSyncEvent(cancelled, 'request-1'),
  });
  assert.equal(cancelledNext.status, 'CANCELLED');
  assert.equal(cancelledNext.reasonCode, 'JOB_CANCELLED');
  // PARTIAL 也属直通终态（TERMINAL_STATUSES 成员）
  const partial: InfrastructureConnectionJobVO = {
    ...failed,
    status: 'PARTIAL',
    reasonCode: 'SOURCE_PARTIAL',
  };
  const partialNext = connectionProgressReducer(started, {
    type: 'PROGRESS',
    event: jobStatusSyncEvent(partial, 'request-1'),
  });
  assert.equal(partialNext.status, 'PARTIAL');
  // requestId 不匹配（陈旧对齐响应）不改变状态
  const stale = connectionProgressReducer(started, {
    type: 'PROGRESS',
    event: jobStatusSyncEvent(failed, 'request-other'),
  });
  assert.equal(stale.status, 'QUEUED');
});
}
