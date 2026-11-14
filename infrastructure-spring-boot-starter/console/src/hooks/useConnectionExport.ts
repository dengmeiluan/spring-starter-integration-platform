import { useCallback, useEffect, useRef, useState } from 'react';
import type { MessageInstance } from 'antd/es/message/interface';
import {
  downloadInfrastructureExport,
  InfrastructureExportError,
} from '../api/infrastructure';
import type {
  InfrastructureExportPreflightVO,
  InfrastructureExportRequest,
} from '../api/infrastructure';
import {
  infrastructureExportFailureText,
  infrastructureExportSuccessText,
  infrastructurePreflightSummary,
  saveInfrastructureExport,
} from '../features/connections/connectionExportWorkflow';

/**
 * 导出流程编排（坐标台 2026-11-13 自 4.3k 行页面下沉）。
 *
 * 导出是这一页唯一**有前置校验链**的动作：预检 → 快照一致性 → 生产确认 token → 下载。
 * 它此前散在页面 150 行里，且每条分支都要同时照顾三件事：抽屉开关、预检结果、实时通道。
 *
 * 不变量（逐条来自踩坑）：
 * 1. **先开抽屉再等 WS**：预检按钮点下立刻开抽屉给骨架，否则中间是黑屏空窗（实测最长数秒）；
 * 2. **快照变了就重跑一次**：预检响应的 snapshotVersion 与页面不一致时先拉列表，采纳成功才
 *    按最新快照重跑一遍；采纳失败直接关闭抽屉——否则会「预检 READY → 导出 SNAPSHOT_CHANGED」死循环换皮；
 * 3. **生产确认 token 只认预检下发的那一枚**：过期/缺失一律要求重新预检，不自行拼。
 */
export interface UseConnectionExportOptions {
  messageApi: MessageInstance;
  sessionExpired: boolean;
  socketConnected: boolean;
  snapshotExpired: boolean;
  /** 选择与模板等导出参数（page 侧派生，hook 只读快照值）。 */
  buildPreflightPayload: () => {
    selection: unknown;
    templateKeys: string[];
    includeCredentials: boolean;
    deduplicationMode: string;
    preferredProvider: string | undefined;
    providerSelectionMode: string;
  };
  buildExportRequest: (confirmationToken?: string) => InfrastructureExportRequest;
  /** 实时通道往返（页面注入：WS 或降级 HTTP）。 */
  requestUserEvent: <T>(kind: string, payload: unknown, timeoutMs: number) => Promise<T>;
  /** 预检响应带新快照时拉一次列表。 */
  reloadList: () => Promise<void>;
  /** 列表加载后读取当前快照版本（ref 语义）。 */
  currentSnapshotVersion: () => string;
  /** 导入后刷新安全状态（敏感动作后必须清）。 */
  refreshSecrets: () => void;
  /** 导出完成后收起抽屉（上下文已失效）。 */
  closeDrawer: () => void;
}

export interface ConnectionExport {
  preflightOpen: boolean;
  preflightLoading: boolean;
  preflightError: boolean;
  preflight: InfrastructureExportPreflightVO | null;
  exporting: boolean;
  setPreflightOpen: (open: boolean) => void;
  /** 清空预检（快照过期、抽屉关闭时调用）。 */
  reset: () => void;
  runPreflight: () => Promise<void>;
  executeExport: () => Promise<void>;
}

