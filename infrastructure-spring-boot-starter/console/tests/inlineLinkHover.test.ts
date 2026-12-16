import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

/**
 * 链接悬停语义统一契约（2026-11-27）。
 *
 * 实测：`.mcp-link-button`（主色链接）hover → 正文深色、无底色；
 * antd `type="link"` 走 antd 默认 hover（更浅一档的主色）——同屏两种反馈。
 * 统一：凡主色链接 hover 一律 `color: var(--qh-text)` + 透明底；
 * text 按钮保持「次级灰 → 正文色 + 浅填充」档（另一语义，不并入）。
 */
const css = readFileSync(new URL('../src/styles/control-plane.css', import.meta.url), 'utf8');
const mcp = readFileSync(new URL('../src/styles/mcp-tools.css', import.meta.url), 'utf8');

test('antd link 与 mcp-link-button 悬停同为「→正文深色、无底色」', () => {
  // 2026-11-27 三族共用一条悬停规则（btn-link / a.ant-typography）
  assert.match(
    css,
    /\.ant-btn-link:not\(:disabled\):hover,\s+body \.infra-console-shell a\.ant-typography:hover \{[^}]*color:\s*var\(--(?:qh|infra)-text\);[^}]*background:\s*transparent;/,
    'antd link hover 未统一到「正文深色 + 透明底」（与 Typography.Link 同块）',
  );
  assert.match(
    mcp,
    /\.mcp-link-button:hover\s*\{[^}]*color:\s*var\(--(?:qh|infra)-text\)/,
    'mcp-link-button hover 目标色变了（两族会再次分叉）',
  );
  // 2026-11-27 三族对齐：Typography.Link（a.ant-typography）同走「→正文深色」
  assert.match(
    css,
    /a\.ant-typography:hover\s*\{[^}]*color:\s*var\(--(?:qh|infra)-text\)/,
    'Typography.Link hover 未并入同一悬停语义',
  );
});

test('text 按钮保持独立语义（次级灰 + 浅填充），未被误并入链接档', () => {
  assert.match(
    css,
    /\.ant-btn-text:hover\s*\{[^}]*background:\s*var\(--(?:qh|infra)-fill\)[^}]*color:\s*var\(--(?:qh|infra)-text\)/,
    'text 按钮的「浅填充」档被改动——它是另一种语义（次级动作），不是链接',
  );
});
