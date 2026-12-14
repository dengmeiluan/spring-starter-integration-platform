/**
 * 资源目录列漏斗·React 层（2026-11-21 W-FACET，标杆 ES 控制台 BrowserView QRT 列漏斗）。
 *
 * 形态：列头漏斗钮（FilterOutlined）→ 受控 Popover 小面板：
 *   口径标注（全量 catalog-stats / 基于当前页）→ 已选 chip（可逐个移除 + 一键清空）
 *   → 值内搜索框 → 值分布列表（值名 + 横向 mini-bar 按占比 + 计数），点选即筛。
 * 回写走主筛选（页面 query 的既有字段，updateFilter 单口），列漏斗只是该列维度的
 * 快捷入口，不另立筛选状态——与工具栏「更多筛选」Select 天然同步。
 *
 * 视觉纪律：mini-bar 复用 .infra-heading-coverage-track/fill 的胶囊轨道几何
 * （资源页 Hero 覆盖度微条同款），填充色与宽度走内联（width 占比 / var(--infra-*)
 * 分类色 token）——CSS 文件不在本次可改清单，零新增样式规则即零死样式守卫债务；
 * infra-column-funnel-* 类名保留为行为/DOM 锚点（测试与调试的 querySelector 入口）。
 * 键盘可达：钮 aria-expanded；面板内 ↑/↓ 移动高亮项、Enter/Space 切换选中、Esc 关闭
 * （antd Popover 自身不保证 Esc 关闭 trigger=click，组件显式处理兜底）。
 *
 * 纯逻辑（分布装配/值内过滤/回写切换/当前页聚合/色映射）在 columnFunnelView.ts，
 * node:test 直接单测——本文件只做渲染与事件接线。
 */
import React, { useMemo, useState } from 'react';
import { FilterOutlined, SearchOutlined } from '@ant-design/icons';
import { Button, Checkbox, Popover } from 'antd';
import EmptyState from '../../components/EmptyState';
import { SearchInput } from '../../components/SearchInput';
import SemanticTag from '../../components/SemanticTag';
import type { ConsoleTableColumn } from '../../components/table/ConsoleTable';
import type { InfrastructureResourceGroupVO } from '../../api/infrastructure';
import {
  type FunnelEntry,
  type FunnelScope,
  filterFunnelEntries,
  funnelToneColorVar,
} from './columnFunnelView';

/** 资源目录表格列类型（与页面 buildResourceColumns 产物同形，本组件仅服务该表）。 */
type ResourceTableColumns = ConsoleTableColumn<InfrastructureResourceGroupVO>[];

/** 单列漏斗面板的完整入参（页面装配层提供，attachColumnFunnels 按列注入）。 */
export interface ColumnFunnelPanelProps {
  /** 列名（aria-label / 面板标题口径）。 */
  label: string;
  entries: FunnelEntry[];
  /** 该列当前主筛选选中值（query 既有字段，只读消费）。 */
  selected: readonly string[];
  /** 值分布口径：'catalog-stats' 全量 / 'current-page' 当前页聚合（面板必须标注）。 */
  scope: FunnelScope;
  disabled?: boolean;
  /** 点选/移除 chip 的对称切换（回写主筛选用）。 */
  onToggle: (value: string) => void;
  onClear: () => void;
}

const SCOPE_LABELS: Record<FunnelScope, string> = {
  'catalog-stats': '全量口径 · catalog-stats',
  'current-page': '基于当前页（当前已加载行聚合）',
};

