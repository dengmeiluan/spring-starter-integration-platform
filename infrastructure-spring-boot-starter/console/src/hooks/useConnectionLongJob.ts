import { useCallback } from 'react';
import { requestUserEvent } from '../socket/infraSocket';
import { wsActionErrorPresentation } from '../features/connections/connectionCapabilities';
import type { ConnectionVerificationTarget } from '../features/connections/connectionWorkbenchGuidance';
import type {
  InfrastructureConnectionJobVO,
  InfrastructureConnectionQuery,
  InfrastructureConnectionSelectionRequest,
} from '../api/infrastructure';

/**
 * 连接页「启动一个服务端长任务」的编排：REFRESH（重新发现连接）与 VERIFY（只读验证）。
 *
 * <h3>它到底管什么</h3>
 * 一条任务要经过四个门（会话 / 实时通道 / 并发 / 快照新鲜度）才允许发出，
 * 发出之后还要把**验证专属的三份现场**摆好，否则完成事件到达时页面无法解释自己：
 *
 * <ol>
 *   <li>**四个前置门**各自给一句可行动的话（不是统一的「操作失败」）；</li>
 *   <li>**抽屉处置**：`keepDrawer` 时保留抽屉与选中上下文——抽屉内单连接只读验证
 *       曾被无差别关闭，用户实测「点了一下就关闭了」，进度与解锁结果无处可看；</li>
 *   <li>**验证现场**：清零上一轮失败计数、放弃未完成的失败扫描（避免迟到的 applyList
 *       把旧失败数填回）、冻结启动时的快照版本（供完成后的轮换提示对比）；</li>
 *   <li>**进度起跑**：成功后 `START` 派发（jobId/requestId/action/total），失败走统一的
 *       WS 错误文案；`jobStarting` 在 finally 收尾，任何路径都不会把按钮永久锁死。</li>
 * </ol>
 *
 * <p>从 4k 行页面抽出时**行为零改动**。唯一的结构变化：原来直接读写页面的 ref
 * （`verifyFailureScanPendingRef` / `verifyStartSnapshotRef` / `handledTerminalJobRef`）
 * 现在换成三个**窄接口**——「清掉本轮的失败扫描」「冻结当前快照版本」「重置终态处理标记」。
 * 这样 hook 不必知道页面有 ref，页面也不必把 ref 暴露出去。
 */
export type LongJobAction = 'REFRESH' | 'VERIFY';

/**
 * 长任务「已启动」的进度事件（本 hook 对外报告的最小形状）。
 *
 * 原先这里 import 了 InfrastructureConnectionProgressEvent——**api 层根本没有这个导出**，
 * tsc 报 TS2724，而构建不跑类型检查所以一直没被拦。api 层确实没有对应 DTO，
 * 这里按实际传出的字段定义窄接口，并用它约束 startProgress。
 */
export interface ConnectionProgressEvent {
  type: 'START';
  jobId: string;
  requestId: string;
  action: LongJobAction;
  total: number;
}

export interface LongJobGuards {
  sessionExpired: boolean;
  socketConnected: boolean;
  longJobActive: boolean;
  snapshotExpired: boolean;
}

export interface LongJobContext {
  /** 当前筛选（REFRESH 的入参）。 */
  query: InfrastructureConnectionQuery;
  /** 当前选择请求（VERIFY 的默认入参）。 */
  selectionRequest: InfrastructureConnectionSelectionRequest;
  /** 选择计数（判断「有没有可验证目标」）。 */
  selectionCount: number;
}

