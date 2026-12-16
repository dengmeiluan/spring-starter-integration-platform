import { create } from 'zustand';
import { persist } from 'zustand/middleware';
import {
  attemptSessionLoginRedirect,
  clearLoginRedirectGuard,
} from '../utils/hostLogin.ts';

/**
 * console 最小会话 store：持有 token 与 infra 权限集。
 * 默认使用中性 persist key（`infra-console-auth`），宿主可通过
 * `window.__INFRA_AUTH_STORAGE_KEY__` 或 `<meta name="infra-auth-storage-key">` 覆盖以复用既有会话。
 *
 * 2.0.51 前 hasPermission 恒 true——所有按钮对任何进入者可见，点击后才被服务端
 * @PreAuthorize 拒绝（403）。现在启动时经 GET /infrastructure/session 拉取当前
 * 用户真实 infra 权限集（ConsoleApp 引导），按钮级可见性按真值裁决；服务端
 * 裁决（HTTP hasPermission SPI / WS 每消息重认证）仍是最终防线。
 *
 * permissions 不持久化：随 token 每次会话重新拉取，避免权限回收后本地残留。
 * 拉取完成前 hasPermission 恒 false（fail-closed）——刷新类重动作宁可短暂
 * 隐藏，不可误放。
 */
interface AuthState {
  token: string;
  /** D1：门户会话失效显式态。不持久化——页面重开后随重新进入自然复位。 */
  sessionExpired: boolean;
  /** 当前用户 infra: 权限集（服务端 /infrastructure/session 真值；未拉取=空）。 */
  permissions: string[];
  /** 权限集是否完成首次拉取（失败也置 true——fail-closed，不无限悬挂）。 */
  permissionsLoaded: boolean;
  /**
   * 2026-11-13：权限引导**失败**（非 401）的显式位。
   *
   * <p>此前失败只把 permissions 清空，页面无法区分「没权限」与「权限没拉到」，
   * 一律渲染「无权限」——把网络故障说成授权问题，是最容易误导人的一种错判。
   * 401 路径（sessionExpired）单独归一，两者不合并。
   */
  permissionsFailed: boolean;
  logout: () => void;
  markSessionExpired: () => void;
  applySessionPermissions: (permissions: string[]) => void;
  /** 权限引导最终失败（重试后仍 401/网络失败）的专用落点：绝不触碰 sessionExpired。 */
  applyPermissionLoadFailure: () => void;
  hasPermission: (permission: string) => boolean;
}

export const useAuthStore = create<AuthState>()(
  persist(
    (set, get) => ({
      token: '',
      sessionExpired: false,
      permissions: [],
      permissionsLoaded: false,
      permissionsFailed: false,
      logout: () => set({ token: '', permissions: [], permissionsLoaded: false, permissionsFailed: false }),
      markSessionExpired: () => {
        set({
          // 不清空共享 localStorage 中的 token（避免跨应用写放大）。只置失效位 +
          // 权限清空（fail-closed：失效会话不残留任何按钮可见性）。
          sessionExpired: true,
          permissions: [],
          permissionsLoaded: false,
          permissionsFailed: false,
        });
        // 2026-12-03：HTTP 401 / WS 1008 共用这一落点——失效即跳门户登录
        // （60s 防抖；不可识别宿主时不动，保留横幅）。嵌入门户时同样有效：
        // 同源可直接导航 top，跨域 top 导航失败回落本窗口。
        attemptSessionLoginRedirect();
      },
      applySessionPermissions: (permissions) => {
        set({
          permissions: Array.isArray(permissions) ? permissions : [],
          permissionsLoaded: true,
          // 拉取成功=会话有效：复位失效位（否则横幅在 SPA 内永挂，无恢复路径）
          sessionExpired: false,
          permissionsFailed: false,
        });
        // 会话恢复 → 防抖位归零：下次真失效还能立即跳
        clearLoginRedirectGuard();
      },
      // 2.0.53 第七轮：失败兜底此前复用 applySessionPermissions([])——它无条件
      // sessionExpired:false，把 401 拦截器刚置上的失效位又清掉，用户落入
      // 「无横幅、无按钮、无解释」死屏。失败只落 fail-closed 权限态，失效位归 401 路径管。
      // 2026-11-13：失败另置显式位——页面据此说「权限状态不可用」，而不是「你没有权限」。
      applyPermissionLoadFailure: () => set({
        permissions: [],
        permissionsLoaded: true,
        permissionsFailed: true,
      }),
      hasPermission: (permission: string) => get().permissions.includes(permission),
    }),
    {
      name: (() => {
        if (typeof window !== 'undefined') {
          const fromGlobal = (window as { __INFRA_AUTH_STORAGE_KEY__?: string }).__INFRA_AUTH_STORAGE_KEY__?.trim();
          if (fromGlobal) return fromGlobal;
        }
        if (typeof document !== 'undefined') {
          const fromMeta = document.querySelector<HTMLMetaElement>('meta[name="infra-auth-storage-key"]')?.content?.trim();
          if (fromMeta) return fromMeta;
        }
        return 'infra-console-auth';
      })(),
      partialize: (state) => ({ token: state.token }),
    },
  ),
);
