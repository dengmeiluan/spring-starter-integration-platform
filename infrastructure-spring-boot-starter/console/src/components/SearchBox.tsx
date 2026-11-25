import { AutoComplete, Input, Tag, Typography } from 'antd';
import { LoadingOutlined } from '@ant-design/icons';
import type { InputRef } from 'antd';
import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import type { KeyboardEvent as ReactKeyboardEvent } from 'react';
import { bindSlashFocus, shouldAutoSelectKeyword } from '../pages/searchFocus';
import { parseSearchSyntax, SYNTAX_LABELS } from '../pages/searchSyntax';
import { buildSuggestionFetcher, shouldSubmitKeywordOnEnter } from '../pages/searchBoxLogic';
import type { SuggestionItem } from '../pages/searchBoxLogic';
import HighlightText from './HighlightText';

export type { SuggestionItem };

export interface SearchBoxProps {
  /** 已生效关键词（受控回显；输入中的草稿由组件本地持有，防抖后经 onDebouncedChange 提交）。 */
  value: string;
  placeholder?: string;
  /**
   * 读屏用的名字。**不传时退回 placeholder**——占位符会在输入后消失，严格说它不能当标签，
   * 但「完全没名字」更糟（2026-11-19 实测：连接中心/资源中心/平台链接三处的搜索框在无障碍树
   * 里都没有名字，读屏只念「编辑框，空白」）。有更准确的说法时请显式传。
   */
  ariaLabel?: string;
  /** 禁用整个输入（含建议下拉）：目录不可用等「不能产生结果」的场景（Task 14）。 */
  disabled?: boolean;
  /** 输入停止 300ms 后回调（触发检索）。 */
  onDebouncedChange: (value: string) => void;
  /** 建议请求（组件内已包防抖 + AbortController 取消前序）。 */
  fetchSuggestions: (q: string, signal: AbortSignal) => Promise<SuggestionItem[]>;
  /** 选中建议项（页面通常据此即时检索）。 */
  onSelectSuggestion?: (item: SuggestionItem) => void;
}

/** 关键词防抖窗口：与建议防抖共用同一节奏（都是 300ms），输入停顿后检索与建议同时放行。 */
const SEARCH_DEBOUNCE_MS = 300;

/**
 * 搜索框（规格 D6）：模式指示器（语法识别 Tag）+ 建议下拉 + 命中高亮。
 * 键盘 ↑↓/Esc 交给 AutoComplete 原生处理（rc-select 内建）；Enter 在「下拉张开且
 * 用户未用方向键导航」时拦截为「按当前输入词立即提交」（见 handleKeyDownCapture，
 * W3 Task 15 自旧 ResourceLocatorPage 守卫移植）；另守 Escape 的原生清空副作用。
 */
