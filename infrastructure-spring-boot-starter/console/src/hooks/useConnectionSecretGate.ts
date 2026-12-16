import { useCallback, useMemo, useRef, useState } from 'react';
import type { InfrastructureConnectionVO } from '../api/infrastructure';

/**
 * **行内秘密动作的互斥闸门**（2026-11-13 从 4k 行页面下沉）。
 *
 * <h3>它解决的是一件很具体的事</h3>
 * 「显示」与「复制」两条路径都要先过三个门：快照新鲜度、**全局互斥**（同一时刻只允许
 * 一个秘密动作在途）、以及「收尾只清自己的键」。
 *
 * <h3>三条随实现搬走的语义（每一条都有过事故）</h3>
 * <ol>
 *   <li>**快照过期一律不动**：过期快照里的连接可能已失效，此时揭示/复制等于展示过期凭据。
 *       文案固定为「连接快照已过期，请刷新来源后继续」——两条路径共用同一句。</li>
 *   <li>**同一时刻只允许一个秘密动作**：`secretActionKey` 非空时直接返回。这不是防抖，
 *       是防止两条并发请求把同一格 UI 的 loading 抢来抢去（用户会看到图标闪两次）。</li>
 *   <li>**收尾只清自己的键**：`current === actionKey ? null : current`。
 *       若无条件置空，先完成的那条会把后发那条的 loading 抹掉——后发的那次就永久转圈。</li>
 * </ol>
 *
 * <p>动作本身（揭示/复制的实现与错误文案）留在 `secretActions`——那是**网络与呈现**，
 * 这里只管**闸门**。所以本 hook 不 catch：错误由 `secretActions` 落成用户可读的提示，
 * 闸门只负责把在途键还回去。
 */
export interface SecretGateParams {
  snapshotExpired: boolean;
  /** 统一提示通道（快照过期的警告走这里）。 */
  notify: (message: string) => void;
  /** 秘密动作的实现（揭示 / 复制），由页面注入。 */
  actions: {
    reveal: (record: InfrastructureConnectionVO, field: string) => Promise<void>;
    copy: (record: InfrastructureConnectionVO, format: string) => Promise<void>;
  };
}

export interface SecretGate {
  /** 当前在途动作键（`reveal:<id>:<field>` / `copy:<id>:<format>`），供行内 loading。 */
  secretActionKey: string | null;
  clearSecretActionKey: () => void;
  revealSecret: (record: InfrastructureConnectionVO, field: string) => Promise<void>;
  copySecret: (record: InfrastructureConnectionVO, format: string) => Promise<void>;
}

const SNAPSHOT_EXPIRED_TEXT = '连接快照已过期，请刷新来源后继续';

export function useConnectionSecretGate(params: SecretGateParams): SecretGate {
  const { snapshotExpired, notify, actions } = params;
  const [secretActionKey, setSecretActionKey] = useState<string | null>(null);
  // ⚠ secretActionKey 必须走 ref 读（2026-11-14 修白屏）：它若进 useCallback 依赖，
  // 则 copySecret 每次在途状态变化都换引用 → 页面 columnRenderers/columns 重建 →
  // antd Table setState → 再渲染 → 无限循环（React #185，整页白屏）。
  // 语义等价：`if (secretActionKey) return` 的防重入判断读最新值即可。
  const secretActionKeyRef = useRef<string | null>(null);
  secretActionKeyRef.current = secretActionKey;

  const clearSecretActionKey = useCallback(() => setSecretActionKey(null), []);

  const run = useCallback(async (
    actionKey: string,
    action: () => Promise<void>,
  ) => {
    setSecretActionKey(actionKey);
    try {
      await action();
    } finally {
      // 只清自己的键：无条件置空会抹掉后发那条的 loading
      setSecretActionKey((current) => (current === actionKey ? null : current));
    }
  }, []);

  const revealSecret = useCallback(async (record: InfrastructureConnectionVO, field: string) => {
    if (snapshotExpired) {
      notify(SNAPSHOT_EXPIRED_TEXT);
      return;
    }
    if (secretActionKeyRef.current) return;
    await run(`reveal:${record.connectionId}:${field}`, () => actions.reveal(record, field));
  }, [actions, notify, run, snapshotExpired]);

  const copySecret = useCallback(async (record: InfrastructureConnectionVO, format: string) => {
    if (snapshotExpired) {
      notify(SNAPSHOT_EXPIRED_TEXT);
      return;
    }
    if (secretActionKeyRef.current) return;
    await run(`copy:${record.connectionId}:${format}`, () => actions.copy(record, format));
  }, [actions, notify, run, snapshotExpired]);

  return useMemo<SecretGate>(
    () => ({ secretActionKey, clearSecretActionKey, revealSecret, copySecret }),
    [clearSecretActionKey, copySecret, revealSecret, secretActionKey],
  );
}
