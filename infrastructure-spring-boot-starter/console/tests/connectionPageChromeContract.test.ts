import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { stripComments } from './helpers/sourceText.ts';

/**
 * 页头 / 横幅条 / 任务面板（`ConnectionPageChrome`）的展示纪律守卫（2026-11-13 下沉时随实现搬走）。
 *
 * 每一条都对应一次实测事故，搬走时必须原样保住：
 *
 * 1. **横幅进常驻插槽**（`infra-notice-strip`）：出现/消失不推动下方内容，
 *    否则刷新点击后两次全页 reflow。
 * 2. **多行面板不进插槽**：验证面板与任务进度走正常文档流——塞进 30px 单行插槽会被压至
 *    min-height 后叠压 KPI 行（窄视口实测截图）。
 * 3. **禁用可解释**：验证按钮禁用时原因走 Tooltip + span，且 `tabIndex` 在禁用时置 0。
 * 4. **无权限不装作坏了**：快照横幅在无刷新权限时给一句归因，而不是空动作区。
 * 5. **只在只读区域**：这个模块不得发请求、不得改状态——它只读、只发回调。
 */
const source = stripComments(readFileSync(
  new URL('../src/features/connections/ConnectionPageChrome.tsx', import.meta.url),
  'utf8',
)).replace(/\r\n/g, '\n');

test('横幅进常驻插槽，多行面板走文档流', () => {
  assert.match(source, /<div className="infra-notice-strip">/);
  // 插槽在这两个面板之前闭合：面板必须在插槽之外
  const stripOpen = source.indexOf('<div className="infra-notice-strip">');
  const stripClose = source.indexOf('</div>', source.indexOf('connection-source-health-detail'));
  const verifyPanel = source.indexOf('infra-connection-verify-panel');
  const jobProgress = source.indexOf('connection-job-progress');
  assert.ok(stripOpen >= 0 && stripClose > stripOpen, '找不到横幅插槽的闭合位置');
  assert.ok(verifyPanel > stripClose, '验证面板被塞进了横幅插槽——会被压至 min-height 后叠压 KPI 行');
  assert.ok(jobProgress > stripClose, '任务面板被塞进了横幅插槽');
});

test('禁用可解释：Tooltip + span 包装，禁用时可聚焦', () => {
  assert.match(source, /className="connection-quick-action-guard"/);
  assert.match(source, /tabIndex=\{filterVerifyBlockedReason \? 0 : -1\}/);
  assert.match(source, /tabIndex=\{pageVerifyBlockedReason \? 0 : -1\}/);
  assert.match(source, /只读验证不可用：\$\{filterVerifyBlockedReason\}/);
});

test('无权限不装作坏了：给归因而不是空动作区', () => {
  assert.match(source, /您没有刷新权限，如需手动刷新请联系管理员授权/);
});

test('会话过期时横幅唯一：衍生错误条让位', () => {
  assert.match(source, /\{!sessionExpired && listLoadFailed/);
});

test('只读模块：不发请求、不持有状态', () => {
  assert.doesNotMatch(source, /\bfetch\(/);
  assert.doesNotMatch(source, /requestUserEvent|axios|useState\(/);
  // 三个回调全部由外部注入
  for (const callback of ['onReload', 'onRefreshSources', 'cancelLongJob']) {
    assert.match(source, new RegExp(`\\b${callback}\\b`), `缺少注入回调 ${callback}`);
  }
});
