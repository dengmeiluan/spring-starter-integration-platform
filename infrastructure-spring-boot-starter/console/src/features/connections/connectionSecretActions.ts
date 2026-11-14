import type {
  InfrastructureConnectionVO,
  InfrastructureSecretVO,
} from '../../api/infrastructure';
import { isRawNetworkFailureMessage } from '../../api/apiError.ts';
import { copiedPreview } from '../../utils/manualCopy.ts';

export type RevealedSecretState = Record<string, InfrastructureSecretVO>;

interface ConnectionSecretActionDependencies {
  revealSecret: (connectionId: string, field: string) => Promise<InfrastructureSecretVO>;
  copySecret: (connectionId: string, format: string) => Promise<InfrastructureSecretVO>;
  /**
   * 写剪贴板。返回 false = 浏览器拒绝（非安全上下文/焦点丢失）——此时注入方
   * 已打开手动复制兜底抽屉（内容全选待 Ctrl+C），调用方据 false 走 warning
   * 分支如实告知，不再谎报「已复制」。
   */
  writeClipboard: (value: string) => Promise<boolean>;
  updateRevealed: (update: (current: RevealedSecretState) => RevealedSecretState) => void;
  /**
   * 2026-09-04 用户实测「点击显示也看不到」：失败只走转瞬 toast、原位无变化，
   * 用户无从归因。context 携带失败发生的字段/格式槽位，注入方在原位持久显示。
   */
  showError: (message: string, context?: { field?: string; format?: string }) => void;
  showSuccess: (message: string) => void;
  showWarning: (message: string) => void;
  now: () => number;
  scheduleTimer: (callback: () => void, delay: number) => unknown;
  cancelTimer: (handle: unknown) => void;
  canReveal: (record: InfrastructureConnectionVO, field: string) => boolean;
  canCopy: (record: InfrastructureConnectionVO, format: string) => boolean;
  isSnapshotExpired: () => boolean;
  isSecretExpired: (expiresAt: string, now?: number) => boolean;
  remainingSeconds: (expiresAt: string, now?: number) => number;
}

interface SecretRequestState {
  mounted: boolean;
  expectedGeneration: number;
  currentGeneration: number;
  expectedConnectionId: string;
  selectedConnectionId: string | null | undefined;
}

export const isCurrentSecretRequest = ({
  mounted,
  expectedGeneration,
  currentGeneration,
  expectedConnectionId,
  selectedConnectionId,
}: SecretRequestState) => (
  mounted
  && expectedGeneration === currentGeneration
  && expectedConnectionId === selectedConnectionId
);

/**
 * reveal/copy 失败文案：拦截器把全部 HTTP 失败包成 ApiError 且 message 已过 safeMessage
 * 清洗（敏感词/URL/换行被过滤），可直接透出；axios 网络层英文原文与非 ApiError
 * 一律回落固定文案。鸭子类型判定避免把 request.ts（axios/auth store）拖进测试运行时。
 */
export const secretActionFailureText = (error: unknown, fallback: string): string => {
  if (!error || typeof error !== 'object' || (error as { name?: unknown }).name !== 'ApiError') {
    return fallback;
  }
  const message = (error as { message?: unknown }).message;
  if (typeof message !== 'string' || !message.trim() || isRawNetworkFailureMessage(message)) {
    return fallback;
  }
  return message;
};

