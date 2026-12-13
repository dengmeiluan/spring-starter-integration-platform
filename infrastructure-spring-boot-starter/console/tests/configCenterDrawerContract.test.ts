import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import test from 'node:test';
import { fileURLToPath } from 'node:url';
import { stripComments } from './helpers/sourceText.ts';

/*
 * 配置中心两个抽屉的接线层契约锁（2026-11-19，兵蚁 P2#3）。
 *
 * 为什么读源码文本而不是渲染 DOM：两个抽屉都是 antd Drawer + React 组件树，
 * node:test 无浏览器环境，为「接线在不在」拉起整套 JSX 得不偿失。这里锁的是
 * 四处关键接线——分词器复用、摘要语义色、JSON 分流、值类型分色——任何一处
 * 被顺手改掉（换成内联判断/裸色值/删掉传参），下一个人就要重新排障。
 * 一律先 stripComments：本仓注释文化会把同样的字面量写进解释文字，不去注释就是假绿。
 */

const here = path.dirname(fileURLToPath(import.meta.url));
const read = (rel: string) => stripComments(
  fs.readFileSync(path.resolve(here, rel), 'utf8'),
);
const contentDrawer = read('../src/features/config-center/ConfigContentDrawer.tsx');
const diffDrawer = read('../src/features/config-center/ConfigDiffDrawer.tsx');
const editDrawer = read('../src/features/config-center/ConfigEditDrawer.tsx');
const importModal = read('../src/features/config-center/ConfigImportModal.tsx');
const diffSplit = read('../src/features/config-center/diffSplit.ts');
const prefsKeys = read('../src/features/prefsKeys.ts');
const tokenizer = read('../src/features/config-center/configLineTokenize.ts');
const contentCss = read('../src/styles/config-center.css');
const centerPage = read('../src/pages/ConfigCenterPage.tsx');
const commandPalette = read('../src/components/CommandPalette.tsx');
const paletteExpandBtn = read('../src/components/console/PaletteExpandButton.tsx');

