import { useEffect, useRef } from 'react';
import type { InputRef } from 'antd';
import { Input, Checkbox, Button } from 'antd';
import { SearchOutlined, UpOutlined, DownOutlined, CloseOutlined } from '@ant-design/icons';

/* 二百三十八批 I3：表内查找条（es Grid SearchBar 对位——Ctrl+F 唤起，窗口化
   吞掉浏览器原生查找覆盖面后的替代入口）。过滤模式：勾选「只看命中行」时
   表格 dataSource 切到命中集；Esc/✕ 关闭并恢复。 */

export interface TableSearchBarProps {
  value: string;
  onChange: (v: string) => void;
  count: number;
  onlyMatches: boolean;
  onOnlyMatchesChange: (v: boolean) => void;
  /** 宿主不支持「只看命中行」（如窗口化表只高亮不过滤）时置 false，不渲染该勾选。 */
  showOnlyMatches?: boolean;
  capped?: boolean;
  placeholder?: string;
  onClose: () => void;
  /* 二百四十四批（I3 尾巴）：命中游标（es HitNav n/n+Enter/Shift+Enter 对位）——
     current 为 0 表示尚未导航（不高亮不滚动，es「导航后才落位」语义） */
  current?: number;
  onPrev?: () => void;
  onNext?: () => void;
}

export function TableSearchBar(props: TableSearchBarProps) {
  const inpRef = useRef<InputRef>(null);
  useEffect(() => {
    inpRef.current?.focus({ cursor: 'all' });
  }, []);
  const navReady = props.count > 0 && Boolean(props.onPrev && props.onNext);

  return (
    <div
      className="infra-tsb mono"
      onKeyDown={(e) => {
        if (e.key === 'Escape') {
          e.stopPropagation();
          props.onClose();
        }
        e.stopPropagation();
      }}
    >
      <Input
        ref={inpRef}
        size="small"
        prefix={<SearchOutlined style={{ color: 'var(--infra-text-tertiary)' }} />}
        placeholder={props.placeholder ?? '结果内查找…'}
        value={props.value}
        allowClear={false}
        /* 180px 硬宽在长关键词下只见尾不见头。minWidth 保底原宽度（窄容器
           布局不变），grow 在条带有余量时伸展（封顶 420）；关闭钮的
           margin-left:auto 在 grow 之后才分剩余空间，右贴不受影响 */
        style={{ minWidth: 180, maxWidth: 420, flex: '1 1 180px' }}
        onChange={(e) => props.onChange(e.target.value)}
        onKeyDown={(e) => {
          if (!navReady) return;
          // es HitNav 键盘语义：Enter=下一个命中，Shift+Enter=上一个
          if (e.key === 'Enter') {
            e.preventDefault();
            if (e.shiftKey) props.onPrev?.();
            else props.onNext?.();
          }
        }}
      />
      <span
        className="infra-tsb-count"
        title={props.capped ? '命中过多，仅显示前 300 行——请细化关键词' : `${props.count} 行命中`}
        style={props.value && props.count === 0 ? { color: 'var(--infra-error)' } : undefined}
      >
        {props.value ? (props.current && props.current > 0 ? `${props.current}/${props.count}` : `${props.count} 命中`) : ''}
      </span>
      {navReady ? (
        <UpDownNav
          onPrev={() => props.onPrev?.()}
          onNext={() => props.onNext?.()}
        />
      ) : null}
      {props.capped ? <span className="infra-tsb-capped">≈ 前 300 行</span> : null}
      {props.showOnlyMatches === false ? null : (
        <Checkbox
          checked={props.onlyMatches}
          onChange={(e) => props.onOnlyMatchesChange(e.target.checked)}
          style={{ fontSize: 11 }}
        >
          只看命中行
        </Checkbox>
      )}
      <Button size="small" type="text" aria-label="关闭查找" onClick={props.onClose}>
        <CloseOutlined />
      </Button>
    </div>
  );
}

export function UpDownNav(props: { onPrev: () => void; onNext: () => void; disabled?: boolean }) {
  return (
    <>
      <Button size="small" type="text" aria-label="上一个命中" disabled={props.disabled} onClick={props.onPrev}>
        <UpOutlined />
      </Button>
      <Button size="small" type="text" aria-label="下一个命中" disabled={props.disabled} onClick={props.onNext}>
        <DownOutlined />
      </Button>
    </>
  );
}

