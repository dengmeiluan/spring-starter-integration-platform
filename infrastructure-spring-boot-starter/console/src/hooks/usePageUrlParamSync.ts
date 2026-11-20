import { useCallback, useEffect, useRef } from 'react';

/**
 * KeepAlive 二次进入的 URL 参数重读（2026-11-20）。
 *
 * <h3>为什么需要</h3>
 * 壳是 hash 路由 + KeepAlive（ConsoleApp 已访问页 display:none 保持挂载，切 tab 不卸载）。
 * 跨页跳转链（连接→资源 parseLocatorQuery、资源/其他→连接 parseConnectionUrlQuery、
 * 连接→配置中心 cc-* 三键）都是**挂载时懒初始化读一次** location.search（useState 初值
 * 函数，注释自证「只消费这一次」）。shim navigate = pushState + 手动派发 hashchange
 * 切 tab——KeepAlive 下目标页不重挂载，懒初始化不再执行，二次进入的跳转参数全部丢失。
 * 本 hook 监听 hashchange，把「本页认领键集」的参数变化重新喂回页面的应用链。
 *
 * <h3>三道守卫（防误触发）</h3>
 * <ol>
 *   <li>routeHash 不匹配不动作：KeepAlive 常驻页**都会**收到全局 hashchange，
 *       且 env/product 等参数名连接/资源两页共享（ConsoleApp 导航注释同款认知），
 *       隐藏页抢跑会篡改自身 state 并经各自的回写 effect 污染地址栏；</li>
 *   <li>认领键全不存在不动作：跳转/切 tab 未带本页参数时保持页面现状
 *       （壳导航点击本就清 search）；</li>
 *   <li>序列化快照与上次已消费值相同不动作：同参数重复派发不重放
 *       （KeepAlive 已保留状态，重放同值只会多一轮渲染）。</li>
 * </ol>
 *
 * <h3>防自覆盖：依赖「页面自身回写不派发事件」</h3>
 * 三页把筛选回写 URL 走 history.replaceState（shim 对其做的保 hash 包装同样不派发
 * 任何事件），浏览器只对 hash 变更派发 hashchange——页面自己改筛选永远不会喂进本
 * hook，不存在「回写→重读→再应用」循环。**该依赖必须保持**：将来若有人把回写改成
 * pushState+派发 hashchange 的跳转语义，会与本 hook 形成互相驱动，届时需先改本文件。
 *
 * <h3>consumed 只在两处更新（P1 修复 2026-11-20）</h3>
 * 守卫三的前提是「consumed = 页面实际状态」，但 hashchange 应用成功只是其一；另一处
 * 是**页面自身回写 URL 后**调用本 hook 返回的 refreshConsumed() 显式对齐。缺了后者的
 * 复现链：挂载带 ?cc-ns=A → consumed 记住 → 用户页内切命名空间（回写走 replaceState
 * 不派发事件，consumed 不变）→ 他页跳回携带与挂载时**完全相同**的参数 →
 * snapshot === consumed → 不应用，跳转参数被静默吞掉。铁律：**别在 hashchange 处理器里
 * 无条件重置 consumed**（隐藏页抢跑/自覆盖问题会回来），对齐只能由页面回写点发起。
 *
 * <h3>可测性</h3>
 * 与 useServerPagination 同款纪律：node:test 无 DOM，纯函数（urlParamSnapshot）与
 * 事件绑定（bindPageUrlParamSync）直接导出可测；hook 只剩 useEffect 样板。
 */

/** hook 配置：keys/routeHash/apply 三件套，apply 建议是 useCallback 产物。 */
export interface PageUrlParamSyncOptions {
  /** 本页认领的 URL 参数键集（以各页 parse* 函数白名单为准；如连接页 env/product/c-q…）。 */
  keys: readonly string[];
  /** 本页壳路由 hash 键（'#/connections' 等，与 ConsoleApp ROUTES 同名）。 */
  routeHash: string;
  /** 认领键至少一个存在、且快照 ≠ 上次已消费值时调用；入参为当前完整 search。 */
  apply: (params: URLSearchParams) => void;
}

