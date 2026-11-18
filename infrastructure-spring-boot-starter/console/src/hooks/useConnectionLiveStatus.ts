import { useCallback, useEffect, useRef, useState } from 'react';
import {
  onStatusChange,
  requestUserEvent,
  subscribeUserEventConnectionState,
} from '../socket/infraSocket';
import { jobStatusSyncEvent } from '../features/connections/connectionProgress';
import type { InfrastructureConnectionJobVO } from '../api/infrastructure';
import type {
  InfrastructureConnectionProgressAction,
  InfrastructureConnectionProgressEvent,
} from '../features/connections/connectionProgress';

/**
 * 两张连接链路的状态：**WebSocket 在线态** + **断线重连后的任务状态一次对齐**。
 *
 * <h3>为什么这两件事必须住在一起</h3>
 * 它们共享同一个前提：「现在的进度显示还真的对应服务端的那个任务吗」。
 * 断开期间服务端可能已经把任务跑完、甚至把任务记录清掉了，页面却还挂在
 * 「运行中 63%」。所以在线态一变就要触发一次对齐，而**对齐必须跟着在线态走**——
 * 拆成两个 hook 就会各自记一份「上次对齐的 jobId」，两边判定不一致时来回抖。
 *
 * <h3>三条不变量（原件里逐字保留的约束）</h3>
 * <ol>
 *   <li>**一次连接周期只对齐一次**（`syncedJobRef`）：每次重连只发一条 JOB_STATUS，
 *       否则断线重连风暴会把后端打成查询机。</li>
 *   <li>**断线即复位**：断开时把已对齐标记清空，重连后允许对同一个 job 再对齐一次——
 *       否则「第一次对齐失败 → 永远不再对齐」。</li>
 *   <li>**JOB_NOT_FOUND 诚实收敛**：任务记录已不在服务端时，不能继续显示旧进度假装在跑；
 *       复位进度并按最新数据重拉列表。其它错误（超时/断连）只放弃本次对齐，**不锁死**后续重试。</li>
 * </ol>
 *
 * <p>从 `ConnectionsPage` 抽出时**行为零改动**，只把「页面回调」换成注入参数，
 * 因此本 hook 不依赖页面、也不持有页面状态。
 */
export interface ConnectionLiveStatusParams {
  /** 当前长任务的 jobId（无任务时为空）。 */
  jobId: string | undefined;
  /** 当前长任务的 requestId，用于把对齐结果回填到同一次请求。 */
  requestId: string | undefined;
  /** 当前长任务状态（只对齐 QUEUED/RUNNING）。 */
  status: string | undefined;
  /** 原始进度事件分发（含节流通道）。 */
  // 实际传的是 reducer 动作（{type:'PROGRESS', event}），不是事件本身——
  // 原先声明成事件类型，使调用处报 TS2353（'type' 不存在于该类型）。
  dispatchProgress: (action: InfrastructureConnectionProgressAction) => void;
  /** 清空进度（任务已不可考时）。 */
  resetProgress: () => void;
  /** 按最新后端数据重拉列表。 */
  reloadList: () => void | Promise<void>;
  /** 提示消息（任务已不可考时告知用户）。 */
  notify: (message: string) => void;
}

export interface ConnectionLiveStatus {
  /** WebSocket 业务通道是否在线（决定刷新/导出等动作是否可用）。 */
  socketConnected: boolean;
  /** socket.io 连接是否离线（用于顶部离线横幅）。 */
  socketOffline: boolean;
}

export function useConnectionLiveStatus(params: ConnectionLiveStatusParams): ConnectionLiveStatus {
  const {
    jobId,
    requestId,
    status,
    dispatchProgress,
    resetProgress,
    reloadList,
    notify,
  } = params;

  const [socketConnected, setSocketConnected] = useState(false);
  const [socketOffline, setSocketOffline] = useState(false);
  const syncedJobRef = useRef('');

  useEffect(() => subscribeUserEventConnectionState((state) => {
    setSocketConnected(state === 'CONNECTED');
  }), []);

  useEffect(() => onStatusChange((connected) => {
    setSocketOffline(!connected);
  }), []);

  useEffect(() => {
    if (!socketConnected) {
      // 一次连接周期按连接计：断线即复位，重连后允许对同一个 job 再对齐一次
      syncedJobRef.current = '';
      return;
    }
    if (!jobId
        || !requestId
        || !['QUEUED', 'RUNNING'].includes(status || '')
        || syncedJobRef.current === jobId) {
      return;
    }
    syncedJobRef.current = jobId;
    const syncedJobId = jobId;
    const syncedRequestId = requestId;
    requestUserEvent<InfrastructureConnectionJobVO>('JOB_STATUS', { jobId: syncedJobId })
      .then((job) => {
        if (['QUEUED', 'RUNNING'].includes(job.status)) {
          return; // 事件流已恢复，后续进度事件继续播
        }
        dispatchProgress({ type: 'PROGRESS', event: jobStatusSyncEvent(job, syncedRequestId) });
      })
      .catch((error) => {
        if (error instanceof Error && error.message === 'JOB_NOT_FOUND') {
          resetProgress();
          void reloadList();
          notify('任务状态已不可考，列表已按最新数据刷新');
        } else {
          // 瞬时失败（超时/断连）：放弃本次对齐，但不锁死后续重连沿的重试
          syncedJobRef.current = '';
        }
      });
  }, [socketConnected, jobId, requestId, status, dispatchProgress, resetProgress, reloadList, notify]);

  return { socketConnected, socketOffline };
}
