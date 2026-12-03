// platformLinksTests：域合并测试文件。成员为原测试文件整块收录（裸块作用域隔离，
// 顶层 const/function 互不可见——与单文件时代语义一致）。合并由脚本生成，
// 改动请改到成员块内并保持「原 X」标记可追溯。
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import type { InfrastructurePlatformLinkVO } from '../src/api/infrastructure.ts';
import { buildPlatformLinkSavePayload, filterPlatformLinks, formatPlatformLinkUpdatedAt, groupPlatformLinks, platformLinkEnvironmentTone, platformLinkErrorText } from '../src/pages/platformLinksView.ts';
import { stripComments } from './helpers/sourceText.ts';

// ── 原 platformLinkTests.test.ts ────────────────────────────
{
// **platformLinkTests 合集**（2026-11-16 合并）
//
// 由 3 个「无文档/脚本引用」的独立测试文件合并：
//   - platformLinksApiContract.test.ts
//   - platformLinksEditModal.test.ts
//   - platformLinksPageContract.test.ts
//
// 合并方式：import 按模块求并集后置顶 + 每个原文件正文包进块作用域。
// **断言与原实现一条未改**——只是搬到同一模块里执行。

// ── 原 platformLinksApiContract.test.ts ──────────────────
{
const api = stripComments(readFileSync(
  new URL('../src/api/infrastructure.ts', import.meta.url),
  'utf8',
));
const view = stripComments(readFileSync(
  new URL('../src/pages/platformLinksView.ts', import.meta.url),
  'utf8',
));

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
const modal = stripComments(readFileSync(
  new URL('../src/pages/PlatformLinkEditModal.tsx', import.meta.url),
  'utf8',
));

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
  // 8 字段全高可滚；2026-11-20 起宽度可拖拽记忆（useResizableDrawer），
  // 无记忆时回默认 min(640px,100vw)——窄视口钳制由回退串与 hook 的视口平衡钳制承担。
  assert.match(modal, /<Drawer/);
  assert.doesNotMatch(modal, /<Modal[\s>]/);
  assert.match(modal, /DrawerFooter/);
  assert.match(modal, /width=\{drawerWidth \?\? 'min\(640px, 100vw\)'\}/);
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

const page = stripComments(readFileSync(
  new URL('../src/pages/PlatformLinksPage.tsx', import.meta.url),
  'utf8',
));
// Phase C 拆分试点：卡片/凭据/倒计时渲染下沉到 features/platform-links/PlatformLinkCard，
// 卡片级断言改读该文件（断言强度不变，不因搬家而放宽）。
const card = stripComments(readFileSync(
  new URL('../src/features/platform-links/PlatformLinkCard.tsx', import.meta.url),
  'utf8',
));
const shell = stripComments(readFileSync(
  new URL('../src/ConsoleApp.tsx', import.meta.url),
  'utf8',
));
// A2 起 infrastructure.css 按域拆至 src/styles/，契约检索按级联序拼接全部切片。
const css = [
  'connections.css',
  'detail-drawer.css',
  'resource-locator.css',
  'shell.css',
  'platform-links.css',
  'polish.css',
]
  .map((f) => stripComments(readFileSync(new URL(`../src/styles/${f}`, import.meta.url), 'utf8')))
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
  // 2026-12-02 复制回执单源 + 口令纪律：copyWithToast 且 preview:false（密文不入 toast）。
  assert.match(copyHandler, /copyWithToast\(secret\.value, '密码', \{ preview: false \}\)/);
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

test('readout band collapses and groups render in batches (2026-11-19 质量对齐三件套)', () => {
  // 读数带收起：与连接页/服务配置页同一个 hook、自己的偏好键（各页独立记忆）。
  // 收起时数字格必须不渲染（不是视觉隐藏）——「收起」要真的让出高度。
  assert.match(page, /useChromeCollapse\('infra\.platform-links\.overviewCollapsed\.v1'\)/);
  // 波15 W-B4 随迁：收起钮统一裸 antd text Button 后 aria-expanded 取 boolean 写法
  assert.match(page, /aria-expanded=\{!overviewCollapsed\}/);
  assert.match(page, /overviewCollapsed \? null : \(/);
  // 分组分批：每组默认 12 条，「显示更多」按批补齐；分组超过 4 个时每组给折叠头（默认展开）。
  assert.match(page, /const GROUP_BATCH_SIZE = 12;/);
  assert.match(page, /const GROUP_FOLD_THRESHOLD = 4;/);
  assert.match(page, /group\.items\.slice\(0, limitOfGroup\(group\.group\)\)/);
  assert.match(page, /显示更多（还有 /);
  assert.match(page, /aria-expanded=\{!folded\}/);
});

test('group fold state persists via localStorage (2026-11-22 布局残余清零)', () => {
  // 折叠态此前是会话态 useState——刷新即回全展开，「收起长组」的偏好每次重按。
  // 键与读数带/列宽同一 infra.platform-links.* 命名域（prefsAllowlist 已登记）；
  // 默认空集=全展开（不破坏现有直达习惯）；组名是稳定标识，跨筛选仍有效。
  assert.match(page, /'infra\.platform-links\.foldedGroups\.v1'/);
  // 懒初始化解析：JSON 数组 → Set（非字符串条目剔除；解析失败/隐私模式静默回空集）
  assert.match(page, /JSON\.parse\(window\.localStorage\.getItem\(FOLDED_GROUPS_KEY\) \|\| 'null'\)/);
  assert.match(page, /parsed\.filter\(\(name\): name is string => typeof name === 'string'\)/);
  // 变更写回：toggleGroupFold 的 Set 增删经 effect 落盘（数组载荷）
  assert.match(page, /localStorage\.setItem\(FOLDED_GROUPS_KEY, JSON\.stringify\(\[\.\.\.foldedGroups\]\)\)/);
});

test('session expiry follows the D1 invariant: guards plus guidance instead of doomed retry', () => {
  assert.match(page, /sessionExpired/);
  // 会话失效时「重试」必败（token 已清），加载失败态换门户引导文案，动作入口前置拦截
  assert.match(page, /门户会话已失效，请回到门户重新进入本控制台/);
});

test('external links open in a new window with noopener,noreferrer', () => {
  assert.match(card, /window\.open\(link\.url, '_blank', 'noopener,noreferrer'\)/);
});

test('R188 板块打通：卡片第三口「看该环境的资源」——crossModuleNav 单一出口 + 环境缺省不渲染', () => {
  // 出口必须走 crossModuleNav.goResourceLocatorFromPlatformLinks（env 归一/双轨/from 在那里）
  assert.match(card, /goResourceLocatorFromPlatformLinks\(link\.environment, navigateInConsole\)/, '看资源的出口必须走 crossModuleNav 单一出口');
  assert.match(card, /goConnectionsFromPlatformLinks\(link\.environment, navigateInConsole\)/, '看连接的出口不得被本刀碰丢');
  // 跨板块次级动作被 link.environment 守卫（没有环境就没有谓词），同为 type="link" 次级形态
  const envGated = card.match(/link\.environment \? \([\s\S]{0,600}?goResourceLocatorFromPlatformLinks[\s\S]{0,200}?\) : null/);
  assert.ok(envGated, '看资源出口必须被 link.environment 守卫');
});

test('R188 入线成环：PlatformLinksPage 消费 ?env=（懒初始化 + usePageUrlParamSync + 回写 + 可解除胶囊）', () => {
  // 挂载懒初始化读 env（与 ?q= 同款接线）
  assert.match(page, /get\('env'\) \|\| ''\)\.trim\(\)/);
  // KeepAlive 二次进入重读：认领键集含 env
  assert.match(page, /keys: \['q', 'env'\]/);
  // env 回写 URL（刷新/分享不丢；清筛选后参数抹掉）
  assert.match(page, /params\.delete\('env'\)/);
  // env 过滤是大小写不敏感全等（跳转方带登记原值，全等必命中；词形不匹配不筛而非空筛）
  assert.match(page, /toLowerCase\(\) === envFilter\.toLowerCase\(\)/);
  // 可见可解除：胶囊 closable 关闭即清
  assert.match(page, /<Tag closable onClose=\{\(\) => setEnvFilter\(''\)\}/);
  // 空态诚实：env 筛空时不说「没有匹配「」」
  assert.match(page, /keyword\.trim\(\) \|\| envFilter/);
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
  // W20（2026-11-20 环境徽标口径统一，裁决「以 connections 页现值为准」）：TS 侧
  // 四档类名映射保留（筛选/统计口径不变），**色值不变量改为「同环境同色」**——
  // CSS 色表对齐 polish.css 的 .infra-env-tag 家族（见下方断言），不再要求
  // test/uat 互不同色；「独立色调」由类名可分辨 + 色值同径共同承担。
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
  // W20 色表统一断言：production=琥珀对（同 .infra-env-tag--production）；
  // test/uat/neutral=中性对（同 .infra-env-tag--test——connections 的测试白名单
  // dev/qa/uat 整族同色），且不得再引用品牌色当环境身份色（UAT 绿 vs 灰的历史分叉）。
  const prodRule = /\.platform-link-env--production\.ant-tag\s*\{([^}]*)\}/.exec(css);
  assert.ok(prodRule, 'platform-links.css 里找不到 .platform-link-env--production 规则');
  assert.match(prodRule[1], /color:\s*var\(--qh-warning\)/, 'production 档字色未对齐 connections 琥珀对');
  assert.match(prodRule[1], /background:\s*var\(--qh-warning-bg\)/, 'production 档底色未对齐 connections 琥珀对');
  for (const tone of ['test', 'uat', 'neutral']) {
    const rule = new RegExp(`\\.platform-link-env--${tone}\\.ant-tag\\s*\\{([^}]*)\\}`).exec(css);
    assert.ok(rule, `platform-links.css 里找不到 .platform-link-env--${tone} 规则`);
    assert.match(rule[1], /color:\s*var\(--qh-text-secondary\)/, `${tone} 档字色未对齐 connections 中性对`);
    assert.match(rule[1], /background:\s*var\(--qh-muted-bg\)/, `${tone} 档底色未对齐 connections 中性对`);
    assert.doesNotMatch(
      rule[1],
      /--qh-primary/,
      `${tone} 档不得再引用品牌色当环境身份色——同环境必须同色（W20 统一裁决）`,
    );
  }
});

test('W20 行卡化：斑马退役，条目行改 muted 底 + lg 圆角 + 8px 卡距', () => {
  // 斥候G 双证审计 TOP5-5（配方照抄 mcp-tools.css 的 .mcp-key-card）：偶数行斑马
  // 撤除，行改卡——分隔信号从「色带」换成「留白 + 卡片底」。零投影纪律不变（F2）。
  assert.doesNotMatch(
    css,
    /\.platform-links-grid > \.platform-link-card:nth-child\(even\)/,
    '斑马底已随行卡化退役——卡片语言下偶数行色带是异物，不得回潮',
  );
  const cardRule = /\.platform-link-card\s*\{([^}]*)\}/.exec(css);
  assert.ok(cardRule, '找不到 .platform-link-card 规则');
  assert.match(cardRule[1], /background:\s*var\(--qh-muted-bg\)/, '行卡底应为 muted 底（mcp-key-card 同款）');
  assert.match(cardRule[1], /border-radius:\s*var\(--infra-radius-lg\)/, '行卡圆角应为 lg 档令牌');
  assert.match(cardRule[1], /box-shadow:\s*none/, '零投影纪律不得破（F2）');
  const gridRule = /\.platform-links-grid\s*\{([^}]*)\}/.exec(css);
  assert.ok(gridRule, '找不到 .platform-links-grid 规则');
  assert.match(gridRule[1], /gap:\s*8px/, '卡间距应为 8px（mcp-key-list 同款）');
  const urlRule = /\.platform-link-url\s*\{([^}]*)\}/.exec(css);
  assert.ok(urlRule, '找不到 .platform-link-url 规则');
  // W20 code-chip 套用之一：地址是等宽坐标，列密集处统一 chip 底（原语在 polish.css）
  assert.match(urlRule[1], /background:\s*var\(--qh-bg-code\)/, '链接地址未套 code-chip 底');
  assert.match(urlRule[1], /border-radius:\s*var\(--infra-radius-md\)/, '链接地址 chip 圆角应为 md 档');
  // 密码脱敏浅底：antd code 默认深灰底降为 bg-code（与 chip 同语言）
  const secretCode = /\.platform-link-field \.ant-typography code\s*\{([^}]*)\}/.exec(css);
  assert.ok(secretCode, '找不到 .platform-link-field .ant-typography code 规则');
  assert.match(secretCode[1], /background:\s*var\(--qh-bg-code\)/, '密码/账号 code 块应为 bg-code 浅底');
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
  // 长 URL 单行 + 备注单行 clamp（均带 tooltip 给全）——长文案卡不再撑高整行。
  // 2026-11-23 v3.3：备注 rows:2 → 单行——rows:2 让备注长度直接决定卡高（同页实测
  // 82/122/148/156/188 五档参差），单行 + tooltip 才能让卡片高度只随信息轨数量变化。
  assert.match(card, /platform-link-url" ellipsis=\{\{ tooltip: link\.url \}\}/);
  assert.match(card, /className="platform-link-remark-text"[\s\S]{0,80}ellipsis=\{\{ tooltip: link\.remark \}\}/,
    '备注必须单行 ellipsis + tooltip（rows:2 会按文案长度撑高卡片）');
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
  const platformCss = stripComments(readFileSync(
    new URL('../src/styles/platform-links.css', import.meta.url),
    'utf8',
  ));
  assert.doesNotMatch(platformCss, /#[0-9a-fA-F]{6}/, 'platform-links.css 出现硬编码色，请走语义令牌');
  assert.match(platformCss, /var\(--qh-code-type/);
  assert.match(platformCss, /var\(--qh-code-string/);
  // 并入命令面板：面板项点击跳平台链接页（shim 路由已登记）
  const shim = stripComments(readFileSync(
    new URL('../src/shell/reactRouterShim.ts', import.meta.url),
    'utf8',
  ));
  assert.match(shim, /'\/infrastructure\/platform-links': '#\/platform-links'/);
});
}
}

