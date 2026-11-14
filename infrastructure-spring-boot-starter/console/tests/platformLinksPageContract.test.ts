// 静态文本锁只能杀灭「删除/替换字符串」类突变，杀不死逻辑反转类突变；
// 行为正确性由评审与 e2e 取证兜底。
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

const page = readFileSync(
  new URL('../src/pages/PlatformLinksPage.tsx', import.meta.url),
  'utf8',
);
// Phase C 拆分试点：卡片/凭据/倒计时渲染下沉到 features/platform-links/PlatformLinkCard，
// 卡片级断言改读该文件（断言强度不变，不因搬家而放宽）。
const card = readFileSync(
  new URL('../src/features/platform-links/PlatformLinkCard.tsx', import.meta.url),
  'utf8',
);
const shell = readFileSync(
  new URL('../src/ConsoleApp.tsx', import.meta.url),
  'utf8',
);
// A2 起 infrastructure.css 按域拆至 src/styles/，契约检索按级联序拼接全部切片。
const css = [
  'connections.css',
  'detail-drawer.css',
  'resource-locator.css',
  'shell.css',
  'platform-links.css',
  'polish.css',
]
  .map((f) => readFileSync(new URL(`../src/styles/${f}`, import.meta.url), 'utf8'))
  .join('\n');

test('permission gates reuse the resource-locator view/config permission points', () => {
  assert.match(page, /'infra:resource-locator:view'/);
  assert.match(page, /'infra:resource-locator:config'/);
  assert.match(page, /hasPermission\(VIEW_PERMISSION\)/);
  assert.match(page, /PermissionButton/);
  // 无 view 权限的诚实 403 态（starter console hasPermission 恒 true，服务端裁决兜底）
  assert.match(page, /无平台链接查看权限/);
});

test('copy goes through the dedicated copy endpoint so audit records reveal and copy separately', () => {
  // 复制纪律：拿 copy 端点的响应写剪贴板，绝不复用 reveal 结果
  // （对齐连接域 /secret/copy 先例，显示与复制各写一条审计）。
  // 2026-08-31 起写入走 copyWithManualFallback：剪贴板被浏览器拒绝时弹手动复制
  // 抽屉（全选待 Ctrl+C），不再把「复制失败」混进 API 错误文案。
  const copyHandler = page.slice(page.indexOf('handleCopySecret'));
  assert.match(copyHandler, /copyPlatformLinkSecret\(link\.id\)/);
  assert.match(copyHandler, /copyWithManualFallback\(secret\.value, '密码'\)/);
});

