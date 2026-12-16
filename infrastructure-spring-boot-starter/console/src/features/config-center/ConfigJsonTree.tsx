import React, { useMemo, useState } from 'react';
import JsonView from '@uiw/react-json-view';
import { copyWithToast } from '../../utils/manualCopy';
import { jsonPath } from './jsonTreeModel';

const PAGE_SIZE = 200;

export default function ConfigJsonTree({
  value,
  nodeCount,
  currentPath,
  hitPaths,
  expandedPaths,
  onCopied,
}: {
  value: object;
  nodeCount: number;
  currentPath?: string;
  hitPaths?: ReadonlySet<string>;
  expandedPaths?: ReadonlySet<string>;
  onCopied?: (text: string) => void;
}) {
  const [page, setPage] = useState(0);
  const entries = useMemo(() => Object.entries(value), [value]);
  const isPaged = nodeCount > 5000 && entries.length > PAGE_SIZE;
  const pageCount = Math.ceil(entries.length / PAGE_SIZE);
  const visibleValue = useMemo(() => {
    if (!isPaged) return value;
    const start = page * PAGE_SIZE;
    return Object.fromEntries(entries.slice(start, start + PAGE_SIZE));
  }, [entries, isPaged, page, value]);

  const theme = {
    '--w-rjv-font-family': 'var(--infra-font-mono, monospace)',
    '--w-rjv-font-size': 'var(--infra-font-size-group)',
    '--w-rjv-color': 'var(--qh-text)',
    '--w-rjv-background-color': 'var(--qh-bg-code)',
    '--w-rjv-line-color': 'var(--qh-border-secondary)',
    '--w-rjv-arrow-color': 'var(--qh-text-secondary)',
    '--w-rjv-key-string': 'var(--qh-text)',
    '--w-rjv-key-number': 'var(--infra-code-string)',
    '--w-rjv-type-string-color': 'var(--qh-primary)',
    '--w-rjv-type-int-color': 'var(--infra-code-string)',
    '--w-rjv-type-float-color': 'var(--infra-code-string)',
    '--w-rjv-type-boolean-color': 'var(--infra-code-type)',
    '--w-rjv-type-null-color': 'var(--infra-text-tertiary)',
    '--w-rjv-info-color': 'var(--qh-text-tertiary)',
    '--w-rjv-copied-color': 'var(--qh-primary)',
    '--w-rjv-copied-success-color': 'var(--qh-success)',
  } as React.CSSProperties;

  return (
    <div data-testid="cc-json-tree" style={theme}>
      {isPaged ? (
        <div style={{ display: 'flex', alignItems: 'center', gap: 8, marginBottom: 8 }}>
          <button type="button" disabled={page === 0} onClick={() => setPage((current) => current - 1)}>上一页</button>
          <span style={{ color: 'var(--qh-text-secondary)', fontVariantNumeric: 'tabular-nums' }}>
            第 {page + 1}/{pageCount} 页，每页 {PAGE_SIZE} 项 · 可逐层展开
          </span>
          <button type="button" disabled={page + 1 >= pageCount} onClick={() => setPage((current) => current + 1)}>下一页</button>
        </div>
      ) : null}
      <JsonView
        value={visibleValue}
        collapsed={false}
        shouldExpandNodeInitially={(_isExpanded, { keys, level }) => (
          level < 2 || expandedPaths?.has(encodeURIComponent(JSON.stringify(keys))) === true
        )}
        displayDataTypes
        displayObjectSize
        enableClipboard
        shortenTextAfterLength={240}
        beforeCopy={(copyText) => copyText}
        onCopied={(text) => onCopied?.(text)}
        style={theme}
      >
        <JsonView.KeyName
          render={({ children, ...props }, { keys = [] }) => {
            const key = String(children ?? '');
            const path = encodeURIComponent(JSON.stringify(keys));
            const isHit = hitPaths?.has(path) ?? false;
            const isCurrent = currentPath === path;
            return (
              <span
                {...props}
                data-cc-tree-path={path}
                className={`${props.className ?? ''}${isHit ? ' is-hit' : ''}${isCurrent ? ' is-cur' : ''}`}
              >
                {children}
                <button
                  type="button"
                  aria-label={`复制键 ${key}`}
                  title="复制键名"
                  onClick={(event) => {
                    event.stopPropagation();
                    void copyWithToast(key, '键名');
                  }}
                >
                  键
                </button>
                <button
                  type="button"
                  aria-label={`复制路径 ${path}`}
                  title="复制 JSON 路径"
                  onClick={(event) => {
                    event.stopPropagation();
                    void copyWithToast(jsonPath(keys), 'JSON 路径');
                  }}
                >
                  路径
                </button>
              </span>
            );
          }}
        />
      </JsonView>
    </div>
  );
}
