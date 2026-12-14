// 接入与规则页补充契约锁（2026-11-19，兵蚁 P2#3）。
// 上一批落了「契约栏拖宽 / 折行开关 / 目录分批」三件套实现，契约没锁——
// 删钳制、删键盘、删批次出口都属于「页面照常渲染」的静默回退，功能测试抓不住，
// 只能靠源码断言。历史守卫在 appCrossCuttingContracts.test.ts 的
// 「原 sourcesPageContract.test.ts」块；本文件只补新面，不重复旧断言。
import { readFileSync } from 'node:fs';
import test from 'node:test';
import assert from 'node:assert/strict';
import { stripComments } from './helpers/sourceText.ts';

const page = stripComments(readFileSync(
  new URL('../src/pages/SourcesPage.tsx', import.meta.url),
  'utf8',
)).replace(/\r\n/g, '\n');
/** 压平全部空白：断言不随换行/缩进格式漂（heroHealthGrid 同款手法，更彻底一档）。 */
const packed = page.replace(/\s+/g, '');
/** 本批（2026-11-19 视觉审计 P2）还锁 CSS：色阶两端与图例容器在样式侧也存在。 */
const css = readFileSync(
  new URL('../src/styles/sources.css', import.meta.url),
  'utf8',
).replace(/\r\n/g, '\n');

test('契约栏拖宽三要素：钳制 260~560 / 双击复位 440 / 记忆键 infra.sources.contractWidth.v1', () => {
  for (const anchor of [
    'constCONTRACT_RAIL_MIN_WIDTH=260;',
    'constCONTRACT_RAIL_MAX_WIDTH=560;',
    'constCONTRACT_RAIL_DEFAULT_WIDTH=440;',
  ]) {
    assert.ok(packed.includes(anchor), `缺少常量 ${anchor}（拖宽边界/默认值必须是有名常量，键盘与鼠标共用）`);
  }
  // 钳制必须双向：主机把上下限同时传给统一拖拽工具（工具内 min(max) 双钳）
  // 2026-12-02：宽度机关收进 usePanelSplitWidth（与配置中心/接入治理同一份）。
  const dragAt = packed.indexOf('startResize:startContractResize');
  assert.ok(dragAt > 0, '找不到 startContractResize 的钩子接线');
  // packed 是「去空白的源码拼串」——区间里按紧凑形态匹配
  const dragSlice = packed.slice(dragAt, dragAt + 320);
  assert.match(dragSlice, /minWidth:CONTRACT_RAIL_MIN_WIDTH,/, '拖宽缺下限（单边钳制会拖到没有）');
  assert.match(dragSlice, /maxWidth:CONTRACT_RAIL_MAX_WIDTH,/, '拖宽缺上限（单边钳制会拖出屏）');
  assert.match(dragSlice, /defaultWidth:CONTRACT_RAIL_DEFAULT_WIDTH,/, '缺默认宽度入参（双击/Home 同语义）');
  // 双击复位必须走默认常量（不是另写一个 380 魔数）
  assert.match(
    packed,
    /onDoubleClick=\{\(\)=>setContractWidth\(CONTRACT_RAIL_DEFAULT_WIDTH\)\}/,
    '双击复位丢了，或复位值不是默认常量',
  );
  // 宽度记忆：读与写必须是同一个键（键字面量在钩子调用里，读写逻辑在共享钩子本体）。
  assert.ok(packed.includes("storageKey:'infra.sources.contractWidth.v1'"), '缺宽度记忆键');
  const splitHook = stripComments(readFileSync(new URL('../src/features/usePanelSplitWidth.ts', import.meta.url), 'utf8'));
  assert.match(splitHook, /readPanelSplitWidth\(storageKey\)/, '共享钩子缺宽度记忆读取');
  assert.match(splitHook, /setPanelSplitWidth\(storageKey, width\)/, '共享钩子缺 ConsolePrefs 写回');
});