export function createConnectionSecretActions(dependencies: ConnectionSecretActionDependencies) {
  let mounted = false;
  let generation = 0;
  let selectedConnectionId: string | null = null;
  const timers = new Map<string, unknown>();

  const cancelAllTimers = () => {
    timers.forEach((handle) => dependencies.cancelTimer(handle));
    timers.clear();
  };

  const invalidate = (nextConnectionId: string | null) => {
    generation += 1;
    selectedConnectionId = nextConnectionId;
    cancelAllTimers();
    if (mounted) {
      dependencies.updateRevealed(() => ({}));
    }
  };

  const discardRevealed = (field: string) => {
    const timer = timers.get(field);
    if (timer !== undefined) {
      dependencies.cancelTimer(timer);
      timers.delete(field);
    }
    if (!mounted) {
      return;
    }
    dependencies.updateRevealed((current) => {
      if (!current[field]) {
        return current;
      }
      const next = { ...current };
      delete next[field];
      return next;
    });
  };

  const requestIsCurrent = (expectedGeneration: number, expectedConnectionId: string) => (
    isCurrentSecretRequest({
      mounted,
      expectedGeneration,
      currentGeneration: generation,
      expectedConnectionId,
      selectedConnectionId,
    })
  );

  const selectRequestTarget = (connectionId: string) => {
    if (selectedConnectionId !== connectionId) {
      invalidate(connectionId);
    }
  };

  return {
    mount() {
      mounted = true;
    },

    selectConnection(connectionId: string) {
      invalidate(connectionId);
    },

    refreshList() {
      invalidate(null);
    },

    changeFilter() {
      invalidate(null);
    },

    closeDrawer() {
      invalidate(null);
    },

    unmount() {
      mounted = false;
      generation += 1;
      selectedConnectionId = null;
      cancelAllTimers();
    },

    hide(field: string) {
      discardRevealed(field);
    },

    async reveal(record: InfrastructureConnectionVO, field: string) {
      if (!dependencies.canReveal(record, field)) {
        return;
      }
      if (dependencies.isSnapshotExpired()) {
        dependencies.showError('连接信息已过期，请刷新列表后重试', { field });
        return;
      }
      const expectedGeneration = generation;
      const connectionId = record.connectionId;
      try {
        const result = await dependencies.revealSecret(connectionId, field);
        if (!requestIsCurrent(expectedGeneration, connectionId)) {
          return;
        }
        const now = dependencies.now();
        const ttlSeconds = dependencies.remainingSeconds(result.expiresAt, now);
        if (dependencies.isSecretExpired(result.expiresAt, now) || ttlSeconds <= 0) {
          dependencies.showError('敏感信息已过期，请重试', { field });
          return;
        }

        discardRevealed(field);
        dependencies.updateRevealed((current) => ({ ...current, [field]: result }));
        const expiresAtMs = Date.parse(result.expiresAt);
        const delay = Math.min(ttlSeconds * 1000, Math.max(1, expiresAtMs - now));
        const handle = dependencies.scheduleTimer(() => {
          timers.delete(field);
          if (requestIsCurrent(expectedGeneration, connectionId)) {
            discardRevealed(field);
          }
        }, delay);
        timers.set(field, handle);
      } catch (error) {
        if (requestIsCurrent(expectedGeneration, connectionId)) {
          dependencies.showError(secretActionFailureText(error, '敏感信息显示失败'), { field });
        }
      }
    },

    async copy(record: InfrastructureConnectionVO, format: string) {
      if (!dependencies.canCopy(record, format)) {
        return;
      }
      if (dependencies.isSnapshotExpired()) {
        dependencies.showError('连接信息已过期，请刷新列表后重试');
        return;
      }
      selectRequestTarget(record.connectionId);
      const expectedGeneration = generation;
      const connectionId = record.connectionId;
      let copyResult: InfrastructureSecretVO | null = null;
      try {
        copyResult = await dependencies.copySecret(connectionId, format);
        if (!requestIsCurrent(expectedGeneration, connectionId)) {
          return;
        }
        const now = dependencies.now();
        if (
          dependencies.isSecretExpired(copyResult.expiresAt, now)
          || dependencies.remainingSeconds(copyResult.expiresAt, now) <= 0
        ) {
          dependencies.showError('复制内容已过期，请重试');
          return;
        }
        const copiedValue = copyResult.value;
        const copied = await dependencies.writeClipboard(copyResult.value);
        copyResult = null;
        if (!requestIsCurrent(expectedGeneration, connectionId)) {
          return;
        }
        if (!copied) {
          // 兜底抽屉已弹出（内容全选待 Ctrl+C）——如实告知，不谎报「已复制」
          dependencies.showWarning('浏览器限制了自动复制，内容已全选：请按 Ctrl+C 完成复制');
          dependencies.showWarning('系统无法自动清空操作系统剪贴板，请使用后主动覆盖');
          return;
        }
        dependencies.showSuccess('连接信息已复制：' + copiedPreview(copiedValue));
        dependencies.showWarning('系统无法自动清空操作系统剪贴板，请使用后主动覆盖');
      } catch (error) {
        if (requestIsCurrent(expectedGeneration, connectionId)) {
          dependencies.showError(secretActionFailureText(error, '连接信息复制失败'));
        }
      } finally {
        copyResult = null;
      }
    },
  };
}
