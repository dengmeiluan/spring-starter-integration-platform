import React, { useCallback, useMemo, useRef, useState } from 'react';
import { Input, Modal, Typography } from 'antd';
import { paletteScore } from '../utils/paletteScore';
import { usePageHotkeys } from '../hooks/usePageHotkeys';
import { PaletteExpandButton, PALETTE_LIST_MAX_COLLAPSED, PALETTE_LIST_MAX_EXPANDED } from './console/PaletteExpandButton';

/**
 * PageQuickPalette：MCP 接入 / 接入与规则 / 平台链接三页的 ⌘K 快速动作面板（2026-11-19）。
 *
 * CMP R15（对标 ES 控制台法则 1：面板动作全量覆盖）：连接中心与资源中心早有各自的
 * 命令面板，服务配置有轻量分组跳转——唯独这三个板块没有任何 ⌘K 入口，键盘用户的
 * 页面级动作（切工作台/开关折行/新增链接…）只能逐个找按钮。
 *
 * 设计取舍：不复用连接中心那套四态对象流（它深度绑定统一搜索与对象动作语义），
 * 这里是**纯动作面板**——页面给一组动作（导航由本组件附赠六页跳转），fuzzy 匹配
 * +回车执行。打分函数与配置中心 ⌘K 同源（paletteScore，R14），三处面板一套手感。
 */
export type QuickAction = {
  id: string;
  /** 主标签（匹配主语料） */
  label: string;
  /** 次要语料（如英文关键词），可选 */
  hint?: string;
  run: () => void;
};

/**
 * 六页导航动作（hash 路由直跳；各页附赠，不重复造）。
 * R28（2026-11-19，对标 ES 法则 3 的可键入别名）：label 是中文，键盘用户敲不出——
 * 每条附拼音首字母 hint（词内各字首字母、词间空格：连接中心→lj zx、资源中心→zy、
 * 平台链接→pt、接入与规则→jr、服务配置→fw）。paletteScore 已吃 hint 语料，
 * 敲 'lj' 即命中「打开 连接中心」，无需改打分算法。
 */
const NAV_ACTIONS: QuickAction[] = [
  { id: 'nav/connections', label: '打开 连接中心', hint: 'lj zx', run: () => { window.location.hash = '#/connections'; } },
  { id: 'nav/resource-locator', label: '打开 资源中心', hint: 'zy', run: () => { window.location.hash = '#/resource-locator'; } },
  { id: 'nav/platform-links', label: '打开 平台链接', hint: 'pt', run: () => { window.location.hash = '#/platform-links'; } },
  { id: 'nav/sources', label: '打开 接入与规则', hint: 'jr', run: () => { window.location.hash = '#/sources'; } },
  { id: 'nav/config-center', label: '打开 服务配置', hint: 'fw', run: () => { window.location.hash = '#/config-center'; } },
  { id: 'nav/mcp', label: '打开 MCP 接入', hint: 'mcp', run: () => { window.location.hash = '#/mcp'; } },
];

/*
 * 2026-11-22 固定 maxHeight 补「展开」出口：结果区 320（≈9 行）只能滚动时尾部
 * 只能靠滚动条猜。收起 320 / 展开 960（弹窗防溢出）。展开态是**会话态**
 * （不落 localStorage——prefsKeys 已定「弹窗内展开不落盘、无键」纪律）；
 * 选择任意条目后自动收回复原，防下次打开残留满屏列表。
 * 2026-12-03 收编：常量与出口按钮在 console/PaletteExpandButton（与配置中心
 * ⌘K 面板同一份），本组件只传计数与 expanded。
 */

export default function PageQuickPalette({
  /* navActions（2026-11-22 泛化为可选覆盖）：默认不传=六页导航现状，三页接线零改动；
   * 后续连接/资源页接线时按页面语境裁剪/扩充（本批只备接口，不接线）。 */
  actions,
  navActions = NAV_ACTIONS,
}: { actions: QuickAction[]; navActions?: QuickAction[] }) {
  /* 宿主锚点:零占位 span,专供 KeepAlive 可见性反查(P1-2 守卫) */
  const hostRef = useRef<HTMLSpanElement | null>(null);
  const [open, setOpen] = useState(false);
  const [query, setQuery] = useState('');
  /* 展开态会话态（不落盘）：见 PALETTE_LIST_MAX_* 常量注释 */
  const [expanded, setExpanded] = useState(false);

  /* ⌘K 接线与 KeepAlive 隐藏页让出在 usePageHotkeys 单源（2026-12-03 收编） */
  usePageHotkeys('.infra-quick-palette-host', [
    {
      key: 'k',
      onTrigger: () => {
        setOpen((prev) => !prev);
        setQuery('');
      },
    },
  ]);

  const all = useMemo(() => [...actions, ...navActions], [actions, navActions]);
  const matches = useMemo(() => {
    const needle = query.trim().toLowerCase();
    if (!needle) {
      return all.slice(0, 14);
    }
    return all
      .map((action) => ({ action, score: paletteScore([action.label, action.hint], needle) }))
      .filter((item) => item.score >= 0)
      .sort((left, right) => right.score - left.score || left.action.label.localeCompare(right.action.label))
      .map((item) => item.action)
      .slice(0, 14);
  }, [all, query]);

  const runAction = useCallback((action: QuickAction) => {
    setOpen(false);
    setQuery('');
    // 选择即收回复原（2026-11-22 展开出口纪律，见 expanded 注释）
    setExpanded(false);
    action.run();
  }, []);

  return (
    <>
    <span ref={hostRef} className="infra-quick-palette-host" aria-hidden="true" style={{ display: 'none' }} />
    <Modal
      open={open}
      onCancel={() => setOpen(false)}
      footer={null}
      title="快速动作（Ctrl/⌘+K）"
      /* 2026-11-21 视觉小刀：窄视口/iframe 钳制——固定 520px 在 <520 视口溢出，
         与 ManualCopyDrawer 的 min(520px,100vw) 同款纪律 */
      width="min(520px, 100vw)"
      destroyOnHidden
    >
      <Input
        autoFocus
        allowClear
        aria-label="动作名（回车执行第一个结果）"
        placeholder="输入动作名，回车执行第一个结果"
        value={query}
        onChange={(event) => setQuery(event.target.value)}
        onPressEnter={() => { if (matches[0]) { runAction(matches[0]); } }}
      />
      <div style={{ marginTop: 8, maxHeight: expanded ? PALETTE_LIST_MAX_EXPANDED : PALETTE_LIST_MAX_COLLAPSED, overflowY: 'auto' }}>
        {matches.length === 0 ? (
          <Typography.Text type="secondary">没有匹配的动作——换个更短的关键词试试</Typography.Text>
        ) : matches.map((action) => (
          <button
            key={action.id}
            type="button"
            className="config-center-row"
            onClick={() => runAction(action)}
          >
            <span className="config-center-row-dataid" title={action.label}>{action.label}</span>
            {action.hint ? <span className="config-center-row-group" title={action.hint}>{action.hint}</span> : null}
          </button>
        ))}
        {/* 展开/收起出口（2026-12-03 收编）：共享 PaletteExpandButton 自带阈值判断 */}
        <PaletteExpandButton
          expanded={expanded}
          count={matches.length}
          onToggle={() => setExpanded((prev) => !prev)}
          testId="page-quick-palette-expand"
          style={{ padding: '4px 10px' }}
        />
      </div>
    </Modal>
    </>
  );
}