test('契约①：diff 单元格走 classifyConfigLine，并保留 cc-key/cc-val 语义类名', () => {
  assert.match(diffDrawer, /classifyConfigLine\(/, 'diff 抽屉必须复用同一分词器，不得另写行判断');
  assert.match(diffDrawer, /cc-key/, '键段类名是探针/测试的 querySelector 锚点，不能丢');
  assert.match(diffDrawer, /cc-val/, '值段类名同上，不能丢');
});

test('契约②：差异摘要语义色三令牌齐备（+success/−error/~warning）', () => {
  for (const token of ['--qh-success', '--qh-error', '--qh-warning']) {
    assert.ok(diffDrawer.includes(token), `摘要缺少语义令牌 ${token}——增/删/改又回到共用一个灰字`);
  }
});

test('契约③：JSON 分流接线——原文抽屉调 jsonLineTokens 且 format 真正传参', () => {
  assert.match(contentDrawer, /jsonLineTokens\(/, 'JSON 四态分词没接线');
  // 2026-11-20 W19：content.format → displayed.format（历史版优先展示，
  // 非历史态 displayed 与 content 同引用，format 参与分流的语义不变）
  assert.match(contentDrawer, /displayed\.format/, 'format 没有参与分流——json 会被当普通行渲染');
});

test('契约④：值类型分色三态——布尔/数字走代码令牌，两抽屉同款', () => {
  for (const [name, source] of [['原文抽屉', contentDrawer], ['diff 抽屉', diffDrawer]] as const) {
    assert.ok(source.includes('var(--infra-code-type)'), `${name}布尔值缺 var(--infra-code-type)`);
    assert.ok(source.includes('var(--infra-code-string)'), `${name}数字值缺 var(--infra-code-string)`);
    assert.match(source, /configValueKind\(/, `${name}必须走类型判定纯函数，不得内联正则`);
  }
  assert.match(tokenizer, /export function configValueKind/, '类型判定纯函数 configValueKind 必须存在于分词器');
});

test('契约⑤（防回归）：超长值折叠阈值仍是 200 字符且被真实引用', () => {
  assert.match(
    contentDrawer,
    /VALUE_COLLAPSE_CHARS = 200/,
    '折叠阈值被改动——实测单行 1861 字符的配置会重新撑爆抽屉',
  );
  const uses = (contentDrawer.match(/VALUE_COLLAPSE_CHARS/g) ?? []).length;
  assert.ok(uses >= 2, '阈值常量没有被真正引用（折叠逻辑可能被删）');
});

test('契约⑥（2026-11-19 弱化档，对标 ES .sg-def #7）：脱敏全星值只降透明度，不加新徽标', () => {
  // 判定必须按值的形态（全星串），不得只看整份 content.masked——那是「本份有脱敏」，
  // 逐行谁是占位仍要看值本身
  assert.match(contentDrawer, /isMaskedValue = \/\^\\\*\+\$\/\.test\(valueText\)/, '缺全星形态判定 isMaskedValue');
  assert.match(contentDrawer, /cc-val\$\{isMaskedValue \? ' is-masked' : ''\}/, 'is-masked 类没挂到值段上');
  // 克制口径：只降透明度（不加徽标/不改色——顶部已有「生产凭据已脱敏」Alert 常驻）
  const rule = /\.cc-val\.is-masked\s*\{[^}]*\}/.exec(contentCss)?.[0] ?? '';
  assert.match(rule, /opacity:\s*\.55/, 'is-masked 弱化规则缺 opacity:.55');
  assert.doesNotMatch(rule, /background|border/, '弱化档越界加了底色/边框——那是徽标语言，超出「只降权」口径');
});

/*
 * 契约⑦（2026-11-21 R149-FE）：忽略空白/注释开关。排障时注释漂移会淹没真实键值差异，
 * 两个口径开关把对应差异从结果里剔除。锁三件事：开关存在（常驻工具行——「忽略注释」
 * 可把「有差异」翻成「一致」，开关若只住在 diff-head 里会随一致视图一起消失，关不掉）、
 * 查询参数名逐字（ignoreWhitespace/ignoreComments，与后端同契约）、会话态默认关。
 */
test('契约⑦（R149-FE）：忽略空白/注释开关存在、参数名逐字接线、会话态默认关', () => {
  assert.match(diffDrawer, /忽略空白/, '缺「忽略空白」开关');
  assert.match(diffDrawer, /忽略注释/, '缺「忽略注释」开关');
  // 语义 tooltip 逐字：什么被忽略必须说清，不是悬而未决的「智能忽略」
  assert.match(diffDrawer, /忽略行首行尾空白差异/, '「忽略空白」缺语义 tooltip');
  assert.match(diffDrawer, /# 或 \/\/ 起头的注释行变更不计入差异/, '「忽略注释」缺语义 tooltip');
  // 参数接线逐字：REST GET /api/infrastructure/config-center/diff + ignoreWhitespace/ignoreComments=true
  assert.match(diffDrawer, /'\/infrastructure\/config-center\/diff'/, '忽略口径请求没有打 config-center/diff 端点');
  assert.match(diffDrawer, /ignoreWhitespace: true/, '查询参数名必须逐字 ignoreWhitespace=true');
  assert.match(diffDrawer, /ignoreComments: true/, '查询参数名必须逐字 ignoreComments=true');
  // 会话态默认关（useState(false)，不持久化）；开时摘要/+N−N 基于重发结果重算
  assert.match(diffDrawer, /const \[ignoreWhitespace, setIgnoreWhitespace\] = useState\(false\)/, '「忽略空白」必须会话态默认关');
  assert.match(diffDrawer, /const \[ignoreComments, setIgnoreComments\] = useState\(false\)/, '「忽略注释」必须会话态默认关');
  assert.match(diffDrawer, /const effectiveDiff = ignoreActive \? \(overrideDiff \?\? diff\) : diff;/,
    '摘要/+N−N 没有基于生效口径（重发结果）重算');
  // 重发必须随开关自动触发（useEffect 依赖两个开关），失败回落原口径并明示（不许冒充一致）
  assert.match(diffDrawer, /\}, \[ignoreActive, ignoreWhitespace, ignoreComments, diff\]\);/, '重发没有挂在开关变化上');
  assert.match(diffDrawer, /按忽略口径重新对比失败/, '忽略口径请求失败没有显式提示');
});

/*
 * 契约⑧（2026-11-22 布局交互残余清零批）：diff 左右列宽拖拽。行内四段
 * （左行号/左格/右行号/右格）等宽，长键名行只能拖抽屉整体——补左右分割手柄。
 * 锁四件事：两抽屉（ConfigDiffDrawer + ConfigEditDrawer 的同构 diff 视图）同款手柄
 * 与 ARIA separator 键盘模式、共用一把记忆键、行号槽固定宽不变（只调内容格比例）、
 * 窄屏行内降级后手柄隐藏。
 */
test('契约⑧：diff 左右分割手柄——两抽屉同构接线 + ARIA separator 键盘 + 双击复位', () => {
  for (const [name, source] of [['对比抽屉', diffDrawer], ['编辑抽屉', editDrawer]] as const) {
    // 2026-11-27 语义壳统一 SplitterHandle（role/tabIndex/值域在组件内单源）
    assert.match(source, /testId="cc-diff-split-handle"/, `${name}缺分割手柄锚`);
    assert.match(source, /<SplitterHandle[\s\S]{0,160}?className="cc-diff-split-handle"/, `${name}未使用统一分栏手柄`);
    assert.match(source, /onPointerDown=\{startSplitResize\}/, `${name}手柄必须走 pointer 事件拖拽`);
    assert.match(source, /event\.shiftKey \? 16 : 4/, `${name}键盘步进必须 ←→ ±4%、Shift ±16%`);
    assert.match(source, /onDoubleClick=\{resetSplit\}/, `${name}双击必须复位 50/50`);
    // 容器下发轨道变量（行号槽 44px 固定不参与；未下发回退 1fr）
    assert.match(source, /'--cc-diff-left': `\$\{splitPct\}fr`, '--cc-diff-right': `\$\{100 - splitPct\}fr`/, `${name}diff 容器必须下发左右轨道变量`);
  }
  assert.match(contentCss, /44px minmax\(0, var\(--cc-diff-left, 1fr\)\) 44px minmax\(0, var\(--cc-diff-right, 1fr\)\)/, '行轨道必须变量化（行号槽 44px 固定，内容格比例可调）');
  assert.match(contentCss, /\.cc-diff-split-handle \{[\s\S]*?cursor: col-resize/, '手柄热区必须是 col-resize');
  assert.match(contentCss, /@media \(max-width: 900px\)[\s\S]*?\.cc-diff-split-handle \{\s*display: none;/, '窄屏行内降级后手柄必须隐藏');
});

test('契约⑧续：分割比共用一把记忆键（20–80 钳制 + 非法存量回 50），prefsKeys 已登记', () => {
  assert.match(diffSplit, /DIFF_SPLIT_PREF_KEY = 'infra\.config\.diffSplit\.v1'/, '两抽屉必须共用 infra.config.diffSplit.v1（同构视图同手感）');
  assert.match(diffSplit, /DIFF_SPLIT_MIN = 20[\s\S]*?DIFF_SPLIT_MAX = 80[\s\S]*?DIFF_SPLIT_DEFAULT = 50/, '值域常量 20–80/默认 50 缺失');
  assert.match(diffSplit, /clampDiffSplit/, '钳制纯函数缺失');
  assert.match(prefsKeys, /'infra\.config\.diffSplit\.v1'/, '分割键必须登记 prefsKeys（没登记会被 allowlist 守卫抓）');
  for (const source of [diffDrawer, editDrawer]) {
    assert.match(source, /readDiffSplitPref\);/, '初值必须走惰性读（useState 初值函数语义）');
    assert.match(source, /persistDiffSplit\(latest\);/, '拖拽必须松手才落盘（拖拽中只 setState）');
  }
});

/*
 * 契约⑨（2026-11-22 固定 maxHeight 补「展开」出口·抽屉侧）：编辑抽屉 diff-body 320
 * 与原文抽屉校验问题面板 220 此前只能内滚——发版核对长配置/问题多时给展开切换。
 * 抽屉是反复进出的工作台，展开态持久化（'1'/'0' 载荷，对照 editWrap/contentValidate
 * 同款偏好语言）；palette/克隆清单两处弹窗内展开是会话态，不在此锁。
 */
test('契约⑨：两抽屉 maxHeight 展开切换——maxHeight 双档 + 偏好键持久化 + prefsKeys 登记', () => {
  // 编辑抽屉 diff-body：320 → 960（×3，抽屉内滚动）
  assert.match(editDrawer, /maxHeight: diffExpanded \? EDIT_DIFF_MAX_EXPANDED : EDIT_DIFF_MAX_COLLAPSED/, 'diff-body 展开/收起必须切换 maxHeight（960/320）');
  assert.match(editDrawer, /data-testid="cc-edit-diff-expand"/, 'diff 展开开关缺锚');
  assert.match(editDrawer, /const EDIT_DIFF_EXPANDED_PREF_KEY = 'infra\.config\.editDiffExpanded\.v1';/, '展开键必须用登记键读写');
  assert.match(editDrawer, /localStorage\.setItem\(EDIT_DIFF_EXPANDED_PREF_KEY, !current \? '1' : '0'\);/, '翻转必须写回（持久化，editWrap 同款）');
  assert.match(editDrawer, /aria-expanded=\{diffExpanded\}/, '开关缺 aria-expanded');
  // 原文抽屉校验问题面板：220 → 70vh（拉满抽屉内可视区）
  assert.match(contentDrawer, /maxHeight: issuesExpanded \? ISSUES_MAX_EXPANDED : ISSUES_MAX_COLLAPSED/, '问题面板展开/收起必须切换 maxHeight（70vh/220）');
  assert.match(contentDrawer, /data-testid="cc-issues-expand"/, '问题面板展开开关缺锚');
  assert.match(contentDrawer, /const ISSUES_EXPANDED_PREF_KEY = 'infra\.config\.contentIssuesExpanded\.v1';/, '展开键必须用登记键读写');
  assert.match(contentDrawer, /localStorage\.setItem\(ISSUES_EXPANDED_PREF_KEY, !current \? '1' : '0'\);/, '翻转必须写回（持久化，contentValidate 同款）');
  assert.match(prefsKeys, /'infra\.config\.editDiffExpanded\.v1'/, 'editDiffExpanded 键必须登记 prefsKeys');
  assert.match(prefsKeys, /'infra\.config\.contentIssuesExpanded\.v1'/, 'contentIssuesExpanded 键必须登记 prefsKeys');
});

/*
 * 契约⑩（2026-11-22 波14 W-A2·展开 outlet 姊妹漏修批）：契约⑨ 补了编辑抽屉
 * diff-body 与原文抽屉问题面板，同批漏了两处同款固定 maxHeight——编辑抽屉校验门
 * 问题列表 180（≈5 行，长配置一次校验几十条问题时只能拖内滚）与批量导入弹窗清单
 * 预览 260（≈6 行，50 份上限的长清单核对 dataId/探测结论只能拖内滚）。锁同契约⑨
 * 四件事：maxHeight 双档切换、展开钮锚 + aria-expanded、登记键读写 + '1'/'0' 写回、
 * prefsKeys 登记。导入弹窗展开态是例外落盘口径（弹窗本体会话态，清单展开是发布前
 * 逐行核对的工作偏好——prefsKeys 批注释已记录该裁决）。
 */
test('契约⑩：校验门问题列表与导入清单预览 maxHeight 展开切换（姊妹漏修）', () => {
  // 编辑抽屉校验门问题列表：180 → 70vh（照 ISSUES_MAX_EXPANDED 同裁决）
  assert.match(editDrawer, /maxHeight: editIssuesExpanded \? EDIT_ISSUES_MAX_EXPANDED : EDIT_ISSUES_MAX_COLLAPSED/, '校验门列表展开/收起必须切换 maxHeight（70vh/180）');
  assert.match(editDrawer, /const EDIT_ISSUES_MAX_COLLAPSED = 180;/, '收起档必须保持 180（既有密度不变）');
  assert.match(editDrawer, /data-testid="cc-edit-issues-expand"/, '校验门展开开关缺锚');
  assert.match(editDrawer, /const EDIT_ISSUES_EXPANDED_PREF_KEY = 'infra\.config\.editIssuesExpanded\.v1';/, '展开键必须用登记键读写');
  assert.match(editDrawer, /localStorage\.setItem\(EDIT_ISSUES_EXPANDED_PREF_KEY, !current \? '1' : '0'\);/, '翻转必须写回（持久化，editDiffExpanded 同款）');
  assert.match(editDrawer, /aria-expanded=\{editIssuesExpanded\}/, '开关缺 aria-expanded');
  // 批量导入弹窗清单预览：260 → 70vh
  assert.match(importModal, /maxHeight: previewExpanded \? IMPORT_PREVIEW_MAX_EXPANDED : IMPORT_PREVIEW_MAX_COLLAPSED/, '导入清单展开/收起必须切换 maxHeight（70vh/260）');
  assert.match(importModal, /const IMPORT_PREVIEW_MAX_COLLAPSED = 260;/, '收起档必须保持 260（既有密度不变）');
  assert.match(importModal, /data-testid="cc-import-plan-expand"/, '导入清单展开开关缺锚');
  assert.match(importModal, /const IMPORT_PREVIEW_EXPANDED_PREF_KEY = 'infra\.config\.importPreviewExpanded\.v1';/, '展开键必须用登记键读写');
  assert.match(importModal, /localStorage\.setItem\(IMPORT_PREVIEW_EXPANDED_PREF_KEY, !current \? '1' : '0'\);/, '翻转必须写回（持久化）');
  assert.match(importModal, /aria-expanded=\{previewExpanded\}/, '开关缺 aria-expanded');
  assert.match(prefsKeys, /'infra\.config\.editIssuesExpanded\.v1'/, 'editIssuesExpanded 键必须登记 prefsKeys');
  assert.match(prefsKeys, /'infra\.config\.importPreviewExpanded\.v1'/, 'importPreviewExpanded 键必须登记 prefsKeys');
});

/*
 * 契约⑪（2026-11-22 波14 W-A2·窄屏分组树 → 2026-11-23 v3.2 退役）：
 * 原设计在 ≤720 把树从侧栏变首屏内容并抬到 min(60vh, 480px)。390 实测证明
 * 「树 480px + 主列表 9000px 上下堆叠」会把列表整体推到首屏之外，且行内 dataId
 * 被压成 0 宽竖排。v3.2 改为树整体退场——顶部命名空间/分组/排序三选择器已
 * 承担同一过滤面，列表全宽成为首屏。
 */
test('契约⑪：全视口彻底拆除左侧分组树（顶部命名空间分段条 + 工具栏下拉接管过滤），主列表全宽', () => {
  assert.doesNotMatch(contentCss, /\.config-center-tree\b/, '旧左侧分组树 CSS .config-center-tree 不得残留');
  assert.doesNotMatch(centerPage, /config-center-tree/, '旧左侧分组树 DOM 类名不得残留');
  assert.match(contentCss, /\.config-center-body\s*\{[\s\S]{0,160}grid-template-columns:\s*minmax\(0,\s*1fr\);/, '主体容器必须为单列 100% 全宽');
});

/*
 * 契约⑫（2026-11-22 波15 W-B3·展开钮 aria 归一）：配置中心域全部「展开/收起」出口钮
 * 统一 aria-expanded。pressed 是「选中态」语义（aria-pressed=true 读作「当前按下/激活」），
 * 展开钮表达的是「区域展开与否」——ARIA disclosure 模式用 expanded。四抽屉/弹窗展开钮
 * 由契约⑨⑩ 逐处正面锁；这里补两件事：页面两弹窗展开钮（palette/克隆清单）同锁 +
 * 六个展开态变量全量负面断言（不许再挂回 aria-pressed——含既有基准 cc-issues-expand）。
 * 折行开关/树视图/体检开关等真 toggle（wrapDraft/viewMode/validateOpen）不在禁列。
 */
test('契约⑫：展开钮族全 aria-expanded（配置中心全域，含 QuickCommandPalette 与克隆清单），展开态变量不得回 aria-pressed', () => {
  // 2026-12-07 收编：配置中心 ⌘K 面板已统一走 QuickCommandPalette（传 expandTestId="cc-palette-expand"），
  // QuickCommandPalette 内部渲染 PaletteExpandButton（aria-expanded 在组件内单源）。
  assert.match(centerPage, /<QuickCommandPalette[\s\S]{0,400}?expandTestId="cc-palette-expand"/, '配置中心 QuickCommandPalette 缺 expandTestId="cc-palette-expand" 接线');
  assert.match(commandPalette, /<PaletteExpandButton[\s\S]{0,220}expanded=\{expanded\}[\s\S]{0,160}testId=\{expandTestId\}/, 'QuickCommandPalette 缺 PaletteExpandButton 接线');
  assert.match(paletteExpandBtn, /aria-expanded=\{expanded\}/, 'PaletteExpandButton 缺 aria-expanded');
  assert.match(centerPage, /data-testid="cc-clone-plan-expand"[\s\S]{0,120}aria-expanded=\{clonePlanExpanded\}/, '克隆清单展开钮缺 aria-expanded');
  for (const [name, source] of [
    ['编辑抽屉', editDrawer],
    ['原文抽屉', contentDrawer],
    ['导入弹窗', importModal],
    ['页面', centerPage],
    ['命令面板', commandPalette],
  ] as const) {
    assert.doesNotMatch(
      source,
      /aria-pressed=\{(?:diffExpanded|editIssuesExpanded|issuesExpanded|previewExpanded|paletteExpanded|clonePlanExpanded|expanded)\}/,
      `${name}展开钮还在用 aria-pressed（pressed 是选中态语义，展开钮=expanded）`,
    );
  }
});

/*
 * 契约⑬（2026-11-22 波15 W-B3·滚动区出口常驻视野）：palette 结果区与克隆清单的
 * maxHeight 内滚容器，展开出口必须在容器**外**、列表之下——放进滚动区得先滚到底
 * 才看得见（McpAccessPage 资源清单同判例）。
 */
test('契约⑬：QuickCommandPalette 与克隆清单展开钮在滚动容器外常驻视野，padding 归一 4px 0', () => {
  // 1. 克隆清单（ConfigCenterPage）：展开钮在 cc-clone-plan 滚动容器关闭之后
  const cloneContainerAt = centerPage.indexOf('data-testid="cc-clone-plan"');
  const cloneButtonAt = centerPage.indexOf('data-testid="cc-clone-plan-expand"');
  assert.ok(cloneContainerAt > 0 && cloneButtonAt > 0, '克隆清单缺容器/展开钮锚');
  assert.match(centerPage.slice(cloneContainerAt, cloneButtonAt), /<\/div>/, '克隆清单展开钮仍在滚动容器内（出口必须常驻视野）');
  assert.doesNotMatch(centerPage, /padding: '4px 6px'/, '展开出口 padding 4px 6px 旧档不得回潮（已归一 4px 0）');

  // 2. QuickCommandPalette（CommandPalette.tsx）：<PaletteExpandButton 必须在带 overflowY:'auto' 的滚动列表容器关闭 </div> 之外
  const quickAt = commandPalette.indexOf('export function QuickCommandPalette');
  assert.ok(quickAt > 0, '缺 QuickCommandPalette');
  const quickBody = commandPalette.slice(quickAt);
  const scrollListAt = quickBody.indexOf("overflowY: 'auto'");
  const expandBtnAt = quickBody.indexOf('<PaletteExpandButton');
  assert.ok(scrollListAt > 0 && expandBtnAt > 0, 'QuickCommandPalette 缺滚动结果区或 PaletteExpandButton');
  assert.match(
    quickBody.slice(scrollListAt, expandBtnAt),
    /<\/div>/,
    'QuickCommandPalette 的 PaletteExpandButton 仍在 overflowY:auto 滚动容器内——长列表下必须滚到底才看得见（出口应移到列表容器外常驻视野）',
  );
});
