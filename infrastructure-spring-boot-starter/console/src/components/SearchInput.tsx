import { AutoComplete, Input, Typography } from 'antd';
import { LoadingOutlined } from '@ant-design/icons';
import type { InputRef } from 'antd';
import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import type { CSSProperties, KeyboardEvent as ReactKeyboardEvent, ReactNode, Ref } from 'react';
import { bindSlashFocus, shouldAutoSelectKeyword } from '../pages/searchFocus';
import { parseSearchSyntax, SYNTAX_LABELS } from '../pages/searchSyntax';
import { buildSuggestionFetcher, shouldSubmitKeywordOnEnter } from '../pages/searchBoxLogic';
import type { SuggestionItem } from '../pages/searchBoxLogic';
import HighlightText from './HighlightText';
import SemanticTag from './SemanticTag';

export type { SuggestionItem };

/**
 * 局部子表启用检索框的最小行数（单一阈值）：小表多一个输入框只是噪音。
 * 资源字段表 / 实时卡子表 / 表格引擎共用此常量，避免各处阈值漂移。
 */
export const TABLE_SEARCH_MIN_ROWS = 20;

/** 关键词防抖窗口：与建议防抖共用同一节奏（都是 300ms），输入停顿后检索与建议同时放行。 */
const SEARCH_DEBOUNCE_MS = 300;

export interface SearchInputProps {
  /**
   * 受控值。即时模式下即输入框内容；防抖模式下是「已生效关键词」——输入中的草稿由组件
   * 本地持有，防抖后经 onDebouncedChange 提交（外部真重置才回填草稿）。
   */
  value: string;
  /** 读屏名字，必填：placeholder 输入后即消失，不能当唯一可访问名。 */
  ariaLabel: string;
  placeholder?: string;
  /** 即时回调：每次击键（含清除）都回调。 */
  onChange?: (next: string) => void;
  /**
   * 防抖提交（传入即进入「页面主搜索」形态）：草稿内化 + 300ms 防抖 + IME 组词守卫 +
   * Escape 原生清空守卫 + 按 / 全局聚焦 + 预填关键词挂载自动聚焦选中 + 搜索语法指示 +
   * 建议下拉外壳（fetchSuggestions 可选）+ 输入中加载圈。
   */
  onDebouncedChange?: (next: string) => void;
  /** 建议请求（防抖模式下生效；组件内已包防抖 + AbortController 取消前序）。 */
  fetchSuggestions?: (q: string, signal: AbortSignal) => Promise<SuggestionItem[]>;
  /** 选中建议项（页面通常据此即时检索）。 */
  onSelectSuggestion?: (item: SuggestionItem) => void;
  /** 回车提交（服务端两段式过滤：draft 随键更新、回车才应用 applied）。 */
  onPressEnter?: () => void;
  onKeyDown?: (event: ReactKeyboardEvent<HTMLInputElement>) => void;
  /** 禁用（目录不可用等「不能产生结果」的场景）。 */
  disabled?: boolean;
  /** 尺寸：即时模式默认 small（局部区域），防抖模式默认 middle（页面主搜索）。 */
  size?: 'small' | 'middle';
  prefix?: ReactNode;
  /** 即时模式输入框宽度（默认 280；吃满宿主时传 '100%'）。防抖模式宽度由 .infra-search-box 规则承担。 */
  width?: number | string;
  /** 右侧附属物：命中计数、上/下一个跳转等，与输入框同一行。 */
  extra?: ReactNode;
  /** 即时模式外层下边距（默认 8）。 */
  marginBottom?: number;
  autoFocus?: boolean;
  inputRef?: Ref<InputRef>;
  /** 输入框附加样式：需要吃满/参与宿主 flex 时与 wrapperStyle: display:contents 搭配。 */
  inputStyle?: CSSProperties;
  /** 输入框类名（调试/门禁的 querySelector 锚点）。 */
  inputClassName?: string;
  /** 外层容器样式；`display: 'contents'` 让输入框直接做宿主的 flex 子项。 */
  wrapperStyle?: CSSProperties;
}

