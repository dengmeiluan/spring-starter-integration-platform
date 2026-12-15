import { Typography } from 'antd';
import { Command } from 'cmdk';
import fuzzysort from 'fuzzysort';
import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { useNavigate } from 'react-router';
import {
  listRecentObjects,
  recordRecentObject,
  type InfrastructureSuggestVO,
} from '../api/infrastructure';
import { isHotkeyTargetActive } from '../hooks/usePageHotkeys';
import { usePageHotkeys } from '../hooks/usePageHotkeys';
import {
  EMPTY_STATE_COMMANDS,
  PALETTE_SYNTAX_HINTS,
  paletteDeepLinkUrl,
  paletteObjectTypeLabel,
  paletteObjectTypeTone,
  paletteStateOf,
  recentPaletteItems,
  secondaryActionsFor,
  visibleResultGroups,
  type PaletteCommand,
  type PaletteResultGroup,
  type PaletteResultItem,
  type PaletteState,
} from '../pages/commandPaletteView';
import { postCrossModuleNavToHost } from '../pages/crossModuleNav';
import type { InfrastructureConnectionQuery } from '../api/infrastructure';
import type { FilterField } from '../search/filterState.ts';
import type { SuggestMenuItem } from '../features/connections/filterChipsView';
import { suggestMenuItems } from '../features/connections/filterChipsView';
import { ConsoleDrawer } from './ConsoleDrawer';
import { consumePendingPaletteOpen, INFRA_OPEN_PALETTE_EVENT, navigateToConsoleRoute } from './commandPaletteEvents';
import SemanticTag from './SemanticTag';
import HighlightText from './HighlightText';

const fuzzyFilter = (value: string, search: string, keywords: string[] = []): number => {
  const needle = search.trim();
  if (!needle) {
    return 1;
  }
  const match = fuzzysort.single(needle, [value, ...keywords].join(' '));
  return match ? 1 / (1 + Math.abs(match.score)) : 0;
};

function HighlightMatch({ text, query }: { text: string; query: string }) {
  const result = query.trim() ? fuzzysort.single(query.trim(), text) : null;
  return (
    <HighlightText
      text={text}
      active={Boolean(result)}
      matchIndexes={result?.indexes}
      hitClassName="command-palette-match"
    />
  );
}

export interface CommandPaletteProps {
  open: boolean;
  onClose: () => void;
  onOpen?: () => void;
  active?: boolean;
  /** 筛选流落定：面板 token → 列表筛选（复用 chips 行同一入口）。 */
  onToggleFilter: (field: FilterField, value: string) => void;
  currentQuery?: InfrastructureConnectionQuery;
  onRunCommand: (command: PaletteCommand) => void;
  navigationCommands?: readonly PaletteCommand[];
  onOpenItem: (item: PaletteResultItem) => void;
  searchFn: (keyword: string) => Promise<PaletteResultGroup[]>;
  suggestFn?: (keyword: string) => Promise<InfrastructureSuggestVO[]>;
  onOpenResources?: (item: PaletteResultItem) => void;
  emptyCommands?: readonly PaletteCommand[];
  recentObjectTypes?: readonly string[];
  placeholder?: string;
  syntaxHints?: readonly string[];
}

