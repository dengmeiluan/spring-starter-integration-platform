import { Drawer, Input, Typography, type InputRef } from 'antd';
import { EmptyState } from './EmptyState';
import React, { useEffect, useMemo, useState } from 'react';
import { useNavigate } from 'react-router';
import {
  listRecentObjects,
  recordRecentObject,
  type InfrastructureSuggestVO,
} from '../api/infrastructure';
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
import SemanticTag from './SemanticTag';
import type { SuggestMenuItem } from '../features/connections/filterChipsView';
import { suggestMenuItems } from '../features/connections/filterChipsView';
import type { FilterField } from '../search/filterState.ts';
import type { InfrastructureConnectionQuery } from '../api/infrastructure';

export interface CommandPaletteProps {
  open: boolean;
  onClose: () => void;
  /** 筛选流落定：面板 token → 列表筛选（复用 chips 行同一入口）。 */
  onToggleFilter: (field: FilterField, value: string) => void;
  /** 宿主当前筛选：候选列表剔除已激活同值项（点击已激活项是移除而非添加，
      候选不剔除就与用户意图相反）。不传则退化为不过滤（旧行为）。 */
  currentQuery?: InfrastructureConnectionQuery;
  /** 空态常用命令出口（只看异常 / 清空筛选）。 */
  onRunCommand: (command: PaletteCommand) => void;
  /** 对象出口：记录最近使用后由宿主导航。 */
  onOpenItem: (item: PaletteResultItem) => void;
  /** 取数注入：宿主决定走哪个授权端点。连接页传统一搜索；资源页必须传
      resource-locator/search——统一搜索刻意不含 RESOURCE（分区无行级判据）。
      返回型取面板真正消费的 PaletteResultGroup：统一搜索 VO 多出的 healthState
      本组件不读，若按它收窄，资源域就得凭空造一个健康态（资源无此维度）。 */
  searchFn: (keyword: string) => Promise<PaletteResultGroup[]>;
  /** 建议取数注入：连接页传 facet 值域。可选——筛选流只吃能落到 FilterField 的维度，
      宿主若无可筛 facet 就该整个不传，而不是传一个结果注定被丢弃的取数。 */
  suggestFn?: (keyword: string) => Promise<InfrastructureSuggestVO[]>;
  /** 「去资源中心查找」专用出口（携带对象上下文跳资源定位页）。 */
  onOpenResources?: (item: PaletteResultItem) => void;
  /** 空态命令注入（审计#1：EMPTY_STATE_COMMANDS 是连接域命令——资源页原样渲染
      两个点了只关面板的死按钮。宿主按自己域传，传 [] 则空态只留最近使用）。 */
  emptyCommands?: readonly PaletteCommand[];
  /** 最近使用按宿主域收窄（审计#2：listRecentObjects 返回全域，资源页点一条
      最近连接会拿连接 key 请求资源详情必然落错误 Alert）。不传=不过滤（旧行为）。 */
  recentObjectTypes?: readonly string[];
  /** 搜索框占位与语法提示注入（审计#6：资源页取数只走 resource 端点，
      写死「搜索连接 / 平台链接」与 ~/* 统一搜索操作符对资源页是撒谎）。 */
  placeholder?: string;
  syntaxHints?: readonly string[];
}

/**
 * Plan2-C3：命令面板（检索双入口之二）。四态 = 空态 / 输入态 / 筛选流 / 二级，
 * 状态判定与数据裁剪在 commandPaletteView.ts（纯函数、有测试），本组件只做呈现。
 *
 * ⌘K/Ctrl+K 由宿主页面监听（iframe 内门户可能抢走快捷键，工具栏按钮是常备入口）。
 */
