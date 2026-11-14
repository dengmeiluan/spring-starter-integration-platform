// **platformLinkTests 合集**（2026-11-16 合并）
//
// 由 3 个「无文档/脚本引用」的独立测试文件合并：
//   - platformLinksApiContract.test.ts
//   - platformLinksEditModal.test.ts
//   - platformLinksPageContract.test.ts
//
// 合并方式：import 按模块求并集后置顶 + 每个原文件正文包进块作用域。
// **断言与原实现一条未改**——只是搬到同一模块里执行。
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

// ── 原 platformLinksApiContract.test.ts ──────────────────
{
const api = readFileSync(
  new URL('../src/api/infrastructure.ts', import.meta.url),
  'utf8',
);
const view = readFileSync(
  new URL('../src/pages/platformLinksView.ts', import.meta.url),
  'utf8',
);

test('platform link api wraps the six backend endpoints with suppressed global errors', () => {
  assert.match(api, /export function listPlatformLinks\(\)/);
  assert.match(api, /export function createPlatformLink\(/);
  assert.match(api, /export function updatePlatformLink\(/);
  assert.match(api, /export function deletePlatformLink\(/);
  assert.match(api, /export function revealPlatformLinkSecret\(/);
  assert.match(api, /export function copyPlatformLinkSecret\(/);
  assert.match(api, /\/infrastructure\/platform-links/);
  // URL 断言锚定到函数体切片：防止与 connections 域同名字符串兜底匹配（元验证盲区）
  const revealSection = api.slice(
    api.indexOf('export function revealPlatformLinkSecret'),
    api.indexOf('export function copyPlatformLinkSecret'),
  );
  const copySection = api.slice(api.indexOf('export function copyPlatformLinkSecret'));
  assert.match(revealSection, /\/secret\/reveal/);
  assert.match(copySection, /\/secret\/copy/);
  assert.equal(copySection.includes('/secret/reveal'), false, 'copy 端点不得指向 reveal');
  // 六个函数全部 suppressGlobalError：页面自渲染归因错误态，不打全局提示
  const section = api.slice(api.indexOf('InfrastructurePlatformLinkVO'));
  const suppressed = section.match(/suppressGlobalError:\s*true/g) || [];
  assert.ok(suppressed.length >= 6, `期望 >=6 处 suppressGlobalError，实际 ${suppressed.length}`);
});

test('list VO structurally has no secret field (防泄漏契约)', () => {
  const start = api.indexOf('export interface InfrastructurePlatformLinkVO');
  const end = api.indexOf('export interface InfrastructurePlatformLinkSavePayload');
  assert.ok(start >= 0 && end > start, '两个 interface 都应存在且 VO 在前');
  const contract = api.slice(start, end).toLowerCase();
  assert.equal(contract.includes('secretcipher'), false, 'VO 不得含 secretCipher 字段');
  assert.equal(contract.includes('password'), false, 'VO 不得含 password 字段');
  assert.match(api, /interface InfrastructurePlatformLinkVO[\s\S]*hasSecret: boolean/);
});

test('error text mapping covers every user-reachable platform link code', () => {
  assert.match(view, /PLATFORM_LINK_NOT_FOUND/);
  assert.match(view, /PLATFORM_LINK_NO_SECRET/);
  assert.match(view, /PLATFORM_LINK_SECRET_NOT_CONFIGURED/);
  assert.match(view, /PLATFORM_LINK_INVALID_URL/);
  assert.match(view, /INVALID_REQUEST/);
  assert.match(view, /infrastructure\.platform-link\.secret-key/);
  assert.match(view, /export function platformLinkErrorText/);
});
}

// ── 原 platformLinksEditModal.test.ts ────────────────────
{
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
}

// ── 原 platformLinksPageContract.test.ts ─────────────────
{
// 静态文本锁只能杀灭「删除/替换字符串」类突变，杀不死逻辑反转类突变；
// 行为正确性由评审与 e2e 取证兜底。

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
  // 这条测试**要保证的是「UAT 有独立的色调」**，不是「必须叫 gold」。
  // 2026-11-14 v3：实现从 antd 预设色名（volcano/geekblue/gold）改成自研 CSS 类
  // （实测全站扫描发现 UAT 用 antd 默认暖黄 rgb(255,251,230)，在一屏墨绿里是外来色）。
  // 所以这里改为**断言四个环境各有独立色调且互不相同**——这才是真正的不变量。
  const toneBlock = /const ENV_TONE_CLASS[\s\S]*?\};/.exec(card);
  assert.ok(toneBlock, 'PlatformLinkCard 里找不到 ENV_TONE_CLASS 映射');
  const tones = [...toneBlock[0].matchAll(/:\s*'([\w-]+)'/g)].map((m) => m[1]);
  assert.equal(tones.length, 4, '四个环境色调（production/test/uat/neutral）必须都有映射');
  assert.equal(new Set(tones).size, 4, `四个环境的色调必须互不相同，实际：${tones.join(', ')}`);
  // 且不得回到 antd 预设色名（那些走 antd 调色板，与自研色板无关）
  for (const antdName of ['gold', 'volcano', 'geekblue', 'magenta', 'cyan']) {
    assert.ok(
      !tones.includes(antdName),
      `环境色调不得使用 antd 预设色名 ${antdName}——那会引入与自研色板无关的色值`,
    );
  }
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
}
