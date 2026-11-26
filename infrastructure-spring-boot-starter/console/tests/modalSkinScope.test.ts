import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

/**
 * Modal 皮肤 portal 作用域契约（2026-11-27）。
 *
 * 与抽屉同病：Modal 内容走 portal 挂 body，`.infra-console-shell .ant-modal` 从未命中。
 * 关键差别：11 处 `Modal.confirm` 是静态调用，无法挂 rootClassName——只给声明式 Modal
 * 加根类会让静态确认框留在另一套皮肤上（正是要消灭的分叉）。生产 console 以 iframe
 * 嵌入，本样式表作用域即 console 文档，故弹窗皮肤放文档级（body .ant-modal）。
 *
 * 实测两处选择器坑：antd v6 容器类名是 `.ant-modal-container`（`.ant-modal-content`
 * 已不存在）；遮罩被 `.ant-modal-root .ant-modal-mask`（0,2,0）压过，须带 root 前缀。
 */
const css = readFileSync(new URL('../src/styles/wechat-flat.css', import.meta.url), 'utf8');

test('Modal 皮肤为文档级（声明式与静态 confirm 同一套）', () => {
  assert.match(
    css,
    /body \.ant-modal \.ant-modal-container,\s+body \.ant-modal \.ant-modal-content \{/,
    'Modal 内容皮肤必须文档级、双类名（v6=.ant-modal-container + 兼容 content）',
  );
  assert.match(
    css,
    /\.ant-modal-container,[\s\S]{0,80}padding: 24px;[\s\S]{0,120}border-radius: var\(--infra-radius-lg\);[\s\S]{0,80}box-shadow: var\(--infra-shadow-overlay\);/,
    '内距/圆角/阴影三件缺一不可',
  );
  assert.match(css, /body \.ant-modal \.ant-modal-title \{/, '标题字阶必须是文档级');
  assert.match(
    css,
    /body \.ant-modal-root \.ant-modal-mask,[\s\S]{0,120}background: rgba\(0, 0, 0, 0\.35\);/,
    '遮罩必须文档级且带 root 前缀（0,2,0）——单类会被 antd 压掉（实测 0.45 残留）',
  );
  assert.doesNotMatch(
    css,
    /body \.infra-console-shell \.ant-modal(?![\w-])/,
    '仍有壳前缀 modal 规则残留（那批规则从未命中）',
  );
});