export interface LongJobSink {
  warn: (message: string) => void;
  error: (message: string) => void;
  startProgress: (event: ConnectionProgressEvent) => void;
  setJobStarting: (action: LongJobAction | null) => void;
  setLastVerificationTarget: (target: ConnectionVerificationTarget | null) => void;
  /** 收起抽屉与选中（`keepDrawer` 为 false 时）。 */
  closeDrawer: () => void;
  /** 清空已揭示凭据的动作键。 */
  clearSecretActionKey: () => void;
  /** 刷新凭据动作的列表快照。 */
  refreshSecretList: () => void;
  setPreflightOpen: (open: boolean) => void;
  /** 原页面 ref 的四件现场，换成窄接口。 */
  resetFailureScan: () => void;
  freezeSnapshotVersion: () => void;
  resetTerminalHandling: () => void;
  /** 新一轮验证启动即清零上一轮的失败计数。 */
  resetLastRunFailedCount: () => void;
}

export type StartLongJob = (
  action: LongJobAction,
  verificationTarget?: ConnectionVerificationTarget,
  options?: { keepDrawer?: boolean },
) => Promise<void>;

export function useConnectionLongJob(
  guards: LongJobGuards,
  context: LongJobContext,
  sink: LongJobSink,
): StartLongJob {
  const { sessionExpired, socketConnected, longJobActive, snapshotExpired } = guards;
  const { query, selectionRequest, selectionCount } = context;

  return useCallback(async (
    action: LongJobAction,
    verificationTarget?: ConnectionVerificationTarget,
    options?: { keepDrawer?: boolean },
  ) => {
    if (sessionExpired) {
      sink.warn('门户会话已失效，请回到门户重新进入本控制台');
      return;
    }
    if (!socketConnected) {
      sink.warn('实时通道正在连接，连接恢复后再启动任务');
      return;
    }
    if (longJobActive) {
      sink.warn('已有基础设施任务正在执行');
      return;
    }
    if (action === 'VERIFY' && snapshotExpired) {
      sink.warn('连接快照已过期，请刷新来源后再执行只读验证');
      return;
    }
    const verificationCount = verificationTarget?.count ?? selectionCount;
    const effectiveVerificationTarget = action === 'VERIFY'
      ? (verificationTarget || {
        count: selectionCount,
        selection: selectionRequest,
      })
      : null;
    if (action === 'VERIFY' && !verificationCount) {
      sink.warn('请先选择需要只读验证的连接');
      return;
    }
    sink.clearSecretActionKey();
    sink.refreshSecretList();
    // 2.0.34：keepDrawer 时保留抽屉与选中上下文——抽屉内单连接只读验证
    // 曾被无差别关闭（用户实测「点了一下就关闭了」），进度与解锁结果无处可看。
    if (!options?.keepDrawer) {
      sink.closeDrawer();
    }
    sink.setPreflightOpen(false);
    sink.setJobStarting(action);
    try {
      const payload = action === 'REFRESH'
        ? query
        : { selection: effectiveVerificationTarget?.selection ?? selectionRequest };
      const job = await requestUserEvent<InfrastructureConnectionJobVO>(
        action,
        payload as Record<string, unknown>,
        20000,
      );
      sink.resetTerminalHandling();
      if (effectiveVerificationTarget) {
        sink.setLastVerificationTarget(effectiveVerificationTarget);
      }
      if (action === 'VERIFY') {
        // 新一轮验证启动即清零上一轮失败计数，完成事件后由列表刷新重新统计；
        // 同时放弃上一轮未完成的失败扫描，避免迟到的 applyList 把旧失败数填回。
        sink.resetLastRunFailedCount();
        sink.resetFailureScan();
        // B2: 冻结验证启动时的快照版本，供完成后的轮换提示对比。
        sink.freezeSnapshotVersion();
      }
      sink.startProgress({
        type: 'START',
        jobId: job.jobId,
        requestId: job.requestId,
        action,
        total: job.total,
      });
    } catch (error) {
      sink.error(wsActionErrorPresentation(error instanceof Error ? error.message : ''));
    } finally {
      sink.setJobStarting(null);
    }
  }, [
    longJobActive,
    query,
    selectionCount,
    selectionRequest,
    sessionExpired,
    sink,
    snapshotExpired,
    socketConnected,
  ]);
}