/**
 * **统一检索输入框**（2026-12-07 收编 SearchBox + InlineSearch + 各处手写 `<Input>` 检索）。
 *
 * console 里所有「输入文字过滤 / 检索」的输入框只此一个实现：
 *   - 即时模式（只传 onChange）：局部区域过滤，受控值逐键回调；可挂 extra / onPressEnter /
 *     prefix / onKeyDown（命令面板的方向键导航）。刻意不内置高亮——高亮方式各场地差别大。
 *   - 防抖模式（传 onDebouncedChange）：页面主搜索，见 onDebouncedChange 注释。
 * 两种模式共享同一输入框渲染（allowClear、aria-label 必填、尺寸、前缀、附属物）。
 *
 * 键盘：防抖模式 ↑↓/Esc 交给 AutoComplete 原生处理（rc-select 内建）；Enter 在「下拉张开且
 * 用户未用方向键导航」时拦截为「按当前输入词立即提交」（见 handleKeyDownCapture）；
 * 另守 Escape 的原生清空副作用。
 */
export function SearchInput({
  value,
  ariaLabel,
  placeholder,
  onChange,
  onDebouncedChange,
  fetchSuggestions,
  onSelectSuggestion,
  onPressEnter,
  onKeyDown,
  disabled,
  size,
  prefix,
  width = 280,
  extra,
  marginBottom = 8,
  autoFocus,
  inputRef: externalInputRef,
  inputStyle,
  inputClassName,
  wrapperStyle,
}: SearchInputProps) {
  const debounced = typeof onDebouncedChange === 'function';
  const [keywordInput, setKeywordInput] = useState(value);
  const [pending, setPending] = useState(false);
  const [suggestions, setSuggestions] = useState<SuggestionItem[]>([]);
  const inputRef = useRef<InputRef | null>(null);
  const debounceRef = useRef<number | undefined>(undefined);
  /** 最近一次防抖提交值：识别 props.value 更新是「提交回环」还是「外部重置」，防止竞态覆盖草稿。 */
  const lastEmittedRef = useRef<string | null>(null);
  const suggestionsRef = useRef<SuggestionItem[]>([]);
  suggestionsRef.current = suggestions;
  const onChangeRef = useRef(onChange);
  onChangeRef.current = onChange;
  const onDebouncedChangeRef = useRef(onDebouncedChange);
  onDebouncedChangeRef.current = onDebouncedChange;
  const onSelectSuggestionRef = useRef(onSelectSuggestion);
  onSelectSuggestionRef.current = onSelectSuggestion;
  const fetchSuggestionsRef = useRef(fetchSuggestions);
  fetchSuggestionsRef.current = fetchSuggestions;
  // 用户是否已用方向键在建议列表导航过：未导航时 Enter 应搜索当前输入词而非选中首项建议
  const suggestNavigatedRef = useRef(false);
  // IME 组词中标记（compositionstart→end）——组词期间 rc-input 照常触发 onChange，
  // 拼音草稿（"jis"）会在停顿 300ms 后被当关键词发出（URL 持久化页还会写脏 ?q=）
  const composingRef = useRef(false);
  // 建议代际：clearSuggestions 时递增；在途建议响应回来若代际已翻篇则丢弃（防拦截后复张）
  const suggestEpochRef = useRef(0);

  const setInputRef = useCallback((node: InputRef | null) => {
    inputRef.current = node;
    if (typeof externalInputRef === 'function') {
      externalInputRef(node);
    } else if (externalInputRef) {
      (externalInputRef as { current: InputRef | null }).current = node;
    }
  }, [externalInputRef]);

  // 清空建议下拉并重置导航态；翻代使此前发出的在途建议作废——Enter 拦截/选中/清空后不被旧响应复张开下拉
  const clearSuggestions = useCallback(() => {
    suggestEpochRef.current += 1;
    suggestNavigatedRef.current = false;
    setSuggestions([]);
  }, []);

  // 建议请求器只构造一次：内部防抖 + abort，fetcher 经 ref 取最新（父组件重渲染不重置防抖）
  const suggest = useMemo(() => buildSuggestionFetcher(
    (q, signal) => fetchSuggestionsRef.current?.(q, signal) ?? Promise.resolve([]),
  ), []);

  const handleInput = useCallback((next: string) => {
    onChangeRef.current?.(next);
    if (!onDebouncedChangeRef.current) {
      return;
    }
    setKeywordInput(next);
    if (debounceRef.current) {
      window.clearTimeout(debounceRef.current);
    }
    // IME 组词中：只更新本地草稿回显，不排防抖外发也不拉建议——compositionend 后统一走一次
    if (composingRef.current) {
      setPending(false);
      return;
    }
    setPending(true);
    debounceRef.current = window.setTimeout(() => {
      lastEmittedRef.current = next;
      setPending(false);
      onDebouncedChangeRef.current?.(next);
    }, SEARCH_DEBOUNCE_MS);
    // 建议请求用 trim 后的词（空串/纯空格不发请求）
    const query = next.trim();
    if (query && fetchSuggestionsRef.current) {
      // 改词即弃旧导航态：否则「输入 → ↓ 导航 → 改词 → Enter」仍被当作已导航而放行
      // rc-select 的回显首项选中——正是 Enter 守卫要拦的原始痛点
      suggestNavigatedRef.current = false;
      const epoch = suggestEpochRef.current;
      suggest(query).then(
        (items) => { if (epoch === suggestEpochRef.current) setSuggestions(items); },
        () => { if (epoch === suggestEpochRef.current) setSuggestions([]); },
      );
    } else {
      clearSuggestions();
    }
  }, [suggest, clearSuggestions]);

  const handleSelect = useCallback((next: string) => {
    // 选中即搜：先取消挂起的草稿防抖，否则旧草稿防抖仍会触发，用过期关键词覆盖检索
    window.clearTimeout(debounceRef.current);
    // 挂起定时器被清，suffix 的加载圈必须一并复位——否则虚假"加载中"挂到下次击键
    setPending(false);
    clearSuggestions();
    setKeywordInput(next);
    const item = suggestionsRef.current.find((candidate) => candidate.label === next);
    if (item) {
      lastEmittedRef.current = null;
      onSelectSuggestionRef.current?.(item);
    }
  }, [clearSuggestions]);

  // 防抖模式键盘守卫（capture 阶段，先于 rc-select 与 Input 的 keydown 处理）
  const handleKeyDownCapture = useCallback((event: ReactKeyboardEvent<HTMLDivElement>) => {
    if (event.key === 'Escape') {
      // 原生 input 的 Escape 会还原/清空 value 并触发 onChange('')，防抖后按 '' 重新搜索——
      // 已生效的关键词查询被静默重置。只 preventDefault；不 stopPropagation，rc-select 照常关下拉。
      event.preventDefault();
      suggestNavigatedRef.current = false;
      return;
    }
    if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
      // 用户明确用方向键指向建议——后续 Enter 放行 rc-select 的选中行为
      suggestNavigatedRef.current = true;
      return;
    }
    if (event.key === 'Enter'
        && !composingRef.current
        && shouldSubmitKeywordOnEnter({
          suggestionCount: suggestionsRef.current.length,
          navigated: suggestNavigatedRef.current,
        })) {
      // 未导航时 Enter 的心智是「搜索我打的词」：拦截 rc-select 的回显首项选中，
      // 清挂起防抖并按当前输入词立即提交一次。无建议时 suggestionCount=0 不进此分支。
      event.preventDefault();
      event.stopPropagation();
      if (debounceRef.current) {
        window.clearTimeout(debounceRef.current);
      }
      setPending(false);
      clearSuggestions();
      lastEmittedRef.current = keywordInput;
      onDebouncedChangeRef.current?.(keywordInput);
    }
  }, [clearSuggestions, keywordInput]);

  // 防抖模式挂载自动聚焦：URL 预填关键词时选中全文，便于直接输入改词。
  // 无预填不聚焦——否则每个页面首屏都停在该框上，「已选中」的焦点态会被误读成常态。
  useEffect(() => {
    const input = inputRef.current?.input ?? null;
    if (!debounced || !input || !value.trim()) {
      return;
    }
    input.focus();
    if (shouldAutoSelectKeyword(value)) {
      input.select();
    }
    // 仅挂载执行一次；value 的挂载初始值即 URL 预填值
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  // 防抖模式按 / 全局聚焦（placeholder 已对用户承诺，必须兑现）
  useEffect(() => (debounced ? bindSlashFocus(() => inputRef.current?.input ?? null) : undefined), [debounced]);

  // IME 组词守卫：native input 上监听 composition 起止；end 后用最终词重新走一次防抖外发
  useEffect(() => {
    const input = inputRef.current?.input ?? null;
    if (!debounced || !input) {
      return undefined;
    }
    const onStart = () => {
      composingRef.current = true;
    };
    const onEnd = () => {
      composingRef.current = false;
      handleInput(input.value);
    };
    input.addEventListener('compositionstart', onStart);
    input.addEventListener('compositionend', onEnd);
    return () => {
      input.removeEventListener('compositionstart', onStart);
      input.removeEventListener('compositionend', onEnd);
    };
  }, [debounced, handleInput]);

  // 卸载时收尾防抖与建议请求
  useEffect(() => () => {
    if (debounceRef.current) {
      window.clearTimeout(debounceRef.current);
    }
    suggest.cancel();
  }, [suggest]);

  // 外部 value 变化：防抖提交回环（与草稿竞态时以草稿为准）跳过；真外部重置（URL 预填/建议选中）才回填
  useEffect(() => {
    if (value !== lastEmittedRef.current) {
      lastEmittedRef.current = null;
      setKeywordInput(value);
      if (!value.trim()) {
        clearSuggestions();
      }
    }
  }, [value, clearSuggestions]);

  const shownValue = debounced ? keywordInput : value;
  const syntax = useMemo(() => parseSearchSyntax(debounced ? keywordInput : ''), [debounced, keywordInput]);
  // 选项名超长被裁断时 title 给全名（「看不全」的最低成本兜底）
  const options = useMemo(() => suggestions.map((item) => ({
    value: item.label,
    label: (
      <span className="infra-search-suggest-option" title={item.label}>
        <span className="infra-search-suggest-option-name">
          <HighlightText text={item.label} keyword={keywordInput} />
        </span>
        {item.extra
          ? <Typography.Text className="infra-search-suggest-option-extra" type="secondary">{item.extra}</Typography.Text>
          : null}
      </span>
    ),
  })), [suggestions, keywordInput]);

  const field = (
    <Input
      ref={setInputRef}
      allowClear
      disabled={disabled}
      size={size ?? (debounced ? 'middle' : 'small')}
      prefix={prefix}
      autoFocus={autoFocus}
      style={debounced ? inputStyle : { width, ...inputStyle }}
      className={inputClassName}
      aria-label={ariaLabel}
      placeholder={placeholder}
      value={shownValue}
      suffix={debounced && pending && !disabled ? <LoadingOutlined style={{ color: 'var(--qh-text-tertiary)' }} /> : undefined}
      onChange={(event) => handleInput(event.target.value)}
      onPressEnter={onPressEnter}
      onKeyDown={onKeyDown}
    />
  );

  if (!debounced) {
    return (
      <div
        style={{
          marginBottom, display: 'flex', alignItems: 'center', gap: 8, flexWrap: 'wrap', ...wrapperStyle,
        }}
      >
        {field}
        {extra}
      </div>
    );
  }

  return (
    <div className="infra-search-box" style={wrapperStyle} onKeyDownCapture={handleKeyDownCapture}>
      {/* 受控回显依赖 rc-select mergedProps 覆盖顺序（自定义 input 的 value/onChange 优先且组合双跑）；升级 antd 大版本需回归验证 URL 预填与选中回显 */}
      <AutoComplete
        className="infra-search-box-input"
        defaultActiveFirstOption={false}
        notFoundContent={null}
        options={options}
        onSelect={handleSelect}
        /* 弹层宽=最长选项实际宽（定宽在长选项下截断、在短选项下浪费；option 已有 title 兜底）。 */
        popupMatchSelectWidth={false}
        /* 弹层高度封顶：建议项异步到达会让弹层高度在自动翻转（bottom↔top）临界值附近反复横跳；
           maxHeight 封顶后高度恒定。maxWidth 钳制窄视口 iframe 下不溢出屏幕右侧（同元素
           max-width 恒约束 width，等价于「不超过视口-16px」）。 */
        dropdownStyle={{ maxHeight: 340, maxWidth: 'calc(100vw - 16px)', overflowY: 'auto' }}
      >
        {field}
      </AutoComplete>
      {syntax.kind !== 'empty' ? (
        <SemanticTag tone="neutral" className="infra-search-mode-tag">{SYNTAX_LABELS[syntax.kind]}</SemanticTag>
      ) : null}
      {extra}
    </div>
  );
}

export default SearchInput;