export function CommandPalette(props: CommandPaletteProps) {
  const { active = true, onOpen } = props;
  const [keyword, setKeyword] = useState('');
  const [searching, setSearching] = useState(false);
  const [searchFailed, setSearchFailed] = useState(false);
  const [recentsFailed, setRecentsFailed] = useState(false);
  const [groups, setGroups] = useState<PaletteResultGroup[]>([]);
  const [suggests, setSuggests] = useState<InfrastructureSuggestVO[]>([]);
  const [recents, setRecents] = useState<PaletteResultItem[]>([]);
  const [selected, setSelected] = useState<PaletteResultItem | null>(null);
  const inputRef = useRef<HTMLInputElement>(null);
  const hostRef = useRef<HTMLSpanElement | null>(null);
  const onClose = props.onClose;
  const searchFnRef = useRef(props.searchFn);
  const suggestFnRef = useRef(props.suggestFn);
  searchFnRef.current = props.searchFn;
  suggestFnRef.current = props.suggestFn;
  const navigate = useNavigate();

  useEffect(() => {
    const handleOpen = () => {
      if (consumePendingPaletteOpen(active && isHotkeyTargetActive(hostRef.current))) {
        onOpen?.();
      }
    };
    window.addEventListener(INFRA_OPEN_PALETTE_EVENT, handleOpen);
    handleOpen();
    return () => window.removeEventListener(INFRA_OPEN_PALETTE_EVENT, handleOpen);
  }, [active, onOpen]);

  const focusInput = useCallback(() => inputRef.current?.focus(), []);

  useEffect(() => {
    if (!props.open) {
      return undefined;
    }
    const trimmed = keyword.trim();
    if (!trimmed) {
      setGroups([]);
      setSuggests([]);
      setSearching(false);
      setSearchFailed(false);
      return undefined;
    }
    setSearching(true);
    let stale = false;
    const timer = window.setTimeout(() => {
      searchFnRef.current(trimmed)
        .then((list) => {
          if (!stale) {
            setGroups(list || []);
            setSearching(false);
            setSearchFailed(false);
          }
        })
        .catch(() => {
          if (!stale) {
            setGroups([]);
            setSearching(false);
            setSearchFailed(true);
          }
        });
      if (suggestFnRef.current) {
        suggestFnRef.current(trimmed)
          .then((list) => { if (!stale) setSuggests(list || []); })
          .catch(() => { if (!stale) setSuggests([]); });
      }
    }, 200);
    return () => {
      stale = true;
      window.clearTimeout(timer);
    };
  }, [keyword, props.open]);

  useEffect(() => {
    if (!props.open) {
      return;
    }
    listRecentObjects()
      .then((rows) => { setRecents(recentPaletteItems(rows || [])); setRecentsFailed(false); })
      .catch(() => { setRecents([]); setRecentsFailed(true); });
  }, [props.open]);

  const visibleGroups = useMemo(() => visibleResultGroups(groups), [groups]);
  const visibleRecents = useMemo(() => recents.filter(
    (item) => !props.recentObjectTypes || props.recentObjectTypes.includes(item.objectType),
  ), [recents, props.recentObjectTypes]);
  const suggestItems = useMemo<SuggestMenuItem[]>(
    () => suggestMenuItems(suggests, props.currentQuery || {}),
    [suggests, props.currentQuery],
  );
  const state: PaletteState = paletteStateOf({
    keyword,
    groups: visibleGroups,
    suggestItems,
    selected,
  });
  const emptyCommands = props.emptyCommands ?? EMPTY_STATE_COMMANDS;
  const navigationCommands = useMemo(
    () => props.navigationCommands ?? [],
    [props.navigationCommands],
  );
  const navigationMatch = useMemo(() => {
    const needle = keyword.trim().toLocaleLowerCase();
    if (!needle) {
      return null;
    }
    return navigationCommands.find((command) => command.label.toLocaleLowerCase().includes(needle)) ?? null;
  }, [keyword, navigationCommands]);
  const secondaryActions = useMemo(
    () => (selected ? secondaryActionsFor(selected) : []),
    [selected],
  );

  const close = useCallback(() => {
    setKeyword('');
    setSelected(null);
    onClose();
  }, [onClose]);

  const openRecent = (item: PaletteResultItem) => {
    void recordRecentObject(item.objectType, item.objectKey).catch(() => {});
    props.onOpenItem(item);
    close();
  };

  const openSecondary = (actionKey: string) => {
    if (!selected) {
      return;
    }
    const isDeepLinkAction = actionKey === 'open-sources'
      || actionKey === 'open-mcp-tool'
      || actionKey === 'open-mcp-key';
    const deepLink = isDeepLinkAction ? paletteDeepLinkUrl(selected) : null;
    if (actionKey === 'open-resources' && props.onOpenResources) {
      props.onOpenResources(selected);
    } else if (deepLink) {
      void recordRecentObject(selected.objectType, selected.objectKey).catch(() => {});
      postCrossModuleNavToHost(deepLink);
      navigate(deepLink);
    } else {
      void recordRecentObject(selected.objectType, selected.objectKey).catch(() => {});
      props.onOpenItem(selected);
    }
    close();
  };

  const emptyMessage = state === 'empty'
    ? (recentsFailed ? '最近使用记录加载失败（接口暂不可用）' : '暂无最近使用——搜索并打开对象后会沉淀到这里')
    : searching
      ? '搜索中…'
      : searchFailed
        ? '搜索失败，请检查服务连接后重试'
        : '没有匹配的对象';

  return (
    <>
      <span ref={hostRef} className="infra-quick-palette-host" aria-hidden="true" style={{ display: 'none' }} />
      <ConsoleDrawer
        rootClassName="infra-console-layer"
        placement="top"
        resizable={false}
        height="min(70vh, 560px)"
        open={props.open}
        onClose={close}
        afterOpenChange={(open) => { if (open) focusInput(); }}
        className="command-palette-drawer"
        title={null}
        styles={{ wrapper: { maxHeight: 'min(70vh, 560px, calc(100vh - 128px))' } }}
      >
        <Command
        className="command-palette-panel-body"
        label="命令面板搜索"
        filter={fuzzyFilter}
        shouldFilter={state !== 'secondary'}
        loop
        vimBindings={false}
        onKeyDownCapture={(event) => {
          if (event.key === 'Enter' && navigationMatch) {
            event.preventDefault();
            props.onRunCommand(navigationMatch);
            close();
            return;
          }
          if (event.key === 'Escape' && selected) {
            event.preventDefault();
            event.stopPropagation();
            setSelected(null);
          }
        }}
      >
        <div className="command-palette-scroll">
          <Command.Input
            ref={inputRef}
            aria-label="命令面板搜索"
            className="command-palette-input"
            placeholder={props.placeholder ?? '搜索连接 / 平台链接，或输入条件值（~ 容错 · * 通配 · 空格 AND）'}
            value={keyword}
            onKeyDownCapture={(event) => {
              const entered = event.currentTarget instanceof HTMLInputElement
                ? event.currentTarget.value.trim().toLocaleLowerCase()
                : '';
              const enteredNavigation = navigationCommands.find((command) => (
                command.label.toLocaleLowerCase().includes(entered)
              ));
              if (event.key === 'Enter' && (enteredNavigation || navigationMatch)) {
                event.preventDefault();
                event.stopPropagation();
                props.onRunCommand(enteredNavigation ?? navigationMatch!);
                close();
              }
            }}
            onValueChange={(value) => {
              setKeyword(value);
              setSelected(null);
            }}
          />
          <div className="command-palette-hints" aria-label="搜索语法提示">
            {(props.syntaxHints ?? PALETTE_SYNTAX_HINTS).map((hint) => (
              <Typography.Text key={hint} type="secondary" className="command-palette-hint">
                {hint}
              </Typography.Text>
            ))}
          </div>

          <Command.List className="command-palette-list" aria-label="命令与搜索结果">
            {navigationCommands.length ? (
              <Command.Group heading="页面导航" className="command-palette-section">
                {navigationCommands.map((command) => (
                  <Command.Item
                    key={command.key}
                    value={command.key}
                    keywords={[command.label]}
                    className="command-palette-item"
                    onSelect={() => { props.onRunCommand(command); close(); }}
                  >
                    {command.label}
                  </Command.Item>
                ))}
              </Command.Group>
            ) : null}
            {state === 'empty' ? (
              <>
                {emptyCommands.length ? (
                  <Command.Group heading="常用命令" className="command-palette-section">
                    {emptyCommands.map((command) => (
                      <Command.Item
                        key={command.key}
                        value={command.key}
                        keywords={[command.label]}
                        className="command-palette-item"
                        onSelect={() => { props.onRunCommand(command); close(); }}
                      >
                        {command.label}
                      </Command.Item>
                    ))}
                  </Command.Group>
                ) : null}
                {visibleRecents.length ? (
                  <Command.Group heading="最近使用" className="command-palette-section">
                    {visibleRecents.map((item) => (
                      <Command.Item
                        key={`${item.objectType}:${item.objectKey}`}
                        value={`recent:${item.objectType}:${item.objectKey}`}
                        keywords={[item.title, item.subtitle ?? '', item.objectKey]}
                        className="command-palette-item"
                        onSelect={() => openRecent(item)}
                      >
                        <span>
                          <SemanticTag tone={paletteObjectTypeTone(item.objectType)}>
                            {paletteObjectTypeLabel(item.objectType)}
                          </SemanticTag>
                          <HighlightMatch text={item.title} query={keyword} />
                        </span>
                        {item.subtitle ? (
                          <Typography.Text type="secondary" className="command-palette-hint">
                            {item.subtitle}
                          </Typography.Text>
                        ) : null}
                      </Command.Item>
                    ))}
                  </Command.Group>
                ) : null}
              </>
            ) : null}

            {state === 'input' ? visibleGroups.map((group) => (
              <Command.Group
                key={group.objectType}
                heading={<SemanticTag tone={paletteObjectTypeTone(group.objectType)}>{group.label}</SemanticTag>}
                className="command-palette-section"
              >
                {group.items.map((item) => (
                  <Command.Item
                    key={`${group.objectType}:${item.objectKey}`}
                    value={`${group.objectType}:${item.objectKey}`}
                    keywords={[item.title, item.subtitle ?? '', item.objectKey, group.label]}
                    className="command-palette-item"
                    onSelect={() => {
                      void recordRecentObject(item.objectType, item.objectKey).catch(() => {});
                      setSelected(item);
                    }}
                  >
                    <span><HighlightMatch text={item.title} query={keyword} /></span>
                    {item.subtitle ? (
                      <Typography.Text type="secondary" className="command-palette-hint">
                        <HighlightMatch text={item.subtitle} query={keyword} />
                      </Typography.Text>
                    ) : null}
                  </Command.Item>
                ))}
              </Command.Group>
            )) : null}

            {state === 'filter' ? (
              <Command.Group heading="把它添加为列表条件" className="command-palette-section">
                {suggestItems.map((item) => (
                  <Command.Item
                    key={item.key}
                    value={item.key}
                    keywords={[item.label, item.value]}
                    className="command-palette-item"
                    onSelect={() => { props.onToggleFilter(item.field, item.value); close(); }}
                  >
                    <span>{item.label}</span>
                    <Typography.Text type="secondary" className="command-palette-hint">
                      `${item.count} 条 · ${Math.round(item.sharePercent)}%`
                    </Typography.Text>
                  </Command.Item>
                ))}
              </Command.Group>
            ) : null}

            {state === 'secondary' && selected ? (
              <Command.Group
                heading={<Typography.Text strong>{selected.title}</Typography.Text>}
                className="command-palette-section"
              >
                {secondaryActions.map((action) => (
                  <Command.Item
                    key={action.key}
                    value={action.key}
                    keywords={[action.label]}
                    className="command-palette-item"
                    onSelect={() => openSecondary(action.key)}
                  >
                    {action.label}
                  </Command.Item>
                ))}
                {!secondaryActions.length ? (
                  <Command.Empty className="command-palette-hint">
                    当前账号没有可用动作
                  </Command.Empty>
                ) : null}
              </Command.Group>
            ) : null}

            <Command.Empty className="command-palette-empty">
              {emptyMessage}
            </Command.Empty>
          </Command.List>
        </div>
        <div className="command-palette-footer" aria-hidden="true">
          <span><kbd>↑</kbd><kbd>↓</kbd> 移动</span>
          <span><kbd>Enter</kbd> 打开</span>
          <span><kbd>Esc</kbd> {state === 'secondary' ? '返回结果' : '关闭'}</span>
        </div>
        </Command>
      </ConsoleDrawer>
    </>
  );
}

