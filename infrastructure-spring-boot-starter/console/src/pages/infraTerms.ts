/**
 * 全局术语表：跨页同一概念只用同一个词。改动需同步更新 tests/infraTerms.test.ts，
 * 契约测试同时扫描页面源码禁止旧词回流（资源源 / 实时确认 / 立即验证 / 验证此连接 / 重新扫描来源）。
 */
export const INFRA_TERMS = {
  /** 登记的资源来源（Nacos 实例 / 云账号等）；禁止再写「资源源」。 */
  source: '来源',
  /** 触发来源扫描的动作按钮文案（两页统一）。 */
  refreshSources: '刷新来源',
  /** 只读连通性验证的动作文案（替代 实时确认 / 立即验证 / 验证此连接）。 */
  verifyReadonly: '只读验证',
  /** 验证完成的状态短语（替代 已实时确认）。 */
  verifiedReadonly: '已只读验证',
} as const;