/** 列漏斗钮 + 面板。挂进列头 title，事件全部 stopPropagation（列头 onMouseDown 是列宽拖拽柄）。 */
function ColumnFunnelHead({
  label,
  entries,
  selected,
  scope,
  disabled,
  onToggle,
  onClear,
}: ColumnFunnelPanelProps) {
  const [open, setOpen] = useState(false);
  const [keyword, setKeyword] = useState('');
  const [activeIndex, setActiveIndex] = useState(0);

  const visibleEntries = useMemo(
    () => filterFunnelEntries(entries, keyword),
    [entries, keyword],
  );
  const labelByValue = useMemo(
    () => new Map(entries.map((entry) => [entry.value, entry.label] as const)),
    [entries],
  );
  const selectedLabels = useMemo(
    () => selected.map((value) => labelByValue.get(value) ?? value),
    [selected, labelByValue],
  );

  const handlePanelKeyDown = (event: React.KeyboardEvent<HTMLDivElement>) => {
    if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
      event.preventDefault();
      if (!visibleEntries.length) return;
      const delta = event.key === 'ArrowDown' ? 1 : -1;
      setActiveIndex((current) => (
        (current + delta + visibleEntries.length) % visibleEntries.length
      ));
      return;
    }
    if (event.key === 'Enter' || event.key === ' ') {
      const entry = visibleEntries[activeIndex];
      if (entry) {
        event.preventDefault();
        onToggle(entry.value);
      }
      return;
    }
    if (event.key === 'Escape') {
      event.preventDefault();
      setOpen(false);
    }
  };

  return (
    <Popover
      trigger="click"
      placement="bottomLeft"
      open={open}
      onOpenChange={(next) => {
        setOpen(next);
        if (next) setActiveIndex(0);
      }}
      overlayClassName="infra-column-funnel-popover"
      content={(
        <div
          className="infra-column-funnel"
          role="group"
          aria-label={`${label} 列筛选`}
          style={{ width: 280 }}
          onKeyDown={handlePanelKeyDown}
        >
          <div className="infra-column-funnel-scope" style={{ fontSize: 12, color: 'var(--qh-text-secondary)', marginBottom: 6 }}>
            {SCOPE_LABELS[scope]}
          </div>
          {selected.length ? (
            <div className="infra-column-funnel-chips" style={{ display: 'flex', flexWrap: 'wrap', gap: 4, marginBottom: 6, alignItems: 'center' }}>
              {selected.map((value, index) => (
                <SemanticTag
                  key={value}
                  tone="neutral"
                  closable
                  onClose={(event) => {
                    event.preventDefault();
                    onToggle(value);
                  }}
                >
                  {selectedLabels[index]}
                </SemanticTag>
              ))}
              <Button
                type="link"
                size="small"
                className="infra-column-funnel-clear"
                onClick={onClear}
              >
                清空
              </Button>
            </div>
          ) : null}
          <SearchInput
            value={keyword}
            onChange={(next) => {
              setKeyword(next);
              setActiveIndex(0);
            }}
            ariaLabel={`${label} 值内搜索`}
            placeholder="值内搜索"
            width="100%"
            prefix={<SearchOutlined />}
            inputClassName="infra-column-funnel-search"
            wrapperStyle={{ display: 'contents' }}
            onKeyDown={(event) => event.stopPropagation()}
          />
          <ul
            className="infra-column-funnel-list"
            role="listbox"
            aria-multiselectable
            aria-label={`${label} 值分布`}
            style={{ listStyle: 'none', margin: '6px 0 0', padding: 0, maxHeight: 264, overflowY: 'auto' }}
          >
            {visibleEntries.map((entry, index) => (
              <li
                key={entry.value}
                role="option"
                aria-selected={selected.includes(entry.value)}
                tabIndex={index === activeIndex ? 0 : -1}
                className="infra-column-funnel-option"
                data-active={index === activeIndex || undefined}
                style={{
                  display: 'flex',
                  alignItems: 'center',
                  gap: 8,
                  padding: '3px 4px',
                  borderRadius: 6,
                  cursor: 'pointer',
                  background: index === activeIndex ? 'var(--infra-fill)' : undefined,
                }}
                onClick={() => onToggle(entry.value)}
                onKeyDown={(e) => {
                  if (e.key === 'Enter' || e.key === ' ') {
                    e.preventDefault();
                    onToggle(entry.value);
                  }
                }}
                onMouseEnter={() => setActiveIndex(index)}
              >
                <Checkbox
                  checked={selected.includes(entry.value)}
                  aria-hidden
                  tabIndex={-1}
                  onChange={() => undefined}
                  onClick={(event) => event.stopPropagation()}
                />
                <span
                  className="infra-column-funnel-name"
                  style={{ flex: '0 1 auto', overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}
                  title={entry.label}
                >
                  {entry.label}
                </span>
                <span
                  className="infra-heading-coverage-track infra-column-funnel-track"
                  aria-hidden="true"
                  style={{ flex: '1 1 auto', width: 'auto' }}
                >
                  <span
                    className="infra-heading-coverage-fill infra-column-funnel-fill"
                    style={{
                      width: `${entry.barPercent}%`,
                      background: funnelToneColorVar(entry.tone),
                      opacity: 0.85,
                    }}
                  />
                </span>
                <span
                  className="infra-column-funnel-count"
                  style={{ flex: '0 0 auto', minWidth: 52, textAlign: 'right', fontSize: 12, color: 'var(--qh-text-secondary)', fontVariantNumeric: 'tabular-nums' }}
                  title={`占比 ${(entry.share * 100).toFixed(1)}%`}
                >
                  {entry.count.toLocaleString()}
                </span>
              </li>
            ))}
            {!visibleEntries.length ? (
              <li style={{ listStyle: 'none' }}>
                <EmptyState compact description={keyword.trim() ? '无匹配值' : '当前口径下无值'} />
              </li>
            ) : null}
          </ul>
        </div>
      )}
    >
      <Button
        type="text"
        size="small"
        className={`infra-column-funnel-trigger${selected.length ? ' infra-column-funnel-trigger--active' : ''}`}
        aria-label={`${label} 列筛选`}
        aria-expanded={open}
        aria-haspopup="dialog"
        icon={<FilterOutlined />}
        disabled={disabled}
        onMouseDown={(event) => event.stopPropagation()}
        onContextMenu={(event) => event.stopPropagation()}
        onClick={(event) => {
          event.stopPropagation();
          setOpen(true);
        }}
        onKeyDown={(event) => event.stopPropagation()}
      />
    </Popover>
  );
}

/**
 * 列装配：给指定 dataIndex 的列头注入漏斗钮（原 title 原样保留，钮缀其后）。
 * 只动 title——onHeaderCell（列宽拖拽/键盘）原样穿透，页面 columnsKeyboard 的
 * 包装层继续生效。panels 里没有的列原样返回（宁小勿贪：只挂四列）。
 */
export function attachColumnFunnels(
  columns: ResourceTableColumns | null | undefined,
  panels: Record<string, ColumnFunnelPanelProps>,
): ResourceTableColumns {
  return (columns ?? []).map((column) => {
    const key = String(column.dataIndex ?? column.key ?? '');
    const panel = panels[key];
    if (!panel) return column;
    return {
      ...column,
      title: (
        <span className="infra-column-funnel-head" style={{ display: 'inline-flex', alignItems: 'center', gap: 2 }}>
          {column.title as React.ReactNode}
          <ColumnFunnelHead {...panel} />
        </span>
      ),
    };
  });
}
