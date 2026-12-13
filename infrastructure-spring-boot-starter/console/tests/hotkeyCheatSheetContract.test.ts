// R42（2026-11-19）：「?」键速查面板契约守卫。
//
// 为什么：键盘能力越加越多（⌘K 面板 / Ctrl+F 表内查找 / 行导航 / 列宽柄 …），
// 可发现性却是零——用户无处一眼看到全集。ES 法则判例：快捷键唯一权威源 +
// 「?」键随时开速查面板。该面板已于二百四十四批以 HotkeyPanel 形态落地
// （? 键监听在 ConsoleApp、登记表在 features/hotkeys.ts、antd Drawer 自带
// Esc 关与初始 focus），本文件是 R42 补齐的契约测试：把「? 开 / 单源 / 防删空 /
// Esc 关」钉死，防止后续改动悄悄拆掉键盘能力的可发现性入口。
import assert from 'node:assert/strict';
import test from 'node:test';
import { readFileSync } from 'node:fs';
import { stripComments } from './helpers/sourceText.ts';
import { HOTKEYS, HOTKEY_DOMAINS } from '../src/features/hotkeys.ts';

const consoleApp = stripComments(
  readFileSync(new URL('../src/ConsoleApp.tsx', import.meta.url), 'utf8'),
);
const hotkeyPanel = stripComments(
  readFileSync(new URL('../src/components/HotkeyPanel.tsx', import.meta.url), 'utf8'),
);

test('R42: 「?」键全局监听——非输入态按下打开，输入态/组合键让出', () => {
  // 壳层全局一处绑定（页面各自挂会随 KeepAlive 重复绑定）
  assert.match(consoleApp, /window\.addEventListener\('keydown', onKey\)/);
  // 只认裸 ?（Shift+/）：Ctrl/Meta/Alt 组合键让出
  assert.match(consoleApp, /event\.key !== '\?' \|\| event\.ctrlKey \|\| event\.metaKey \|\| event\.altKey/);
  // 输入态让出：INPUT / TEXTAREA / contentEditable 里按 ? 是在打字
  assert.match(
    consoleApp,
    /target\.tagName === 'INPUT' \|\| target\.tagName === 'TEXTAREA' \|\| target\.isContentEditable/,
  );
  // 吞掉浏览器默认行为并打开面板
  assert.match(consoleApp, /event\.preventDefault\(\);\s*setHotkeysOpen\(true\)/);
});

test('R42: 键位数据单源——面板只消费 hotkeys.ts 登记表，不自造清单', () => {
  // 行为级：登记表真实导出且可被消费
  assert.ok(Array.isArray(HOTKEYS) && HOTKEYS.length > 0);
  assert.ok(Array.isArray(HOTKEY_DOMAINS) && HOTKEY_DOMAINS.length > 0);
  // 源码级：面板从唯一权威源导入并按 domain 分组渲染（「登记了才存在」）
  assert.match(hotkeyPanel, /from '\.\.\/features\/hotkeys'/);
  assert.match(hotkeyPanel, /HOTKEYS\.filter\(\(entry\) => entry\.domain === domain\)/);
});

test('R42: 登记表条目 ≥8（防删空）且字段完备、分组闭合', () => {
  // 键盘能力全集被清空/砍到残废时，速查面板就成了空壳——下限守卫
  assert.ok(HOTKEYS.length >= 8, `登记表仅 ${HOTKEYS.length} 条，速查面板近乎空壳`);
  for (const entry of HOTKEYS) {
    assert.ok(entry.keys.length > 0, `条目 ${entry.id} 缺键位`);
    assert.ok(entry.label.length > 0, `条目 ${entry.id} 缺说明`);
    assert.ok(
      (HOTKEY_DOMAINS as readonly string[]).includes(entry.domain),
      `条目 ${entry.id} 的 domain "${entry.domain}" 不在 HOTKEY_DOMAINS，面板不会渲染它`,
    );
  }
  // ⌘K 命令面板条目必须在场：面板首条即「页面级动作归命令面板」的指引锚点
  assert.ok(HOTKEYS.some((entry) => entry.id === 'palette'));
});

test('R42: Esc 可关——ConsoleDrawer 透传受控 open/onClose 到 antd Drawer，ConsoleApp 唯一挂载回落 false', () => {
  // 2026-12-07：HotkeyPanel 走唯一抽屉外壳 ConsoleDrawer（内部透传 {...drawerProps} 给 antd Drawer）
  assert.match(hotkeyPanel, /<ConsoleDrawer[\s\S]{0,120}?open=\{open\}[\s\S]{0,60}?onClose=\{onClose\}/);
  const consoleDrawer = stripComments(
    readFileSync(new URL('../src/components/ConsoleDrawer.tsx', import.meta.url), 'utf8'),
  );
  assert.match(consoleDrawer, /<Drawer[\s\S]{0,80}\{\.\.\.drawerProps\}/);
  // 不得显式关掉初始 focus（Esc 可关的前提是焦点已在弹层内）
  assert.doesNotMatch(hotkeyPanel, /autoFocus=\{false\}/);
  // 挂载接线：onClose 把开关回落 false；全站唯一实例
  assert.match(consoleApp, /<HotkeyPanel open=\{hotkeysOpen\} onClose=\{\(\) => setHotkeysOpen\(false\)\} \/>/);
  assert.equal(consoleApp.match(/<HotkeyPanel /g)?.length ?? 0, 1, 'HotkeyPanel 必须全站唯一挂载');
});

test('R42: 面板挂在与 NoticeHost 同层的壳层（全局可达，不随页面 KeepAlive 消失）', () => {
  // 同层相邻挂载：换页（KeepAlive 隐藏而非卸载）不影响 ? 键速查的全局可达性
  assert.match(consoleApp, /<HotkeyPanel[\s\S]{0,200}?<NoticeHost \/>/);
});
