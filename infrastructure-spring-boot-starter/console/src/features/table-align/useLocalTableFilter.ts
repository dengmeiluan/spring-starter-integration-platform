/*
 * 局部表筛选 + 分页（2026-12-02 单源）：抽屉里的子表/组列表/队列列表都要
 * 「大表给检索、筛选回第 1 页、页码不越界」这套行为。此前只有实时卡子表写了
 * 一份（检索/分页），组列表与队列列表没有（几百行整表渲染、无定位入口）。
 * 把行为收成一个纯钩子，宿主只提供取值器与页大小。
 */
import { useEffect, useState } from 'react';

export interface LocalTableFilter<Row> {
  needle: string;
  setNeedle: (next: string) => void;
  lowerNeedle: string;
  /** 过滤后的行（无检索词时原样返回）。 */
  visibleRows: Row[];
  /** 钳制后的页码（数据变少/刷新后不会越界）。 */
  page: number;
  setPage: (next: number) => void;
  pageCount: number;
}

export function useLocalTableFilter<Row>(
  rows: Row[],
  searchTextOf: (row: Row) => string,
  pageSize: number,
): LocalTableFilter<Row> {
  const [needle, setNeedle] = useState('');
  const [rawPage, setRawPage] = useState(1);
  const lowerNeedle = needle.trim().toLowerCase();
  const visibleRows = lowerNeedle
    ? rows.filter((row) => searchTextOf(row).toLowerCase().includes(lowerNeedle))
    : rows;
  // 检索词一变就回第一页；数据刷新后页数变小也不越界。
  useEffect(() => {
    setRawPage(1);
  }, [lowerNeedle]);
  const pageCount = Math.max(1, Math.ceil(visibleRows.length / Math.max(1, pageSize)));
  return {
    needle,
    setNeedle,
    lowerNeedle,
    visibleRows,
    page: Math.min(rawPage, pageCount),
    setPage: setRawPage,
    pageCount,
  };
}
