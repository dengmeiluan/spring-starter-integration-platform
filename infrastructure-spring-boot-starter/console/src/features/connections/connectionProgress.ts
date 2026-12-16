import type { InfrastructureConnectionJobVO } from '../../api/infrastructure';

export interface InfrastructureConnectionProgressEvent {
  requestId: string;
  jobId: string;
  stage: string;
  status: string;
  completed: number;
  total: number;
  sourceKey: string | null;
  sourceDisplayName: string | null;
  elapsedMs: number;
  reasonCode: string | null;
  message: string | null;
  processedResources: number | null;
  totalResources: number | null;
}

export interface InfrastructureConnectionStageProgress {
  status: string;
  completed: number;
  total: number;
  elapsedMs: number;
  reasonCode: string | null;
  message: string | null;
  processedResources: number | null;
  totalResources: number | null;
}

export interface InfrastructureConnectionSourceOutcome {
  sourceKey: string;
  sourceDisplayName: string | null;
  status: 'COMPLETED' | 'FAILED';
  reasonCode: string | null;
}

export interface InfrastructureConnectionProgressState {
  jobId: string | null;
  requestId: string | null;
  action: string | null;
  status: string;
  completed: number;
  total: number;
  percent: number;
  currentStage: string | null;
  currentSourceKey: string | null;
  currentSourceDisplayName: string | null;
  elapsedMs: number;
  reasonCode: string | null;
  message: string | null;
  processedResources: number | null;
  totalResources: number | null;
  successCount: number;
  failedCount: number;
  sourceOutcomes: Record<string, InfrastructureConnectionSourceOutcome>;
  stages: Record<string, InfrastructureConnectionStageProgress>;
  seenEventKeys: Set<string>;
}

export interface InfrastructureConnectionJobOutcome {
  tone: 'success' | 'warning' | 'error';
  title: string;
  description: string;
  retryAction: 'REFRESH' | 'VERIFY' | null;
}

export type InfrastructureConnectionProgressAction =
  | {
      type: 'START';
      jobId: string;
      requestId: string;
      action: string;
      total: number;
    }
  | { type: 'PROGRESS'; event: InfrastructureConnectionProgressEvent }
  | { type: 'RESET' };

const TERMINAL_STATUSES = new Set(['PARTIAL', 'FAILED', 'CANCELLED']);

export function emptyConnectionProgress(): InfrastructureConnectionProgressState {
  return {
    jobId: null,
    requestId: null,
    action: null,
    status: 'IDLE',
    completed: 0,
    total: 0,
    percent: 0,
    currentStage: null,
    currentSourceKey: null,
    currentSourceDisplayName: null,
    elapsedMs: 0,
    reasonCode: null,
    message: null,
    processedResources: null,
    totalResources: null,
    successCount: 0,
    failedCount: 0,
    sourceOutcomes: {},
    stages: {},
    seenEventKeys: new Set<string>(),
  };
}

export function connectionProgressReducer(
  state: InfrastructureConnectionProgressState,
  action: InfrastructureConnectionProgressAction,
): InfrastructureConnectionProgressState {
  if (action.type === 'RESET') {
    return emptyConnectionProgress();
  }
  if (action.type === 'START') {
    return {
      ...emptyConnectionProgress(),
      jobId: action.jobId,
      requestId: action.requestId,
      action: action.action,
      status: 'QUEUED',
      total: Math.max(0, action.total),
    };
  }

  const event = action.event;
  if (event.jobId !== state.jobId || event.requestId !== state.requestId) {
    return state;
  }
  if (isTerminal(state.status)) {
    return state;
  }
  const eventKey = progressEventKey(event);
  if (state.seenEventKeys.has(eventKey)) {
    return state;
  }

  const sourceProgress = Boolean(event.sourceKey);
  const sourceItemProgress = sourceProgress
    && (state.action === 'VERIFY'
      || (state.action === 'RESOURCE_REFRESH' && event.stage === 'SCAN_SOURCE'));
  const total = sourceItemProgress
    ? Math.max(state.total, Math.max(0, event.total))
    : sourceProgress
      ? state.total
    : Math.max(0, event.total || state.total);
  const completed = sourceProgress && !sourceItemProgress
    ? state.completed
    : Math.max(
      state.completed,
      Math.min(Math.max(0, event.completed), total || event.completed),
    );
  const terminal = !sourceProgress && (
    TERMINAL_STATUSES.has(event.status)
    || (event.status === 'COMPLETED' && total > 0 && completed >= total)
  );
  const sourceOutcomes = resourceSourceOutcomes(state, event);
  const sourceOutcomeValues = Object.values(sourceOutcomes);

  return {
    ...state,
    status: terminal ? event.status : 'RUNNING',
    completed,
    total,
    percent: total > 0 ? Math.min(100, Math.round((completed / total) * 100)) : 0,
    currentStage: event.stage,
    currentSourceKey: event.sourceKey ?? state.currentSourceKey,
    currentSourceDisplayName:
      event.sourceDisplayName ?? state.currentSourceDisplayName,
    elapsedMs: Math.max(state.elapsedMs, event.elapsedMs),
    reasonCode: terminal
      ? event.reasonCode
      : (sourceProgress ? state.reasonCode : (event.reasonCode ?? state.reasonCode)),
    message: event.message ?? state.message,
    processedResources: event.processedResources,
    totalResources: event.totalResources,
    successCount: sourceOutcomeValues.filter((outcome) => outcome.status === 'COMPLETED').length,
    failedCount: sourceOutcomeValues.filter((outcome) => outcome.status === 'FAILED').length,
    sourceOutcomes,
    stages: {
      ...state.stages,
      [event.stage]: {
        status: event.status,
        completed: event.processedResources ?? event.completed,
        total: event.totalResources ?? event.total,
        elapsedMs: event.elapsedMs,
        reasonCode: event.reasonCode,
        message: event.message,
        processedResources: event.processedResources,
        totalResources: event.totalResources,
      },
    },
    // Set 判重 O(1)（数组 includes 是 O(n²) 长任务），不可变拷贝保持 reducer 纯度
    seenEventKeys: new Set(state.seenEventKeys).add(eventKey),
  };
}