export type QuickAction = {
  id: string;
  label: string;
  hint?: string;
  badge?: string;
  keywords?: string[];
  run: () => void;
};

const QUICK_NAV_ACTIONS: QuickAction[] = [
  { id: 'nav/connections', label: '打开 连接中心', hint: 'lj zx', run: () => navigateToConsoleRoute('#/connections') },
  { id: 'nav/resource-locator', label: '打开 资源中心', hint: 'zy', run: () => navigateToConsoleRoute('#/resource-locator') },
  { id: 'nav/platform-links', label: '打开 平台链接', hint: 'pt', run: () => navigateToConsoleRoute('#/platform-links') },
  { id: 'nav/sources', label: '打开 接入与规则', hint: 'jr', run: () => navigateToConsoleRoute('#/sources') },
  { id: 'nav/pipeline', label: '打开 接入链路', hint: 'll jr', run: () => navigateToConsoleRoute('#/pipeline') },
  { id: 'nav/config-center', label: '打开 服务配置', hint: 'fw', run: () => navigateToConsoleRoute('#/config-center') },
  { id: 'nav/mcp', label: '打开 MCP 接入', hint: 'mcp', run: () => navigateToConsoleRoute('#/mcp') },
];

export interface QuickCommandPaletteProps {
  actions: QuickAction[];
  navActions?: QuickAction[];
  open?: boolean;
  onOpenChange?: (open: boolean) => void;
  active?: boolean;
  placeholder?: string;
  ariaLabel?: string;
  emptyText?: string;
  /** Retained for older call sites. The command list now remains complete and scrollable. */
  maxResults?: number;
  /** Retained for older test and automation selectors. */
  expandTestId?: string;
}