test('契约栏手柄键盘可调宽（ARIA window-splitter 规范，与 ConfigCenter 分组栏手柄同款）', () => {
  // role=separator 没有 tabIndex 就是键盘不可达的装饰；valuemin/max/now 让读屏知道界与当前值
  // 2026-11-27 语义壳统一 SplitterHandle：tabIndex/值域在组件内；页面留绑定与几何类。
  assert.match(packed, /<SplitterHandle[\s\S]{0,200}?className="sources-rail-handle"/, '手柄未使用统一分栏手柄');
  const dragAt = packed.indexOf('startResize:startContractResize');
  assert.ok(dragAt > 0, '找不到 startContractResize 的钩子接线');
  const dragSlice = packed.slice(dragAt, dragAt + 320);
  const splitHook = stripComments(readFileSync(new URL('../src/features/usePanelSplitWidth.ts', import.meta.url), 'utf8'));
  assert.match(packed, /min:CONTRACT_RAIL_MIN_WIDTH,|min=\{CONTRACT_RAIL_MIN_WIDTH\}/, '缺钳制下界绑定');
  assert.match(packed, /max=\{CONTRACT_RAIL_MAX_WIDTH\}/, '缺钳制上界绑定');
  assert.match(packed, /value=\{contractWidth\}/, '缺当前值绑定');
  // 2026-11-27 键盘统一 handleResizeKeydown：←/→ ±8、Shift ±24、方向（leftDelta +1 =
  // ← 加宽，与「向左拖变宽」的鼠标语义同向）与钳制常量都经 options 传入。
  // 2026-12-02：键盘机关在共享钩子本体（handleResizeKeydown），入参经钩子调用传入。
  assert.match(dragSlice, /step:8,shiftStep:24,|step: 8,\s*shiftStep: 24,/, '缺 Shift 加速档（24/8）');
  assert.match(dragSlice, /leftDelta:1,|leftDelta: 1,/, '← 必须加宽——与「向左拖变宽」的鼠标语义同向');
  assert.match(splitHook, /handleResizeKeydown\(event, \{/, '共享钩子丢了键盘调宽');
  // 键盘钳制必须复用鼠标那对常量（另写一组数字，两边界迟早漂开）
  assert.match(
    dragSlice,
    /minWidth:CONTRACT_RAIL_MIN_WIDTH,maxWidth:CONTRACT_RAIL_MAX_WIDTH,|minWidth: CONTRACT_RAIL_MIN_WIDTH,\s*maxWidth: CONTRACT_RAIL_MAX_WIDTH,/,
    '键盘调宽没有钳制，或钳制用了独立数字',
  );
  assert.match(dragSlice, /defaultWidth:CONTRACT_RAIL_DEFAULT_WIDTH,/, 'Home 缺复位默认（应与双击同语义）');
  // ≤1180 单列时手柄不渲染：单列没有可调的第二列，留着只会是一条幽灵间隔
  assert.match(packed, /\{wideLayout\?\(/, '手柄不在 wideLayout 门内');
});

test('来源目录与规则子表统一走 ConsoleTable 真分页，契约栏规则列不挤截（2026-12-07）', () => {
  assert.match(
    packed,
    /tableId="sources\|directory"[\s\S]{0,1200}?data=\{ordered\}pagination=\{\{pageSize:20,pageSizeOptions:\[20,50,100\],showSizeChanger:true,visibility:'always'\}\}/,
    '来源目录必须全量传入 ordered 并接入 ConsoleTable 真分页（20/页 + 切页长 + always）',
  );
  assert.ok(!packed.includes('DIRECTORY_BATCH_SIZE'), '旧分批常量 DIRECTORY_BATCH_SIZE 不应残留');
  assert.ok(!packed.includes('<ShowMoreRow'), '来源目录已迁移 ConsoleTable 真分页，不应残留 ShowMoreRow');
  assert.match(
    packed,
    /tableId="sources\|rules"[\s\S]{0,240}?fitToContainer[\s\S]{0,40}?scroll=\{\{x:356\}\}[\s\S]{0,240}?pagination=\{\{pageSize:10,visibility:'overflow'\}\}/,
    '规则子表必须配置 fitToContainer、scroll.x=356 与溢出分页（10/页）',
  );
});

test('折行开关默认不折（yml 层级靠缩进表达），状态记忆', () => {
  // 默认值唯一来源是「显式记忆 === '1'」：无记忆 / 隐私模式 / 读失败一律回落不折
  assert.match(
    packed,
    /consolePrefsStorage\.getItem\('infra\.sources\.wrapLines\.v1'\)==='1'/,
    '折行默认不是「只有显式记忆才折」——默认必须不折',
  );
  assert.match(packed, /wrap=\{contractWrapped\}/, '折行切换语义丢了（应传给共享 CodeBlock 的 wrap）');
  assert.match(packed, /aria-pressed=\{contractWrapped\}/, '折行开关缺 aria-pressed（读屏不知道它是开关）');
});

// ── 2026-11-19 视觉审计（1440 实拍）P2 两项 ────────────────────────────────

test('状态点图例：四态齐全，且与行内点同源渲染（scanTone/scanLabel 同一组函数）', () => {
  // 审计 P2a：点只配色不配义，读者只能猜。图例必须从行内点同一组语义函数渲染，
  // 另写一份文案迟早漂成「图例说在线、行内点说扫描成功」的双真相。
  // 四态 = scanStatus 的真实全集（SUCCESS/PARTIAL/FAILED/未扫描），不是「在线/不可用」。
  assert.match(packed, /constSCAN_LEGEND/, '缺 SCAN_LEGEND 图例清单');
  for (const pair of ["['SUCCESS','ok']", "['PARTIAL','warn']", "['FAILED','error']", "[null,'unknown']"]) {
    assert.ok(packed.includes(pair), `图例四态缺 ${pair}——少一态就回到「只能猜」`);
  }
  // 渲染路径必须复用语义函数：色点走 scanTone（与行内点同色同径），词面走 scanLabel
  // 2026-11-19 R65 批接：色点并入通用件 .infra-dot；2026-12-02 单源后图例点走
  // scanDotTone（复用 scanTone）+ 共享 StatusDot（类名拼装/渲染在 components/infraDot）
  assert.match(packed, /scanDotTone\(status\)/, '图例色点没有复用 scanTone——与行内点会漂成两种语义');
  assert.match(packed, /\{scanLabel\(status\)\}/, '图例词面没有复用 scanLabel');
  assert.match(packed, /className="sources-legend"/, '缺图例容器');
  assert.match(css, /\.sources-legend \{/, '样式侧缺图例容器规则');
});

test('优先级徽标四档色阶：P10 主色最显 → P40 中性灰最弱（与「数字小的先命中」同向）', () => {
  // 审计 P2b：四档同色错失约定优先的阶梯表达。方向必须与合并语义同向——
  // 反过来画（P40 最显）会读成「数字大更紧急」。分档按数值区间，非整十 priority 也有档可落。
  assert.match(
    packed,
    /functionpriorityTone\(priority:number\)\{if\(priority<=10\)return'p10';if\(priority<=20\)return'p20';if\(priority<=30\)return'p30';return'p40';\}/,
    'priorityTone 分档函数缺失，或不是按 ≤10/≤20/≤30/其余 的数值区间分四档',
  );
  assert.match(packed, /sources-row-priorityis-\$\{priorityTone\(item\.priority\)\}/, '行内徽标没挂色阶修饰类');
  // 两端锚定阶梯方向：P10 必须主色（info 同源）、P40 必须中性灰；中间两档 color-mix 渐退
  assert.match(css, /\.sources-row-priority\.is-p10 \{ color: var\(--qh-primary\); \}/, 'P10 档不是主色——最高优先必须最显');
  assert.match(css, /\.sources-row-priority\.is-p40 \{ color: var\(--qh-text-tertiary\); \}/, 'P40 档不是中性灰——最低优先必须最弱');
  assert.match(css, /\.sources-row-priority\.is-p20 \{ color: color-mix\(/, 'P20 档缺主色渐退');
  assert.match(css, /\.sources-row-priority\.is-p30 \{ color: color-mix\(/, 'P30 档缺主色渐退');
});

test('R30: 规则草稿接 useScopedDraft——刷新续编辑、切源清稿、陈旧草稿静默丢弃', () => {
  // draft+sourceId 成对入 store（sessionStorage infra.draft.v1:sources.ruleDraft）
  assert.match(page, /useScopedDraft<\{ draft: RuleDraft \| null; sourceId: string \| null \}>\(\s*'sources\.ruleDraft'/, '草稿未走 store');
  // 徽标：恢复且草稿在场才渲染，清稿走 store
  assert.match(page, /ruleDraftStore\.restored && draft !== null \? \(\s*<DraftBadge/, '恢复徽标缺场或条件错误');
  assert.match(page, /restored=\{ruleDraftStore\.restored\}/, 'DraftBadge 缺 restored prop');
  // 切换来源=显式弃稿（连 sourceId 一起清）
  assert.match(page, /ruleDraftStore\.setValue\(\{ draft: null, sourceId: null \}\);/, '切源/重置未连 sourceId 一起清');
  // 陈旧草稿守卫：恢复出的 sourceId 不在来源列表 → 视为无草稿
  assert.match(page, /!sources\.some\(\(item\) => item\.sourceId === ruleDraftStore\.value\.sourceId\)/, '缺陈旧草稿守卫');
});

test('R39: 规则 yml 复制体带来源标注头（sourceId + ISO 时间；草稿态注明未保存）', () => {
  // 裸 yml 贴到群聊/文档后没人知道属于哪个来源、何时复制、是否草稿——排查错配
  // 最贵的三个问题。标头只在前端复制处拼：后端 matchRuleYaml 是接口契约
  //（渲染实现被接口与测试共用），动它会波及消费者。
  assert.match(
    page,
    /function stampRuleYaml\(sourceId: string, body: string, isDraft: boolean\): string/,
    '缺标注头拼装函数——标注必须集中一处，两个复制出口共用',
  );
  // 2026-12-02 时间单源：可见时间一律走 utils/datetime（此处 formatEpochMillis 本地口径，
  // 与全局时间呈现同语言）；这里锁「标头含 sourceId + 单源时间」，不锁旧的内联 ISO 表达式。
  assert.match(
    page,
    /# source: \$\{sourceId\} · 复制于 \$\{formatEpochMillis\(Date\.now\(\)\)\}/,
    '标注头缺 sourceId 或单源时间（formatEpochMillis）',
  );
  // 草稿标注是条件拼装：生效值复制体不得带「未保存草稿」字样（带了反而误导）
  assert.match(page, /if \(isDraft\) \{\s*header\.push\('# 含未保存草稿'\);/, '草稿标注不是 isDraft 条件拼装');
  // 两个既有复制出口都必须走标注头：生效值 isDraft=false / 草稿 isDraft=true
  assert.match(
    page,
    /stampRuleYaml\(selected\.sourceId, selected\.matchRuleYaml \?\? '', false\)/,
    '「复制生效的 yml」没走标注头拼装',
  );
  assert.match(
    page,
    /stampRuleYaml\(selected\.sourceId, draftToYaml\(selected\.sourceId, draft as RuleDraft\), true\)/,
    '「复制改后的 yml」没走标注头拼装，或没标草稿态',
  );
});

test('扫描状态点并入 .infra-dot 通用件（R65 批接）：四态映射 ok/warn/err/基础灰，页内私有族退役', () => {
  // 2026-11-19 R65：polish.css 建了跨页通用状态圆点（ok/warn/err/灰四色，色值走
  // --qh-* token）。本页扫描状态点原是页内私有 .sources-row-dot（6px）——跨页状态点
  // 逐页自造会漂成两种径两种色，并入通用件后红绿色盲的冗余色标（色块+文字双通道）
  // 与资源面板/连接页同径同色。色仍由 scanTone 判定（同源），字面差异在这里吸收：
  // 'error'→'err'、'unknown'→基础类（灰档）。
  assert.match(packed, /functionscanDotTone\(status\?:string\|null\):string\{/, '缺 scanDotTone 档位映射函数');
  assert.match(
    packed,
    /returntone==='error'\?'err':tone==='unknown'\?'':tone;/,
    '四态映射不完整——error 必须落 err 修饰类、unknown 必须走基础类灰档',
  );
  // 类名拼装/渲染统一在共享件（components/infraDot + components/StatusDot），本页只留档位映射。
  // 注：packed 已压掉全部空白，标签名与属性之间不会再有空格（<StatusDottone=…/>）。
  assert.match(packed, /<StatusDottone=\{scanDotTone\(status\)\}\/>/, '图例点没有走共享 StatusDot');
  assert.match(packed, /<StatusDottone=\{scanDotTone\(item\.scanStatus\)\}\/>/, '行内点没有走共享 StatusDot');
  // 私有族退役必须干净：源码零残留（否则 deadStyleSelectors 会抓死样式，这里前置钉死）。
  // css 侧按「规则声明」形态断言（.sources-row-dot 后跟空白/花括号）——css 变量
  // 未去注释，退役说明注释里的类名字面量不算残留。
  assert.ok(!packed.includes('sources-row-dot'), '页内仍残留 sources-row-dot 私有类消费');
  assert.doesNotMatch(css, /\.sources-row-dot[\s.{]/, 'sources.css 仍残留 sources-row-dot 规则定义（迁移后即死样式）');
});

// ── 2026-11-20 板块打通批次（工蚁 W4）：截断 title / yml 着色 / 规则折叠 / 查连接 ──

/** 注释裁决的改写要在**原文**里核——page 已 stripComments，注释全被抹掉。 */
const rawPage = readFileSync(
  new URL('../src/pages/SourcesPage.tsx', import.meta.url),
  'utf8',
).replace(/\r\n/g, '\n');

test('截断 title 三处补全：来源名（内容错位修复）/ 契约栏头 / 规则值与命中字段全值', () => {
  // ① 来源名：b 行内是 ellipsis 的 sourceLabel，title 此前只写扫描状态（悬停看到的是
  //    另一个字段的内容）。title 必须先给全名，再拼扫描状态与最近成功时间。
  assert.match(
    page,
    /title=\{`\$\{item\.sourceLabel\} · \$\{scanLabel\(item\.scanStatus\)\}/,
    '来源名 title 没先给全名——还是只报扫描状态（字段错位）',
  );
  // ② 契约栏头：sources-contract-title 有 ellipsis（侧栏可拖窄到 260），title 补全名
  assert.match(
    page,
    /className="sources-contract-title" title=\{selected\.sourceLabel\}/,
    '契约栏头缺 title 全名',
  );
  // ③ 规则值：title 与行内渲染同一份 valueText（单一真相，不各拼一遍）
  assert.match(
    page,
    /className="sources-rule-value" title=\{valueText\}>\{valueText\}/,
    '规则值 title 没与行内同源',
  );
  // ④ 命中字段：KeyValueList 项标 mono: true 且内层 span 的 title 给 join 全串
  assert.match(
    page,
    /key: 'fields',[\s\S]{0,160}?label: '命中字段',[\s\S]{0,80}?mono: true,[\s\S]{0,120}?title=\{selected\.keywordFields\.length \? selected\.keywordFields\.join\(', '\) : undefined\}/,
    '命中字段项缺 mono 或 title 全值',
  );
});

test('契约/草稿 yml 着色：分词器唯一（CodeBlock 复用 classifyConfigLine）', () => {
  // 2026-11-26：页面不再内联行渲染器（ContractCodeLines 退役）；容器与三段着色
  // 收进共享 CodeBlock —— 分词器仍是 config-center 的纯函数，不得复制第二份。
  const component = readFileSync(
    new URL('../src/components/console/CodeBlock.tsx', import.meta.url),
    'utf8',
  );
  assert.match(component, /classifyConfigLine/, '共享 CodeBlock 没复用 classifyConfigLine');
  assert.match(page, /<CodeBlock[\s\S]{0,200}?text=\{selected\.contract\}/, '契约块没走共享 CodeBlock');
  assert.match(page, /lang="properties"/, '契约块没声明 properties 词法');
  // 两处（契约 + 草稿）同一组件；错误态仍给纯文案（提示语不是配置）
  assert.match(page, /plain=\{!!draftError\}/, '草稿错误态没有走纯文本分支');
  // 样式侧：三段 token 收编到共享类（infra-ddl-token-key/punct/val），值主色/键中性
  const css = readFileSync(new URL('../src/styles/control-plane.css', import.meta.url), 'utf8');
  assert.match(css, /\.infra-ddl-token-key \{\s*color: var\(--(?:qh|infra)-text-secondary\);\s*\}/, '键不是中性灰');
  assert.match(css, /\.infra-ddl-token-punct \{\s*color: var\(--(?:qh|infra)-text-tertiary\);\s*\}/, '分隔符不是最弱档');
  assert.match(css, /\.infra-ddl-token-val \{\s*color: var\(--(?:qh|infra)-primary\);\s*\}/, '值不是主色');
  assert.match(css, /\.console-code-line\.is-comment \{\s*color: var\(--(?:qh|infra)-text-tertiary\);\s*\}/, '注释没有弱化');
  assert.match(css, /\.console-code-line \{\s*display: block;\s*\}/, '行 span 不承担换行职责会丢行结构');
});

test('规则列表折叠：≥5 条默认收起为「N 条规则」摘要行（details/summary，无 JS 状态）', () => {
  assert.ok(packed.includes('constRULE_COLLAPSE_THRESHOLD=5;'), '缺折叠阈值常量（判定与文档共用，不许裸 5');
  assert.match(packed, /selected\.rules\.length>=RULE_COLLAPSE_THRESHOLD\?\(/, '缺阈值判定——长列表不折叠会占满首屏');
  // 2026-11-21 R161 B1（断言随迁）：details 带 open={deepLinkSourceId === selected.sourceId}
  // ——深链命中的来源初始展开（恒定布尔，非受控开关；用户手动收起后 React 属性 diff
  // 无变化不回写 DOM，不会被弹回）。仍是 details/summary 范式，无 JS 折叠状态。
  assert.match(
    packed,
    /<FoldSectionclassName="sources-rule-fold"summaryClassName="sources-rule-fold-summary"open=\{deepLinkSourceId===selected\.sourceId\}/,
    '收起态不是 details/summary 范式（或 B1 深链初始展开的 open 属性被改掉）',
  );
  assert.match(packed, /\{selected\.rules\.length\}条规则/, '摘要行没报条数');
  // 阈值以下直接平铺（不给短列表加无谓的折叠头）。
  // 2026-11-21 R161 B10（窗口随迁 300→500）：规则行多了「查资源」动作，
  // SourcesRuleList 的 props 多了 sourceId/onLookupResources 两行，折叠分支整体变长。
  assert.match(
    packed,
    /RULE_COLLAPSE_THRESHOLD\?\(<FoldSection[\s\S]{0,600}?\):\(<SourcesRuleList/,
    '阈值以下分支没走平铺列表',
  );
  // 展开态不持久化：折叠实现里不出现 localStorage（浏览便利不是用户偏好）
  const foldSlice = page.slice(page.indexOf('RULE_COLLAPSE_THRESHOLD'), page.indexOf('契约是去掉数据的声明原文'));
  assert.ok(foldSlice.length > 0, '折叠切片定位失败（页面结构变了，请随迁本断言）');
  assert.doesNotMatch(foldSlice, /localStorage/, '展开态被持久化了——克制');
  // CSS：折叠头与 guide 折叠同语言（焦点环 + 展开三角）
  // 2026-12-02 折叠块单源：焦点环与 › 指示符收进 polish.css .infra-fold*（sources.css 只留上距）。
  const polishCss = stripComments(readFileSync(new URL('../src/styles/polish.css', import.meta.url), 'utf8'));
  assert.match(polishCss, /\.infra-fold\[open\] > summary\.infra-fold-summary::before \{ transform: rotate\(90deg\); \}/, '展开指示符缺失');
  assert.ok(polishCss.includes('summary.infra-fold-summary') && polishCss.includes(':focus-visible'), '折叠头缺键盘焦点环');
});

test('规则字段名补等宽：sources-rule-field 显式 mono（机器字段名，目录行同款）', () => {
  const block = /\.sources-rule-field \{([^}]*)\}/.exec(css);
  assert.ok(block, '缺 .sources-rule-field 规则块');
  assert.match(block[1], /font-family: var\(--qh-mono\)/, '机器字段名没有等宽字体');
});

test('Sources→连接中心两个入口都走 goConnectionsFromSources（统一出口，勿私拼 URL）', () => {
  // 2026-11-21 起同文件还有 →资源中心出口（goResourceLocatorFromSources），import 合并同源
  assert.match(page, /import \{ goConnectionsFromSources, goResourceLocatorFromSources \} from '\.\/crossModuleNav';/, '缺统一跳转出口');
  assert.match(page, /goConnectionsFromSources\(keyword, navigate\);/, '出口没接 postMessage+navigate 双轨 helper');
  // 规则项入口：折叠态/平铺态两个消费点都接 lookupConnections
  assert.equal((page.match(/onLookup=\{lookupConnections\}/g) || []).length, 2, '规则列表两个分支都要接 onLookup');
  // 规则值 → 检索词的取值策略集中在纯函数（数组取首项/无值不给入口）
  assert.match(page, /function ruleLookupKeyword\(/, '缺规则值→检索词的取值函数');
  // 来源行入口：行本体是 button，嵌套动作用 role=button 的 span + 阻断冒泡（否则先触发行选中）
  assert.match(page, /role="button"[\s\S]{0,400}?lookupConnections\(item\.sourceLabel\)/, '来源行缺次级入口或没走统一出口');
  assert.match(
    page,
    /event\.stopPropagation\(\);\s*lookupConnections\(item\.sourceLabel\);/,
    '行内入口点击必须阻断冒泡',
  );
});

test('旧裁决「不做跳转」已按 2026-11-20 用户令「板块信息打通」改写注释', () => {
  assert.ok(!rawPage.includes('不做跳转'), '「不做跳转」旧注释残留——裁决已被覆盖，留着会误导下一个人');
  assert.ok(rawPage.includes('板块信息打通'), '注释没说明新令（板块信息打通）');
  assert.ok(rawPage.includes('goConnectionsFromSources'), '注释没指向新出口 helper');
});

test('W20 每页一实心钮 + code-chip 套用：重新读取为 primary，hex/字段挂 infra-code-chip', () => {
  // 斥候G 双证审计 TOP5-2/TOP5-1：「重新读取」是本页唯一页级动作位，补实心对齐
  // links「+新增链接」/mcp「签发密钥」的每页一实心钮纪律；来源 hex 与匹配字段是
  // 列密集处标识，挂跨页 chip 原语（配方在 polish.css .infra-code-chip）——
  // 来源名 b 行是行卡标题，按克制原则不套（防满屏胶囊）。
  assert.match(
    page,
    /<Button\s+size="small"\s+type="primary"\s+icon=\{<ReloadOutlined \/>\}[\s\S]{0,120}重新读取/,
    '「重新读取」应为实心主操作（本页唯一实心钮）',
  );
  assert.match(page, /<em className="infra-code-chip" title=\{item\.sourceId\}>/, '来源 hex 标识未挂 infra-code-chip');
  assert.match(page, /className="sources-row-fields infra-code-chip"/, '匹配字段列未挂 infra-code-chip');
});

test('契约代码块展开出口：is-expanded 视口相对上限 + 记忆键 infra.sources.contractExpanded.v1', () => {
  // 2026-11-22 波14 W-A4：max-height 300 写死内滚对数百行契约 yml 只能逐段拖滚动条——
  // 展开档上限必须是 min(70vh, calc(100vh-128px)) 视口相对形式（CommandPalette 面板
  // 同式：100vh 减项兜壳头/页缘，防 sticky 侧栏顶出视口），写死第二个像素值即回潮；
  // 收起档 300px 基线不动（默认视觉零漂移）。
  const codeBlock = /\.sources-contract-code \{[\s\S]*?\n\}/.exec(css);
  assert.ok(codeBlock, '缺 .sources-contract-code 基础规则块');
  assert.match(codeBlock[0], /max-height:\s*300px/, '收起档 300px 基线被动——默认视觉必须零漂移');
  assert.match(
    css,
    /\.sources-contract-code\.is-expanded \{ max-height: min\(70vh, calc\(100vh - 128px\)\); \}/,
    '展开档上限必须是 min(70vh, calc(100vh - 128px)) 视口相对形式——写死第二个像素值即回潮',
  );
  // 两处代码块（契约骨架 + 规则 yml 草稿预览）同挂 modifier：同类名必须同行为，
  // 只挂一处会让「展开」在草稿预览上静默失效
  assert.equal(
    (packed.match(/`sources-contract-code\$\{contractExpanded\?'is-expanded':''\}`/g) || []).length,
    2,
    '契约骨架与规则 yml 预览两处 pre 必须同挂 is-expanded 出口',
  );
  // 记忆键读写同键 + '1'/'0' 载荷 + 默认收起（显式 '1' 是唯一展开真相，与 wrapLines 同款）
  assert.match(packed, /consolePrefsStorage\.getItem\('infra\.sources\.contractExpanded\.v1'\)==='1'/, '缺展开记忆读取（默认必须收起）');
  assert.match(packed, /consolePrefsStorage\.setItem\('infra\.sources\.contractExpanded\.v1',next\?'1':'0'\)/, '缺展开记忆写回（或载荷不是 1/0）');
  // 2026-11-22 波15 W-B1（断言随迁）：展开钮是 disclosure 不是二态开关——aria-expanded +
  // 「展开全部/收起」对齐 ResourceDistributionDrawers 矩阵展开钮（范式 B）
  assert.match(packed, /aria-expanded=\{contractExpanded\}/, '展开钮缺 aria-expanded（disclosure 语义，读屏才知道控制区开合）');
  assert.match(packed, /\{contractExpanded\?'收起':'展开全部'\}/, '展开钮文案未对齐范式 B（展开全部/收起）');
});

// ── 2026-11-22 波14 W-F11 任务1：目录行「扫描概况」格（sources 端点扫描三字段） ──

test('W-F11 扫描概况格：最近尝试相对时间 + 耗时人话 + 失败重试单源文案，三段缺席不渲染', () => {
  // 后端契约（InfrastructureSourceDescriptorVO 波14 W-J4）：lastAttemptAt/durationMillis/
  // resourceCount 未扫描或列缺席=null。目录行第 7 轨收三段中的前两段 + 波9 的
  // nextAttemptAt（失败退避重试）：
  // - 最近尝试走 RelativeTime（相对主文案 + title 绝对，全站口径），不是裸 formatDateTime
  assert.match(page, /<RelativeTime value=\{item\.lastAttemptAt\} \/>/, '最近尝试未走 RelativeTime（相对+悬停绝对）');
  // - 耗时走 formatDuration（ms→人话，与扫描态势区/快照回看同源）
  assert.match(page, /formatDuration\(item\.durationMillis\)/, '耗时未走 formatDuration 人话');
  // - 失败重试走 scanNextAttemptText 单源（近端「退避中，预计 N 分钟后」/远端「下次预计
  //   HH:mm」）——本页再拼一份重试文案就是两套词
  assert.match(page, /scanNextAttemptText\(item\.nextAttemptAt\)/, '重试文案未走 scanNextAttemptText 单源');
  // 诚实降级：三段各自由字段值门控（segments.push 都在 if 里），后端 null 时整段不渲染
  assert.match(page, /const segments: Array<\{ key: string; node: React\.ReactNode \}> = \[\];/, '缺段数组（缺席渲染无法门控）');
  assert.match(page, /if \(item\.lastAttemptAt\) \{/, '最近尝试段不受缺席门控');
  assert.match(page, /if \(typeof item\.durationMillis === 'number'\) \{/, '耗时段不受缺席门控');
  assert.match(page, /if \(retryText\) \{/, '重试段不受缺席门控');
});

test('W-F11 resourceCount 不进目录行：与「命中项」列（itemCount）同源，重叠只补缺的', () => {
  // 后端 VO 注释明示 resourceCount 与 itemCount「当前同源，但语义各自声明」——
  // 目录已有「命中项」计数列，再渲染一个同数是噪音。锁死负向：SourceScanCell 与
  // 目录行渲染处不得出现 item.resourceCount（详情/态势区未来要用是它们的落点）。
  assert.doesNotMatch(page, /item\.resourceCount/, '目录行渲染了 resourceCount——与命中项列同源重叠，按「只补缺的」裁决跳过');
});

test('W-F11 样式侧：扫描概况列存在 + 格样式存在（2026-12-01 收编统一引擎）', () => {
  // 2026-12-01：目录由自绘 grid（表头/行两处同模板）迁到统一表格引擎——
  // 「扫描概况列与表头同轨」这件事由引擎的列定义承担（一条 columns 声明，天然同轨），
  // 不再需要 CSS 双轨字面量对账。守卫改为：列定义在场 + 格样式在场 + 页面消费三个类。
  assert.match(page, /key: 'scan',[\s\S]{0,80}?title: '扫描概况',[\s\S]{0,40}?width: \d+/, '扫描概况列未在引擎列定义里');
  assert.match(css, /\.sources-row-scan \{/, '缺扫描概况格样式');
  assert.match(css, /\.sources-scan-retry \{ color: var\(--qh-warning\); \}/, '重试段未用琥珀告警族（与常规读数区分）');
  // 波15 W-B1：字号档与同排姊妹格对齐（mode/count 均 group=12px，原 tag=11px 行内低一档非对称）
  const scanBlock = /\.sources-row-scan \{([^}]*)\}/.exec(css);
  assert.ok(scanBlock, '缺 .sources-row-scan 规则块');
  assert.match(
    scanBlock[1],
    /font-size: var\(--infra-font-size-group\)/,
    '扫描概况格字号低于同排姊妹格（mode/count 均为 group 档）——同行字号非对称',
  );
  // 页面消费侧三个类都要真实出现（防死样式）：格子 + 分隔点 + 重试段
  assert.match(page, /className="sources-row-scan"/, '格子类未消费');
  assert.match(page, /className="sources-scan-sep"/, '分隔点类未消费');
  assert.match(page, /className="sources-scan-retry"/, '重试段类未消费');
  // 2026-11-26 §6.19：退避时刻只是调度输入，不是「到点必重试」的承诺——hover 必须说明。
  assert.match(page, /title="退避时刻仅供参考/, '退避时刻缺「仅供参考」口径说明');
});

test('目录快速筛选：可见入口、只缩目录、空态可清除（2026-12-02）', () => {
  // 此前目录只有 Ctrl+F 这个不可发现入口；数据一多就没有可用的定位手段。
  // 契约：入口可见、口径归一、读数带不被筛选污染、无命中有清除出口。
  assert.match(packed, /<SearchInput[\s\S]{0,220}?ariaLabel="筛选来源目录"/, '目录没有可见的快速筛选入口');
  assert.match(packed, /normalizedSourceQuery/, '筛选取值未归一（大小写/首尾空白会分叉）');
  assert.match(packed, /allOrdered\.filter/, '筛选没有基于全量排序集（必须只缩目录，不改数据源）');
  // 读数带是「全量登记」口径：筛选后 `已登记来源` 不得跟着缩水。
  assert.match(packed, /sources:allOrdered\.length/, '读数带被筛选污染（已登记来源应保持全量）');
  assert.match(packed, /没有匹配的来源/, '无命中时缺空态说明');
  // 2026-12-03 收编 ResetFiltersButton：文案在组件内单源，页面保留清除接线。
  assert.match(packed, /<ResetFiltersButton/, '无命中时没有一键清除');
  assert.match(css, /\.sources-dir-toolbar\s*\{/, '缺目录工具行样式（图例与筛选同一行）');
});

test('选中竖条必须挂在首格 td，而不是表格行 tr（tr 伪元素会生成匿名单元格）', () => {
  // 2026-12-03 实拍：`.sources-row.is-active::before` 在 Chrome 的表格修复里被当成
  // 一个匿名单元格，选中行整行右移 56px（P10 落进「来源」轨、末格 0 宽）。
  assert.match(css, /\.sources-row\.is-active > td:first-child::before \{/);
  assert.doesNotMatch(css, /\.sources-row\.is-active::before/);
});
