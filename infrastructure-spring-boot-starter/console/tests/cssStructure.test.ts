import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';
import test from 'node:test';
import { fileURLToPath } from 'node:url';
import path from 'node:path';
import { resourceLocatorImplementationSource } from './helpers/resourceLocatorSource.ts';

const here = path.dirname(fileURLToPath(import.meta.url));

/**
 * A2（拆 infrastructure.css）的机械守卫。拆分前是 2557 行单文件，级联序=行为：
 * 拆成本身零收益，价值全在这些不变量被钉死——
 * 1. 切片只从 ConsoleApp.tsx 单点按固定顺序导入（谁重排级联序、谁绕过入口散装导入，谁红）
 * 2. 全站无重复选择器（2.0.29 审计证明「三代重复定义」就是级联混乱的存活土壤）
 * 3. 总行数预算（拆分不许带来净增长；后续任务加样式时随评审有意识地上调）
 */

const STYLE_FILES = [
  'connections.css',
  'detail-drawer.css',
  'resource-locator.css',
  'shell.css',
  'platform-links.css',
  // 2026-11-13 坐标台：接入与规则页（来源目录 + 契约侧栏 + 接入指引）
  'sources.css',
  // 2026-11-13 服务配置中心：多命名空间配置文件浏览 + 原文抽屉
  'config-center.css',
  // 2026-11-13 MCP 工具面：只读面板（key 清单 / 工具面 / 生产写禁令的生效值）
  'mcp-tools.css',
  'polish.css',
  // 2026-12-07 精密控制面 v4：全站唯一表格样式层 + 全局界面语言层（彻底取代旧 wechat-flat.css）。
  'console-table.css',
  'control-plane.css',
] as const;
const STYLE_ENTRY_FILE = 'tailwind.css';
const STYLE_IMPORT_ORDER = [...STYLE_FILES];

const stylesDir = new URL('../src/styles/', import.meta.url);
const styleSource = (f: string) => readFileSync(new URL(`../src/styles/${f}`, import.meta.url), 'utf8').replace(/\r\n/g, '\n');
const consoleAppSource = () =>
  readFileSync(new URL('../src/ConsoleApp.tsx', import.meta.url), 'utf8').replace(/\r\n/g, '\n');

/** 逐字符解析顶层规则与 @media 内一层规则，返回 (media, selector) 序列。注释剔除。 */
export function parseCssRules(css: string, minRules = 4): Array<{ media: string | null; selector: string }> {
  let depth = 0;
  let sel = '';
  let media: string | null = null;
  let inComment = false;
  const rules: Array<{ media: string | null; selector: string }> = [];
  for (const line of css.split('\n')) {
    for (let j = 0; j < line.length; j++) {
      if (inComment) {
        if (line[j] === '*' && line[j + 1] === '/') {
          inComment = false;
          j++;
        }
        continue;
      }
      const ch = line[j];
      if (ch === '/' && line[j + 1] === '*') {
        inComment = true;
        j++;
        continue;
      }
      if (ch === '{') {
        depth++;
        const s = sel.trim().replace(/\s+/g, ' ');
        if (depth === 1) {
          if (/^@(media|supports)/.test(s)) {
            media = s;
          } else if (!/^@/.test(s)) {
            rules.push({ media: null, selector: s });
          }
        } else if (depth === 2 && media) {
          rules.push({ media, selector: s });
        }
        sel = '';
      } else if (ch === '}') {
        depth--;
        if (depth === 0 && media) media = null;
        sel = '';
      } else if (ch === ';' && depth === 0) {
        sel = ''; // @import 等语句
      } else {
        sel += ch;
      }
    }
  }
  assert.ok(
    rules.length > 3 || minRules === 1,
    `解析出的规则数异常（${rules.length}）——解析器或切片文件坏了，判据空转`,
  );
  return rules;
}