export function connectionJobOutcome(
  state: InfrastructureConnectionProgressState,
): InfrastructureConnectionJobOutcome | null {
  if (!state.jobId || !isTerminal(state.status)) return null;
  const taskName = state.action === 'VERIFY' ? '只读验证' : '来源刷新';
  const unit = state.action === 'VERIFY'
    ? '条连接'
    : state.action === 'RESOURCE_REFRESH' ? '个来源' : '个阶段';
  const progress = `${state.completed}/${state.total}`;

  if (state.status === 'COMPLETED') {
    return {
      tone: 'success',
      title: `${taskName}已完成`,
      description: state.action === 'VERIFY'
        ? `已处理 ${progress} ${unit}，列表已按最新验证结果更新。`
        : state.action === 'RESOURCE_REFRESH'
          ? `已完成 ${progress} ${unit}，最新目录已发布。`
          : `已完成 ${progress} ${unit}，最新连接快照已发布。`,
      retryAction: null,
    };
  }
  if (state.status === 'PARTIAL') {
    return {
      tone: 'warning',
      title: `${taskName}部分完成`,
      description: state.action === 'REFRESH'
        ? `任务完成 ${progress}；部分来源未更新，继续展示可用来源和最近成功快照。`
        : state.action === 'RESOURCE_REFRESH'
          ? `已处理 ${progress} ${unit}，失败来源保留最近成功数据，可重试。`
          : `已处理 ${progress} ${unit}，未完成记录可按原范围重试。`,
      retryAction: state.action === 'VERIFY' ? 'VERIFY' : 'REFRESH',
    };
  }
  if (state.status === 'CANCELLED') {
    return {
      tone: 'warning',
      title: `${taskName}已取消`,
      description: state.action === 'VERIFY'
        ? `已处理 ${progress} ${unit}，可按原范围重试。`
        : state.action === 'RESOURCE_REFRESH'
          ? `已处理 ${progress} ${unit}，可重新执行。`
          : `任务停在 ${progress}，可重新执行。当前继续展示最近成功快照。`,
      retryAction: state.action === 'VERIFY' ? 'VERIFY' : 'REFRESH',
    };
  }
  return {
    tone: 'error',
    title: `${taskName}未完成`,
    description: `已处理 ${progress} ${unit}，可按原范围重试。`,
    retryAction: state.action === 'VERIFY' ? 'VERIFY' : 'REFRESH',
  };
}

function isTerminal(status: string) {
  return status === 'COMPLETED' || TERMINAL_STATUSES.has(status);
}

export interface ConnectionSnapshotBannerInput {
  snapshotVersion: string;
  lastSuccessfulRefreshAt: string;
  refreshing: boolean;
  staleSourceCount: number;
  unavailableSourceCount: number;
  canRefresh: boolean;
}

export interface ConnectionSnapshotBannerState {
  kind: 'NONE_PUBLISHED' | 'REFRESHING' | 'DEGRADED' | 'PUBLISHED';
  tone: 'success' | 'info' | 'warning';
  text: string;
  showRefreshEntry: boolean;
  keepTableVisible: boolean;
}

