/*
 * 2026-11-22 diff 左右列宽拖拽：ConfigDiffDrawer（跨环境对比）与 ConfigEditDrawer
 * （草稿↔远端对比预览）两处 `.config-center-diff` 同构视图共用的分割偏好。
 *
 * <h3>为什么是共享键而不是各记各的</h3>
 * 两个视图行结构同源（config-center-diff-row 四段：左行号/左格/右行号/右格），
 * 用户「键值对比时左格想宽一点」的手感在两个视图是同一件事——分键会让同一个人
 * 在两个抽屉各拖一次（GroupDiffDrawer 复用 diffDrawer 宽度键的同款裁决）。
 *
 * <h3>载荷</h3>
 * 左格百分比整数（20–80），字符串载荷；默认/非法存量一律回 50（等宽）。
 * 行号槽固定 44px 不参与（内容格比例-only，见 .config-center-diff-row 的轨道变量）。
 */
export const DIFF_SPLIT_PREF_KEY = 'infra.config.diffSplit.v1';
export const DIFF_SPLIT_MIN = 20;
export const DIFF_SPLIT_MAX = 80;
export const DIFF_SPLIT_DEFAULT = 50;

export function clampDiffSplit(value: number): number {
  return Math.min(DIFF_SPLIT_MAX, Math.max(DIFF_SPLIT_MIN, Math.round(value)));
}

/** 读持久化分割比（百分比整数）；无存量/非法值回默认 50。 */
export function readDiffSplitPref(): number {
  try {
    const raw = consolePrefsStorage.getItem(DIFF_SPLIT_PREF_KEY);
    if (!raw) {
      return DIFF_SPLIT_DEFAULT;
    }
    const value = Number(raw);
    if (!Number.isFinite(value)) {
      return DIFF_SPLIT_DEFAULT;
    }
    return clampDiffSplit(value);
  } catch {
    /* 非浏览器环境/隐私模式：回默认 */
    return DIFF_SPLIT_DEFAULT;
  }
}

/** 松手/键盘调宽后才落盘（拖拽中只 setState 不写存储，useResizableDrawer 同纪律）。 */
export function persistDiffSplit(value: number): void {
  try {
    consolePrefsStorage.setItem(DIFF_SPLIT_PREF_KEY, String(clampDiffSplit(value)));
  } catch {
    /* 非浏览器环境/隐私模式：仅内存态 */
  }
}
import { consolePrefsStorage } from '../../store/consolePrefs.ts';

