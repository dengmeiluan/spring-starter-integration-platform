/* 二百四十四批（质感工作流 #1，es HotkeyPanel 对位）：快捷键登记权威源。
   速查面板（? 键唤起）只消费这张表——「登记了才存在」：新增快捷键必须先登记，
   否则就是 238 批侧栏三档「有功能没人知道」的重演。 */

export interface HotkeyEntry {
  id: string;
  /** 展示形态（键帽串，空格分隔组合） */
  keys: string;
  label: string;
  domain: '全局' | '表格';
}

export const HOTKEYS: readonly HotkeyEntry[] = [
  { id: 'palette', keys: 'Ctrl K', label: '搜索 / 命令面板', domain: '全局' },
  { id: 'hotkeys', keys: '?', label: '打开键盘速查面板', domain: '全局' },
  { id: 'table-search', keys: 'Ctrl F', label: '表格结果内查找（连接/资源中心）', domain: '表格' },
  { id: 'hit-nav', keys: 'Enter / Shift+Enter', label: '命中游标：下一个 / 上一个（查找条内）', domain: '表格' },
  { id: 'row-nav', keys: '↑ ↓ / Home / End', label: '焦点行移动（窗口化滚动跟随）', domain: '表格' },
  { id: 'row-open', keys: 'Enter', label: '打开焦点行详情', domain: '表格' },
  { id: 'row-copy', keys: 'Ctrl C', label: '复制焦点行（可见列 JSON，与导出同口径）', domain: '表格' },
  { id: 'row-menu', keys: '右键', label: '行菜单：复制 / 打开详情；列头菜单：隐藏 / 置首 / 冻结', domain: '表格' },
  { id: 'esc', keys: 'Esc', label: '关闭查找条 / 菜单；连接中心清空勾选', domain: '表格' },
];

/** 面板分组序：全局在前，表格在后（登记序即展示序） */
export const HOTKEY_DOMAINS: readonly HotkeyEntry['domain'][] = ['全局', '表格'];