// ── 原 platformLinksView.test.ts ────────────────────────────
{
function link(overrides: Partial<InfrastructurePlatformLinkVO> = {}): InfrastructurePlatformLinkVO {
  return {
    id: 1,
    platformGroup: 'hermes',
    linkName: 'Hermes 大盘-QA',
    environment: 'qa',
    url: 'https://hermes-qa.example.com',
    account: 'hermes_qa_ro',
    hasSecret: true,
    remark: null,
    sortNo: 0,
    updatedBy: 'deng_test',
    updatedAt: '2026-08-11T02:00:00Z',
    ...overrides,
  };
}

test('groupPlatformLinks sorts groups lexicographically and items by sortNo then id', () => {
  const groups = groupPlatformLinks([
    link({ id: 3, platformGroup: 'sonar', linkName: 'SonarQube' }),
    link({ id: 2, platformGroup: 'hermes', linkName: 'B', sortNo: 1 }),
    link({ id: 1, platformGroup: 'hermes', linkName: 'A', sortNo: 0 }),
    link({ id: 4, platformGroup: 'hermes', linkName: 'C', sortNo: 0 }),
  ]);
  assert.deepEqual(groups.map((group) => group.group), ['hermes', 'sonar']);
  assert.deepEqual(groups[0].items.map((item) => item.id), [1, 4, 2]);
});

test('filterPlatformLinks matches group/name/environment/url case-insensitively', () => {
  const items = [
    link({ id: 1, platformGroup: 'hermes', linkName: 'Hermes 大盘-QA', environment: 'qa' }),
    link({
      // account 显式置 null：本测试只钉 group/name/environment/url 四字段语义，
      // 默认值 hermes_qa_ro 含 hermes/qa 会随账号字段纳入搜索而干扰断言
      id: 2, platformGroup: 'loki', linkName: 'Loki 日志', environment: '',
      url: 'https://loki.example.com', account: null,
    }),
  ];
  assert.deepEqual(filterPlatformLinks(items, '  HERMES ').map((item) => item.id), [1]);
  assert.deepEqual(filterPlatformLinks(items, '日志').map((item) => item.id), [2]);
  assert.deepEqual(filterPlatformLinks(items, 'qa').map((item) => item.id), [1]);
  assert.deepEqual(filterPlatformLinks(items, 'loki.example').map((item) => item.id), [2]);
  assert.equal(filterPlatformLinks(items, '').length, 2);
  assert.equal(filterPlatformLinks(items, '不存在的平台').length, 0);
});

test('filterPlatformLinks matches account case-insensitively and tolerates null account', () => {
  const items = [
    link({ id: 1, account: 'hermes_qa_ro' }),
    link({
      id: 2, platformGroup: 'loki', linkName: 'Loki 日志', environment: '',
      url: 'https://loki.example.com', account: 'loki_viewer',
    }),
    link({
      id: 3, platformGroup: 'skywalking', linkName: 'SkyWalking', environment: '',
      url: 'https://sky.example.com', account: null,
    }),
  ];
  assert.deepEqual(filterPlatformLinks(items, 'HERMES_QA_RO').map((item) => item.id), [1]);
  assert.deepEqual(filterPlatformLinks(items, 'loki_view').map((item) => item.id), [2]);
  // null account 不炸且不误命中
  assert.deepEqual(filterPlatformLinks(items, 'sky').map((item) => item.id), [3]);
});

test('platformLinkEnvironmentTone aligns with the production environment convention', () => {
  assert.equal(platformLinkEnvironmentTone('prd'), 'production');
  assert.equal(platformLinkEnvironmentTone('PROD'), 'production');
  assert.equal(platformLinkEnvironmentTone('qa'), 'test');
  assert.equal(platformLinkEnvironmentTone('uat'), 'uat');
  assert.equal(platformLinkEnvironmentTone('UAT'), 'uat');
  assert.equal(platformLinkEnvironmentTone(''), 'neutral');
  assert.equal(platformLinkEnvironmentTone('staging'), 'neutral');
});

test('buildPlatformLinkSavePayload encodes the password tri-state honestly', () => {
  const base = {
    platformGroup: ' hermes ',
    linkName: ' Hermes 大盘-QA ',
    environment: ' qa ',
    url: ' https://hermes-qa.example.com ',
    account: '  ',
    remark: '',
    sortNo: undefined,
  };
  // 留空（缺省）= 不改动/不设置：password 为 null；account/remark 空白归一为 null
  assert.deepEqual(buildPlatformLinkSavePayload(base), {
    platformGroup: 'hermes',
    linkName: 'Hermes 大盘-QA',
    environment: 'qa',
    url: 'https://hermes-qa.example.com',
    account: null,
    remark: null,
    sortNo: 0,
    password: null,
  });
  // clearSecret=true = 显式清除：password 为空串（即使同时填了新密码，清除优先）
  assert.equal(
    buildPlatformLinkSavePayload({ ...base, clearSecret: true, password: 'ignored' }).password,
    '',
  );
  // 非空 = 重设：原样透传（密码不去首尾空白，trim 只用于判空）
  assert.equal(
    buildPlatformLinkSavePayload({ ...base, password: 'Xk9# mQ' }).password,
    'Xk9# mQ',
  );
});

test('platformLinkErrorText prefers the code text table over the fallback', () => {
  assert.equal(
    platformLinkErrorText('PLATFORM_LINK_NO_SECRET', 'some fallback'),
    '该条目未登记密码',
  );
  assert.equal(
    platformLinkErrorText('PLATFORM_LINK_INVALID_URL', '后端安全归因文案'),
    '链接地址仅支持 http/https，请检查后重试',
  );
});

test('platformLinkErrorText passes through bounded Chinese fallback only', () => {
  const withinLimit = '操'.repeat(60); // 精确 60 字，边界内透传
  assert.equal(platformLinkErrorText('xx', withinLimit), withinLimit);
  const beyondLimit = '操'.repeat(61); // 精确 61 字，超界不透传
  assert.equal(
    platformLinkErrorText('xx', beyondLimit),
    '操作未能完成，请检查网络后重试',
  );
  // 纯英文 fallback 不透传（axios 网络层原文纪律）
  assert.equal(
    platformLinkErrorText('xx', 'some english fallback'),
    '操作未能完成，请检查网络后重试',
  );
});

test('platformLinkErrorText attributes unknown codes with the domain code shape', () => {
  assert.equal(
    platformLinkErrorText('SOME_UNKNOWN_CODE', undefined),
    '操作未能完成（未知状态：SOME_UNKNOWN_CODE）',
  );
  // 口径对齐 apiError.ts DOMAIN_CODE_PATTERN：字母开头、总长 2-64，
  // 2 字符字母码可归因（旧口径 {3,64} 会漏掉）
  assert.equal(
    platformLinkErrorText('AB', undefined),
    '操作未能完成（未知状态：AB）',
  );
  // 数字开头不合法，不归因，落通用兜底
  assert.equal(
    platformLinkErrorText('1AB', undefined),
    '操作未能完成，请检查网络后重试',
  );
});

test('platformLinkErrorText falls back to the generic hint when nothing matches', () => {
  assert.equal(
    platformLinkErrorText('', ''),
    '操作未能完成，请检查网络后重试',
  );
  assert.equal(
    platformLinkErrorText('  ', undefined),
    '操作未能完成，请检查网络后重试',
  );
});

test('platformLinkErrorText pins the domain-code regex upper bound at 64 chars', () => {
  // 钉死正则 {1,63} 上界：64 字符总长可归因、65 不可
  assert.equal(
    platformLinkErrorText('A'.repeat(64), undefined),
    `操作未能完成（未知状态：${'A'.repeat(64)}）`,
  );
  assert.equal(
    platformLinkErrorText('A'.repeat(65), undefined),
    '操作未能完成，请检查网络后重试',
  );
});

const pad2 = (n: number) => String(n).padStart(2, '0');
const localMdHm = (iso: string) => {
  const d = new Date(iso);
  return `${pad2(d.getMonth() + 1)}-${pad2(d.getDate())} ${pad2(d.getHours())}:${pad2(d.getMinutes())}`;
};

test('formatPlatformLinkUpdatedAt renders same-year timestamps without the year', () => {
  const iso = '2026-08-11T02:00:00Z';
  // 期望值用同一 Date 的本地分量推导，断言与运行环境时区无关
  assert.equal(formatPlatformLinkUpdatedAt(iso, new Date(2026, 0, 1)), localMdHm(iso));
});

test('formatPlatformLinkUpdatedAt keeps the year for cross-year timestamps', () => {
  const iso = '2025-06-30T16:00:00Z';
  const expected = `${new Date(iso).getFullYear()}-${localMdHm(iso)}`;
  assert.equal(formatPlatformLinkUpdatedAt(iso, new Date(2026, 0, 1)), expected);
});

test('formatPlatformLinkUpdatedAt returns empty string for null/blank/invalid input', () => {
  assert.equal(formatPlatformLinkUpdatedAt(null), '');
  assert.equal(formatPlatformLinkUpdatedAt(''), '');
  assert.equal(formatPlatformLinkUpdatedAt('not-a-date'), '');
});

test('groupPlatformLinks returns an empty array for empty input', () => {
  assert.deepEqual(groupPlatformLinks([]), []);
});
}