export function QuickCommandPalette({
  actions,
  navActions = QUICK_NAV_ACTIONS,
  open: openProp,
  onOpenChange,
  active = true,
  placeholder = '输入动作名，回车执行选中项',
  ariaLabel = '快速动作搜索',
  emptyText = '没有匹配的动作——换个更短的关键词试试',
}: QuickCommandPaletteProps) {
  const hostRef = useRef<HTMLSpanElement | null>(null);
  const inputRef = useRef<HTMLInputElement>(null);
  const [internalOpen, setInternalOpen] = useState(false);
  const open = openProp ?? internalOpen;
  const [query, setQuery] = useState('');
  const setOpen = useCallback((next: boolean) => {
    onOpenChange?.(next);
    if (!onOpenChange) {
      setInternalOpen(next);
    }
  }, [onOpenChange]);

  usePageHotkeys(hostRef, [{
    id: 'palette',
    onTrigger: () => {
      setOpen(!open);
      setQuery('');
    },
  }]);

  useEffect(() => {
    const handleOpen = () => {
      if (consumePendingPaletteOpen(active && isHotkeyTargetActive(hostRef.current))) {
        setOpen(true);
        setQuery('');
      }
    };
    window.addEventListener(INFRA_OPEN_PALETTE_EVENT, handleOpen);
    handleOpen();
    return () => window.removeEventListener(INFRA_OPEN_PALETTE_EVENT, handleOpen);
  }, [active, setOpen]);

  const all = useMemo(() => [...actions, ...navActions], [actions, navActions]);
  const matches = useMemo(() => {
    const needle = query.trim();
    if (!needle) {
      return all;
    }
    return all
      .map((action) => ({
        action,
        match: fuzzysort.single(
          needle,
          [action.label, action.hint, action.badge, ...(action.keywords ?? [])].filter(Boolean).join(' '),
        ),
      }))
      .filter((entry) => entry.match)
      .sort((left, right) => (right.match?.score ?? 0) - (left.match?.score ?? 0)
        || left.action.label.localeCompare(right.action.label))
      .map((entry) => entry.action);
  }, [all, query]);

  const close = useCallback(() => {
    setOpen(false);
    setQuery('');
  }, [setOpen]);
  const runAction = useCallback((action: QuickAction) => {
    close();
    action.run();
  }, [close]);

  return (
    <>
      <span ref={hostRef} className="infra-quick-palette-host" aria-hidden="true" style={{ display: 'none' }} />
      <ConsoleDrawer
        rootClassName="infra-console-layer"
        placement="top"
        resizable={false}
        height="min(70vh, 560px)"
        open={open}
        onClose={close}
        afterOpenChange={(opened) => { if (opened) inputRef.current?.focus(); }}
        className="command-palette-drawer"
        title={null}
        styles={{ wrapper: { maxHeight: 'min(70vh, 560px, calc(100vh - 128px))' } }}
      >
        <Command className="command-palette-panel-body" label={ariaLabel} filter={fuzzyFilter} loop vimBindings={false}>
          <div className="command-palette-scroll">
            <Command.Input
              ref={inputRef}
              aria-label={ariaLabel}
              className="command-palette-input"
              placeholder={placeholder}
              value={query}
              onValueChange={setQuery}
            />
            <Command.List className="command-palette-list" aria-label={ariaLabel}>
              <Command.Group heading="页面动作" className="command-palette-section">
                {matches.filter((action) => !action.id.startsWith('nav/')).map((action) => (
                  <Command.Item
                    key={action.id}
                    value={action.id}
                    keywords={[action.label, action.hint ?? '', action.badge ?? '', ...(action.keywords ?? [])]}
                    className="command-palette-item"
                    onSelect={() => runAction(action)}
                  >
                    <span>
                      {action.badge ? <SemanticTag tone="neutral">{action.badge}</SemanticTag> : null}
                      <HighlightMatch text={action.label} query={query} />
                    </span>
                    {action.hint ? (
                      <Typography.Text type="secondary" className="command-palette-hint">
                        <HighlightMatch text={action.hint} query={query} />
                      </Typography.Text>
                    ) : null}
                  </Command.Item>
                ))}
              </Command.Group>
              <Command.Group heading="页面导航" className="command-palette-section">
                {matches.filter((action) => action.id.startsWith('nav/')).map((action) => (
                  <Command.Item
                    key={action.id}
                    value={action.id}
                    keywords={[action.label, action.hint ?? '', action.badge ?? '', ...(action.keywords ?? [])]}
                    className="command-palette-item"
                    onSelect={() => runAction(action)}
                  >
                    <span><HighlightMatch text={action.label} query={query} /></span>
                    {action.hint ? (
                      <Typography.Text type="secondary" className="command-palette-hint">
                        <HighlightMatch text={action.hint} query={query} />
                      </Typography.Text>
                    ) : null}
                  </Command.Item>
                ))}
              </Command.Group>
              <Command.Empty className="command-palette-empty">{emptyText}</Command.Empty>
            </Command.List>
          </div>
          <div className="command-palette-footer" aria-hidden="true">
            <span><kbd>↑</kbd><kbd>↓</kbd> 移动</span>
            <span><kbd>Enter</kbd> 执行</span>
            <span><kbd>Esc</kbd> 关闭</span>
          </div>
        </Command>
      </ConsoleDrawer>
    </>
  );
}
