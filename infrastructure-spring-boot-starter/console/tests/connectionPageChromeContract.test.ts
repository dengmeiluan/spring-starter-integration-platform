import { connectionsImplementationSource } from './helpers/connectionsSource.ts';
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

const connectionsPageSource = stripComments(connectionsImplementationSource()).replace(/\r\n/g, '\n');

test('横幅进常驻插槽，多行面板走文档流且验证面板下沉至健康带正下方', () => {
  assert.match(source, /<div className="infra-notice-strip">/);
  // 插槽在任务进度面板之前闭合：多行面板必须在插槽之外
  const stripOpen = source.indexOf('<div className="infra-notice-strip">');
  const stripClose = source.indexOf('</div>', source.indexOf('connection-source-health-detail'));
  const jobProgress = source.indexOf('connection-job-progress');
  assert.ok(stripOpen >= 0 && stripClose > stripOpen, '找不到横幅插槽的闭合位置');
  assert.ok(jobProgress > stripClose, '任务面板被塞进了横幅插槽');
  // 2026-12-08：验证面板不再悬停在 KPI 卡片上方的 ConnectionPageChrome 中
  assert.doesNotMatch(source, /infra-connection-verify-panel/, '验证面板不得回潮到 KPI 上方的页头区域');
  // 必须紧跟在 ConnectionsPage 的 ConnectionHealthBand 正下方
  const healthBandAt = connectionsPageSource.indexOf('<ConnectionHealthBand');
  const verifyPanelAt = connectionsPageSource.indexOf('className="infra-connection-verify-panel"');
  assert.ok(healthBandAt > 0 && verifyPanelAt > healthBandAt, '验证面板必须渲染在 ConnectionHealthBand 正下方');
  assert.ok(verifyPanelAt - healthBandAt < 1800, '验证面板与 ConnectionHealthBand 间距过大，未紧贴其正下方');
});

test('禁用可解释：Tooltip + span 包装，禁用时可聚焦且向下弹出', () => {
  const panelAt = connectionsPageSource.indexOf('className="infra-connection-verify-panel"');
  assert.ok(panelAt > 0, 'ConnectionsPage 缺少 infra-connection-verify-panel');
  const panelSlice = connectionsPageSource.slice(panelAt, panelAt + 2400);
  assert.match(panelSlice, /showInfo=\{false\}/, '验证面板 Progress 必须隐藏内置 info 避免撑爆横向条');
  assert.match(panelSlice, /style=\{\{ width: 160 \}\}/, '验证面板 Progress 必须具备有界宽度 160px');
  assert.match(panelSlice, /className="connection-quick-action-guard"/);
  assert.match(panelSlice, /placement="bottom"/, '验证面板禁用提示 Tooltip 应向下弹出');
  assert.match(panelSlice, /tabIndex=\{filterVerifyBlockedReason \? 0 : -1\}/);
  assert.match(panelSlice, /tabIndex=\{pageVerifyBlockedReason \? 0 : -1\}/);
  assert.match(panelSlice, /只读验证不可用：\$\{filterVerifyBlockedReason\}/);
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

test('W20 每页一实心钮：快照横幅「刷新来源」为 primary，错误横幅维持单实心', () => {
  // 斥候G 双证审计 TOP5-2：对齐 links「+新增链接」/mcp「签发密钥」的每页一实心钮
  // 纪律。斥候锚点原指错误横幅那颗「刷新来源」（201-211 一带），但那颗与已实心的
  // 「重新加载」同住一个 Space——再实心即双实心并排，违反本纪律；落点改为快照
  // 横幅的独立动作位（那里刷新来源是唯一动作）。错误横幅维持「重新加载」单实心。
  const errStart = source.indexOf('connection-list-load-error');
  const snapStart = source.indexOf('connection-snapshot-banner');
  assert.ok(errStart >= 0 && snapStart > errStart, '找不到错误/快照横幅锚点');
  const errorBlock = source.slice(errStart, snapStart);
  assert.equal(
    (errorBlock.match(/type="primary"/g) || []).length,
    1,
    '错误横幅只允许一颗实心（「重新加载」）——同位刷新来源再实心就是双实心并排',
  );
  const snapBlock = source.slice(snapStart, source.indexOf('connection-source-health-detail'));
  assert.ok(snapBlock.length > 0, '找不到快照横幅区块');
  assert.match(
    snapBlock,
    /type="primary"[\s\S]{0,200}刷新来源/,
    '快照横幅的「刷新来源」应是实心主操作（本横幅唯一动作位）',
  );
});

test('2026-11-22 布局残余清零：五条 slim 横幅主文本 span 挂原生 title（纯 CSS 截断点配对）', () => {
  // polish.css 的 .infra-slim-alert .ant-alert-title 是 nowrap+ellipsis 纯 CSS 截断、
  // 无原生提示——文案被截后无全文出口。R159-P1「纯 CSS 截断点配对 title」纪律：
  // title 主文本包 span 挂原生 title（恒加，截断态悬停生效）。已有 Tooltip/Popover
  // 交互出口的两条（处置建议/来源清单）同样补——它们给的是「下一步」，不是行文全文。
  assert.match(source, /<span title="实时推送已断开，列表浏览不受影响，正在重连…">实时推送已断开/);
  assert.match(source, /title=\{<span title=\{`来自资源：\$\{fromTarget\.label\}`\}>\{`来自资源：\$\{fromTarget\.label\}`\}<\/span>\}/);
  assert.match(source, /title=\{`连接数据未加载\$\{listLoadErrorReason/);
  assert.match(source, /<span title=\{snapshotBanner\.text\}>\{snapshotBanner\.text\}<\/span>/);
  assert.match(source, /title=\{`需关注的来源 \$\{unavailableConfiguredSources\.length\.toLocaleString\(\)\} 个——点击查看清单与原因`\}/);
});