// ── R44：相对时间主显 + title 绝对全值（2026-11-19） ──────────────
{
  const view = readFileSync(new URL('../src/pages/platformLinksView.ts', import.meta.url), 'utf8');
  test('R44 相对时间委托共享实现（档位与回退在 utils/datetime 单处定义）', () => {
    // 2026-11-26：三档相对时间此前在本文件手写一套；现委托 utils/datetime 的
    // formatRelativeFromEpoch（与配置历史/连接/资源同一份判据）。契约改钉「委托」，
    // 档位本身由 utils 的单测覆盖（datetime 纯函数可直测）。
    assert.match(view, /from '\.\.\/utils\/datetime\.ts'/, '未引入共享时间格式化');
    assert.match(view, /formatRelativeFromEpoch\(time\.getTime\(\), now\.getTime\(\)\)/, '相对时间未委托共享实现');
    assert.match(view, /formatShortDateTime\(updatedAt, now\)/, '绝对/短日期未委托共享实现');
  });
  test('R44 卡片主显相对、title 悬停绝对', () => {
    const card = readFileSync(new URL('../src/features/platform-links/PlatformLinkCard.tsx', import.meta.url), 'utf8');
    assert.match(card, /const updatedAtText = relativePlatformLinkUpdatedAt\(link\.updatedAt\)/, '主显未走相对时间');
    assert.match(card, /绝对时间：\$\{updatedAtTitle/, 'title 未挂绝对全值');
  });
}

// ── 2026-11-20 平台链接→连接中心（卡片次级动作「看该环境的连接」） ──
{
  const card = stripComments(readFileSync(
    new URL('../src/features/platform-links/PlatformLinkCard.tsx', import.meta.url),
    'utf8',
  ));
  test('卡片次级动作「看该环境的连接」：有环境才渲染，出口走 crossModuleNav 双轨 helper', () => {
    // 卡片此前唯一跳转是 window.open 外链；「这个环境还有哪些连接」的动线出口在
    // crossModuleNav.goConnectionsFromPlatformLinks（URL/双轨契约由 crossModuleNav.test.ts 钉）。
    // 这里只锁卡片侧接线：入口以 link.environment 存在为前提（无环境没有谓词），
    // navigate 用 shim 的导航闭包（与 connectionColumnRenderers 同款模块级工厂）。
    assert.match(card, /goConnectionsFromPlatformLinks\(link\.environment, navigateInConsole\)/, '次级动作没有接 goConnectionsFromPlatformLinks');
    assert.match(card, /link\.environment \? \(/, '入口不以 link.environment 存在为前提');
    assert.match(card, /const navigateInConsole = navigateConsoleRoute\(\);/, '缺 shim 导航闭包');
    assert.match(card, /看该环境的连接/);
  });

  /*
   * 空态行动钮（2026-11-22 波14 W-A6·任务6）：筛后空态此前只有一句「换个条件试试」
   * ——六板块空态最弱（无出口无指路）。两件：清筛选钮（词+环境一键清，URL 参数由
   * 回写 effect 同步抹掉）；env 深链来路的对称指路（回连接中心看同环境连接——
   * 复用卡片次级动作同一 helper，不另拼 URL）。
   */
  test('筛后空态行动钮：清筛选（词+环境）+ env 来路对称指路（goConnectionsFromPlatformLinks 同链）', () => {
    // 空态本体（有数据但筛完为空的分支）必须落在 EmptyState（行动钮位 children）。
    // 本段自读页面源码（与 R44 段同风格）：本块没有上方的 page 快照变量。
    const pageSrc = stripComments(readFileSync(
      new URL('../src/pages/PlatformLinksPage.tsx', import.meta.url),
      'utf8',
    ));
    const emptyAt = pageSrc.indexOf('没有匹配');
    assert.ok(emptyAt > 0, '缺筛后空态');
    const slice = pageSrc.slice(emptyAt - 400, emptyAt + 1600);
    assert.match(slice, /<EmptyState/, '筛后空态必须走 EmptyState（hint/children 行动钮位）');
    assert.match(slice, /setKeyword\(''\); setEnvFilter\(''\);/, '清筛选钮必须词+环境一键清（URL 参数随回写 effect 抹掉）');
    // 指路钮只在 envFilter 在场时渲染（纯关键词筛空时连接中心无对应上下文）
    assert.match(slice, /\{envFilter \? \(/, '环境指路钮必须以 envFilter 在场为前提');
    // helper 接线在组件体（不在空态渲染窗口内），对全文断言
    assert.match(pageSrc, /goConnectionsFromPlatformLinks\(envFilter, navigateConsoleRoute\)/, '指路必须复用卡片次级动作同一 helper（单源出口，不另拼 URL）');
    assert.match(slice, /去连接中心看「\{envFilter\}」环境/, '指路钮文案必须带具体环境');
    // 空态 hint 有指路文案（不是干巴巴一句「没有」）
    assert.match(slice, /hint=\{envFilter/, '空态必须带 hint 指路段（env 在场时给上下文指路）');
  });
}
