import { useCallback, useEffect, useMemo } from 'react';
import { capMatched } from './searchCore.ts';
import { prevCursor, nextCursor } from '../../utils/table-core/hitCursor.ts';

/**
 * 结果内查找的命中导航（2026-12-02 合并重复实现）。
 *
 * <p>连接中心与资源中心此前各写一份完全同构的命中游标接线：300 行封顶 →
 * 命中 id 集 → count 收缩钳制 → 滚动定位 → Enter/Shift+Enter 前后跳。
 * 差异只有行身份键、滚动容器选择器与行高估算，其余逐行相同。用户令
 * 「多套相同职责组件必须合并单一组件」，故收成唯一钩子。</p>
 *
 * <p>hitIdx 由宿主持有（资源中心的列装配在命中集之前就要读它），钩子只做
 * 受控导航与钳制。</p>
 */
export interface HitNavigationOptions<Row> {
  /** 命中行全集（computeMatchedRows 的结果，未封顶）。 */
  hitRows: Row[];
  /** 全量行（未筛）；onlyMatches 打开时渲染集=命中集，否则=它。 */
  allRows: Row[];
  /** 搜索态（关键词已生效）；关闭时游标计数归零。 */
  searchActive: boolean;
  onlyMatches: boolean;
  rowKeyOf: (row: Row) => string;
  /** 表体滚动容器选择器（窗口化定位直接推 scrollTop）。 */
  scrollSelector: string;
  /** 行高（未测出前的估算值）。 */
  rowHeight: number;
  hitIdx: number;
  setHitIdx: (next: number | ((current: number) => number)) => void;
}

export interface HitNavigationApi<Row> {
  cappedRows: Row[];
  /** 当前渲染的可见行（页面 dataSource 用）。 */
  visibleRows: Row[];
  capped: boolean;
  hitIds: Set<string>;
  hitCount: number;
  hitCurrentRow: Row | undefined;
  goToHit: (idx: number) => void;
  onHitPrev: () => void;
  onHitNext: () => void;
}

/** 命中封顶（≥300 行）——es 同款：游标在封顶集内导航并明示。 */
export const HIT_CAP = 300;

export function useHitNavigation<Row>(opts: HitNavigationOptions<Row>): HitNavigationApi<Row> {
  const { hitRows, allRows, searchActive, onlyMatches, rowKeyOf, scrollSelector, rowHeight, hitIdx, setHitIdx } = opts;

  const { rows: cappedRows, capped } = useMemo(() => capMatched(hitRows, HIT_CAP), [hitRows]);
  const visibleRows = searchActive && onlyMatches ? cappedRows : allRows;
  const hitIds = useMemo(() => new Set(cappedRows.map(rowKeyOf)), [cappedRows, rowKeyOf]);

  const hitCount = searchActive ? cappedRows.length : 0;
  useEffect(() => {
    setHitIdx((current) => (current > hitCount ? hitCount : current));
  }, [hitCount, setHitIdx]);

  const hitCurrentRow = searchActive && hitIdx >= 1 ? cappedRows[hitIdx - 1] : undefined;

  const scrollHitRowIntoView = useCallback((idx: number) => {
    const row = cappedRows[idx - 1];
    if (!row) return;
    const visibleIdx = onlyMatches ? idx - 1 : visibleRows.indexOf(row);
    if (visibleIdx < 0) return;
    const body = document.querySelector<HTMLElement>(scrollSelector);
    if (!body) return;
    body.scrollTop = Math.max(0, rowHeight * visibleIdx - body.clientHeight / 3);
  }, [cappedRows, onlyMatches, visibleRows, scrollSelector, rowHeight]);

  const goToHit = useCallback((idx: number) => {
    setHitIdx(idx);
    scrollHitRowIntoView(idx);
  }, [setHitIdx, scrollHitRowIntoView]);

  const onHitPrev = useCallback(
    () => goToHit(prevCursor(Math.max(hitIdx, 1), hitCount)),
    [goToHit, hitIdx, hitCount],
  );
  const onHitNext = useCallback(
    () => goToHit(nextCursor(hitIdx, hitCount)),
    [goToHit, hitIdx, hitCount],
  );

  return { cappedRows, visibleRows, capped, hitIds, hitCount, hitCurrentRow, goToHit, onHitPrev, onHitNext };
}