/** bindPageUrlParamSync 需要的最小宿主面（真实 window / 测试 fake 均可满足）。 */
export interface PageUrlParamSyncTarget {
  addEventListener(type: 'hashchange', listener: () => void): void;
  removeEventListener(type: 'hashchange', listener: () => void): void;
  readonly location: { readonly search: string; readonly hash: string };
}

/**
 * 只保留认领键并序列化成稳定快照（键按 keys 顺序、同键多值按出现序拼接）。
 * 返回 null = 认领键一个都不在（「键不存在不动作」的判据）。快照只用于判等，
 * 不承诺可再解析回参数。
 */
export function urlParamSnapshot(search: string, keys: readonly string[]): string | null {
  const params = new URLSearchParams(search);
  const parts: string[] = [];
  keys.forEach((key) => {
    const values = params.getAll(key);
    if (values.length) {
      parts.push(`${key}=${values.join('\u0000')}`);
    }
  });
  return parts.length ? parts.join('&') : null;
}

/** bindPageUrlParamSync 的返回面：解绑 + consumed 对齐（页面回写点调用）。 */
export interface PageUrlParamSyncBinding {
  /** 解绑 hashchange 监听（KeepAlive 页卸载）。 */
  unbind(): void;
  /**
   * 把「当前 search 的认领键快照」记为已消费。页面自身回写 URL（replaceState 不派发
   * 事件，hook 感知不到）后调用，让 consumed 跟踪页面实际状态——见顶部「consumed 只在
   * 两处更新」。幂等：快照不变时无任何效果。
   */
  refreshConsumed(): void;
}

/**
 * 把「挂载首记 + hashchange 三守卫 + 应用回调」绑定到目标宿主，返回 { unbind,
 * refreshConsumed }。getOptions 每次事件现取：apply/keys 的引用随页面渲染更新
 * （闭包不陈旧），挂载时只把当前快照记为「已消费」而**不应用**——挂载懒初始化
 * useState 已消费过这一次（三页先例），这里再喂一遍会把同一个值重放一轮。
 */
export function bindPageUrlParamSync(
  target: PageUrlParamSyncTarget,
  getOptions: () => PageUrlParamSyncOptions,
): PageUrlParamSyncBinding {
  const snapshotOf = () => urlParamSnapshot(target.location.search, getOptions().keys);
  let consumed = snapshotOf();
  const onHashChange = () => {
    const { keys, routeHash, apply } = getOptions();
    if (target.location.hash !== routeHash) {
      return;
    }
    const snapshot = urlParamSnapshot(target.location.search, keys);
    if (snapshot === null || snapshot === consumed) {
      return;
    }
    consumed = snapshot;
    apply(new URLSearchParams(target.location.search));
  };
  target.addEventListener('hashchange', onHashChange);
  return {
    unbind: () => target.removeEventListener('hashchange', onHashChange),
    refreshConsumed: () => {
      consumed = snapshotOf();
    },
  };
}

/**
 * 页面侧入口：返回 consumed 对齐函数 refreshConsumed，页面在自身 URL 回写
 * effect/单口末尾调用。接入点见 ConfigCenterPage / ConnectionsPage / ResourceLocatorPage。
 */
export function usePageUrlParamSync(options: PageUrlParamSyncOptions): () => void {
  // ref 持有最新配置（apply 的依赖随渲染变化），effect 只挂一次、监听器不反复装卸。
  const optionsRef = useRef(options);
  optionsRef.current = options;
  // effect 建立绑定后才指向真实的 refreshConsumed；此前是 no-op——挂载首轮页面回写
  // effect 可能先于本 effect 跑（声明顺序在前），但那一刻 hook 尚未初始化 consumed，
  // no-op 语义恰好正确（紧随其后的本 effect 以回写后的 search 首记快照）。
  const refreshRef = useRef<() => void>(() => {});
  // stable 引用：页面回写 effect/useCallback 以零代价列入依赖（exhaustive-deps），
  // 不会因渲染刷新而变化。
  const refreshConsumed = useCallback(() => refreshRef.current(), []);
  useEffect(() => {
    const binding = bindPageUrlParamSync(window, () => optionsRef.current);
    refreshRef.current = binding.refreshConsumed;
    return binding.unbind;
  }, []);
  return refreshConsumed;
}