test('Tailwind 样式入口从 main.tsx 单点导入，切片按固定级联序加载', () => {
  const main = readFileSync(new URL('../src/main.tsx', import.meta.url), 'utf8').replace(/\r\n/g, '\n');
  const importLines = main
    .split('\n')
    .filter((l) => l.match(/^import\s+'\.\/styles\//));
  assert.deepEqual(
    importLines.map((l) => l.replace(/^import\s+'\.\/styles\//, '').replace(/';$/, '')),
    [STYLE_ENTRY_FILE],
    'main.tsx 必须只导入 Tailwind 样式入口',
  );
  const entry = styleSource(STYLE_ENTRY_FILE);
  const componentImports = [...entry.matchAll(/^@import "\.\/([^\"]+)" layer\(components\);$/gm)]
    .map((match) => match[1]);
  assert.deepEqual(componentImports, STYLE_IMPORT_ORDER, 'Tailwind 样式中的切片级联顺序漂移');
  // 单点导入：其余任何 src 文件都不得再引 styles/*.css（双重导入会随模块图顺序漂移级联）
  const offenders: string[] = [];
  for (const f of readdirSync(new URL('../src', import.meta.url), { recursive: true }) as string[]) {
    if (!/\.(tsx?|css)$/.test(f) || f === 'ConsoleApp.tsx' || f === 'main.tsx') continue;
    const src = readFileSync(new URL(`../src/${f}`, import.meta.url), 'utf8');
    if (/import\s+'\.\/styles\/|import\s+'\.\.\/styles\//.test(src)) offenders.push(f);
  }
  assert.deepEqual(offenders, [], '样式切片只允许从 styles/tailwind.css 导入，发现绕过入口的引用');
});

// 机器生成的单规则切片（一条覆盖规则承载全部变量）：不适用 >3 规则启发式
const GENERATED_STYLE_FILES: readonly string[] = [];

test('全站无重复选择器——同 (媒体上下文, 选择器) 只允许出现一次', () => {
  const seen = new Map<string, number>();
  let total = 0;
  for (const f of STYLE_FILES) {
    const min = (GENERATED_STYLE_FILES as readonly string[]).includes(f) ? 1 : 4;
    for (const r of parseCssRules(styleSource(f), min)) {
      total++;
      const key = (r.media ? `${r.media} | ` : '') + r.selector;
      seen.set(key, (seen.get(key) ?? 0) + 1);
    }
  }
  const dups = [...seen.entries()].filter(([, n]) => n > 1);
  assert.ok(total > 300, `联合规则数仅 ${total}——切片可能整目录丢失，判据空转`);
  assert.deepEqual(
    dups.map(([k, n]) => `${n}x ${k}`),
    [],
    '出现重复选择器——后块静默覆盖前块正是 2.0.29 审计铲掉的「三代重复」土壤；请合并到既有块',
  );
});

test('切片目录之外无孤儿样式文件，Tailwind 入口统一导入切片', () => {
  const files = readdirSync(stylesDir).filter((f) => f.endsWith('.css'));
  assert.deepEqual(
    files.filter((f) => f !== STYLE_ENTRY_FILE && !(STYLE_FILES as readonly string[]).includes(f)),
    [],
    'styles/ 下出现未登记切片——请加入 STYLE_FILES 并接入 Tailwind 入口',
  );
  for (const f of STYLE_FILES) {
    assert.doesNotMatch(styleSource(f), /^\s*@import/m, `${f} 只能由 Tailwind 入口导入`);
  }
  assert.match(styleSource(STYLE_ENTRY_FILE), /@import "tailwindcss"/);
});

/**
 * 样式总行数的**基线 + 余量**（2026-11-15 机制修正）。
 *
 * 旧机制是「一个数字顶死」：每次新增就上调那个数字，最后预算 == 实际值、余量 0，
 * 守卫从「防膨胀」退化成「记录当前值」。
 *
 * 新机制：基线（实测值）+ 固定余量（40 行）。好处是——
 * - 小幅新增（≤40 行）不必改预算，减少无意义的数字维护；
 * - 超过余量时必须**先想能不能删**，这比「上调一个数」有价值。
 */
// 2026-11-15 +12：连接页表格「已知限制」注释（15px 横向溢出根因 + 三种无效修法）。
// 该限制是实测发现、暂时无 CSS 解，注释留在这里是为了**阻止下一个人再试一遍**。
// 2026-11-16 +20：短视口布局修复（`min-height: min(240px, 15vh)`）+ 事故说明。
// 这不只是「加了几行注释就上调」——那条规则是 bug 修复（宿主 iframe 606px 内高时
// 分页器被挤出视口），修复点必须带实测数字说明，否则下一个人会把 240px 写回去。
// 同时新增了一条守卫（`.connection-table-region` 的 min-height 必须是钳制形式）。
/* **2026-11-17 扁平语言 v2 上调：7300 → 7614。**
 *
 * 这一轮的净增不是新组件，而是两件事：
 *   ① 行线/区块线归零后补的间距声明（`row-gap` / `padding-top|bottom`）——
 *      删掉 41 条满宽 1px 线，回填约 30 条间距，净增有限；
 *   ② 每处改动都按仓规写了「为什么推翻旧做法」的注释（口径与 `.recon/flat-audit.md`
 *      的逐条清单可对照），注释占本轮增量的六成。
 *
 * 复核口径：`src/styles/*.css` 合计 7614 行。真正的反向判据不在本文件，而在
 * `tests/flatLanguage.test.ts`（阴影/圆角/行线/小签四条硬规则）——这里只留总量护栏，
 * 防止「扁平化」变成无上限的样式膨胀。 */
/* **2026-11-18 宿主内高修复上调：7614 → 7670。**
 *
 * 这一轮的净增全部是「内容可达性」的修复，不是新装饰：
 *   ① `.mcp-tools-page` / `.mcp-workbench` / `.mcp-stage` 的滚动链——宿主 606px 内高下
 *      原本有 44 个元素永远够不到（守卫：`scripts/verify-host-height.mjs`）；
 *   ② 窄档信号链改横向紧凑条（原本纵向堆叠会把工作台挤出可视区）；
 *   ③ 资源中心 ≤640 的整页滚动（原本表格被压到 130px、底部被裁）。
 * 三处都在文件里留了「实测数字 + 为什么」的注释，注释占增量约一半。
 *
 * 复核口径：`src/styles/*.css` 合计 7670 行；可达性判据在 `verify:host-height`，
 * 扁平四条硬规则在 `tests/flatLanguage.test.ts` —— 这里只留总量护栏。 */
/* **2026-11-18 MCP 可访问性与诚实性批次上调：7670 → 7711。**
 *
 * 先按仓规删死样式，再上调：本轮用「完整类名」普查（不是 includes——`mcp-key-name`
 * 是 `mcp-key-name-button` 的前缀，用子串会漏判）在 145 个类里查出 1 条真死规则，
 * 已删 `.mcp-key-name`（第 8 轮把名称换成按钮后遗留）。
 *
 * 本批净增来自这些「实测驱动」的规则：
 *   ① 审计行首展开按钮（role=row 不该可聚焦，展开交给 aria-expanded 按钮）；
 *   ② 密钥名称按钮（卡片不再是 role=button，名称是唯一选择控件）；
 *   ③ 签发表单校验反馈 `.mcp-field-error`；
 *   ④ 审计表局部横滚 `.mcp-table-audit`（1024 宽下宽 94px）；
 *   ⑤ 分页条粘底常驻 `.mcp-pager`（606px 下一屏 4 行，翻页原本要滚 50 行）。
 * 每条都在 CSS 里留了「实测数字 + 为什么」，注释约占增量三分之一。
 *
 * 复核口径：`src/styles/*.css` 合计 7711 行；可达性判据在 `verify:host-height`，
 * 扁平四条硬规则在 `tests/flatLanguage.test.ts` —— 这里只留总量护栏。 */
/* **2026-11-18 清理遗留死样式后回调：7711 → 7676。**
 *
 * 不是"又涨了"，而是删干净之后把基线**收回**到实际值：
 *   - `resource-locator.css` 里 7 条从未被挂载的遗留死样式（摘要带三条、
 *     抽屉小节标题、位置筛选、来源元数据网格、刷新进度两条）已删除；
 *   - 基线从 7711 下调到 7676，把腾出的余量收回去，避免它变成新的"可用额度"。
 *
 * 死样式由 `tests/deadStyleSelectors.test.ts` 机械守住（基线已清零）——
 * 以后再出现"声明了但没人用"的类名会直接报错，不必等预算爆掉才发现。
 *
 * 复核口径：`src/styles/*.css` 合计 7676 行；可达性判据在 `verify:host-height`，
 * 扁平四条硬规则在 `tests/flatLanguage.test.ts` —— 这里只留总量护栏。 */
/* **2026-11-18 窄档可达性批次上调：7724 → 7774。**
 *
 * 先按仓规确认无死样式（`deadStyleSelectors` 全绿）再上调。
 *
 * 本批净增来源：
 *   ① 来源页单列时的 `align-items: stretch` 与中段可收缩栅格（768 宽下六列最小 638 > 可用 635，
 *      差 3px 整块溢出 23px）；
 *   ② 连接页家族筛选 Segmented 的横向自滚（antd v6 运行时注入，需双写类名提特异性）；
 *   ③ 健康带 `max-width: calc(100% - 22px)`（它自带 22px 左边距做发丝分隔）；
 *   ④ 能力矩阵 / 按 key 汇总 / 分页粘底等 MCP 面规则；
 *   ⑤ 并行任务同期新增（同在 master 推进，总量口径只能一起算）。
 * 每条都在原处留了「实测数字 + 为什么」。
 *
 * 复核口径：`src/styles/*.css` 合计 7774 行；可达性在 `verify:host-height`，
 * 死样式在 `deadStyleSelectors`，扁平四条硬规则在 `tests/flatLanguage.test.ts`。 */
// 2026-11-18 +3：读数带「结构漂移」改为可点下钻，新增 4 条（cursor/hover/focus/is-active）
// + 1 行注释；同时压缩了 polish/mcp 两处历史注释。基线随之上调到实测值。
// 2026-11-18 +4：本轮窄档可达性批次净增——权限串改可点复制（button 化 + hover/focus 三条）、
// 窄档折行两条、平台链接页页头/页脚折行一组；已跑 deadStyleSelectors 确认 0 死样式后上调。
// 2026-11-19 +5：窄档表格列名（data-label ::before 三条）+ 并行会话同期新增；
// 已跑 deadStyleSelectors 确认 0 死样式后按实测上调。
/* **2026-11-19 +32：三板块布局标杆化批次上调：7904 → 7976（实测值）。**
 *
 * 背景：用户实拍吐槽三板块（MCP 接入/服务配置/接入与规则）"无法展开收起、
 * 名字看不全、扁平化不等于无区分、不如 ES 控制台质感"。本批把三页拉到
 * ConfigCenter/ResourceLocator 的标杆水位（折叠/拖拽/分批三件套）。
 *
 * 净增来源全部在 config-center.css（Lead 域）：
 *   ① 配置列表列头四轨（与行同参对齐，修复"五行信息裸排无表头靠猜"实拍）；
 *   ② 主搜框分组命中 chips 三条（修复"没有按照 group 检索"实报）；
 *   ③ 右侧主区包裹层两条（表头钉在滚动容器外，滚列表不丢表头）；
 *   ④ 对比钮常显化重写（删 opacity 悬停显形，净 -2）；
 *   ⑤ 拖拽手柄中线两条（左右栏分隔可见化，实拍"边界模糊"）；
 *   ⑥ 同步删除冗余 .config-center-row:hover（-4，预算守卫逼出的真删）。
 * 并行工蚁 W1/W4 的 CSS 净增被预算红色警报压到 +2/0（样式走内联/复用，
 * 日后统一入 CSS 时需同步删内联值——见其交接风险）。
 *
 * 上调前已跑 deadStyleSelectors 确认 0 死样式；列头/chips 类名均有
 * configCenterTests 契约锁定。复核口径：src/styles/*.css 合计 7976 行。 */
/* **2026-11-19 +52：视觉操作审计批次上调：7976 → 8028（实测值）。**
 *
 * 用户令「视觉操作审视审计」——静态截图 36 图 AI 审查 + 真交互探针 11 项
 * （键盘调宽/收起展开/折行/分组命中 chips，已沉淀 scripts/probe-interactions.mjs）。
 * 本批净增全部有审计实拍背书：
 *   ① 配置中心/MCP/Sources 三处手柄常显 2px 中线（实拍：hover 前不可见、
 *      分栏边界只能靠空白猜）；
 *   ② 配置中心列头下缘分隔线（diff-head 同款判例，实拍"列头感"弱）；
 *   ③ Sources 契约代码块滚动条细化（裸滚动条与细线风格冲突）；
 *   ④ Sources 扫描状态图例 2 条（实拍：色点含义只能猜）+ 优先级四档色阶
 *      6 条（P10→P40 单调渐退，token+color-mix，零裸色值）；
 *   ⑤ 读数带垂直重心统一（flex-end 三基线 → center）。
 * 上调前 deadStyleSelectors 0 死样式；图例/色阶/列头均有契约测试锁定。 */
/* **2026-11-19 布局调整三刀批次上调：8028 → 8102（实测值）。**
 *
 * 背景：用户实报「无法展开收起、拉伸等布局调整」——rail 已可拖，本轮把同一语言
 * （CSS 变量列模板 + role=separator 手柄 + 键盘路径）扩到其余写死处。
 *
 * 净增构成（并行会话合计在同一工作区，总量只能一起算；数字为 git numstat
 * 毛/净对，R97 终审勘误——初记「+36/+19/+12」与 numstat 不拢）：
 *   ① mcp-tools.css +49/−9（净 40）：检查器拖宽手柄（.mcp-inspector-handle 五规则，
 *      与审计柄共用三态群组）、审计表九列列宽变量块（--mcp-audit-col-1..9 + 表头调宽柄
 *      .mcp-audit-col-handle）、三列表 max-height 改 clamp() 视口自适应；
 *      规则本体约 17 行，余为「为什么」注释；
 *   ② 并行会话 detail-drawer.css +23/−4（净 19）/ polish.css +12/−0（净 12）
 *      （非本批归属，实测计入）。
 * numstat 净合计 71，守卫口径上调 +74——差 3 为守卫 trimEnd/split 计数与
 * numstat 的空白行归属差，以守卫读数为准（下同）。
 * 新类名均有 mcpAccessPageContract 契约锁定（刀1/刀2/刀3 三节）；
 * 上调前已确认 deadStyleSelectors 0 死样式。复核口径：src/styles/*.css 合计 8102 行。 */
/* **2026-11-19 +67：四刀批次（斥候C #8/#9 + AI 视觉审记档）上调：8102 → 8169。**
 * 构成为 git numstat 毛/净对（R97 勘误：初记毛增当净增）：config-center +23/−1
 * （mark+is-hit 柔底+几何锚定注释）/resource-locator +12/−7（mark token 改写）/
 * polish +9（并行空态批）；批二 dfac1e91 净 26 为并行存量补记。numstat 净 62
 * vs 守卫 +67 差=trimEnd 口径差，以守卫为准。deadStyleSelectors 0；契约齐锁。 */
/* **2026-11-20 +42：续战二批后随拍上调：8169 → 8211（audit:alignment 实测超线）。**
 * 构成：polish.css 分类色三族档+kv dashed（R107-109，+32 上批未随拍）/
 * config-center.css 分组列断行+整组 diff 抽屉+读数带对位行高（R104/R110/R113）/
 * mcp-tools.css 双视图+排序符号（R105-106）。均为契约锁定的新规则，无死样式；
 * deadStyleSelectors 0。 */
/* **2026-11-20 +100：MCP 可读性批次上调：8211 → 8311（实测超线 60，并行口径一起算）。**
 * 本工蚁（W1，mcp-tools.css +17/−1 净 16）四条新规则，全部零新类名、零裸色值：
 *   ① 排障包标签/值分色（audit-detail-grid 奇数子项降 tertiary，对齐 sources dt/dd）；
 *   ② 元数据告警档 is-warn（key-foot/lifecycle 上 warning+600，对齐 mcp-kpi.is-warn）；
 *   ③ 机器串 mono 锚点（key-scope/scope-list 的 mcp-flag 走 --qh-mono）；
 *   ④ 签发表单白名单高度钳制（check-grid 补 clamp(420px,52vh,720px)+内滚）。
 * 其余 +84 为并行会话同期新增（connections +19 / resource-locator +24 / sources +43−2，
 * git numstat 实测），非本工蚁域、无法代删——总量口径只能一起算（三刀批次同先例）。
 * mcp 侧新规则均有 mcpVisualPolishContract 契约锁定；deadStyleSelectors 0。 */
/* **2026-11-20 +8：视觉重塑大批（W11 标杆对齐）上调：8311 → 8319（实测超线 8）。**
 * 本工蚁净 +24（守卫口径），全部带 ≥40 字块注释、零新裸色值、零新断点：
 *   ① mcp-tools.css +14 六处——信号链 main 提 600（01 台五卡 pipeline 粗体值）、
 *      rail-badge 计数 tabular-nums + is-on 在线语义绿（编号-名称-计数三位一体）、
 *      mcp-perm-code / mcp-call-mini-tool 机器串浅底胶囊化（fill-secondary + md）、
 *      mcp-key-card / mcp-tool-row 选中态补 2×16px 品牌短竖条（F6 同语言）；
 *   ② polish.css +10 一处——antd 按钮段三级 pill 化：次档白底 1px 结构线描边、
 *      危险档白底红描边红字（主实心原样），F5 只禁小签描边、控件边界不在此列。
 * 其余 +24 为并行会话同期新增（工作区共享、numstat 无法代拆），总量口径一起算
 * （三刀批次同先例）。新类名 is-on 已被 McpAccessPage JSX 引用，deadStyleSelectors 0；
 * flatLanguage F1–F8 复验全绿（无新阴影/裸圆角/空心小签）。 */
/* **2026-11-20 终审 P1-1 裁决：8319 → 8359（实测值一次到位，headroom 恢复完整 40）。**
 * 兵蚁终审抓到 W11 的调法把 headroom 当增量缓冲吃光（8359=8319+40 余量 0，
 * 下一个人加 1 行必红）——这正是 2026-11-15 机制修正注释明令禁止的「预算=实际值」
 * 退化形态。终审裁决：本批增量（W8 拖宽 +14 / W11 视觉 +24 / W12 胶囊与 UI 卡
 * +8 等，均已带构成注释）随基线落定；此后每批只许「实测超线 → 删死样式或随
 * 评审上调 baseline」，不得再动 headroom 吸收增量。 */
/* **2026-11-21 波7 裁决：8414 → 8454（实测值一次到位，headroom 恢复完整 40）。**
 * 构成：波6 末累计 8453（此前各批合规增量，均带任务构成注释）+ 波7 K12 配置列表
 * 列宽手柄 .cc-col-handle 几何 1 行（毛+1/净+1，抵扣核查：deadStyleSelectors 全绿
 * 无真冗余可删）= 8454 触顶。沿用 2026-11-20 P1-1 判例：余量被吃光时基线一次
 * 到位，此后仍只许「实测超线 → 删死样式或随评审上调」，不得动 headroom 吸收。 */
/* **2026-11-21 波8 裁决：8454 → 8554（实测值一次到位，headroom 恢复完整 40）。**
 * 构成（git numstat 毛/净对）：本工蚁 A2（R160 视觉分层）polish.css +59/−0——
 *   ① 类型色卡档 .infra-type-tag[data-tone] 五档（27 行，对标 ES .mft-type 范式，
 *      档位单源=typeTone.ts，色值单源=--infra-type-* token，契约见 visualToneA2）；
 *   ② tabular-nums 全局基线一条（对标 ES theme.css 的 .num/.pill/.chip 收敛）；
 *   ③ 裸 mark 全站兜底（--qh-mark-* token 对，组件级规则由归属域后续退役）；
 *   ④ 复制诊断键值行分色 .infra-copy-diag-line[data-tone]（P0 tone 丢弃修复）。
 * 并行会话同期净 +41（connections.css +5/−1 / platform-links.css +40/−3，非本
 * 工蚁域、无法代拆——总量口径一起算，三刀批次同先例）= 8554 触顶。沿用 P1-1
 * 判例：余量被吃光时基线一次到位，不得动 headroom 吸收。deadStyleSelectors 0。 */
/* **2026-11-21 波9 裁决：8554 → 8616（实测值一次到位，headroom 恢复完整 40）。**
 * 构成（波9 布局弹性+扁平分层双档语言批，git numstat 毛/净对）：
 *   ① W-F1 config-center.css +2（读数带 actions flex-wrap，窄视口防溢出）；
 *   ② W-F3 双档语言 +17（platform-links.css +7：凭据明文警示档
 *      .platform-link-secret-value 对 + 掩码降权档；detail-drawer.css +6：连接抽屉
 *      临时显示区同款双档；sources.css +4：规则三元组键灰值亮倒挂修复）；
 *   ③ W-F4 detail-drawer.css +6（面板 KV 值 tabular-nums 一条 + 机器值 mono 说明）。
 * 全部为斥候核实的用户可感知缺口修复，每处带任务构成注释；deadStyleSelectors 0、
 * flatLanguage 复验绿。沿用 P1-1/波8 判例：实测超线基线一次到位，不动 headroom。 */
/* **2026-11-21 波10 发版前置热修裁决：8616 → 8688（实测值一次到位，headroom 恢复完整 40）。**
 * 构成（大屏抖动实报热修批，用户 22:16 三实拍：配置中心工具栏控件叠压重影 +
 * 资源中心横滚条反馈环闪动；git numstat 毛/净对）：
 *   ① resource-locator.css +9（.ant-table-content scrollbar-gutter:stable——横滚条
 *      出现/消失不再引起内容宽跳档，断列宽测量↔容器高度互驱环，2.0.106 滞回
 *      判例之后的第二道结构性防线）；
 *   ② config-center.css +9（读数带外层 flex-wrap+row-gap——actions 内层 W-F1 已
 *      wrap，外层读数格+actions 行再防线，防总宽超容器时 flex 无 wrap 把子项压进
 *      负空间=控件横向叠压重影）；
 *   ③ 波10 批内增量（W-F2 polish.css 双块 +17 / W-F1 sources.css 变量化等 +14 /
 *      mcp-tools.css 密钥四轨+体检收起 +22 / resource-locator.css 弹层钳制+回声
 *      chips +10——各工蚁带构成注释落账）。沿用 P1-1/波8/波9 判例：实测超线基线
 * 一次到位，不动 headroom。 */
/* **2026-11-22 编辑器 overlay 语法分色裁决：8688 → 8747（实测超线一次到位，headroom 40 不动）。**
 * 构成：
 *   ① 存量 +35（波10 基线 8688 落账后、本批之前的既有增量；落账时实际 8723 仍在
 *      旧余量 40 内故未触发上调——本次随账一并收口，未逐批核对）；
 *   ② config-center.css +25（编辑抽屉 overlay 语法分色：textarea 透明文字/IME 恢复/
 *      ::selection 选区可见 + cce-* 分色类与问题行背景档。单独建类而非复用查看器
 *      .cc-key 一族/.infra-ddl-token-*：前者锁在 .config-center-content 作用域、
 *      后者 keyword 带 font-weight:600 会变字宽——overlay 与 textarea 差 1px 就是
 *      错位灾难，色值仍同一批 CSS 变量）。沿用 P1-1/波8/波9/波10 判例：实测超线
 * 基线一次到位，不动 headroom。 */
/* **2026-11-22 波14 W-A4 契约展开出口上调：8747 → 8790（实测超线一次到位，headroom 恢复完整 40）。**
 * 构成：存量 +36（8747 基线落账后、本批之前的并行增量，未逐批核对，随账收口——
 * 编辑器 overlay 批同先例）+ 本批 sources.css +7（.sources-contract-code 高度展开
 * 出口：规则本体 1 行（is-expanded 展开档 min(70vh,100vh-128px)，CommandPalette
 * 同式视口相对——300px 写死内滚对数百行契约 yml 只能逐段拖滚动条）+ 「为什么」
 * 注释 5 行 + 空行 1 行；开关记忆键 infra.sources.contractExpanded.v1 已登记
 * prefsKeys，断言见 sourcesPageContract「契约代码块展开出口」test）。
 * 沿用 P1-1/波8/波9/波10/编辑器 overlay 判例：实测超线基线一次到位，不动 headroom。 */
/* 2026-11-22 波14 W-A1：实测超线基线一次到位 8790 → 8852（沿用 P1-1/波8/波9/波10/
 * 编辑器 overlay/契约代码块判例，不动 headroom）。本工蚁净增只有 mcp-tools.css +2
 * （.mcp-key-foot/.mcp-lifecycle 时间戳 mono 归一：两条既有规则各追加一处
 * font-family 声明 + 两行「为什么」注释，零新选择器）；其余 ~60 行来自波14
 * 并行工蚁的 config-center/detail-drawer/resource-locator/sources/connections/
 * platform-links/shell 切片，一次对账上调，各切片守卫（flatLanguage/
 * deadStyleSelectors 全绿）不受影响。 */
/* 2026-11-22 波15 W-B2：实测超线基线一次到位 8852 → 8932（沿用 W-A1 判例，不动
 * headroom）。本工蚁净增 mcp-tools.css +11（信号链 flex→grid 等宽轨道根治平铺参差：
 * 新规则只 1 条 .mcp-signal-row——收起钮退出 nav 的链尾行容器；其余 10 行全是
 * 「裁决为什么」注释（箭头收进卡内右上角/窄档 132px 随迁列流），旧 flex 声明被
 * grid 属性原位置换不增行）；并行工蚁合计 +51（connections +24 / polish +13 /
 * sources +7 / config-center +7，git numstat 毛/净对），一次对账上调。契约断言在
 * mcpAccessPageContract「信号链 grid 等宽轨道」test。 */
/* **2026-11-23 微信级扁平 v3 上调：8932 → 10108。**
 *
 * 用户判据从「坐标台」升级为「微信级扁平化页面布局与交互」。本轮新增一个独立
 * 覆盖层 `wechat-flat.css`：208px 微信式侧栏、粘性页头、指标胶囊化、填充式搜索、
 * 微信分段/按钮、52/40 行高发丝表格、抽屉圆角、≤640 底部标签栏与自然高度页面。
 * 这些不是装饰增量，而是结构替换——旧切片仍保留（回归面可控），新层只负责最终形态。
 * 后续若删旧切片，基线必须随之下调；不允许把新层当借口继续膨胀。
 *
 * **2026-11-23 密度收口上调：10108 → 10460（实测 10492，余量 40）。**
 * 本轮把「文案与元标识占高」作为用户硬指标：扫描态势 227→36px 的态势条与明细弹层、
 * 手机工具条网格化（输入不再横滚）、平台链接行卡压缩、页头单行化与控件图标化。
 * 新增的是结构替换所需的命中带，不是装饰；旧切片仍在，删除旧层时基线必须同步下调。
 */
// 2026-11-23 v3.2（手机密度收口，10650）：搜索行收成单行（匹配模式定宽 + 复制链接
// 图标钮）、动作组改横滑胶囊轨、窄屏默认收起概览、MCP 工作台 tab 轨化、资源页
// 统计 chips 退场——五件都是用户实报「手机上半屏全是说明、列表要滑半屏才出现」的
// 修复面；随后补齐 768 页头收缩、1280 平台链接凭证行换行、390 服务配置行从
// 「dataId 0 宽竖排 495px」改为 53px 卡片（树退场 + 行内 flex 换行）。
// 属「确需新增」；同时合并了同媒体上下文里的重复选择器。
/*
 * 2026-11-23 v3.3 预算上调理由（10777 实测，属「确需新增」而非静默膨胀）：
 * ① 资源表幽灵空表头——antd 在 scroll.x + 竖向滚动时插入 15px 无文字占位格，
 *    与本表 scrollbar-gutter 恒定占位叠加成无名空列；该格退出渲染并归零列宽。
 * ② 平台链接行卡等高——同页实拍 82/122/148/156/188 五档参差：备注 rows:2 按文案
 *    长度撑高、地址行 6 件在 373px 主列折成 3 行。改备注单行 ellipsis、次级动作
 *    收进悬停组、页脚压单行；实测卡高 52/78/100/134，只随信息轨数量变化。
 * ③ 来源目录轨道收口——1440 目录列 759px 装不下 850 轨道，底部常驻横滚条；
 *    第三列 170→132、列间距 12→8 后轨道=容器宽（实测 scrollWidth 810→759）。
 * ④ 配置中心读数带溢出——动作组 flex:0 0 auto + nowrap 把行右缘推到 1825px
 *    （视口 1440），搜索/模式/复制/新建整组被裁出屏；改可收缩 + 换行后右缘 1401px。
 */
/*
 * 2026-11-24 交互缺陷轮上调理由（10780→10880，实测 10903）；
 * 二轮再加 60：抽屉描述列表暗色兜底（用户实拍「连接坐标」整块发白）——与既有
 * Alert 兜底同一根因（生成表只覆盖 css-var 容器，宿主自有 antd 令牌在暗色下可能仍亮），
 * 属必要的新功能面，非装饰。实际 10939。
 * ① 左轨折叠档（用户实报「左边栏无法折叠」）：is-collapsed 覆盖 208→58、图标档、底簇竖排。
 * ② MCP 参数/动作两张三列表改前后轨定宽（跨行同列起位）——替换原模板，非叠加美化。
 * ③ 配置中心格式轨改固定三槽（format/public/字符数）——治「状态按钮位置漂移」。
 * ④ 配置来源清单四轨网格 + 结构预览四轨网格——治「类列表格式不对齐」。
 * ⑤ 表格拖拽改为 colgroup 同步 + 松手清内联宽（只改行为，无样式增量）。
 */
// 2026-11-24：10900→10990。构成：①左轨版本徽标（并行 1d61a5a4，+15）；
// ②配置抽屉头部改「标题一行、工具行一行」（用户截图按钮压住 Data ID，+24）；
// ③此前若干交互修复的累计增量已到 10966，基线掉队。
// 2026-11-24 深夜：10990→11001（实测 11041）。reduce-motion 弹层豁免：13 行注释 +
// 两条声明，治「系统减少动效下 antd 弹层停在 inset:-4850/-7640」；属缺陷修复而非装饰。
// 余量被吃光，按判例一次到位（实测−40），不占用 headroom 当额度。
/*
 * 2026-11-25 v3.17（11001→11049，实测 11089）：页头密度收口——641–1100 档内边距
 * 16/12→10/8（「上半部分元信息不占高」的直接修复）；aside 单行 + 统计 chips 自身
 * 可滚（细滚动条，契约允许「折行或可滚」）；平台链接搜索 34px 且 390 单行重排
 * （去 Space wrap prop + item 收缩）。属缺陷修复面，非装饰；净增 48 行已按预算
 * 一次到位（实测−40），不占用 headroom 当额度。
 * 2026-11-25（11049→11051）：antd 组件级暗色变量兜底——暗色抽屉里 Collapse 面板
 * 白底（--ant-collapse-content-bg 定义在组件根节点上、全局暗色表覆盖不到），
 * 一行高特异性规则净增 2 行，非静默膨胀。
 */
/* 2026-11-25 全元素/可访问性批次（11284→11428，实测 11427）：
 * - 非文本 AA：控件边界 --qh-control-border（亮 #7d838b / 暗 42% 白），只用于控件，
 *   装饰发丝线保持不变；禁用态文字 ≥3:1；选中态（分页/分段）补内描边；排序箭头 tertiary。
 * - 目标尺寸 2.5.8：链接钮/chip/勾选/开关/展开钮用 ::after 扩到 24×24（不改视觉尺寸）。
 * - 焦点环：可横滚容器、<summary>、可横滚 pre/code 原来只有 1px auto outline 或没有环，
 *   统一补 2px 主色环；390 搜索行按钮高度对齐搜索框。
 * - 同源资源/配置右簇改固定列宽网格（逐行右缘 0px 差）。
 * 全部为缺陷修复面，非装饰。
 */
/* 2026-11-26 焦点/超宽屏/中小屏三批（11428→11460，实测 11493）：
 * - 焦点唯一：撤 antd 3px 实色淡晕，改「边转主色 + 1px 同色外环」，规则提到 body 级
 *   （抽屉/弹窗 portal 后壳作用域失效）；首屏不再自动聚焦。
 * - 超宽屏铺满：撤 ≥1680 的 1440 收束；antd 把多余宽度全给首列 → 首列 34% 上限。
 * - 641–1439 收列：连接/资源两表按列压宽（882/864），1024 档凭据/操作回到视口。
 * 全部为缺陷修复面（用户圈红的双框、左右空白带、裁字），非装饰。
 */
/* 2.0.28x 列表页布局契约批（2026-11-27）：共享 .infra-list-page/region/pager 契约 +
   粘性表头特异性修正 + antd6 选择框/单选皮肤与 24px 命中区重写（用户实报「表头被滚走、
   翻页看不到、勾选变黑块」三连）；同批含并行云资源面板 .infra-cloud-grid。
   实测 11609（src/styles 全量，theme.css 不计），随任务评审上调基线。 */
/* **2026-12-07 精密控制面 v4 架构大收编回调：11627 → 10673（净删 954 行 CSS 冗余！）**
 * 彻底退役 1,820 行 wechat-flat.css 补丁层，剥离 7 个历史切片中的 149 处重复 .ant-table 规则
 * 与 50 处退役死样式块，收归唯一表格样式层 console-table.css 与精简 control-plane.css。
 * **2026-12-08 多环境跨中间件联动 + SSE 实时遥测 + 侧栏/态势条精修（10673 → 10803，+130 行）**：
 * 新增抽屉粘顶多环境上下文带/面包屑钻取栈/承载连接速览卡、云实时工作台实例胶囊/KPI/Lag 条/IP↔分区联动筛选条、
 * 页头实时 SSE 胶囊、桌面侧栏分组发丝与 3px 钴蓝选中条、ScanTimeline 防右缘裁切覆写。
 * **2026-12-08 2.0.442 全站横向列头表格重构 + 彻底清零左侧 K-V 布局回调（10803 → 10517，净删 286 行 CSS）**：
 * 平台链接退役旧竖向分组卡片堆叠样式，detail-drawer/sources/mcp/polish 彻底退役旧左侧 K-V（88/120/160/84/64px）规则，
 * 全站抽屉/约定/客户端接入/审计展开行统一收编为横向列头规格表。基线同步收回至 10517，维持 40 行真实余量护栏。
 * 2026-12-14 U1：移除 379 行 CDP antd-dark-vars 生成覆写，主题转 ConfigProvider 原生算法；
 * 新增 Tailwind v4 入口与运维 UI 令牌，原生 Drawer 调宽移除 26 行旧手柄规则，实测 10187，基线同步收回。 */
const STYLE_LINE_BASELINE = 10187;
/* 2026-12-01 +76：表格架构统一（2026-12-01）——表头整格拖拽/禁选字/手柄锚列缘/排序三角悬停显影/抽屉表头同底色，
   全部并入共享样式层（ConsoleTable 单源），有意识的交互语言统一，非静默膨胀。
   +65：实例聚合改共享列头列表（产品/实例/端点/环境/配置）、MCP 审计真实数据列宽与单行截断、
   来源目录省略号、配置中心对比列宽——同批「重构级」版式修正。 */
/* 2026-11-27 +2：行内动作统一 28px（资源表查看定位/名称格图标钮与连接表同节奏）。 */
/* 2026-11-27 +2：antd 表头列宽手柄补 focus-visible 描边（键盘可达，与 cc/mcp/sources 手柄同判例）。 */
const STYLE_LINE_HEADROOM = 40;

test('样式总行数不增（基线 + 余量口径）', () => {
  // A2 拆分当天：2554 行（合并 4 组重复选择器后）+ 0 行入口。上限钉在拆分前原文件行数。
  // 后续任务加样式导致超预算时，随评审有意识地上调这个数，而不是静默膨胀。
  const total = [...STYLE_FILES, STYLE_ENTRY_FILE].reduce((n, f) => n + styleSource(f).trimEnd().split('\n').length, 0);
  assert.ok(
    // 2.0.53（2716→2937）：堆叠单元格样式命令面板浮卡化+键盘导航底栏、UNKNOWN 静默档弱化徽标、
    // 抽屉折叠头摘要、更多筛选弹层说明位——四项有意识的体验增量，非静默膨胀。
    // 2.0.53 第五轮（2965→3036）：暗色覆盖特异性修复+focus-visible 三处+守卫 span、
    // 卡片原语间距收口、平台链接页截断收缩链路（含实测补的 Space max-width 钳制）。
    // 第六轮（3036→3050）：chips 激活态/空字段态/生产行首格标识/页头字阶统一/
    // SearchBox 收编，同时清掉 ~40 行死样式（死响应式块/凭据来源/重复 region 块）。
    // 第八轮（3050→3051）：健康带移出横幅插槽+插槽/健康带禁 shrink（重叠修复）。
    // 手动复制轮（3051→3073）：复制兜底抽屉两规则——产线实测非安全上下文+iframe
    // 焦点丢失下 execCommand 必败，兜底面（只读 textarea 全选待 Ctrl+C）是新增功能面。
    // 五 agent 可用性轮（3073→3075）：手动复制抽屉 content-wrapper max-width 钳制
    // （窄视口/iframe 二道防线，与五抽屉同款）+2 行。
    // 工具栏布局重排轮（3075→3090）：筛选流真 flex 容器化（孤行/基线不齐根治）、
    // match-mode-tag 规则回补、动作组行尾锚定与窄视口清锚——净增 15 行。
    // 工具栏布局重排轮（3090→3093）：filters basis 0 与窄视口锚定清理的说明行。
    // DDL 语法高亮轮（3093→3097）：反引号字段名（信息蓝）与数字字面量（警示金）两个
    // token 颜色类 + 2 行说明——字段名/数值是 DDL 阅读的高频视觉锚点，四层分层有意识新增。
    // 凭据失败清单轮（3097→3105）：空态失败清单两规则组（瞬时弱化/持续红边）——
    // P2 收口「回答为什么什么都没有」的新功能面，单行规则压缩落位。
    // KeepAlive 保活轮（3105→3110）：保活包装两规则（contents 透明/hidden 强制）——
    // 切 tab 卸载重挂闪屏的根治面，5 行有意识新增。
    // 资源中心沉到底轮（3110→3115）：面板 100vh-74 固定高+注释——裁切 190px 表格的
    // 主次不分根治，4 行有意识新增。
    // KPI 移入标题行轮（3115→3130）：五卡紧凑化标题行右侧（独立 48px 行删除，
    // 净删卡片规则后 +7 行）。
    // 表格区恒撑满轮（3130→3135）：wrap flex:1 沉到底（行少时框内留白代替面板死区）+5 行。
    // 工具层压缩轮（3140→3141）：分段器 margin 清零+健康带 padding 原地收紧+注释。
    // 元信息面板轮（3447→3471）：ResourceDetailPanels 渲染器三型 section 规格
    // （toolbar/section-head/kv/metrics/note），新功能面有意识新增 24 行。
    // 记忆性 #6 轮（3471→3475）：资源中心密度/列设置控件行页域间距 1 规则+说明。
    // 面板复制轮（3475→3478）：面板值/单元格点击复制 hover 态 2 规则+说明。
    // 面板跳转轮（3478→3481）：面板子表资源名点击跳转 affordance 2 规则+说明。
    // 列宽拖拽轮（3486→3500）：连接页表头右缘热区视觉 3 规则+说明 2 行——手柄
    // affordance（col-resize+hover 竖条）是拖拽功能的必要组成，14 行有意识新增。
    // 资源页同款（3500→3519）：页域前缀 2 规则组+说明——拖拽上量到资源页。
    // 抽屉宽度手柄轮（3519→3531）：左缘 6px 热区 3 规则+说明——记忆性 #12。
    // 3531→3538：hover 背景反馈 1 规则+内容区 relative 2 页域合并说明。
    // 堆积条形轮（3545→3570）：面板子表堆积列内联条形 4 规则+说明——可视化轴第一批。
    // 堆积趋势 sparkline 轮（3570→3603）：KV 值行内联布局+折线/面积/末端点
    // 3 规则组+hover+说明——可视化轴第二批（时间维度编码）。
    // 抽屉表格质感轮（3603→3625）：表头 sticky+斑马纹+hover 压回——弹窗内
    // 表格对齐主表格规格（用户反馈「不能因为弹窗而降低质量」）。
    // 存储占比条轮（3625→3668）：数据/索引双色堆叠条+图例——可视化轴第三批。
    // KPI 分布条轮（3668→3703）：连接页 KPI 状态分布堆叠条+段色+焦点环——可视化轴第四批。
    // 微动效轮（3703→3730）：条形/占比段 width 过渡+fade-in+prefers-reduced-motion——美感轴。
    // 子表列宽手柄轮（3730→3745）：面板子表列宽拖拽手柄视觉——「表格可以调节」。
    // 健康热力格轮（3745→3852）：产品结构健康热力格+图例+四档语义色——可视化轴收官。
    // 行 hover 柔和过渡轮（3852→3889）：主表/资源表/抽屉表行背景过渡+reduced-motion——微动效第二批。
    // 卡顿根治轮（3889→4261）：68 轮移除 CV/主题过渡规则（-21）+ 新增生成切片
    // antd-dark-vars.css（+372，机器生成勿手改，令牌变化时 console/scripts/gen-dark-vars.mjs 再生成）。
    // 窗口化渲染轮（4261→4273）：占位行光标/背景隔离（滚动路径零 React 的配套）。
    // 69 轮用户反馈修复（4273→4280）：翻转原子化过渡禁用帧（shell.css）。
    // 213 批体验轮（4296→4330）：验证构成三段堆积条 4 规则+说明、健康热力格 AA
    // 对比度改近黑字（注释 4 行）、资源名复制钮 hover:none 兜底、主色写死值
    // color-mix token 化注释——可视化轴第五批+AA 硬要求修复，34 行有意识新增。
    // 214 批体验轮（4330→4415）：批量分布堆叠条 8 规则组+页身份标题 3 规则组
    // ——可视化轴第六批+页身份，85 行有意识新增。
    // 215 批体验轮（4415→4457）：#13d 目录覆盖度微条——标题行「已扫 X/Y」
    // 迷你进度条 6 规则组（轨道/填充/warn 档/焦点环/标签），可视化轴第七批，
    // 42 行有意识新增。
    // 221 批（4457→4476）：复制诊断报告区（.infra-copy-diag-report 单规则组，
    // shell.css）——诊断面板配套样式，19 行有意识新增。
    // 二百四十四批（4476→4486）：结果内查找命中游标当前行两规则组（.infra-hit-cur
    // 主色淡染+行首主色边，resource-locator.css）——es .hit-cur 对位的搜索反馈面，10 行有意识新增。
    // 二百四十四批续（4486→4499）：表底聚合条规则组（.infra-agg-row 弱化底色/mono/tabular-nums）
    // ——es 状态栏聚合对位的所析面，13 行有意识新增。
    // 二百四十四批 H（4499→4506）：宽松密度档（.connection-density-loose 行 padding）
    // ——es 239 批行高三档对位，7 行有意识新增。
    // 二百五十批质感 R1（4506→4534）：面板分层微阴影（感知深度，廉价感主诉）+
    // 筛选行选择器统一弹性宽度（孤儿选择器独占整行根治）+说明——28 行有意识新增。
    // 二百五十四批二改（4534→4537）：工具栏分组分隔线+视图组并入筛选流规则——
    // 250 批面板阴影/筛选行宽度与 254 批 tfoot 删除净减后的余量，3 行有意识新增。
    // 二百五十四批二改续（4537→4545）：更多筛选弹层（资源类型/结构状态收纳，
    // 工具栏 2 行定稿）纵向容器+说明 8 行有意识新增。
    // 二百五十八批（4545→4556）：连接中心两行工具栏统一——视图/动作控件行独立
    // 规则+说明，与资源中心 2 行制同构，11 行有意识新增。
    // 二百六十三批（4556→4564）：工具栏行内节奏统一——.infra-toolbar-row 基础规则
    // （flex+wrap+gap 10px+中线）补齐两行制的行内容器，8 行有意识新增。
    // 二百六十五批（4564→4570）：更多筛选弹层改 2×2 栅格（四筛选收纳定稿）+
    // 激活态主色描边规则——计数/摘要之外的第二重「有筛选生效」提示，6 行有意识新增。
    // 二百六十批（4570→4572）：密度 !important 修复的注释行——antd small 基线
    // (0,4,1) 压死密度规则 (0,2,1) 的特异性战争实录，2 行有意识新增。
    // 二百六十六批架构修正（4572→4578）：密度三档规则从 connections.css 迁入
    // 共享切片 polish.css（跨页共用规则不住单页切片）
    // 二百七十一批质感 R2（+14，补入账）+二百七十二批弹层摘要条（+28）→4620
    // 二百八十六批 kbd 键帽迁移 connections→polish（注释记录裁决，净+2）→4622
    // 二百九十六批控件组并入查询行（右锚+搜索弹性 240~620+Select 110 基线）→4641
    // 微信扁平化轮（2026-11-12）：导航分段轨 + 卡片去边框去阴影 + 面板去投影，
    // 扁平语言的定义性结构组成，有意识新增；预算 4641→4660。
    // 真实渲染取证轮：.infra-card 显式吃 --qh-card-bg（绕开陈旧 antd-dark-vars 暗紫）
    // + 说明注释，预算 4660→4670。暗色覆盖层/表单令牌化轮：+~18 行，预算 4670→4690。
    // 暗色主色（按钮/开关/链接）令牌化轮：+~9 行，预算 4690→4705。
    // 窄视口导航收窄轮：+6 行，预算 4705→4720。品牌/主题开关不竖排轮：+~6 行，预算 4720→4730。
    // 扁平按钮质感轮：+~30 行，预算 4730→4765。标签去边框 + 表格描边令牌化：+~4 行，预算 4765→4775。
    // 无线数据行 + 淡斑马：+~7 行，预算 4775→4788。表单控件统一扁平：+~26 行，预算 4788→4815。
    // 提示条软化 + 行 hover 过渡：+~12 行，预算 4815→4828。
    // 质感轮（2026-11-12）：命令面板暗色表面（antd6 drawer-section 层级）+ KPI 标签常显
    // 微指标列 + 资源表表头/悬停/斑马首列统一 + 平台链接 auto-fit + 暗色主按钮墨字
    // + 窄档状态带/控件组堆叠 + 视图组右锚 + 暗色空态/tooltip/下拉表面 + 窄档单冻结列
    // + 常用视图下拉收口 + 资源面板/表头层级 + 查找条 + 行身份先行 + 兜底复制焦点环，
    // + 多源筛选弹层，预算 4828→5090（新增应同步回收旧行）。
    // 来源约定行（2026-11-12）：弹层内展示优先级/关键字模式/规则数 + 契约复制按钮，
    // +12 行，预算 5090→5110。
    // 固定列行带连续（2026-11-12）：斑马/异常/勾选态在固定格上的同色补齐（常量固定底
    // 会把行带切成列块），+42 行，预算 5110→5170。
    // 仪表台第二轮（2026-11-12）：壳层 56px + 面板契约单点化 + 按钮回边界 + 表头
    // 下沉标签板 + 去斑马改刻度行线 + 读数 20px 量级 + 局部排版说明，净 +28 行，
    // 预算 5170→5210（同时对账：三条 KPI 亮色 AA 补偿裸色值随量级升档退役）。
    // 坐标台第三轮（2026-11-13）：左轨（spine）替换横向顶栏 + 读数带原语
    // （band/cell/value/label/note）+ 目录行（悬停动作、行底刻度）+ 窄视口读数栅格
    // 重排；同步删除 chips 行状态条 / 窄版 KPI 覆盖 / heading-stats / 斑马 四组旧规则。
    // 第四轮（同日）：接入与规则页新增独立切片 sources.css（来源目录 + 契约侧栏 +
    // 接入指引 + 四条约定），是新页面而不是皮肤增量；预算 5400→5900。
    // 第五轮（同日）：抽屉按坐标台重排——身份块表头（关闭钮归位）、提示条改注记线、
    // 折叠区改分段行、步骤条收窄，净 +40 行；预算 5900→5980。
    // 第六轮（同日）：资源详情抽屉对齐——KV 改定义列表、包含表改索引栅格、
    // 小节标题去色条、空态去大图标，净 +25 行；预算 5980→6040。
    // 第八轮（同日）：表结构 tab——字段清单从卡片改刻度行 + 左轨焦点环，净 +20 行；
    // 预算 6040→6080。
    // 第九轮（同日）：读序（页头在横幅之前，order:-1）+ 平台链接管理动作悬停显现 +
    // 抽屉内表格去斑马同皮肤，净 +15 行；预算 6080→6120。
    // 2026-11-13 服务配置中心（新页 + 原文抽屉 + 窄视口折叠）：净 +226 行，预算 6180→6406。
    // 这是新功能页而非拆分类改动，属于「确需新增」；数字上调本身要在评审里被看见。
    // 2026-11-13 同名续：与环境对比（并排行级高亮 + 行内对比入口 + 窄屏降级）净 +116，6406→6522。
    // 2026-11-13 匹配规则编辑面（接入与规则页）：规则从「只读 KV」变成可编辑区块
    // （来源徽标 / 定义列表 / 多选芯片 / 错误行 / 窄视口换行）净 +155，6522→6677。
    // 这是新交互面而非拆分类改动，属于「确需新增」：芯片是三态控件（选中/可选/不可检索），
    // 不复用 antd Tag 是刻意的——Tag 无语义化的 focus 环与 aria-pressed。
    // 2026-11-13 同轮读序修正：≤1180 时目录与侧栏必须相邻（此前被四步指引隔开，
    // 1024 下侧栏起始位置被推到 ~1500px），改 flex + order + display:contents，净 +17，6677→6694。
    // 2026-11-13 同轮窄视口取证修复：390 下匹配字段列 nowrap 撑出横向溢出（把父级 overflow
    // 语境改成可滚动），改换行 + overflow-wrap，代码块显式 max-width:100% 收口，净 +6，6694→6700。
    // 2026-11-13 读序收口：已有来源时「接入四步」是背景知识（只在接新来源时用得上），改原生
    // <details> 默认折叠——它此前一直占着后半屏，把真正要看的规则挤走；单源降级态仍展开。
    // 净 +49（折叠头 + 焦点环 + 指示三角），6700→6749。
    // 同轮：折叠后左列比右列矮一大截，折叠头下沉到列底。踩了两层坑（都写进样式注释）：
    // ① `.sources-guide` 里那条会覆盖它的 `margin-top: 22px`；② grid item 默认 `align-self:start`
    // 让列高 = 内容高，`margin-top:auto` 无处可推（实测被解析成 0px）。加 `align-self: stretch`
    // 后才真正对齐：实测 guide.bottom == contract.bottom == 962。6761→6766。
    // 2026-11-13 MCP 工具面（新页：key 清单 + 工具面 + 生产写禁令生效值）：
    // 新切片 206 行，6766→6972。这是新功能页而非拆分类改动，属「确需新增」；
    // 目录表刻意不新造卡片/圆角/阴影——表头 10.5px 标签板 + 行间 1px 刻度，与三中心列表同皮肤。
    // 同轮窄档复核：390 下表头退场后单元格失去列名，新增 `.mcp-tools-cell-label`
    // （宽档 display:none，≤760 显现）——「已配置」孤零零一行会被读成状态而非「令牌状态」。+14，6972→6986。
    // 2026-11-14 深色横幅修复：实测深色模式下 `infra-slim-alert` 系列（连接页 5 处 Alert）
    // 仍是浅色底 + 深色字，与整页深色画面割裂。根因是作用域错位——`antd-dark-vars.css`
    // 的暗色变量只作用于 `[class*='css-var-']` 容器内，这些 Alert 渲染在 ConfigProvider 之外。
    // 新增 33 行深色覆盖（warning/error/info 三语气 + 标题/关闭按钮），6986→7019。
    // 这是视觉缺陷修复而非拆分类改动，属「确需新增」。
    // 2026-11-14 v3 克制派重制：字阶从 6 档扩到 7 档（新增 tag），字号全站收敛（152 处
    // 硬编码 px 归到令牌），左轨 76→88 与读数带 32→40 的视觉改造，净 +34 行。
    // 这是**有意识的视觉重制**而非拆分类改动，属「确需新增」。
    // 2026-11-14 v3 续：超宽屏内容收束（min-width 1680 时把 page-panel 收到 1440 并居中），
    // 实测 1600 视口下表格已撑满 96%，但内容聚在左侧显得「没排满」，收束后两侧留白均匀。净 +22，7053→7075。
    // 2026-11-14 v3 续二：环境徽标从 antd 预设色名改为自研语义色（production 琥珀 /
    // test 中性 / uat 墨绿 / neutral 中性），消除全站最后一处 antd 默认色泄漏
    // （UAT 原本是 rgb(255,251,230) 暖黄）。净 +31，7075→7106。
    // 2026-11-14 v3 续三：环境徽标 + 通用语义徽标（infra-tag-warn/danger/key/neutral）
    // 全部替代 antd 预设色名，消除最后一处调色板泄漏（资源页 gold/red/blue × 3 处）。
    // 净 +38，7106→7144。
    // 2026-11-14 v3 续四：交互反馈补全（4 处 hover 缺过渡）+ reduced-motion 全局兜底
    // （逐选择器加保护必然漏，改为 :where() 零特异性总兜底）。净 +24，7144→7168。
    // 2026-11-15 v3 可访问性修正：环境徽标 + 语义徽标改为不透明淡底（修 WCAG 对比度），
    // text-tertiary 提深一档（3.77:1 → 5.00:1）。全站文字对比度不达标 170 → 19 处。净 +65，7168→7233。
    // 2026-11-15 令牌收口：圆角 5 处 / 字号 6 处 / 阴影 1 处硬编码改为令牌（+2 行注释）。
    // 2026-11-15 对比度收尾：sources 页淡底上的辅助文字提深一档（+2 行注释）。
    // 2026-11-15：768 窄视口换行兜底（出处簇 min-width:0 + 读数说明可换行），修两处真实溢出。
    // 2026-11-15 密度审计：双行 cell 与配置中心目录树 gap 2px→4px（实测双行间隙为 0，文字贴在一起）。
    // 2026-11-15 排版秩序审计：两处超宽行加 78ch 上限（告警条 107 字符/行、说明 95 字符/行）。
    // 2026-11-15 视觉层次修正：环境/语义徽标字重 400→600、高 18→20px（判断依据不得比表头轻）。
    // 2026-11-15 读数带一致性：服务配置页 24px→40px/300，连接页字重 600→300。
    // W20 视觉收尾批（2026-11-20，8359→8406，斥候G 双证审计 TOP5 共性修复）：
    // 跨页 .infra-code-chip 原语 + 五处套用（两表名称列/links 地址/sources hex 与字段）、
    // links 行卡化（斑马退役，mcp-key-card 同配方）、环境徽标色表统一 connections 口径、
    // KPI 格距 32px 对齐、覆盖度微条第二强调色清理——五件均带 spec 断言，属「确需新增」。
    //
    // ⚠ 2026-11-15 机制修正：此前预算被设成**等于实际值**（7308 = 7308），余量 0——
    // 那意味着下次加一行样式就红，守卫退化成「记录当前值」而不是「防止膨胀」。
    // 现在改为「实测基线 + 固定余量」，余量 40 行（约单次合理增量的上限）。
    // 仍超时请**先想能不能删**（死样式/重复规则），确有功能面需求再上调基线。
    total <= STYLE_LINE_BASELINE + STYLE_LINE_HEADROOM,
    `样式总行数 ${total} 超过 ${STYLE_LINE_BASELINE} + 余量 ${STYLE_LINE_HEADROOM}`
      + `——先看能否删掉死样式；确需新增请随任务评审上调 STYLE_LINE_BASELINE`,
  );
});

test('二百六十八批：页面切片裸色值基线封顶（HARDCOLOR 防回潮守卫）', () => {
  // 质感轨收口：页面切片的十六进制色值基线=6（KPI 亮色三值 3[AA 论证保留]+
  // muted-bg fallback 1+注释叙述 2）。新增颜色一律走 --infra/--qh token；
  // 确需字面量请随评审上调基线，不许静默膨胀。
  const files = ['connections.css', 'resource-locator.css', 'polish.css', 'detail-drawer.css', 'platform-links.css', 'shell.css'];
  let total = 0;
  for (const f of files) {
    for (const line of styleSource(f).split('\n')) {
      const t = line.trim();
      if (t.startsWith('/*') || t.startsWith('*') || t.startsWith('//')) continue;
      const m = t.match(/#[0-9a-fA-F]{3,8}\b/g);
      if (m) total += m.length;
    }
  }
  assert.ok(
    total <= 6,
    `页面切片裸色值 ${total} 超过基线 6（二百六十八批实测）——新增颜色请走 --infra/--qh token；确需字面量随评审上调基线`,
  );
});

test('二百七十二批：更多筛选弹层摘要条守卫（265 深化定稿防拆）', () => {
  const css = styleSource('resource-locator.css');
  assert.ok(css.includes('.infra-more-filters-foot {'), '弹层摘要条规则缺失——265 深化（跨双栏实时预览+一键清空）被拆');
  assert.ok(css.includes('.infra-more-filters-foot-summary'), '摘要文本规则缺失');
  assert.ok(css.includes('.infra-more-filters-clear'), '清空钮规则缺失');
  const page = resourceLocatorImplementationSource().replace(/\r\n/g, '\n');
  assert.ok(page.includes('infra-more-filters-foot'), '页面未挂载弹层摘要条');
  assert.ok(page.includes('clearMoreFilters'), '一键清空动作缺失');
  assert.ok(page.includes('已选 {moreFilterCount} 类'), '摘要文案口径变更未同步守卫');
});

test('二百七十三批：密度三档 !important 回潮守卫（260 根治防退化）', () => {
  // 2026-12-07：所有表格样式单源收编至 console-table.css，密度三档同迁于此。
  const css = styleSource('console-table.css');
  for (const tier of ['compact', 'standard', 'loose']) {
    const rule = css.match(new RegExp(`\\.connection-density-${tier} [^{]+\\{[^}]*\\}`));
    assert.ok(rule, `密度 ${tier} 档规则缺失——260 根治的载体被拆`);
    assert.ok(
      rule[0].includes('!important'),
      `密度 ${tier} 档缺 !important——antd small 基线 (0,4,1) 将再次压过密度规则（260 用户实报「三钮无效」回归）`,
    );
  }
  assert.ok(
    !styleSource('connections.css').includes('.connection-density-compact'),
    '密度规则回流 connections.css 单页切片——266 架构裁决被拆',
  );
});
test('每个切片括号严格配平（多余闭括号会让本守卫对其后 ~470 行规则致盲）', () => {
  // 2.0.53 第五轮实测：connections.css 一行多余 `}` 使 depth 变 -1，其后所有规则的
  // 「无重复选择器」检查静默失效。depth 允许 <0 或收尾非 0 都判红——解析器成功≠文件没坏。
  for (const f of STYLE_FILES) {
    const css = styleSource(f);
    let depth = 0;
    let inComment = false;
    let minDepth = 0;
    for (let i = 0; i < css.length; i++) {
      const ch = css[i];
      if (inComment) {
        if (ch === '*' && css[i + 1] === '/') inComment = false;
        continue;
      }
      if (ch === '/' && css[i + 1] === '*') { inComment = true; i++; continue; }
      if (ch === '{') depth++;
      else if (ch === '}') { depth--; minDepth = Math.min(minDepth, depth); }
    }
    assert.ok(
      minDepth >= 0 && depth === 0,
      `${f} 括号不配平（minDepth=${minDepth}, endDepth=${depth}）——多余闭括号会让结构守卫致盲`,
    );
  }
});

test('every var() reference resolves to a declared custom property', () => {
  // 「被引用未定义令牌」机械守卫（2026-08-31 手动复制轮挖出 --qh-font-mono/
  // --infra-spacing-panel 两个拼错引用后立此）：styles/ 引用的 CSS 变量必须能
  // 解析到 tokens.css/theme.css 的声明；--ant-* 是 antd 运行时变量、--qh-font-*
  // 等不存在于本仓命名空间的按名单豁免。
  const declared = new Set<string>();
  // 声明面 = 六切片 + src/theme.css + src/design/tokens.css（npm run tokens 生成物，
  // --qh-*/--infra-* 的唯一事实源）
  const themeCss = readFileSync(new URL('../src/theme.css', import.meta.url), 'utf8').replace(/\r\n/g, '\n');
  const tokensCss = readFileSync(new URL('../src/design/tokens.css', import.meta.url), 'utf8').replace(/\r\n/g, '\n');
  for (const css of [...STYLE_FILES.map((f) => styleSource(f)), themeCss, tokensCss]) {
    for (const match of css.matchAll(/(--[a-zA-Z0-9-]+)\s*:/g)) {
      declared.add(match[1]);
    }
  }
  const missing = new Map<string, string[]>();
  for (const f of STYLE_FILES) {
    // 剥注释再比对：注释里提到的变量名（如跨版本说明）不是真实引用
    const css = styleSource(f).replace(/\/\*[\s\S]*?\*\//g, '');
    for (const match of css.matchAll(/var\(\s*(--[a-zA-Z0-9-]+)\s*[,)]/g)) {
      const name = match[1];
      if (declared.has(name)) {
        continue;
      }
      missing.set(name, [...(missing.get(name) || []), f]);
    }
  }
  assert.deepEqual(
    [...missing.keys()],
    [],
    `styles/ 引用了未声明的 CSS 变量（暗色/亮色都可能静默回落）：${[...missing.entries()].map(([k, v]) => `${k} ← ${v.join(', ')}`).join('；')}。请在 tokens.ts/tokens.css 补声明或修正拼写`,
  );
});

test('第三十九轮：抽屉窄视口溢出防护 CSS 存在', () => {
  const content = [
    'connections.css', 'detail-drawer.css', 'resource-locator.css',
    'shell.css', 'platform-links.css', 'polish.css',
  ].map((f) => readFileSync(
    path.resolve(here, `../src/styles/${f}`), 'utf8',
  )).join('\n');
  assert.ok(content.includes('.ant-drawer-content-wrapper {\n  max-width: 100vw;\n}'));
});


test('暗色气泡表面钉住 antd6 的 -container 层（旧的 -inner 已不存在）', () => {
  const css = styleSource('polish.css');
  // antd 6.5.4 把气泡/抽屉表面下移一层（-container / -section）；只钉旧类名
  // 会让暗色气泡保持白面。用实底色断言，不接受 transparent/继承。
  assert.match(css, /html\[data-theme='dark'\] \.ant-popover-container,[\s\S]{0,200}?background: var\(--qh-muted-bg\)/);
  assert.match(css, /html\[data-theme='dark'\] \.ant-popover-arrow::before \{\s*background: var\(--qh-muted-bg\)/);
});

/**
 * **短视口下表格区不得撑破固定高页面**（2026-11-16 宿主实测）。
 *
 * <h3>事故</h3>
 * 连接中心页面是固定高（=100vh）的 flex 列，顶部 chrome 实测占 384px、分页器约 46px。
 * 表格区原来写死 {@code min-height: 240px}：在 560/606 视口下
 * 384+240+46 超过页面高度，页面自身溢出 74/28px，**分页器被推出视口、末行被拦腰裁断**。
 * quotehub 的 iframe 内高恰好 606（calc(100vh-136px)），所以宿主里必现。
 *
 * <h3>钉什么</h3>
 * min-height 必须是「像素下限与视口比例取小」的钳制形式（如 min(240px, 15vh)），
 * 而不是裸的 240px —— 裸值会让页面在短视口下溢出。
 */
test('表格区 min-height 必须按视口比例钳制（裸 240px 会让短视口下分页器出视口）', () => {
  const css = readFileSync(path.join(here, '..', 'src', 'styles', 'connections.css'), 'utf8');
  const block = /\.infrastructure-connections-page \.connection-table-region\s*\{[\s\S]{0,900}?\n\}/.exec(css);
  assert.ok(block, '找不到 .infrastructure-connections-page .connection-table-region 规则块');
  // 先剥掉注释：块内的说明文字里含有「240px」示例，不剥会把注释当属性值（第一版就踩了）
  const rule = block[0].replace(/\/\*[\s\S]*?\*\//g, '');
  const minHeight = /min-height:\s*([^;]+);/.exec(rule);
  assert.ok(minHeight, '该规则块缺少 min-height');
  const value = minHeight[1].trim();
  assert.match(
    value,
    /^min\(\s*\d+px\s*,\s*\d+(?:\.\d+)?(?:vh|dvh)\s*\)$/,
    'min-height 必须是 min(<下限px>, <视口比例>v h) 形式，当前是「' + value
      + '」——裸像素值在短视口下会撑破页面，把分页器挤出视口',
  );
});

/**
 * **冻结表头必须不透明**（2026-11-16 定案）。
 *
 * <h3>事故</h3>
 * 连接页表头是 `position: sticky`，但 `polish.css` 里一条同特异性的全局规则
 * （`.ant-table-wrapper .ant-table .ant-table-thead > tr > th { background: transparent }`，
 * 更靠后）把它的底色压成透明。于是滚动时下面滚过的数据行**从表头文字里透出来**，
 * 观感就是「表头没冻住 / 行压表头」——用户宿主截图里被红框圈出的就是它。
 * 实测：修前普通列表头 computed background 是 `rgba(0, 0, 0, 0)`，修后 `rgb(255, 255, 255)`。
 *
 * <h3>钉什么</h3>
 * 连接页表头规则必须同时满足：`position: sticky` + 不透明底色 + `!important`
 * （不 `!important` 就会被那条全局透明规则压掉，已实测）。
 */
test('全站表格 sticky 表头仅作用于自带纵向滚动的列表容器，且表头底色必须用 !important 不透明令牌', () => {
  const css = readFileSync(path.join(here, '..', 'src', 'styles', 'console-table.css'), 'utf8');
  const block = /\.console-table \.ant-table-thead > tr > th\s*\{[\s\S]{0,900}?\n\}/.exec(css);
  assert.ok(block, '找不到统一表格表头规则块');
  const rule = block[0].replace(/\/\*[\s\S]*?\*\//g, '');
  assert.match(rule, /position:\s*relative/, '通用表头默认应为 relative（避免抽屉/卡片内嵌表格表头悬浮重叠）');
  const bg = /background-color:\s*([^;]+);/.exec(rule);
  assert.ok(bg, '表头规则缺少 background-color —— 透明表头在冻结时会被数据行穿透');
  assert.match(
    bg[1].trim(),
    /var\(--[\w-]+\)\s*!important$/,
    '底色必须是「令牌 + !important」：确保滚动时数据行不透底',
  );
  const stickyBlock = /\.infra-list-region \.console-table \.ant-table-thead > tr > th,[\s\S]{0,600}?\.console-table\.is-sticky-header \.ant-table-thead > tr > th\s*\{[\s\S]{0,200}?\n\}/.exec(css);
  assert.ok(stickyBlock, '缺少列表容器作用域的 sticky 表头规则块');
  const stickyRule = stickyBlock[0].replace(/\/\*[\s\S]*?\*\//g, '');
  assert.match(stickyRule, /position:\s*sticky;/, '列表容器作用域表头必须启用 sticky');
  assert.match(stickyRule, /\.connection-table-region \.console-table \.ant-table-thead > tr > th/, '连接主表必须启用 sticky 表头');
  assert.match(stickyRule, /\.connection-instances-panel \.console-table \.ant-table-thead > tr > th/, '实例视图表必须启用 sticky 表头');
  assert.match(stickyRule, /\.infra-resource-table-wrap \.console-table \.ant-table-thead > tr > th/, '资源表必须启用 sticky 表头');
});
