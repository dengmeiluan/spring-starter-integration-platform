/**
 * D 组：搜索框聚焦能力。两页（资源定位 / 连接中心）共用：
 * - 「按 / 聚焦」全局快捷键（placeholder 已对用户承诺，必须兑现）
 * - 挂载自动聚焦；URL 预填关键词时选中全文，便于直接输入改词
 */

/** 事件目标是否处于可输入控件内（此时 `/` 应保持字面输入，不抢焦点）。 */
export function isEditableTarget(target: EventTarget | null): boolean {
  if (!target || typeof target !== 'object') {
    return false;
  }
  const element = target as HTMLElement;
  const tagName = (element.tagName || '').toUpperCase();
  if (tagName === 'INPUT' || tagName === 'TEXTAREA' || tagName === 'SELECT') {
    return true;
  }
  if (element.isContentEditable) {
    return true;
  }
  return typeof element.closest === 'function'
    && element.closest('input, textarea, select, [contenteditable="true"]') !== null;
}

/** 挂载自动聚焦时是否需要选中全文：仅当 URL 预填了关键词（跨页跳转/返回场景）。 */
export function shouldAutoSelectKeyword(keyword: string | undefined): boolean {
  return Boolean(keyword && keyword.trim());
}

/**
 * 绑定全局「按 / 聚焦」。返回解绑函数（页面卸载时调用）。
 * getInput 返回 antd Input 的原生 input 元素（InputRef.input）。
 */
export function bindSlashFocus(getInput: () => HTMLInputElement | null): () => void {
  const handler = (event: KeyboardEvent) => {
    if (event.key !== '/' || event.ctrlKey || event.metaKey || event.altKey) {
      return;
    }
    if (isEditableTarget(event.target)) {
      return;
    }
    // 浮层（抽屉/弹窗）打开时焦点属于浮层，不抢到底层搜索框
    if (document.querySelector('.ant-drawer-open, .ant-modal-wrap')) {
      return;
    }
    const input = getInput();
    if (!input) {
      return;
    }
    event.preventDefault();
    input.focus();
  };
  window.addEventListener('keydown', handler);
  return () => window.removeEventListener('keydown', handler);
}
