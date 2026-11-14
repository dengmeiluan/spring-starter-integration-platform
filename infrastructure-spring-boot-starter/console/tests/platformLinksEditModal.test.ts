import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

const modal = readFileSync(
  new URL('../src/pages/PlatformLinkEditModal.tsx', import.meta.url),
  'utf8',
);

test('group field is an AutoComplete seeded with existing groups but free-input', () => {
  assert.match(modal, /existingGroups\.map/);
  assert.match(modal, /AutoComplete/);
  // 自由输入：不限制只能选建议值（无 Select 的 showSearch 强制语义）
  assert.match(modal, /可输入新分组/);
});

test('environment field suggests common values but stays free-input and clearable', () => {
  assert.match(modal, /ENVIRONMENT_SUGGESTIONS/);
  assert.match(modal, /'dev'/);
  assert.match(modal, /'qa'/);
  assert.match(modal, /'uat'/);
  assert.match(modal, /'prd'/);
  assert.match(modal, /无环境语义可留空/);
  assert.match(modal, /allowClear/);
});

test('password field states the keep-when-blank semantics honestly in edit mode', () => {
  assert.match(modal, /Input\.Password/);
  assert.match(modal, /留空则不修改密码/);
  assert.match(modal, /autoComplete="new-password"/);
});

test('clear-secret checkbox only renders when editing an entry that has a secret', () => {
  assert.match(modal, /editing\?\.hasSecret/);
  assert.match(modal, /clearSecret/);
  assert.match(modal, /清除已登记的密码/);
});

test('submit pre-validates http/https and goes through buildPlatformLinkSavePayload', () => {
  assert.match(modal, /跳转地址仅支持 http\/https/);
  assert.match(modal, /buildPlatformLinkSavePayload\(values\)/);
  assert.match(modal, /createPlatformLink\(payload\)/);
  assert.match(modal, /updatePlatformLink\(editing\.id, payload\)/);
});

test('save path guards on expired portal session before validating', () => {
  assert.match(modal, /sessionExpired/);
  assert.match(modal, /门户会话已失效，请回到门户重新进入本控制台/);
});

test('url validator leaves blank values to the required rule (no double messages)', () => {
  // 空提交只报「请填写跳转地址」；「仅支持 http/https」格式提示只在非空时出现
  const urlSlice = modal.slice(
    modal.indexOf('name="url"'),
    modal.indexOf('name="account"'),
  );
  assert.match(urlSlice, /if \(!normalized\)/);
});

test('field rules mirror the backend @Size limits', () => {
  // 与 InfrastructurePlatformLinkSaveRequest 的 @Size 一一对应
  assert.match(modal, /max: 64/);
  assert.match(modal, /max: 128/);
  assert.match(modal, /max: 32/);
  assert.match(modal, /max: 512/);
  assert.match(modal, /max: 256/);
  // platformGroup 与 AutoComplete 邻近锚定：切片消除 import 块兜底匹配
  const groupSlice = modal.slice(
    modal.indexOf('name="platformGroup"'),
    modal.indexOf('name="linkName"'),
  );
  assert.match(groupSlice, /AutoComplete/);
  assert.match(groupSlice, /existingGroups\.map/);
});

test('edit surface is a Drawer with DrawerFooter——全站 Modal=0 的补漏（2026-08-31 IAB 走查抓到）', () => {
  // 平台链接新增/编辑此前仍是居中 Modal，与 2.0.36「不要弹窗」用户指令和
  // 2.0.47 全站 Modal=0 收官宣告矛盾。转右侧抽屉：主操作常驻 footer、
  // 8 字段全高可滚，窄视口 width 钳制生效。
  assert.match(modal, /<Drawer/);
  assert.doesNotMatch(modal, /<Modal[\s>]/);
  assert.match(modal, /DrawerFooter/);
  assert.match(modal, /width="min\(640px, 100vw\)"/);
  // 提交在途锁：footer 主钮 loading + 取消禁用 + 遮罩/ESC 不可关
  assert.match(modal, /loading=\{submitting\}/);
  assert.match(modal, /disabled=\{submitting\}/);
  assert.match(modal, /maskClosable=\{!submitting\}/);
});