export function useConnectionExport(options: UseConnectionExportOptions): ConnectionExport {
  const optionsRef = useRef(options);
  optionsRef.current = options;

  const [preflightOpen, setPreflightOpen] = useState(false);
  const [preflightLoading, setPreflightLoading] = useState(false);
  const [preflightError, setPreflightError] = useState(false);
  const [preflight, setPreflight] = useState<InfrastructureExportPreflightVO | null>(null);
  const [exporting, setExporting] = useState(false);

  const reset = useCallback(() => {
    setPreflightOpen(false);
    setPreflight(null);
  }, []);

  const runPreflight = useCallback(async () => {
    const current = optionsRef.current;
    if (current.sessionExpired) {
      current.messageApi.warning('门户会话已失效，请回到门户重新进入本控制台');
      return;
    }
    if (!current.socketConnected) {
      current.messageApi.warning('实时通道正在连接，连接恢复后再执行导出预检');
      return;
    }
    setPreflightLoading(true);
    setPreflight(null);
    setPreflightError(false);
    // 先开抽屉再等往返：loading 骨架立刻可见（此前要等整个往返，中间是黑屏空窗）
    setPreflightOpen(true);
    try {
      let result = await current.requestUserEvent<InfrastructureExportPreflightVO>(
        'EXPORT_PREFLIGHT',
        current.buildPreflightPayload(),
        20000,
      );
      if (result.snapshotVersion && result.snapshotVersion !== current.currentSnapshotVersion()) {
        await current.reloadList();
        if (current.currentSnapshotVersion() !== result.snapshotVersion) {
          // 采纳失败（列表请求失败或被顶替）——不进入重跑，避免「预检 READY → 导出 SNAPSHOT_CHANGED」死循环
          setPreflightOpen(false);
          current.messageApi.warning('连接快照同步失败，请刷新来源后重试');
          return;
        }
        result = await current.requestUserEvent<InfrastructureExportPreflightVO>(
          'EXPORT_PREFLIGHT',
          current.buildPreflightPayload(),
          20000,
        );
        current.messageApi.info('连接快照已更新，已按最新快照重新预检');
      }
      setPreflight(result);
      setPreflightOpen(true);
    } catch (error) {
      // 抽屉已开：失败就地呈现（Alert + 重试），不依赖转瞬即逝的 toast
      setPreflightError(true);
      current.messageApi.error(
        error instanceof Error ? error.message : '导出预检失败',
      );
    } finally {
      setPreflightLoading(false);
    }
  }, []);

  const executeExport = useCallback(async () => {
    const current = optionsRef.current;
    if (current.snapshotExpired) {
      setPreflightOpen(false);
      setPreflight(null);
      current.messageApi.error('连接快照已过期，请刷新来源并重新预检');
      return;
    }
    const snapshot = preflight;
    if (!snapshot || snapshot.status !== 'READY') {
      return;
    }
    if (snapshot.productionConfirmationRequired && !snapshot.confirmationToken) {
      current.messageApi.error('生产只读确认已失效，请重新执行导出预检');
      return;
    }
    setExporting(true);
    try {
      const result = await downloadInfrastructureExport(
        current.buildExportRequest(snapshot.confirmationToken || undefined),
      );
      saveInfrastructureExport(result, {
        createObjectURL: (blob) => URL.createObjectURL(blob),
        clickDownload: (url, filename) => {
          const link = document.createElement('a');
          link.href = url;
          link.download = filename;
          document.body.appendChild(link);
          link.click();
          link.remove();
        },
        revokeObjectURL: (url) => URL.revokeObjectURL(url),
        clearSecrets: () => current.refreshSecrets(),
      });
      setPreflightOpen(false);
      setPreflight(null);
      const summary = infrastructurePreflightSummary(snapshot.counts);
      current.messageApi.success(infrastructureExportSuccessText({
        auditReceiptId: result.auditReceiptId,
        skippedByPolicy: summary.skippedByPolicy,
        downloadable: summary.downloadable,
      }));
    } catch (error) {
      current.messageApi.error(infrastructureExportFailureText(
        error instanceof InfrastructureExportError ? error.reason : '',
      ));
    } finally {
      current.refreshSecrets();
      current.closeDrawer();
      setExporting(false);
    }
  }, [preflight]);

  // 预检抽屉的开合状态镜像：TTL 定时器与快照过期回调需要读最新值而不重挂
  return {
    preflightOpen,
    preflightLoading,
    preflightError,
    preflight,
    exporting,
    setPreflightOpen,
    reset,
    runPreflight,
    executeExport,
  };
}
