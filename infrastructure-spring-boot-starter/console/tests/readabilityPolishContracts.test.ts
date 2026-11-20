// 展示可读性批次（2026-11-20）：建议项看全 / 面板类型分类色 / 编辑抽屉拖宽 / 掩码 mono。
// 四件事同一主题——「信息被截断或无身份色时用户扫不全」，契约集中一处。
// 源码断言只能杀「删除/替换」类突变；行为正确性由评审与 e2e 取证兜底（仓内惯例）。
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { stripComments } from './helpers/sourceText.ts';
import { paletteObjectTypeTone } from '../src/pages/commandPaletteView.ts';

const read = (rel: string) => stripComments(readFileSync(new URL(rel, import.meta.url), 'utf8')).replace(/\r\n/g, '\n');

const searchBox = read('../src/components/SearchBox.tsx');
const palette = read('../src/components/CommandPalette.tsx');
const modal = read('../src/pages/PlatformLinkEditModal.tsx');
const card = read('../src/features/platform-links/PlatformLinkCard.tsx');

// ── 1. SearchBox 建议项看全 ──────────────────────────────

test('建议选项 JSX 层带 title：超长名被 ellipsis 裁断后悬停仍可看全', () => {
  // connections.css 的 .infra-search-suggest-option-name 是 ellipsis+nowrap（该文件禁改），
  // 兜底只能在组件 JSX 层做。删掉 title，「展示名字看不全」直接回退——
  // 连接/资源/平台链接三个中心的主搜索共用本组件，一处缺失三处全瞎。
  assert.match(
    searchBox,
    /<span className="infra-search-suggest-option" title=\{item\.label\}>/,
    '建议选项外层缺 title={item.label}——被 ellipsis 裁断的名字无处看全',
  );
});

test('建议下拉弹宽钳制：480 目标宽 + maxWidth 不超视口-16px（2026-11-20 W-P2#1 随迁）', () => {
  // 固定 480 在窄视口 iframe（<512px）会溢出屏幕右侧。antd 6 的 popupMatchSelectWidth
  // 类型只收 boolean|number（回调钳制需类型断言绕过守卫），故走等价形态：弹层同元素
  // 内联 max-width 恒约束 rc-trigger 写入的 width（布局规则），钳到视口-16px。
  // 480 目标宽保留（宽屏一档可读性），钳制值不许丢。
  assert.match(searchBox, /popupMatchSelectWidth=\{480\}/, '目标弹宽 480 被改动');
  assert.match(
    searchBox,
    /dropdownStyle=\{\{ maxHeight: 340, maxWidth: 'calc\(100vw - 16px\)', overflowY: 'auto' \}\}/,
    '弹层缺 maxWidth: calc(100vw - 16px) 视口钳制（窄视口溢出回归）',
  );
  assert.doesNotMatch(searchBox, /popupMatchSelectWidth=\{360\}/, '弹宽被回退到 360');
});

// ── 2. 命令面板对象类型分类色 ────────────────────────────

test('paletteObjectTypeTone 三族恒定映射（cyan/violet/purple），未知回 neutral', () => {
  // 刀1 分类色三族承载「身份」而非「状态」；映射必须恒定——同类型在面板、
  // 表格、抽屉恒同色（跨视图身份一致，与 resourceTypeTone 同口径）。
  assert.equal(paletteObjectTypeTone('CONNECTION'), 'cyan');
  assert.equal(paletteObjectTypeTone('PLATFORM_LINK'), 'violet');
  assert.equal(paletteObjectTypeTone('RESOURCE'), 'purple');
  assert.equal(paletteObjectTypeTone('SECRET_STORE'), 'neutral', '未登记类型不得冒领分类色');
});

test('面板类型段渲染 SemanticTag：分组头整枚徽标，最近使用条目「徽标 + 标题主文本」', () => {
  // 分组头：tone 必须走 paletteObjectTypeTone（恒定映射），不许手写字面量档位
  assert.match(
    palette,
    /<SemanticTag tone=\{paletteObjectTypeTone\(group\.objectType\)\}>\{group\.label\}<\/SemanticTag>/,
    '结果分组头未按 objectType 渲染分类色徽标',
  );
  // 最近使用条目：类型徽标在前、条目主文本仍是标题（徽标只做身份扫读，不抢主信息）
  assert.match(
    palette,
    /<SemanticTag tone=\{paletteObjectTypeTone\(item\.objectType\)\}>\s*\{paletteObjectTypeLabel\(item\.objectType\)\}\s*<\/SemanticTag>\s*\{item\.title\}/,
    '最近使用条目应为「类型徽标 + 标题主文本」，且 tone 走 paletteObjectTypeTone',
  );
});

// ── 3. 链接编辑抽屉拖宽 ──────────────────────────────────

test('编辑抽屉接 useResizableDrawer：独立键记忆、默认回退 min(640px,100vw)、左缘手柄双击复位', () => {
  // 键必须与 prefsKeys.ts 登记一致（prefsAllowlist 双向对账），不得另起裸键
  assert.match(modal, /useResizableDrawer\('infra\.platform-links\.editDrawer\.width\.v1'\)/);
  assert.match(modal, /width=\{drawerWidth \?\? 'min\(640px, 100vw\)'\}/, '无记忆宽度时必须回退默认串');
  // 手柄三件套：与连接/资源/配置中心同款（样式由 detail-drawer.css 全局提供）
  assert.match(modal, /className="infra-drawer-resize-handle"/);
  assert.match(modal, /onMouseDown=\{startDrawerResize\}/);
  assert.match(modal, /onDoubleClick=\{resetDrawerWidth\}/);
});

// ── 4. 掩码占位 mono ─────────────────────────────────────

test('掩码占位与账号/明文同样走 Typography.Text code（等宽体）', () => {
  // 同一张卡：账号（:108）与揭示后明文（:121）都是 Text code，掩码占位此前是裸
  // span——三态字体不一致，切「显示」时占位会视觉跳变。钉住不许回裸 span。
  assert.match(card, /<Typography\.Text code>\{MASKED_SECRET\}<\/Typography\.Text>/);
  assert.doesNotMatch(card, /<span>\{MASKED_SECRET\}<\/span>/, '掩码占位回退成了裸 span');
});