export function CommandPalette(props: CommandPaletteProps) {
  const [keyword, setKeyword] = useState('');
  // 2026-11-21 波8 R166 B4：SOURCE/MCP_TOOL/MCP_KEY 的跨页深链导航——三个目标页
  // （Sources/McpAccess）不在宿主 openPaletteItem 分发里（文件锁归属其它工蚁），
  // 收编在本组件内：postMessage 请门户切 tab 透传 query（IAB 内 query 不丢，220 批
  // 判例）+ shim navigate 兜底，与 goConnectionsFromSources 同一条双轨。
  const navigate = useNavigate();
  const [searching, setSearching] = useState(false);
  // 搜索失败单独成态：失败渲染成「没有匹配的对象」会把服务故障伪装成"系统里没有这个对象"
  const [searchFailed, setSearchFailed] = useState(false);
  const [recentsFailed, setRecentsFailed] = useState(false);
  const [groups, setGroups] = useState<PaletteResultGroup[]>([]);
  const [suggests, setSuggests] = useState<InfrastructureSuggestVO[]>([]);
  const [recents, setRecents] = useState<PaletteResultItem[]>([]);
  const [selected, setSelected] = useState<PaletteResultItem | null>(null);
  /** 键盘导航游标：指向 actions 里当前高亮项（↑↓ 移动、↵ 触发、hover 同步）。 */
  const [activeIndex, setActiveIndex] = useState(0);
  const inputRef = React.useRef<InputRef>(null);

  // Drawer 未设 destroyOnHidden，rc-drawer 关闭后内容保持挂载——autoFocus 只在首次
  // 挂载生效，第二次打开焦点落在面板容器上：输入无回显、↑↓/↵ 全部失灵（键盘死）。
  // 不能用 render effect 聚焦：rc-drawer 在打开流程末尾会把焦点抢给面板容器（子组件
  // effect 先跑、后被打脸，实测竞态）——afterOpenChange(true) 是 open 完成回调，
  // 在 rc-drawer 自己的 focus 之后，是唯一的确定性时机。
  const focusInput = React.useCallback(() => {
    inputRef.current?.focus();
  }, []);

  // 输入 200ms 轻防抖：统一搜索与 facet 值域并行，两路各吃各的兜底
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
      props.searchFn(trimmed)
        .then((list) => {
          if (!stale) { setGroups(list || []); setSearching(false); setSearchFailed(false); }
        })
        .catch(() => {
          if (!stale) { setGroups([]); setSearching(false); setSearchFailed(true); }
        });
      // 未注入建议取数即无筛选流：不空转一次注定被丢弃的请求
      if (props.suggestFn) {
        props.suggestFn(trimmed)
          .then((list) => {
            if (!stale) setSuggests(list || []);
          })
          .catch(() => {
            if (!stale) setSuggests([]);
          });
      }
    }, 200);
    return () => {
      stale = true;
      window.clearTimeout(timer);
    };
  // eslint-disable-next-line react-hooks/exhaustive-deps -- props 是父组件每次渲染的新对象，入依赖会让 200ms 防抖在父重渲时反复重启；本 effect 只关心 keyword 与 open
  }, [keyword, props.open]);

  // 空态的「最近使用」：面板打开且空态时拉一次
  useEffect(() => {
    if (!props.open) {
      return;
    }
    listRecentObjects()
      .then((rows) => { setRecents(recentPaletteItems(rows || [])); setRecentsFailed(false); })
      .catch(() => { setRecents([]); setRecentsFailed(true); });
  }, [props.open]);

  const visibleGroups = useMemo(() => visibleResultGroups(groups), [groups]);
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

  const close = () => {
    setKeyword('');
    setSelected(null);
    props.onClose();
  };

  // 键盘导航的动作表：与四态渲染的条目**同序同键**——按钮渲染按 key 回填高亮，
  // ↵ 触发 actions[activeIndex].run()。close/props 捕获当前渲染闭包，无过期风险。
  const actions = useMemo<Array<{ key: string; run: () => void }>>(() => {
    if (state === 'empty') {
      return [
        ...EMPTY_STATE_COMMANDS.map((command) => ({
          key: command.key,
          run: () => { props.onRunCommand(command); close(); },
        })),
        ...recents.map((item) => ({
          key: `recent:${item.objectType}:${item.objectKey}`,
          run: () => { void recordRecentObject(item.objectType, item.objectKey).catch(() => {}); props.onOpenItem(item); close(); },
        })),
      ];
    }
    if (state === 'input') {
      return visibleGroups.flatMap((group) => group.items.map((item) => ({
        key: `${group.objectType}:${item.objectKey}`,
        run: () => { void recordRecentObject(item.objectType, item.objectKey).catch(() => {}); setSelected(item); },
      })));
    }
    if (state === 'filter') {
      return suggestItems.map((item) => ({
        key: item.key,
        run: () => { props.onToggleFilter(item.field, item.value); close(); },
      }));
    }
    if (state === 'secondary' && selected) {
      return secondaryActionsFor(selected).map((action) => ({
        key: action.key,
        // 2.0.53：按 action.key 分发——此前两个动作同一 run，「去资源中心查找」
        // 永不生效（open-resources 走宿主跳资源入口，其余沿用打开对象）。
        // 2026-11-21 波8 R166 B4：open-sources/open-mcp-tool/open-mcp-key 走面板内
        // 深链双轨（目标页不在宿主 openPaletteItem 分发里，见组件头 navigate 注释）。
        run: () => {
          const isDeepLinkAction = action.key === 'open-sources'
            || action.key === 'open-mcp-tool'
            || action.key === 'open-mcp-key';
          const deepLink = isDeepLinkAction ? paletteDeepLinkUrl(selected) : null;
          if (action.key === 'open-resources' && props.onOpenResources) {
            props.onOpenResources(selected);
          } else if (deepLink) {
            // 深链跳转同样沉淀最近使用（与 onOpenItem 分支同权）
            void recordRecentObject(selected.objectType, selected.objectKey).catch(() => {});
            postCrossModuleNavToHost(deepLink);
            navigate(deepLink);
          } else {
            // 二级态打开对象同样记最近使用（empty/input 态已记，唯此分支漏）
            void recordRecentObject(selected.objectType, selected.objectKey).catch(() => {});
            props.onOpenItem(selected);
          }
          close();
        },
      }));
    }
    return [];
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [state, visibleGroups, suggestItems, recents, selected, props.open]);

  // 关键词/状态翻篇即复位游标；越界（结果集收缩）钳到末位
  useEffect(() => { setActiveIndex(0); }, [keyword, state]);
  const clampedIndex = Math.min(activeIndex, Math.max(actions.length - 1, 0));
  useEffect(() => {
    const el = document.querySelector('.command-palette-drawer .command-palette-item.is-active');
    el?.scrollIntoView({ block: 'nearest' });
  }, [clampedIndex, state]);

  const handlePaletteKeyDown = (event: React.KeyboardEvent) => {
    // 二级态 Esc 先退回结果列表（保留关键词），再按一次才关面板——直接全关会
    // 连搜索词一起丢，用户得重开重输。stopPropagation 压住 Drawer 层的 Esc 关闭。
    if (event.key === 'Escape' && selected) {
      event.preventDefault();
      event.stopPropagation();
      setSelected(null);
      return;
    }
    if (!actions.length) {
      return;
    }
    const fromInput = event.target === (inputRef.current as HTMLInputElement | null);
    if (event.key === 'ArrowDown') {
      event.preventDefault();
      setActiveIndex((clampedIndex + 1) % actions.length);
      // 2026-09-03 从条目聚焦触发时，焦点交还输入框（标准 combobox 模式）——
      // DOM 焦点回输入框、高亮随 index 走，后续导航不需要 Tab 跳转
      if (!fromInput) {
        focusInput();
      }
    } else if (event.key === 'ArrowUp') {
      event.preventDefault();
      setActiveIndex((clampedIndex - 1 + actions.length) % actions.length);
      if (!fromInput) {
        focusInput();
      }
    } else if (event.key === 'Enter' && fromInput) {
      // Enter 仅输入框触发（条目按钮的 ↵ 由按钮自身 click 处理，避免双触发）
      event.preventDefault();
      actions[clampedIndex]?.run();
    }
  };

  const itemProps = (key: string) => ({
    'data-palette-key': key,
    className: `command-palette-item${actions[clampedIndex]?.key === key ? ' is-active' : ''}`,
    onMouseEnter: () => {
      const idx = actions.findIndex((action) => action.key === key);
      if (idx >= 0) setActiveIndex(idx);
    },
    // Tab 走到条目时高亮同步——否则视觉高亮在 A 项、↵ 实际触发 B 项，提示撒谎
    onFocus: () => {
      const idx = actions.findIndex((action) => action.key === key);
      if (idx >= 0) setActiveIndex(idx);
    },
  });

  return (
    <Drawer
      rootClassName="infra-console-layer"
      placement="top"
      /* 2026-11-20 W-P2#2：height 数值实际被 connections.css 的浮卡化规则
         （.ant-drawer-content-wrapper:has(> .command-palette-drawer) 的
         height:auto!important + max-height:min(480px,…)）压制成死值——面板高度
         由内容自适应、封顶在 max-height。结果多只能小窗滚的真实约束在那行
         max-height（480 上限），而 CSS 文件不在本组件所有权内；这里经 styles.wrapper
         的**内联** max-height 覆盖它（内联样式胜过类选择器的非 important 属性），
         放宽到 min(70vh, 560px, 100vh-128px)：结果多时面板可撑更高，小视口仍收口、
         不吞全屏（top 偏移 64px + 底缘余量由 100vh-128px 兜住）。height 字符串仅作
         :has() 兜底场景（老浏览器浮卡 CSS 失效）时的一致回退，与钳制上限同构。 */
      height="min(70vh, 560px)"
      open={props.open}
      onClose={close}
      afterOpenChange={(open) => { if (open) focusInput(); }}
      className="command-palette-drawer"
      title={null}
      styles={{
        body: { padding: '12px 16px' },
        wrapper: { maxHeight: 'min(70vh, 560px, calc(100vh - 128px))' },
      }}
    >
      {/* 2026-09-03 键盘处理上提到容器：Tab 走进条目后 ↑↓/Esc 同样生效；
          `> 只搜命令` 提示摘除——前缀分流未实现，提示不撒谎 */}
      {/* eslint-disable-next-line jsx-a11y/no-noninteractive-element-interactions */}
      <div
        className="command-palette-panel-body"
        onKeyDown={handlePaletteKeyDown}
      >
      {/* 审计#7：kbd 底栏曾与结果同层滚动——二级态（最长分支）里 Esc 退回提示
          恰恰最需要常驻却被滚走。scroll 层包住输入/提示/结果，footer 固定面板底 */}
      <div className="command-palette-scroll">
      <Input
        ref={inputRef}
        aria-label="命令面板搜索"
        placeholder={props.placeholder ?? '搜索连接 / 平台链接，或输入条件值（~ 容错 · * 通配 · 空格 AND）'}
        value={keyword}
        onChange={(event: React.ChangeEvent<HTMLInputElement>) => {
          setKeyword(event.target.value);
          setSelected(null);
        }}
        allowClear
      />
      <div className="command-palette-hints" aria-label="搜索语法提示">
        {(props.syntaxHints ?? PALETTE_SYNTAX_HINTS).map((hint) => (
          <Typography.Text key={hint} type="secondary" className="command-palette-hint">
            {hint}
          </Typography.Text>
        ))}
      </div>

      {state === 'empty' ? (
        <div className="command-palette-section">
          {(props.emptyCommands ?? EMPTY_STATE_COMMANDS).length ? (
            <>
              <Typography.Text type="secondary">常用命令</Typography.Text>
              {(props.emptyCommands ?? EMPTY_STATE_COMMANDS).map((command) => (
                <button
                  {...itemProps(command.key)}
                  key={command.key}
                  type="button"
                  onClick={() => {
                    props.onRunCommand(command);
                    close();
                  }}
                >
                  {command.label}
                </button>
              ))}
            </>
          ) : null}
          <Typography.Text type="secondary">最近使用</Typography.Text>
          {recents.length ? (
            recents
              .filter((item) => !props.recentObjectTypes || props.recentObjectTypes.includes(item.objectType))
              .map((item) => (
              <button
                {...itemProps(`recent:${item.objectType}:${item.objectKey}`)}
                key={`${item.objectType}:${item.objectKey}`}
                type="button"
                onClick={() => {
                  void recordRecentObject(item.objectType, item.objectKey).catch(() => {});
                  props.onOpenItem(item);
                  close();
                }}
              >
                  {/* 类型段渲染为分类色小徽标（刀1 三族，映射见 paletteObjectTypeTone）——
                      条目主文本仍是标题，徽标只做身份扫读，不抢主信息 */}
                  <span>
                    <SemanticTag tone={paletteObjectTypeTone(item.objectType)}>
                      {paletteObjectTypeLabel(item.objectType)}
                    </SemanticTag>
                    {item.title}
                  </span>
                {item.subtitle ? (
                  <Typography.Text type="secondary" className="command-palette-hint">
                    {item.subtitle}
                  </Typography.Text>
                ) : null}
              </button>
            ))
          ) : (
            <Typography.Text type="secondary" className="command-palette-hint">
              {recentsFailed ? '最近使用记录加载失败（接口暂不可用）' : '暂无最近使用——搜索并打开对象后会沉淀到这里'}
            </Typography.Text>
          )}
        </div>
      ) : null}

      {state === 'input' ? (
        <div className="command-palette-section">
          {visibleGroups.map((group) => (
            <div key={group.objectType}>
              {/* 分组头从纯 secondary 文本改分类色徽标（paletteObjectTypeTone 恒定映射）——
                  结果分组是「身份归类」，与最近使用条目的类型徽标同一视觉语言 */}
              <SemanticTag tone={paletteObjectTypeTone(group.objectType)}>{group.label}</SemanticTag>
              {group.items.map((item) => (
                <button
                  {...itemProps(`${group.objectType}:${item.objectKey}`)}
                  key={item.objectKey}
                  type="button"
                  onClick={() => {
                    void recordRecentObject(item.objectType, item.objectKey).catch(() => {});
                    setSelected(item);
                  }}
                >
                  <span>{item.title}</span>
                  {item.subtitle ? (
                    <Typography.Text type="secondary" className="command-palette-hint">
                      {item.subtitle}
                    </Typography.Text>
                  ) : null}
                </button>
              ))}
            </div>
          ))}
          {!visibleGroups.length ? (
            searching
              ? (
                <Typography.Text type="secondary" className="command-palette-hint">
                  搜索中…
                </Typography.Text>
              )
              : searchFailed
                ? (
                  <Typography.Text type="secondary" className="command-palette-hint">
                    搜索服务暂不可达，请稍后重试或直接用列表筛选——不代表没有匹配对象
                  </Typography.Text>
                )
                : (
                  <EmptyState description="没有匹配的对象" />
                )
          ) : null}
        </div>
      ) : null}

      {state === 'filter' ? (
        <div className="command-palette-section">
          <Typography.Text type="secondary">把它添加为列表条件</Typography.Text>
          {suggestItems.map((item) => (
            <button
              {...itemProps(item.key)}
              key={item.key}
              type="button"
              onClick={() => {
                props.onToggleFilter(item.field, item.value);
                close();
              }}
            >
              <span>{item.label}</span>
              <span className="infra-filter-chip-count">
                {item.count} 条 · {item.sharePercent}%
              </span>
            </button>
          ))}
        </div>
      ) : null}

      {state === 'secondary' && selected ? (
        <div className="command-palette-section">
          <Typography.Text strong>{selected.title}</Typography.Text>
          {secondaryActionsFor(selected).map((action) => (
            <button
              {...itemProps(action.key)}
              key={action.key}
              type="button"
              onClick={() => {
                // 鼠标点击与键盘 Enter 同源分发（actions 按 action.key 分流
                // open-resources / onOpenItem）——此前 onClick 恒走 onOpenItem，
                // 「去资源中心查找」对鼠标用户永不生效
                actions.find((candidate) => candidate.key === action.key)?.run();
              }}
            >
              {action.label}
            </button>
          ))}
          {/* 2026-11-19 R41：动作被权限同源过滤裁空时如实说「没有可用动作」——
              裸空列表看起来像面板坏了；说出口用户才知道是账号权限问题、该找谁 */}
          {!secondaryActionsFor(selected).length ? (
            <Typography.Text type="secondary" className="command-palette-hint">
              当前账号没有可用动作
            </Typography.Text>
          ) : null}
        </div>
      ) : null}

      </div>
      <div className="command-palette-footer" aria-hidden="true">
        <span><kbd>↑</kbd><kbd>↓</kbd> 选择</span>
        <span><kbd>↵</kbd> 确认</span>
        <span><kbd>Esc</kbd> {state === 'secondary' ? '返回结果' : '关闭'}</span>
      </div>
      </div>
    </Drawer>
  );
}
