// 展示可读性批次（2026-11-20）：建议项看全 / 面板类型分类色 / 编辑抽屉拖宽 / 掩码 mono。
// 四件事同一主题——「信息被截断或无身份色时用户扫不全」，契约集中一处。
// 源码断言只能杀「删除/替换」类突变；行为正确性由评审与 e2e 取证兜底（仓内惯例）。
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { stripComments } from './helpers/sourceText.ts';
import { paletteObjectTypeTone } from '../src/pages/commandPaletteView.ts';

const read = (rel: string) => stripComments(readFileSync(new URL(rel, import.meta.url), 'utf8')).replace(/\r\n/g, '\n');

const searchBox = read('../src/components/SearchInput.tsx');
const palette = read('../src/components/CommandPalette.tsx');
const modal = read('../src/pages/PlatformLinkEditModal.tsx');
const consoleDrawer = read('../src/components/ConsoleDrawer.tsx');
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

test('建议下拉弹宽钳制：自适应宽 + maxWidth 不超视口-16px（R159-X1 随迁）', () => {
  // 2026-11-20 W-P2#1：弹层内联 max-width 恒约束 rc-trigger 写入的 width（布局
  // 规则），钳到视口-16px——窄视口 iframe（<512px）不溢出屏幕右侧。
  // R159-X1：480 定宽改 {false}（弹层宽=最长选项实际宽）——定宽在长选项下截断、
  // 在短选项下浪费；option 层已有 title 兜底（上方 options 工厂），钳制值不许丢。
  assert.match(searchBox, /popupMatchSelectWidth=\{false\}/, '弹宽自适应被改动');
  assert.match(
    searchBox,
    /dropdownStyle=\{\{ maxHeight: 340, maxWidth: 'calc\(100vw - 16px\)', overflowY: 'auto' \}\}/,
    '弹层缺 maxWidth: calc(100vw - 16px) 视口钳制（窄视口溢出回归）',
  );
  assert.doesNotMatch(searchBox, /popupMatchSelectWidth=\{360\}/, '弹宽被回退到 360');
  assert.doesNotMatch(searchBox, /popupMatchSelectWidth=\{480\}/, '弹宽被回退到 480 定宽（R159-X1 已废弃）');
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
    /<SemanticTag tone=\{paletteObjectTypeTone\(item\.objectType\)\}>\s*\{paletteObjectTypeLabel\(item\.objectType\)\}\s*<\/SemanticTag>[\s\S]{0,180}<HighlightMatch text=\{item\.title\}/,
    '最近使用条目应为「类型徽标 + 标题主文本」，且 tone 走 paletteObjectTypeTone',
  );
});

// ── 3. 链接编辑抽屉拖宽 ──────────────────────────────────

test('编辑抽屉经 ConsoleDrawer 接 useResizableDrawer：独立键记忆、默认回退 min(640px,100vw)、左缘手柄双击复位', () => {
  // 键必须与 prefsKeys.ts 登记一致（prefsAllowlist 双向对账），不得另起裸键
  assert.match(modal, /<ConsoleDrawer[\s\S]{0,240}?storageKey="infra\.platform-links\.editDrawer\.width\.v1"/);
  assert.match(modal, /defaultWidth="min\(640px, 100vw\)"/, '无记忆宽度时必须回退默认串');
  // 拖拽记忆与手柄三件套收敛到唯一 ConsoleDrawer 外壳
  assert.match(consoleDrawer, /useResizableDrawer\(/, 'ConsoleDrawer 未接入 useResizableDrawer');
  assert.match(consoleDrawer, /drawerWidth \?\? numericSize\(defaultWidth\)/, 'ConsoleDrawer 未在无记忆宽度时回退 defaultWidth');
  assert.match(consoleDrawer, /resizable=\{canResize \? \{ onResize, onResizeStart, onResizeEnd \} : false\}/);
});

// ── 4. 掩码占位 mono ─────────────────────────────────────

test('掩码占位与账号/明文同样走 Typography.Text code（等宽体）', () => {
  // 同一张卡：账号（:108）与揭示后明文（:121）都是 Text code，掩码占位此前是裸
  // span——三态字体不一致，切「显示」时占位会视觉跳变。钉住不许回裸 span。
  // 波9 双档语言：掩码可带降权档类名（platform-link-secret-masked，opacity .55
  // 对齐 .cc-val.is-masked 判例），但等宽体本体必须保持 Text code。
  assert.match(card, /<Typography\.Text code[^>]*>\{MASKED_SECRET\}<\/Typography\.Text>/);
  assert.doesNotMatch(card, /<span>\{MASKED_SECRET\}<\/span>/, '掩码占位回退成了裸 span');
});
