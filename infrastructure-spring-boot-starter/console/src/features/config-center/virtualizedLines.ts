/*
 * 超大配置窗口化渲染的纯函数（2026-11-20 W19）。
 *
 * 背景：STRUCTURED_LINE_LIMIT=4000 行以上的配置此前整块回退纯文本——检索/命中
 * 导航/键值分色全灭。窗口化后只渲染「视口 ±200 行」，这些函数负责窗口计算与
 * 检索命中行号索引：算法错只会表现为「滚动定位漂移 / 命中跳转跳空」，人眼极难
 * 复现，全部抽成纯函数用单测钉住（与 windowedTable.ts 同一纪律）。
 *
 * 为什么窗口算法**复制** windowedTable.calculateRenderWindow 而不是 import：
 * 本文件要能被 node:test 直跑单测——仓内测试运行器（run-tests.mjs）不带扩展名
 * 补全 hook，import 链上任何 vite 风格无扩展名相对导入（'../windowedTable'）
 * 都会 ERR_MODULE_NOT_FOUND。保持本文件零内部依赖（叶子模块）是可测的前提，
 * 复制口径与 configLineTokenize 复制 jsonHighlightTokens 的先例一致；
 * 行为对齐由 configCenterVirtualized.test.ts 的边界用例钉住。
 */

/** 视口上下各多渲染的行数（任务钉的口径：视口 ±200 行）。 */
export const CODE_WINDOW_OVERSCAN_LINES = 200;

/**
 * 由滚动位置算渲染窗口（与连接/资源中心表格的 calculateRenderWindow 同一算法：
 * start 钳进 [0, total-1] 防深滚后换内容时 scrollTop 瞬间超界；count 覆盖
 * 视口行数 + 上下过扫，且不超总行数）。
 */
export function calculateCodeLineWindow(
  scrollTop: number,
  viewportHeight: number,
  rowHeight: number,
  totalLines: number,
): { start: number; count: number } {
  const safeRowHeight = rowHeight > 0 ? rowHeight : 87;
  const safeTotal = Math.max(totalLines, 0);
  const start = Math.max(
    0,
    Math.min(Math.floor(scrollTop / safeRowHeight) - CODE_WINDOW_OVERSCAN_LINES, safeTotal - 1),
  );
  const visible = Math.ceil(viewportHeight / safeRowHeight) + CODE_WINDOW_OVERSCAN_LINES * 2;
  const count = Math.min(safeTotal - start, Math.max(visible, 1));
  return { start, count: Math.max(count, 0) };
}

/**
 * 检索命中的行号列表（0-based 升序）。
 *
 * 窗口化模式下 DOM 里的 <mark> 只有窗口内那些，`querySelectorAll('mark')` 数出来
 * 的命中总数是错的——命中索引必须建在**行号**上，窗口外命中靠跳转按钮滚过去。
 * 空串/纯空白检索词返回空（与 ≤4000 路径 needle.trim() 的口径一致）。
 */
export function findHitLineNumbers(lines: readonly string[], needle: string): number[] {
  const lower = needle.trim().toLowerCase();
  if (!lower) {
    return [];
  }
  const hits: number[] = [];
  for (let index = 0; index < lines.length; index += 1) {
    if (lines[index].toLowerCase().includes(lower)) {
      hits.push(index);
    }
  }
  return hits;
}

/**
 * 把目标行滚到视口中部所需的 scrollTop。
 *
 * 不做上界钳制（totalHeight - viewportHeight）：浏览器对越界 scrollTop 自行钳到
 * max scroll，这里钳了反而要用两套高度来源，多一处漂移入口。下界 0 必须钳：
 * 前几行命中时负 scrollTop 会被静默当 0，但调用方拿返回值做 spacer 对账时会露馅。
 */
export function scrollTopForLine(lineIndex: number, rowHeight: number, viewportHeight: number): number {
  const safeRowHeight = rowHeight > 0 ? rowHeight : 1;
  return Math.max(0, lineIndex * safeRowHeight - Math.max(viewportHeight, 0) / 2);
}