test('reveal follows the TTL discipline: mask, countdown, auto-hide and manual hide', () => {
  assert.match(card, /MASKED_SECRET/);
  assert.match(card, /remainingSeconds\(/);
  assert.match(card, /isSecretExpired\(/);
  assert.match(card, /立即隐藏/);
  assert.match(card, /秒后自动隐藏/);
});

test('three states are self-explanatory: skeleton, empty with next step, error with retry', () => {
  assert.match(page, /Skeleton/);
  assert.match(page, /还没有平台链接/);
  assert.match(page, /新增第一条/);
  assert.match(page, /平台链接加载失败/);
  assert.match(page, /重试/);
});

test('page root manages its own scroll inside the fixed-height shell body', () => {
  // 壳 body 定高 overflow:hidden（theme.css），页面根必须自管滚动，否则列表超一屏被永久裁剪。
  // 切片锚定 .platform-links-page 规则块，避免被其他规则的 overflow 兜底匹配。
  const blockStart = css.indexOf('.platform-links-page');
  const block = css.slice(blockStart, css.indexOf('}', blockStart));
  assert.match(block, /height:\s*100%/);
  assert.match(block, /overflow-y:\s*auto/);
});

test('session expiry follows the D1 invariant: guards plus guidance instead of doomed retry', () => {
  assert.match(page, /sessionExpired/);
  // 会话失效时「重试」必败（token 已清），加载失败态换门户引导文案，动作入口前置拦截
  assert.match(page, /门户会话已失效，请回到门户重新进入本控制台/);
});

test('external links open in a new window with noopener,noreferrer', () => {
  assert.match(card, /window\.open\(link\.url, '_blank', 'noopener,noreferrer'\)/);
});

test('search placeholder declares account as a searchable field', () => {
  assert.match(page, /搜索平台 \/ 名称 \/ 环境 \/ 地址 \/ 账号/);
});

test('card footer shows the updater together with the formatted update time', () => {
  assert.match(card, /formatPlatformLinkUpdatedAt/);
  assert.match(card, /最近由 \$\{link\.updatedBy\} 更新/);
});

test('uat entries get their own tag color instead of sharing the test color', () => {
  assert.match(card, /uat: 'gold'/);
});

test('shell registers the platform links route as the third nav tab', () => {
  assert.match(shell, /PlatformLinksPage/);
  assert.match(shell, /'#\/platform-links'/);
  assert.match(shell, /平台链接/);
  assert.match(shell, /连接中心/);
  assert.match(shell, /资源中心/);
  // 第三 tab 顺序钉死：锚定 NAV_ITEMS 字面量区段切片（import 区与 ROUTES 区有同名文本干扰）
  const navItems = shell.slice(shell.indexOf('NAV_ITEMS'));
  assert.ok(navItems.indexOf('连接中心') < navItems.indexOf('资源中心'));
  assert.ok(navItems.indexOf('资源中心') < navItems.indexOf('平台链接'));
});

test('shell localizes antd components to zh-CN (1.0.10)', () => {
  // 大厂化基线：ConfigProvider locale=zhCN——分页「20 / page」等英文直出消灭在源头
  assert.match(shell, /import zhCN from 'antd\/locale\/zh_CN'/);
  assert.match(shell, /locale=\{zhCN\}/);
});

test('platform link cards clamp long url and remark to keep grid rows even (1.0.10)', () => {
  // 长 URL 单行 + 备注两行 clamp（均带 tooltip 给全）——长文案卡不再撑高整行
  assert.match(card, /platform-link-url" ellipsis=\{\{ tooltip: link\.url \}\}/);
  assert.match(card, /ellipsis=\{\{ rows: 2, tooltip: link\.remark \}\}/);
});

test('Plan2-D3 平台链接对齐：共享卡片 primitive、令牌化、并入命令面板', () => {
  // 卡片改用共享 primitive（头/体/脚结构与字阶单点约束）；Phase C 下沉到 PlatformLinkCard
  assert.match(card, /import { InfoCard } from '..\/..\/components\/InfoCard';/);
  assert.match(card, /<InfoCard/);
  assert.match(card, /footer=\{footerNode\}/);
  assert.doesNotMatch(card, /<Card key=\{link\.id\}/);
  // 平台链接页是薄壳：卡片渲染不在页面内联
  assert.match(page, /<PlatformLinkCard/);
  assert.doesNotMatch(page, /footer=\{footerNode\}/);
  // 统一令牌：平台链接样式零硬编码色（DDL 高亮走 code-type/code-string 语义令牌）
  const platformCss = readFileSync(
    new URL('../src/styles/platform-links.css', import.meta.url),
    'utf8',
  );
  assert.doesNotMatch(platformCss, /#[0-9a-fA-F]{6}/, 'platform-links.css 出现硬编码色，请走语义令牌');
  assert.match(platformCss, /var\(--qh-code-type/);
  assert.match(platformCss, /var\(--qh-code-string/);
  // 并入命令面板：面板项点击跳平台链接页（shim 路由已登记）
  const shim = readFileSync(
    new URL('../src/shell/reactRouterShim.ts', import.meta.url),
    'utf8',
  );
  assert.match(shim, /'\/infrastructure\/platform-links': '#\/platform-links'/);
});
