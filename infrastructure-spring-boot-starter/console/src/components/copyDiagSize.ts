/**
 * 复制诊断弹窗的三档宽度解析（2026-11-21 自 CopyDiagnosticsModal 抽出，P3 债清偿）。
 *
 * <h3>为什么单独成文件</h3>
 * 档位解析是无 React、无 DOM 的纯函数，此前长在 tsx 组件里——node 原生测试
 * runner 不转 JSX、无法 import tsx 模块，行为断言只能靠 vitest 分支 + t.skip
 * 逃生（consolePopupWidthMemory.test.ts 的双 runner 桩）。抽成纯 .ts 后两侧
 * runner 都能静态 import 直测，逃生门删除。
 */

/* R117 尾批：三档宽度（S=560 即原固定宽）。档位解析独立成纯函数：坏存量/空值
   一律回默认档 S，可单测。 */
export const COPY_DIAG_WIDTHS = { S: 560, M: 720, L: 900 } as const;
export type CopyDiagSize = keyof typeof COPY_DIAG_WIDTHS;

export function resolveCopyDiagSize(raw: string | null): CopyDiagSize {
  return raw === 'M' || raw === 'L' ? raw : 'S';
}
