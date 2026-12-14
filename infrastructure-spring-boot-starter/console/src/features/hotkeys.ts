/* 二百四十四批（质感工作流 #1，es HotkeyPanel 对位）：快捷键登记权威源。
   速查面板（? 键唤起）只消费这张表——「登记了才存在」：新增快捷键必须先登记，
   否则就是 238 批侧栏三档「有功能没人知道」的重演。 */

export interface HotkeyEntry {
  id: string;
  /** 平台无关的快捷键组合，mod 在 macOS 显示 ⌘，Windows 显示 Ctrl。 */
  keys: string;
  /** 实际由 react-hotkeys-hook 注册的组合。 */
  binding?: string;
  label: string;
  domain: '全局' | '表格';
}

export const HOTKEYS: readonly HotkeyEntry[] = [
  { id: 'palette', keys: 'mod+k', binding: 'mod+k', label: '搜索 / 命令面板', domain: '全局' },
  { id: 'hotkeys', keys: '?', binding: 'shift+/', label: '打开键盘速查面板', domain: '全局' },
  { id: 'table-search', keys: 'mod+f', binding: 'mod+f', label: '表格结果内查找（连接/资源中心）', domain: '表格' },
  { id: 'hit-nav', keys: 'Enter / Shift+Enter', label: '命中游标：下一个 / 上一个（查找条内）', domain: '表格' },
  { id: 'row-nav', keys: '↑ ↓ / Home / End', label: '焦点行移动（窗口化滚动跟随）', domain: '表格' },
  { id: 'row-open', keys: 'Enter', label: '打开焦点行详情', domain: '表格' },
  { id: 'row-copy', keys: 'mod+c', label: '复制焦点行（可见列 JSON，与导出同口径）', domain: '表格' },
  { id: 'row-menu', keys: '右键', label: '行菜单：复制 / 打开详情；列头菜单：隐藏 / 置首 / 冻结', domain: '表格' },
  { id: 'esc', keys: 'Esc', label: '关闭查找条 / 菜单；连接中心清空勾选', domain: '表格' },
  /*
   * R43（2026-11-19，DEEP-COMPARE-50）：本战役新增的四类键盘能力补登记——
   * 「登记了才存在」是本表的立法，新键不登记=功能存在但无人知道（238 批判例）。
   * 逐条锚点：拖拽柄（ConfigCenter/McpAccess/Sources 三处手柄键盘）、列宽柄+
   * 排序表头（两主表 columnsKeyboard）、表单 Enter（useModalEnter 两表单）。
   */
  { id: 'rail-resize', keys: '← → / Shift+← → / Home', label: '拖拽柄调宽（分组栏/工作台栏/契约栏，±8 / ±24 / 复位）', domain: '表格' },
  { id: 'col-resize', keys: '← → / Shift+← →', label: '列宽柄微调（±8 / ±24），非排序列 Enter=自适应列宽', domain: '表格' },
  { id: 'sort-header', keys: 'Enter / Space', label: '聚焦排序列头触发排序（与点击同路径）', domain: '表格' },
  { id: 'form-enter', keys: 'Enter', label: '表单弹窗内提交（IME 选词让路，确认层在场让路）', domain: '全局' },
];

/** 面板分组序：全局在前，表格在后（登记序即展示序） */
export const HOTKEY_DOMAINS: readonly HotkeyEntry['domain'][] = ['全局', '表格'];

export function displayHotkeyKeys(keys: string, platform = navigator.platform): string {
  const modifier = /Mac|iPhone|iPad/i.test(platform) ? '⌘' : 'Ctrl';
  return keys.replace(/mod\+([a-z0-9])/gi, (_match, key: string) => `${modifier} ${key.toUpperCase()}`);
}
