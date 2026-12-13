import type { InfrastructureConnectionVO } from '../../api/infrastructure';
import { MCP_ACCESS_PATH } from '../../pages/crossModuleNav.ts';
import { isWritableSecretUiBlocked } from './connectionCapabilities.ts';

/**
 * Plan2-D1：连接详情抽屉的两态视图模型（取消 4 个 tab）。
 *
 * - 畅通态（unblocked）：顶部连接串预览 + 复制动作；其下为最近记录（验证状态行）；
 *   全部字段收进四个默认折叠区：连接坐标 · 客户端属性 · 验证历史 · 关联资源。
 * - 受阻态（blocked）：「选框架 → 预检 → 二次确认」三步进度就地呈现 +
 *   「现在就能做的」一节（不含密钥的交付：复制安全端点 / 复制 Nacos 坐标 /
 *   查看账号摘要）。
 *
 * 畅通判定与既有契约同源：能拿到首选客户端配置（preferredSelectedCopyFormat）；
 * 受阻原因沿用 connectionClientConfigBlockedReason 的人话。
 */

export type DrawerState = 'unblocked' | 'blocked';

export interface DrawerStateDecision {
  state: DrawerState;
  /** 受阻原因（人话，来自既有文案契约）；畅通态为空串。 */
  blockedReason: string;
}

export function drawerStateOf(input: {
  hasCopyableConfig: boolean;
  blockedReason: string;
}): DrawerStateDecision {
  if (input.hasCopyableConfig) {
    return { state: 'unblocked', blockedReason: '' };
  }
  return { state: 'blocked', blockedReason: input.blockedReason || '暂不能复制客户端配置' };
}

export interface DrawerStep {
  key: string;
  label: string;
  done: boolean;
  current: boolean;
}

/**
 * 受阻态三步进度：选框架 → 预检 → 二次确认（生产只读二次确认）。
 * 输入全部来自页面既有状态：exportFamily（选框架）、preflight（预检产物）、
 * preflight.productionConfirmationRequired=false（无需或已完成二次确认）。
 */
export function exportStepsProgress(input: {
  frameChosen: boolean;
  preflightDone: boolean;
  productionConfirmed: boolean;
}): DrawerStep[] {
  const steps: Array<{ key: string; label: string; done: boolean }> = [
    { key: 'frame', label: '选框架', done: input.frameChosen },
    { key: 'preflight', label: '预检', done: input.preflightDone },
    { key: 'confirm', label: '二次确认', done: input.productionConfirmed },
  ];
  const firstOpen = steps.find((step) => !step.done);
  return steps.map((step) => ({
    ...step,
    current: step === firstOpen,
  }));
}

/** 「现在就能做的」：不含密钥、立刻可执行的交付动作（按可用性给出）。 */
export interface NowPossibleAction {
  key: string;
  label: string;
}

export function nowPossibleActions(record: Pick<
  InfrastructureConnectionVO,
  'endpointSummary' | 'principalSummary' | 'allowedActions'
>): NowPossibleAction[] {
  const actions: NowPossibleAction[] = [];
  const endpoint = (record.endpointSummary || '').trim();
  if (endpoint && endpoint !== '-') {
    actions.push({ key: 'copy-endpoint', label: '复制安全端点' });
  }
  if (record.allowedActions.includes('COPY_NACOS_COORDINATES')) {
    actions.push({ key: 'copy-coordinates', label: '复制 Nacos 坐标' });
  }
  const principal = (record.principalSummary || '').trim();
  if (principal && principal !== '-') {
    actions.push({ key: 'show-principal', label: '查看账号摘要' });
  }
  return actions;
}

/** 四个默认折叠区（设计文档 7.3 的标题，逐字沿用）。 */
export const DRAWER_FOLD_TITLES: readonly string[] = [
  '连接坐标',
  '客户端属性',
  '验证历史',
  '关联资源',
];

export const WRITABLE_SECRET_AUDIT_GUARD = 'WRITABLE_SECRET_UI_FORBIDDEN';

export interface WritableSecretIsolationNotice {
  badge: string;
  description: string;
  guardTriggered: string;
}

/**
 * 生产环境可写凭据安全隔离提示卡片契约：当后端下发 WRITABLE_UI_BLOCKED /
 * WRITABLE_SECRET_UI_FORBIDDEN 或生产阻断（BLOCKED + PRODUCTION_SECRET_BLOCKED）时，
 * 抽屉顶部渲染紧凑单行隔离说明与审计跳转出口。
 */
export function writableSecretIsolationNotice(
  record: Pick<InfrastructureConnectionVO, 'credentialHandoffProfile' | 'reasonCode'> | null | undefined,
): WritableSecretIsolationNotice | null {
  if (!isWritableSecretUiBlocked(record)) {
    return null;
  }
  return {
    badge: '生产可写隔离',
    description: '生产环境可写连接受安全隔离保护：控制台（含超级管理员）永不展示明文密码，仅允许已登记生产服务器通过受控通道使用',
    guardTriggered: WRITABLE_SECRET_AUDIT_GUARD,
  };
}

/** 构造跳转到统一安全审计并自动筛选可写凭据拦截事件的深链。 */
export function buildWritableSecretAuditUrl(mcpAccessPath = MCP_ACCESS_PATH): string {
  const params = new URLSearchParams({
    'mcp-tab': 'audit',
    guardTriggered: WRITABLE_SECRET_AUDIT_GUARD,
  });
  return `${mcpAccessPath}?${params.toString()}`;
}
