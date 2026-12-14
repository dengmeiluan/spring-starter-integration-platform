import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

import { shouldModalEnter } from '../src/hooks/useModalEnter.ts';
import { stripComments } from './helpers/sourceText.ts';

/**
 * 表单弹窗 Enter=提交的机器守卫（2026-11-19，CMP R10，对标 ES 控制台法则 20）。
 *
 * <h3>守什么</h3>
 * 中文输入法组合期按回车是「选词/上屏」，不是「提交」——把 Enter 直连提交会把
 * 半截输入签成 key / 存成链接（真实事故形态）。契约分两层：
 * <ol>
 *   <li><b>行为层</b>：直接调 {@link shouldModalEnter} 纯函数（hook 内核），逐条钉死
 *       四道闸——IME 两形态 / can 闸 / 确认层让路 / active 关闭不理 / 三闸全过命中；</li>
 *   <li><b>接线层</b>：读源码文本（一律 stripComments，本仓纪律）断言两个表单弹窗
 *       真的把 onKeyDown 接到了 hook，且 can/onSubmit 复用既有校验态与提交函数。</li>
 * </ol>
 */

/** 全闸放行的基准输入：各条测试只翻动自己要验的那一道闸。 */
const BASE = {
  isComposing: false,
  keyCode: 13,
  can: true,
  blocked: false,
  active: true,
} as const;

test('IME 守卫形态一：isComposing=true 时回车是选词，不提交', () => {
  assert.equal(shouldModalEnter({ ...BASE, isComposing: true }), false);
});

test('IME 守卫形态二：keyCode=229（老 Safari 组合期不给 isComposing）不提交', () => {
  assert.equal(shouldModalEnter({ ...BASE, keyCode: 229 }), false);
});

test('can() 闸：校验不过/在途时禁提', () => {
  assert.equal(shouldModalEnter({ ...BASE, can: false }), false);
});

test('确认层让路：blocked=true 时 Enter 属于确认层，表单不越权', () => {
  assert.equal(shouldModalEnter({ ...BASE, blocked: true }), false);
});

test('active=false：弹窗关着时 Enter 与本表单无关', () => {
  assert.equal(shouldModalEnter({ ...BASE, active: false }), false);
});

test('三闸全过：命中提交（调用方据此 preventDefault + onSubmit）', () => {
  assert.equal(shouldModalEnter({ ...BASE }), true);
});

// ── 接线层：读源码文本断言（先 stripComments，防注释假绿） ───────────────────
const hook = stripComments(
  readFileSync(new URL('../src/hooks/useModalEnter.ts', import.meta.url), 'utf8'),
);
const modal = stripComments(
  readFileSync(new URL('../src/pages/PlatformLinkEditModal.tsx', import.meta.url), 'utf8'),
);
test('hook：命中分支 preventDefault + onSubmit，未命中不吞；确认层默认探测 antd 确认弹层', () => {
  assert.match(hook, /event\.preventDefault\(\)/, '命中分支必须 preventDefault（挡原生隐式提交）');
  assert.match(hook, /onSubmit\(\)/, '命中分支必须调 onSubmit');
  // 未命中 return 不吞：preventDefault 只允许出现在命中分支之后（源码顺序断言）
  assert.ok(hook.indexOf('if (!hit)') < hook.indexOf('event.preventDefault()'),
    'preventDefault 必须在未命中分支让路之后，未命中不得吞事件');
  assert.match(hook, /\.ant-modal-confirm, \.ant-popover-confirm/,
    '确认层让路的默认探测必须指向 antd 确认弹层');
  assert.match(hook, /event\.defaultPrevented/,
    '内层控件（Select/AutoComplete 选候选）已消费的 Enter 必须让路');
  assert.match(hook, /event\.nativeEvent\.isComposing/, 'IME 守卫必须读原生 isComposing');
});

test('PlatformLinkEditModal：表单根容器接 Enter，can 复用在途/会话态，onSubmit 走既有 handleOk', () => {
  assert.match(modal, /useModalEnter\(\{/, '弹窗未接 useModalEnter');
  assert.match(modal, /onKeyDown=\{onFormKeyDown\}/, 'Form 根容器未挂 Enter 处理器');
  const wire = modal.slice(modal.indexOf('useModalEnter({'), modal.indexOf('return ('));
  assert.ok(wire.includes('useModalEnter({'), '接线切片为空：useModalEnter 调用应在 return 之前');
  assert.match(wire, /active: open/, 'active 必须绑定弹窗 open');
  assert.match(wire, /onSubmit: handleOk/, 'onSubmit 必须复用既有保存函数');
  assert.match(wire, /!submitting && !sessionExpired/, 'can 必须复用在途与会话失效闸');
});

test('McpAccessPage：签发/编辑表单接 Enter，can 复用 draftMissing 闸与既有 submitDraft', () => {
  const workbench = stripComments(readFileSync(
    new URL('../src/pages/mcp/useMcpWorkbench.tsx', import.meta.url), 'utf8',
  ));
  const form = stripComments(readFileSync(
    new URL('../src/pages/mcp/McpKeyForm.tsx', import.meta.url), 'utf8',
  ));
  assert.match(workbench, /useModalEnter\(\{/, '表单未接 useModalEnter');
  assert.match(form, /onKeyDown=\{keyFormKeyDown\}/, '表单根容器未挂 Enter 处理器');
  const wire = workbench.slice(workbench.indexOf('useModalEnter({'));
  assert.ok(wire.includes('useModalEnter({'), 'hook 接线切片为空');
  assert.match(wire, /active: formOpen/, 'active 必须绑定表单开关 formOpen');
  assert.match(wire, /draftMissing\.length === 0 && !submitting/,
    'can 必须与提交按钮同一道闸（draftMissing + 在途锁）');
  assert.match(wire, /void submitDraft\(\)/, 'onSubmit 必须复用既有提交函数 submitDraft');
  assert.match(form, /disabled=\{draftMissing\.length > 0\}/, '提交按钮必须与 can 共享 draftMissing 闸');
});
