/**
 * 第六十轮（2026-09-07）：抽屉宽度与视口平衡纯函数层。
 * 39 轮的视口防护是「超视口回退默认」——宽屏拖宽（如 1600）后在略窄视口
 * （如 1600→1440）打开时抽屉仍占满全屏，左侧主表被完全挤没。本层在保留
 * 用户「拖宽」意图与主表最小可见宽度之间取平衡：超限宽度钳到
 * 「视口 - 主表最小保留宽」，而非回退默认值（默认值可能比钳制值更宽）。
 * 纯函数无依赖，node 测试直跑。
 */

export const VIEWPORT_MAIN_PANE_MIN = 360;

/**
 * 视口平衡：宽度超过「视口 - 主表最小保留宽」时钳制。
 * 极窄视口（减保留宽后低于抽屉最小宽）返回原宽度，交由渲染层
 * min(width, 100vw) 兜底——此时任何钳制都无意义。
 */
export function balanceWidthToViewport(width: number, viewport: number): number {
  if (!Number.isFinite(width) || !Number.isFinite(viewport) || viewport <= 0) {
    return width;
  }
  const maxAllowed = viewport - VIEWPORT_MAIN_PANE_MIN;
  if (maxAllowed < 420) {
    // 视口过窄（< 420 + 360 = 780）：钳制值低于抽屉可用下限，交给 CSS 兜底
    return width;
  }
  return Math.min(width, Math.max(maxAllowed, 420));
}
