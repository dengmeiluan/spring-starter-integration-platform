import { useEffect, useRef } from 'react';
import type { InputRef } from 'antd';
import { Input, Checkbox, Button, Tooltip } from 'antd';
import { SearchOutlined, UpOutlined, DownOutlined, CloseOutlined } from '@ant-design/icons';

/**
 * 表格查找条（全站唯一，2026-12-07 收归 ConsoleTable 引擎独占）。
 *
 * <p>两种出场方式，同一个长相：</p>
 * <ul>
 *   <li><b>常驻</b>（pinned）：本地数据 ≥20 行的表，查找框一直在表头上方，等于「筛选框」；
 *       没有关闭钮（清空即恢复），不抢焦点；</li>
 *   <li><b>唤起</b>：Ctrl/⌘+F 打开、Esc / ✕ 关闭，打开即聚焦。</li>
 * </ul>
 * <p>「只看命中行」开 = 过滤（默认）；关 = 高亮 + n/m 游标（Enter 下一处、Shift+Enter 上一处）。</p>
 */
export interface TableSearchBarProps {
  value: string;
  onChange: (v: string) => void;
  count: number;
  onlyMatches: boolean;
  onOnlyMatchesChange: (v: boolean) => void;
  placeholder?: string;
  onClose: () => void;
  /** 当前命中游标（1-based，0=尚未导航）。 */
  current?: number;
  onPrev?: () => void;
  onNext?: () => void;
  /** 常驻：不自动聚焦、不渲染关闭钮。 */
  pinned?: boolean;
  /** 检索范围的总行数（计数文案「m / n」）。 */
  total?: number;
  /** 检索口径（服务端分页表只查本页时写「本页」）。 */
  scopeLabel?: string;
}

export function TableSearchBar(props: TableSearchBarProps) {
  const inpRef = useRef<InputRef>(null);
  useEffect(() => {
    if (!props.pinned) inpRef.current?.focus({ cursor: 'all' });
  }, [props.pinned]);
  const navReady = !props.onlyMatches && props.count > 0 && Boolean(props.onPrev && props.onNext);
  const hasQuery = props.value.trim().length > 0;
  const countText = !hasQuery
    ? (props.scopeLabel ? `查找范围：${props.scopeLabel}` : '')
    : props.onlyMatches
      ? `${props.count}${props.total !== undefined ? ` / ${props.total}` : ''} 行`
      : (props.current && props.current > 0 ? `${props.current}/${props.count}` : `${props.count} 处命中`);

  return (
    <div
      className={`infra-tsb${props.pinned ? ' is-pinned' : ''}`}
      role="search"
      onKeyDown={(e) => {
        if (e.key === 'Escape') {
          e.stopPropagation();
          if (props.pinned) props.onChange('');
          else props.onClose();
        }
      }}
    >
      <Input
        ref={inpRef}
        size="small"
        prefix={<SearchOutlined aria-hidden="true" />}
        placeholder={props.placeholder ?? '在表内查找…'}
        aria-label={props.placeholder ?? '在表内查找'}
        value={props.value}
        allowClear={Boolean(props.pinned)}
        className="infra-tsb-input"
        onChange={(e) => props.onChange(e.target.value)}
        onKeyDown={(e) => {
          if (!navReady) return;
          if (e.key === 'Enter') {
            e.preventDefault();
            if (e.shiftKey) props.onPrev?.();
            else props.onNext?.();
          }
        }}
      />
      <span
        className={`infra-tsb-count${hasQuery && props.count === 0 ? ' is-empty' : ''}`}
        aria-live="polite"
      >
        {countText}
      </span>
      {navReady ? <UpDownNav onPrev={() => props.onPrev?.()} onNext={() => props.onNext?.()} /> : null}
      <Tooltip title="开：只显示命中行；关：保留全部行并高亮命中，可上下跳转">
        <Checkbox
          className="infra-tsb-only"
          checked={props.onlyMatches}
          onChange={(e) => props.onOnlyMatchesChange(e.target.checked)}
        >
          只看命中行
        </Checkbox>
      </Tooltip>
      {props.pinned ? null : (
        <Button size="small" type="text" aria-label="关闭查找" onClick={props.onClose} icon={<CloseOutlined />} />
      )}
    </div>
  );
}

export function UpDownNav(props: { onPrev: () => void; onNext: () => void; disabled?: boolean }) {
  return (
    <>
      <Button size="small" type="text" aria-label="上一个命中" disabled={props.disabled} onClick={props.onPrev} icon={<UpOutlined />} />
      <Button size="small" type="text" aria-label="下一个命中" disabled={props.disabled} onClick={props.onNext} icon={<DownOutlined />} />
    </>
  );
}