export function SearchBox({
  value,
  placeholder,
  ariaLabel,
  disabled,
  onDebouncedChange,
  fetchSuggestions,
  onSelectSuggestion,
}: SearchBoxProps) {
  const [keywordInput, setKeywordInput] = useState(value);
  const [pending, setPending] = useState(false);
  const [suggestions, setSuggestions] = useState<SuggestionItem[]>([]);
  const inputRef = useRef<InputRef | null>(null);
  const debounceRef = useRef<number | undefined>(undefined);
  /** 最近一次防抖提交值：识别 props.value 更新是「提交回环」还是「外部重置」，防止竞态覆盖草稿。 */
  const lastEmittedRef = useRef<string | null>(null);
  const suggestionsRef = useRef<SuggestionItem[]>([]);
  suggestionsRef.current = suggestions;
  const onDebouncedChangeRef = useRef(onDebouncedChange);
  onDebouncedChangeRef.current = onDebouncedChange;
  const onSelectSuggestionRef = useRef(onSelectSuggestion);
  onSelectSuggestionRef.current = onSelectSuggestion;
  const fetchSuggestionsRef = useRef(fetchSuggestions);
  fetchSuggestionsRef.current = fetchSuggestions;
  // 用户是否已用方向键在建议列表导航过：未导航时 Enter 应搜索当前输入词而非选中首项建议
  const suggestNavigatedRef = useRef(false);
  // 2.0.53 第七轮：IME 组词中标记（compositionstart→end）——组词期间 rc-input 照常触发
  // onChange，拼音草稿（"jis"）会在停顿 300ms 后被当关键词发出（列表闪成拼音过滤结果，
  // URL 持久化页还会写脏 ?q=）
  const composingRef = useRef(false);
  // 建议代际：clearSuggestions 时递增；在途建议响应回来若代际已翻篇则丢弃（防拦截后复张）
  const suggestEpochRef = useRef(0);

  // 清空建议下拉并重置导航态（旧 ResourceLocatorPage 的 clearSuggestions 语义）；
  // 翻代使此前发出的在途建议作废——Enter 拦截/选中/清空后不被旧响应复张开下拉
  const clearSuggestions = useCallback(() => {
    suggestEpochRef.current += 1;
    suggestNavigatedRef.current = false;
    setSuggestions([]);
  }, []);

  // 建议请求器只构造一次：内部防抖 + abort，fetcher 经 ref 取最新（父组件重渲染不重置防抖）
  const suggest = useMemo(() => buildSuggestionFetcher(
    (q, signal) => fetchSuggestionsRef.current(q, signal),
  ), []);

  const handleInput = useCallback((next: string) => {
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
      onDebouncedChangeRef.current(next);
    }, SEARCH_DEBOUNCE_MS);
    // 建议请求用 trim 后的词（空串/纯空格不发请求，Task 14 审查 M2）
    const query = next.trim();
    if (query) {
      // 改词即弃旧导航态（Task 15 审查 I1）：否则「输入 → ↓ 导航 → 改词 → Enter」仍被
      // 当作已导航而放行 rc-select 的回显首项选中——正是 Enter 守卫要拦的原始痛点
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
    // 选中即搜：先取消挂起的草稿防抖，否则「输入→建议→Enter 选中」后旧草稿防抖仍会触发，
    // 用过期关键词覆盖检索，导致输入框与结果状态分裂（选中值与生效查询不一致）。
    window.clearTimeout(debounceRef.current);
    // 挂起定时器被清，suffix 的加载圈必须一并复位——否则虚假"加载中"挂到下次击键
    setPending(false);
    // 选项值就是完整展示名，填入输入框并清空建议（连带重置导航态），把结构化 item 交给页面
    clearSuggestions();
    setKeywordInput(next);
    const item = suggestionsRef.current.find((candidate) => candidate.label === next);
    if (item) {
      lastEmittedRef.current = null;
      onSelectSuggestionRef.current?.(item);
    }
  }, [clearSuggestions]);

  // 搜索区键盘守卫（capture 阶段，先于 rc-select 与 Input 的 keydown 处理）：
  const handleKeyDownCapture = useCallback((event: ReactKeyboardEvent<HTMLDivElement>) => {
    if (event.key === 'Escape') {
      // 原生 input 的 Escape 行为会还原/清空 value 并触发 onChange('')，
      // 防抖后按 '' 重新搜索——已生效的关键词查询被静默重置为全目录。
      // 只 preventDefault 阻断原生清空；不 stopPropagation，rc-select 照常收 Escape 关下拉。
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
      // 清挂起防抖并按当前输入词立即提交一次。无建议的消费方（如连接中心）
      // suggestionCount=0 不进此分支，Enter 行为不变。
      event.preventDefault();
      event.stopPropagation();
      if (debounceRef.current) {
        window.clearTimeout(debounceRef.current);
      }
      // 立即提交同样要清挂起圈（定时器已死，spinner 不能再转）
      setPending(false);
      clearSuggestions();
      lastEmittedRef.current = keywordInput;
      onDebouncedChangeRef.current(keywordInput);
    }
  }, [clearSuggestions, keywordInput]);

  // 挂载自动聚焦：URL 预填关键词时选中全文，便于直接输入改词（与 searchFocus 的既有承诺一致）。
  // 无预填不聚焦——否则每个页面首屏都停在该框上，「已选中」的焦点态会被误读成常态。
  useEffect(() => {
    const input = inputRef.current?.input ?? null;
    if (!input || !value.trim()) {
      return;
    }
    input.focus();
    if (shouldAutoSelectKeyword(value)) {
      input.select();
    }
    // 仅挂载执行一次；value 的挂载初始值即 URL 预填值
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  // 按 / 全局聚焦（placeholder 已对用户承诺，必须兑现）；卸载时解绑 + 收尾防抖与建议请求
  useEffect(() => bindSlashFocus(() => inputRef.current?.input ?? null), []);

  // IME 组词守卫：native input 上监听 composition 起止；end 后用最终词重新走一次防抖外发
  // （handleInput 引用稳定，effect 只装一次）
  useEffect(() => {
    const input = inputRef.current?.input ?? null;
    if (!input) {
      return;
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
  }, [handleInput]);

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

  const syntax = useMemo(() => parseSearchSyntax(keywordInput), [keywordInput]);
  // title 挂外层（JSX 层，不动 connections.css）：选项名在 connections.css 里是
  // ellipsis+nowrap，超长名被裁断后没有原生 tooltip 就无处看全——三个中心的主搜索
  // 共用本组件，悬停给全名是「看不全」的最低成本兜底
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

  return (
    <div className="infra-search-box" onKeyDownCapture={handleKeyDownCapture}>
      {/* 受控回显依赖 rc-select mergedProps 覆盖顺序（自定义 input 的 value/onChange 优先且组合双跑）；升级 antd 大版本需回归验证 URL 预填与选中回显 */}
      <AutoComplete
        className="infra-search-box-input"
        defaultActiveFirstOption={false}
        notFoundContent={null}
        options={options}
        onSelect={handleSelect}
        /* R159-X1：480 定宽改 {false}（弹层宽=最长选项实际宽）——定宽在长选项下
           截断、在短选项下浪费；option 已有 title 兜底（上方 options 工厂）。
           W-P2#1 的窄视口钳制仍由下方 dropdownStyle.maxWidth 承担（弹层自身
           不超视口-16px，与定宽/自适应无关）。 */
        popupMatchSelectWidth={false}
        /* 2.0.104 防御修：弹层高度封顶——建议项随输入异步到达会让弹层高度在
           antd 自动翻转（bottom↔top）临界值附近反复横跳（真机「点击搜索框疯狂
           抖动」实报的最自洽机制；headless 三环境不可复现属真机态布局病）。
           maxHeight 封顶后高度恒定，翻转判定不再震荡；内部滚动看全量建议。
           2026-11-20 W-P2#1：加 maxWidth 钳制——固定 480 在窄视口 iframe（<512px）
           会溢出屏幕右侧。antd 6 的 popupMatchSelectWidth 类型只收 boolean|number
           （回调形态需类型断言绕过 typecheck 守卫，不取），改在弹层同元素内联的
           max-width 上钳：同元素 max-width 恒约束 width（布局规则，与层叠无关），
           等价于「不超过视口-16px」。 */
        dropdownStyle={{ maxHeight: 340, maxWidth: 'calc(100vw - 16px)', overflowY: 'auto' }}
      >
        <Input
          ref={inputRef}
          allowClear
          disabled={disabled}
          aria-label={ariaLabel ?? placeholder ?? '搜索'}
          placeholder={placeholder}
          value={keywordInput}
          suffix={pending && !disabled ? <LoadingOutlined style={{ color: 'var(--qh-text-tertiary)' }} /> : undefined}
          onChange={(event) => handleInput(event.target.value)}
        />
      </AutoComplete>
      {syntax.kind !== 'empty' ? (
        <Tag className="infra-search-mode-tag">{SYNTAX_LABELS[syntax.kind]}</Tag>
      ) : null}
    </div>
  );
}

export default SearchBox;