// UX-02/03/08 + SNAP-07: the persisted snapshot state is presented as one of
// four explicit states; a running refresh never hides the published table.
export function connectionSnapshotBanner(
  input: ConnectionSnapshotBannerInput,
): ConnectionSnapshotBannerState {
  if (!input.snapshotVersion) {
    return {
      kind: 'NONE_PUBLISHED',
      tone: 'warning',
      text: '尚无已发布快照，刷新来源后才会生成第一份持久化快照。',
      showRefreshEntry: input.canRefresh && !input.refreshing,
      keepTableVisible: false,
    };
  }
  if (input.refreshing) {
    return {
      kind: 'REFRESHING',
      tone: 'info',
      text: '后台刷新中，继续展示已发布快照，完成后自动更新。',
      showRefreshEntry: false,
      keepTableVisible: true,
    };
  }
  if (input.staleSourceCount > 0 || input.unavailableSourceCount > 0) {
    return {
      kind: 'DEGRADED',
      tone: 'warning',
      text: '部分来源本次刷新失败，继续使用上次成功结果。',
      showRefreshEntry: input.canRefresh,
      keepTableVisible: true,
    };
  }
  return {
    kind: 'PUBLISHED',
    tone: 'success',
    text: `已发布快照 · 最近成功 ${input.lastSuccessfulRefreshAt}`,
    showRefreshEntry: false,
    keepTableVisible: true,
  };
}

function resourceSourceOutcomes(
  state: InfrastructureConnectionProgressState,
  event: InfrastructureConnectionProgressEvent,
): Record<string, InfrastructureConnectionSourceOutcome> {
  if (
    state.action !== 'RESOURCE_REFRESH'
    || !event.sourceKey
    || event.stage !== 'SCAN_SOURCE'
    || (event.status !== 'COMPLETED' && event.status !== 'FAILED')
  ) {
    return state.sourceOutcomes;
  }
  return {
    ...state.sourceOutcomes,
    [event.sourceKey]: {
      sourceKey: event.sourceKey,
      sourceDisplayName: event.sourceDisplayName,
      status: event.status,
      reasonCode: event.reasonCode,
    },
  };
}

export function parseConnectionProgressEvent(
  data: Record<string, unknown> | undefined,
): InfrastructureConnectionProgressEvent | null {
  const processedResources = optionalProgressCount(data?.processedResources);
  const totalResources = optionalProgressCount(data?.totalResources);
  if (
    typeof data?.requestId !== 'string'
    || typeof data.jobId !== 'string'
    || typeof data.stage !== 'string'
    || typeof data.status !== 'string'
    || typeof data.completed !== 'number'
    || typeof data.total !== 'number'
    || typeof data.elapsedMs !== 'number'
    || processedResources === undefined
    || totalResources === undefined
  ) {
    return null;
  }
  return {
    requestId: data.requestId,
    jobId: data.jobId,
    stage: data.stage,
    status: data.status,
    completed: data.completed,
    total: data.total,
    sourceKey: typeof data.sourceKey === 'string' ? data.sourceKey : null,
    sourceDisplayName:
      typeof data.sourceDisplayName === 'string' ? data.sourceDisplayName : null,
    elapsedMs: data.elapsedMs,
    reasonCode: typeof data.reasonCode === 'string' ? data.reasonCode : null,
    message: typeof data.message === 'string' ? data.message : null,
    processedResources,
    totalResources,
  };
}

function optionalProgressCount(value: unknown): number | null | undefined {
  if (value === null || value === undefined) return null;
  if (typeof value !== 'number' || !Number.isInteger(value) || value < 0) {
    return undefined;
  }
  return value;
}

function progressEventKey(event: InfrastructureConnectionProgressEvent) {
  return JSON.stringify([
    event.jobId,
    event.requestId,
    event.stage,
    event.status,
    event.completed,
    event.total,
    event.sourceKey,
    event.reasonCode,
    event.message,
    event.processedResources,
    event.totalResources,
  ]);
}

// D2：JOB_STATUS 对齐响应 → 合成终态事件。reducer 的终态判定要求 COMPLETED 满足
// completed>=total，FAILED/CANCELLED/PARTIAL 直接终态；requestId 由调用方
// 传入本地跟踪值，reducer 的 jobId+requestId 双匹配守卫天然拒绝陈旧响应。
export function jobStatusSyncEvent(
  job: InfrastructureConnectionJobVO,
  requestId: string,
): InfrastructureConnectionProgressEvent {
  return {
    requestId,
    jobId: job.jobId,
    stage: 'JOB_STATUS_SYNC',
    status: job.status,
    completed: job.status === 'COMPLETED' ? Math.max(job.completed, job.total) : job.completed,
    total: job.total,
    sourceKey: null,
    sourceDisplayName: null,
    elapsedMs: 0,
    reasonCode: job.reasonCode,
    message: null,
    processedResources: null,
    totalResources: null,
  };
}
