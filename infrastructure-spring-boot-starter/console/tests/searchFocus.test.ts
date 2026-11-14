import assert from 'node:assert/strict';
import test from 'node:test';
import { bindSlashFocus, isEditableTarget, shouldAutoSelectKeyword } from '../src/pages/searchFocus.ts';

test('isEditableTarget recognises form controls and plain areas', () => {
  // 以 tagName 判定为最小契约；DOM 实例判定在浏览器侧生效
  assert.equal(isEditableTarget({ tagName: 'INPUT' } as never), true);
  assert.equal(isEditableTarget({ tagName: 'TEXTAREA' } as never), true);
  assert.equal(isEditableTarget({ tagName: 'SELECT' } as never), true);
  assert.equal(isEditableTarget({ tagName: 'DIV' } as never), false);
  assert.equal(isEditableTarget(null), false);
});

test('shouldAutoSelectKeyword only when url prefilled a keyword', () => {
  assert.equal(shouldAutoSelectKeyword('mysql'), true);
  assert.equal(shouldAutoSelectKeyword('  '), false);
  assert.equal(shouldAutoSelectKeyword(''), false);
  assert.equal(shouldAutoSelectKeyword(undefined), false);
});

test('bindSlashFocus focuses on slash and respects editable targets, overlays and modifiers', () => {
  const listeners: Array<(event: unknown) => void> = [];
  const originalWindow = (globalThis as Record<string, unknown>).window;
  const originalDocument = (globalThis as Record<string, unknown>).document;
  (globalThis as Record<string, unknown>).window = {
    addEventListener: (_type: string, fn: (event: unknown) => void) => listeners.push(fn),
    removeEventListener: () => undefined,
  };
  let overlayOpen = false;
  (globalThis as Record<string, unknown>).document = {
    querySelector: () => (overlayOpen ? {} : null),
  };
  try {
    let focused = 0;
    const selectedInput = { focus: () => { focused += 1; } };
    const unbind = bindSlashFocus(() => selectedInput as never);
    assert.equal(listeners.length, 1);
    const fire = (event: Record<string, unknown>) => listeners[0]({
      preventDefault: () => undefined,
      ...event,
    });

    // 普通区域按 / → 聚焦
    fire({ key: '/', target: { tagName: 'DIV' } });
    assert.equal(focused, 1);
    // 输入控件内按 / → 不抢
    fire({ key: '/', target: { tagName: 'INPUT' } });
    assert.equal(focused, 1);
    // 修饰键组合 → 不抢
    fire({ key: '/', ctrlKey: true, target: { tagName: 'DIV' } });
    assert.equal(focused, 1);
    // 浮层打开 → 不抢
    overlayOpen = true;
    fire({ key: '/', target: { tagName: 'DIV' } });
    assert.equal(focused, 1);
    // 浮层关闭恢复
    overlayOpen = false;
    fire({ key: '/', target: { tagName: 'DIV' } });
    assert.equal(focused, 2);
    unbind();
  } finally {
    (globalThis as Record<string, unknown>).window = originalWindow;
    (globalThis as Record<string, unknown>).document = originalDocument;
  }
});
