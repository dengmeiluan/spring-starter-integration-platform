import { useCallback, useMemo } from 'react';
import type { InfrastructureConnectionVO } from '../api/infrastructure';
import { createConnectionSecretActions } from '../features/connections/connectionSecretActions';
import type { RevealedSecretState } from '../features/connections/connectionSecretActions';

/**
 * 秘密动作的**所有权 + 作废时机命名**（2026-11-14，为解耦 `secretActions` 走出第一步）。
 *
 * <h3>它解决什么</h3>
 * 诊断显示 `secretActions` 是页面最大的耦合中心（入度 9），原因是它被当成**通用解绑器**：
 * `refreshList` / `changeFilter` / `closeDrawer` 三个方法**实现一行不差**（都只是 `invalidate(null)`），
 * 于是「谁需要清凭据就挑一个名字最像的」。
 *
 * 本 hook 做两件事，**行为零改动**：
 * <ol>
 *   <li>**所有权归位**：秘密动作实例不再散落在页面顶层，由本 hook 创建、挂载、卸载；</li>
 *   <li>**动作改名**：不再向页面暴露三个同义的「方法名」，而是暴露**五个表达意图的动词**
 *       ——`invalidateForSnapshotExpiry` / `invalidateForReload` / `invalidateForFilterChange` /
 *       `invalidateForSelectionChange` / `invalidateAll`。调用点从此说的是「为什么清」，不是「清一下」。</li>
 * </ol>
 *
 * <h3>五个动词与底层方法的对应（与 `connectionSecretInvalidationContract` 的表一一对应）</h3>
 * <table>
 *   <tr><td>`invalidateForSnapshotExpiry()`</td><td>`refreshList()`</td><td>快照过期 / 缓存到期</td></tr>
 *   <tr><td>`invalidateForReload()`</td><td>`refreshList()`</td><td>列表重载 / 任务终态 / 取消 / 导出前后</td></tr>
 *   <tr><td>`invalidateForFilterChange()`</td><td>`changeFilter()`</td><td>筛选变更（语义与 reload 不同，故保留独立动词）</td></tr>
 *   <tr><td>`invalidateForSelectionChange(id)`</td><td>`selectConnection(id)`</td><td>打开另一条连接的详情</td></tr>
 *   <tr><td>`invalidateAll()`</td><td>`closeDrawer()`</td><td>关闭详情抽屉</td></tr>
 * </table>
 *
 * <p><b>为什么改名而不删方法</b>：底层四法等价是**当前事实**，但「等价」不等于「同一件事」——
 * 快照过期与关闭抽屉将来完全可能演化出不同处理（例如过期要保留失败原因、关闭要全清）。
 * 现在用具名动词把意图写进调用点，将来任一条分叉都只需改一个动词的实现，不必回头去猜
 * 那一行 `refreshList()` 当初是什么意思。
 */
export interface SecretInvalidationApi {
  /** 快照过期 / 缓存到期：作废全部已揭示凭据。 */
  invalidateForSnapshotExpiry: () => void;
  /** 列表重载 / 任务终态 / 取消任务 / 导出前后：作废全部。 */
  invalidateForReload: () => void;
  /** 筛选变更：作废全部（语义独立于 reload）。 */
  invalidateForFilterChange: () => void;
  /** 选中另一条连接：只作废「不是当前选中」的那条。 */
  invalidateForSelectionChange: (connectionId: string) => void;
  /** 关闭详情抽屉：作废全部。 */
  invalidateAll: () => void;
}

export interface ConnectionSecretActionsApi extends SecretInvalidationApi {
  reveal: (record: InfrastructureConnectionVO, field: string) => Promise<void>;
  copy: (record: InfrastructureConnectionVO, format: string) => Promise<void>;
  hide: (field: string) => void;
}

/** 底层工厂的依赖（原样传入，本 hook 不改其语义）。 */
export type SecretActionsFactoryDependencies = Parameters<typeof createConnectionSecretActions>[0];

export interface ConnectionSecretActionsParams {
  dependencies: SecretActionsFactoryDependencies;
  /** 揭示状态 setter（生命周期由页面持有）。 */
  updateRevealed: (updater: (current: RevealedSecretState) => RevealedSecretState) => void;
}

/**
 * 创建秘密动作实例并挂载。
 *
 * <p>注意：`createConnectionSecretActions` 是**幂等的纯工厂**（只在闭包里持有 generation /
 * 计时器表），所以这里用 `useMemo` 缓存实例即可，不需要 state。挂载/卸载由页面在
 * 既有的生命周期 effect 里调用 `mount` / `unmount`——**顺序不变**（原实现在同一个 effect 里）。
 */
export function useConnectionSecretActions(
  params: ConnectionSecretActionsParams,
): { actions: ConnectionSecretActionsApi; mount: () => void; unmount: () => void } {
  const { dependencies, updateRevealed } = params;

  // ⚠ 必须 useMemo（2026-11-14 修白屏）：`createConnectionSecretActions` 每次调用都返回**新实例**。
  // 下面 10 个 useCallback 全部依赖 `instance`，实例一变它们全变 → 页面的 openDetails /
  // verifyOne / copySecret 变 → columnRenderers → columns → antd Table 无限 setState
  // → React #185（Maximum update depth exceeded），整页白屏。
  // 依赖只有 `dependencies`（页面已用 useMemo 固定），语义与注释一致。
  const instance = useMemo(
    () => createConnectionSecretActions(dependencies),
    [dependencies],
  );

  const invalidateForSnapshotExpiry = useCallback(() => instance.refreshList(), [instance]);
  const invalidateForReload = useCallback(() => instance.refreshList(), [instance]);
  const invalidateForFilterChange = useCallback(() => instance.changeFilter(), [instance]);
  const invalidateForSelectionChange = useCallback(
    (connectionId: string) => instance.selectConnection(connectionId),
    [instance],
  );
  const invalidateAll = useCallback(() => instance.closeDrawer(), [instance]);

  const reveal = useCallback(
    (record: InfrastructureConnectionVO, field: string) => instance.reveal(record, field),
    [instance],
  );
  const copy = useCallback(
    (record: InfrastructureConnectionVO, format: string) => instance.copy(record, format),
    [instance],
  );
  const hide = useCallback((field: string) => instance.hide(field), [instance]);

  const mount = useCallback(() => instance.mount(), [instance]);
  const unmount = useCallback(() => instance.unmount(), [instance]);

  // ⚠ 必须 useMemo（2026-11-14 修白屏）：`actions` 是对象字面量，若不缓存则**每次渲染都是
  // 新引用**。它是整条引用链的源头：
  //   actions 新 → 页面 openDetails/verifyOne 等 useCallback 依赖它就重建
  //   → columnRenderers 重建 → columns 重建 → antd Table 内部 setState → 再渲染……
  // 形成无限循环，抛 React #185（Maximum update depth exceeded），**整页白屏**。
  // 下面每一项本身都是 useCallback（稳定），所以依赖数组等价于 [instance]。
  const actions: ConnectionSecretActionsApi = useMemo(() => ({
    invalidateForSnapshotExpiry,
    invalidateForReload,
    invalidateForFilterChange,
    invalidateForSelectionChange,
    invalidateAll,
    reveal,
    copy,
    hide,
  }), [
    invalidateForSnapshotExpiry,
    invalidateForReload,
    invalidateForFilterChange,
    invalidateForSelectionChange,
    invalidateAll,
    reveal,
    copy,
    hide,
  ]);

  // updateRevealed 由工厂通过 dependencies 获取；此处保留入参以便将来把揭示状态也收进来
  void updateRevealed;

  return { actions, mount, unmount };
}
