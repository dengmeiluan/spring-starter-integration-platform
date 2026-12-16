/*
 * 状态点 class 拼装单源（2026-12-02 收敛）。
 *
 * 此前 3 处同构本地函数（scanBadgeDotClass / connectivityDotClass / scanDotClass）
 * 各自拼 `infra-dot[-tone]`，另有 4 处内联三元。tone 词表各域不同（error→err、
 * unknown→灰档），但**拼装本身**只有这一种形状；CSS 色档同样只有
 * .infra-dot-ok / -warn / -err（polish.css，54 批视觉基线）。
 * 各域保留自己的 tone→modifier 映射，拼装统一走这里。
 */
export function infraDotClass(modifier?: string | null): string {
  return modifier ? `infra-dot infra-dot-${modifier}` : 'infra-dot';
}
