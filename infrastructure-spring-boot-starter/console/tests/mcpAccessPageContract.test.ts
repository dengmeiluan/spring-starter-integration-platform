import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';
import test from 'node:test';

import { stripComments } from './helpers/sourceText.ts';

/**
 * MCP 接入控制台（五工作台）的机器守卫。
 *
 * <h3>为什么重写而不是删掉</h3>
 * 上一版（`mcpToolsPageContract`）守的是「只读工具面」：不回显 token、生产写必须显示成
 * 「禁止」、关闭/失败态如实说明。**那些断言全部继续成立**，只是页面从「一张看板」
 * 变成了「能签发/轮换/撤销 + 看审计」的控制台，所以要守的东西多了一层：
 * <ol>
 *   <li>五工作台固定且顺序固定（IA 就是产品承诺，少一个 tab 等于少一条入口）；</li>
 *   <li>信号链五节点与 tab 用**同一个 setter**——否则「点链路跳过去」是两套状态；</li>
 *   <li>一次性明文弹窗三铁律（maskClosable/keyboard/closable 全 false），
 *       少一条就是「明文可能被误关后再也拿不回来」；</li>
 *   <li>权限串门禁：无 `infra:mcp:key:issue` 时签发入口**不渲染**，而不是点了再 403；</li>
 *   <li>生产写禁令仍在页面上可见（硬不变量只能靠可见性证明它还活着）；</li>
 *   <li>零硬编码色值 / 零裸圆角字面量（扁平语言 v2 F4/F8）。</li>
 * </ol>
 *
 * 本仓测试是对**源码文本**做静态断言（不引 vitest / react-test-renderer），
 * 这是既有风格：读 .tsx 文本断言结构契约。
 */

/**
 * 页面源码**已剥注释**：本文件的守卫全是「读源码文本做断言」，而本仓的注释文化是
 * 「把为什么推翻旧做法写清楚」——同一段文字会同时出现在代码（该出现）与解释它的注释
 * （不该算数）里。2026-11-18 两天内因此误判三次（role="button" / 配置路径 / P3 字样），
 * 所以统一在入口剥一次，而不是每个断言各写一遍 `filter(...)`。
 */
const page = stripComments(
  readFileSync(new URL('../src/pages/McpAccessPage.tsx', import.meta.url), 'utf8').replace(/\r\n/g, '\n'),
);
const api = readFileSync(new URL('../src/api/mcp.ts', import.meta.url), 'utf8').replace(/\r\n/g, '\n');
const app = readFileSync(new URL('../src/ConsoleApp.tsx', import.meta.url), 'utf8').replace(/\r\n/g, '\n');
const css = readFileSync(new URL('../src/styles/mcp-tools.css', import.meta.url), 'utf8').replace(/\r\n/g, '\n');

/** 从源码里取 `const X: T[] = [ ... ];` 的那一段文本（够用即可，不求完整 JS 解析）。 */
function arrayLiteral(name) {
  const start = page.indexOf(`const ${name}`);
  assert.ok(start > 0, `找不到 ${name} 的定义——IA 定义被改名或删除了`);
  // 窗口 2026-11-20 从 4000 放到 8000：客户端名册扩到 20+ 家后数组本体已超 4000 字符，
  // 窗口太小会把尾部条目切掉（计数与字段检查都会咬错人）。
  return page.slice(start, start + 8000);
}

test('客户端配置使用 overview 的真实 endpoint，而不是写死 /mcp', () => {
  assert.match(api, /endpoint:\s*string/, 'McpOverview 缺 endpoint 字段');
  assert.match(page, /const configuredPath = overview\?\.endpoint \|\| '\/mcp'/, '页面没有优先使用宿主配置路径');
  assert.match(page, /return `\$\{origin\}\$\{contextPath\}\$\{endpointPath\}`/, 'context-path 与 endpointPath 没有组合成完整 URL');
  assert.doesNotMatch(page, /\/mcp\/sse|\$\{endpointUrl\}\/sse|HTTP \/ SSE/, '页面宣传了未实现的 SSE 端点');
});

test('资源面与提示词面在面板上可见（P3 已交付，不许再写“补齐后才有值”）', () => {
  // 2026-11-18：P3 把 resources/prompts 注册表落地了，但管理端 overview 一度没暴露，
  // 页面只好显示「—」并在备注里写「P3 协议面补齐后自动有值」——已经交付的能力
  // 在运维眼里等于不存在。这条守卫钉两件事：类型面有真字段、页面不再说那句过期的话。
  assert.match(api, /resources\?: McpResourceRow\[\]/, 'api 的 overview 缺 resources 类型');
  assert.match(api, /resourceTemplates\?: McpResourceTemplateRow\[\]/, 'api 的 overview 缺 resourceTemplates 类型');
  assert.match(api, /prompts\?: McpPromptRow\[\]/, 'api 的 overview 缺 prompts 类型');
  assert.doesNotMatch(page, /P3 协议面补齐后自动有值/, '页面仍写着「P3 补齐后才有值」——P3 已交付');
  assert.doesNotMatch(page, /P2 之前只有预览/, '页面仍写着「P2 之前只有预览」——P2 已交付独立审计');
  // 工具目录必须能看见资源与提示词（docs/MCP.md §8.1 的 IA）
  assert.match(page, /aria-label="资源与提示词"/, '工具目录缺资源/提示词区块');
  assert.match(page, /prompts\.length/, '工具目录没有渲染提示词数量');
});

test('留档读数在加载前不冒充「0 条」', () => {
  // 把「还没读」画成 `0 条` 会让运维以为客户端一次都没连上过；callsLoaded 就是这个区分位。
  assert.match(page, /const \[callsLoaded, setCallsLoaded\] = useState\(false\)/, '缺少 callsLoaded 显式位');
  // 2026-11-19：这里升级为**三态**——读取中 / 读不到 / 有数。原来只有前两态，
  // 「读不到」会被说成「读取中…」一直挂着（与 KPI 那个 500 故障同源）。
  assert.match(page, /callsLoaded \? `\$\{calls\.length\} 条` : \(callsLoading \? '读取中…' : '读不到'\)/,
    '信号链留档节点没有区分「读取中」「读不到」与「0 条」');
  // 2026-11-18：预取现在带作用域（裸调用会拉全部 key，与下拉显示不一致）
  assert.match(page, /void loadCalls\(selectedKeyId \?\? undefined\);/, '页面挂载时没有预取留档（信号链会长期停在读取中）');
});

test('排障段用真实端点，不许举例写死别的宿主路径', () => {
  // 实测缺陷：排障①原写「宿主 context-path 为 /quotehub 时完整地址是 /quotehub/mcp」，
  // 而 quotehub 实际是 /quotehub/infra-mcp —— 排障段写错地址是代价最大的错。
  // 判据要剥掉注释：解释「曾经写错什么」的注释不该被当成违规（守卫咬错人是另一种 bug）。
  assert.doesNotMatch(page, /完整地址是\s*\/quotehub\/mcp/, '排障段仍在举例写死 /quotehub/mcp');
  assert.match(page, /body: \(endpoint\) =>/, '排障段没有接收真实端点参数');
  assert.match(page, /\{item\.body\(endpointUrl\)\}/, '排障段渲染时没有传入当前端点');
});

test('宿主内高下内容可达：页面不滚、stage 内部滚', () => {
  // 实测缺陷（2026-11-18，quotehub iframe 内高 606px）：本页内容 838–1200px，
  // 而壳层 body 是 overflow:hidden 且禁止页面级滚动 → 606px 以下的内容永远够不到
  // （pageScrollable=false 且 stageScrollable=false，window.scrollY 恒 0）。
  // 修法是「页面 flex 列 + 100vh-budget + overflow:hidden，stage 承担滚动」，
  // 与资源中心同一套做法。三条缺一，滚动就不会真的发生。
  assert.match(css, /\.mcp-tools-page\.page-panel \{[\s\S]{0,260}?height: calc\(100vh - var\(--infra-shell-budget\)\)/, '页面没有按壳层预算给高度');
  assert.match(css, /\.mcp-tools-page\.page-panel \{[\s\S]{0,260}?overflow: hidden/, '页面级滚动没有关掉（设计纪律禁止）');
  assert.match(css, /\.mcp-workbench \{[^}]*grid-template-rows: minmax\(0, 1fr\)/, 'grid 行没被约束，stage 会跟着内容长高而不滚动');
  assert.match(css, /\.mcp-stage \{[^}]*overflow-y: auto/, 'stage 不是滚动容器');
});

test('页面客户端矩阵与 CLI 的 --client 清单必须一致', () => {
  // 实测漂移（2026-11-18）：页面列了 claude-code，CLI 只有 claude-desktop。
  // 用户照页面复制 `install --client claude-code` 会直接拿到「未知客户端」——
  // 两份硬编码清单就是两份事实，必须机械对账。
  const cli = readFileSync(new URL('../../mcp/infra-mcp-cli.mjs', import.meta.url), 'utf8');
  // 只取对象字面量开头的 `{ id: '...'`：页面里那条「MCP Server 不是客户端」是
  // 多行写法，天然不进集合（它是边界说明块，不是客户端）。
  const idsOf = (text) => [...text.matchAll(/\{ id: '([a-z0-9-]+)'/g)].map((m) => m[1]);
  const pageIds = [...new Set(idsOf(page))].sort();
  const cliIds = [...new Set(idsOf(cli))].sort();
  assert.ok(pageIds.length >= 12, `页面客户端矩阵只有 ${pageIds.length} 家——判据空转`);
  assert.deepEqual(
    cliIds,
    pageIds,
    '页面与 CLI 的客户端清单不一致：'
      + `仅页面 ${JSON.stringify(pageIds.filter((id) => !cliIds.includes(id)))}，`
      + `仅 CLI ${JSON.stringify(cliIds.filter((id) => !pageIds.includes(id)))}`,
  );
});

test('claude-code 给的是 mcp add 接入命令，不是 probe 诊断命令', () => {
  // 两个产品两种命令：Claude Code 用 `claude mcp add` 写配置；probe 只是自检。
  // 把 probe 当「客户端配置」给出去，用户会以为已经接入完成。
  const cli = readFileSync(new URL('../../mcp/infra-mcp-cli.mjs', import.meta.url), 'utf8');
  for (const [name, text] of [['页面', page], ['CLI', cli]]) {
    assert.match(text, /claude mcp add --transport http/, `${name} 没有生成 claude mcp add 命令`);
    assert.match(
      text,
      /client\.id === 'claude-code'[\s\S]{0,200}?claude mcp add/,
      `${name} 的 claude-code 分支没有优先于通用 probe 分支`,
    );
  }
});

test('审计行不重复显示同一事实，也不渲染空的可点控件', () => {
  // 实测噪音（2026-11-18，1440 截图）：IP 与主机相同时同一地址被画两遍
  // （"10.20.31.90 / 10.20.31.90"）；requestId 为空时仍是一个按钮，
  // 点下去复制空串——死控件比没有控件更糟。
  assert.match(
    page,
    /call\.remoteIp && call\.remoteIp !== call\.ip\s*\?/,
    'IP 单元格没有在 ip 与 remoteIp 相同时只显示一次',
  );
  assert.doesNotMatch(
    page,
    /call\.remoteIp && call\.ip\s*\?/,
    'IP 单元格仍是「两个都有就都画」——相同地址会重复',
  );
  // requestId：有值才给复制按钮，空值落纯文本
  assert.match(page, /call\.requestId \? \(/, 'requestId 为空时没有降级成纯文本');
});

test('首次使用空态必须给下一步，而不是只说「什么都没有」', () => {
  // 实测：空台账原本只解释「任何请求都会 401（fail-closed）」——说清了后果，
  // 但用户卡在「我该点哪」。空态至少要有签发入口（无权限时给权限串）。
  assert.match(page, /mcp-empty-block/, '密钥空态没有用「解释 + 动作」区块');
  assert.match(page, /签发第一把 key/, '密钥空态缺签发入口');
  assert.match(page, /canIssue \?/, '密钥空态的签发入口没有按权限串门禁');
  assert.match(page, /\{ISSUE_PERMISSION\}/, '无签发权限时空态没有点明需要的权限串');
  // 审计空态已经自带下一步（去 01 体检 / 去 03 配客户端），这条防止回退
  assert.match(page, /先去 01 跑一次体检/, '审计空态丢了下一步指引');
});

test('审计工具条不许有「看着能筛、其实是死的」控件', () => {
  // 实测（2026-11-18）：关键字框 `disabled value=""`、时间窗与状态两个 Select 都写死
  // value="all" 且没有 onChange——三个控件都能被点，但不会筛任何东西。
  // 死控件比没有控件更糟：用户会以为「没有匹配」或「筛选坏了」。
  assert.doesNotMatch(page, /disabled value="" \/>/, '审计关键字框仍是 disabled 死控件');
  assert.match(page, /const \[callKeyword, setCallKeyword\] = useState/, '审计关键字没有状态');
  assert.match(page, /const \[callWindow, setCallWindow\] = useState/, '时间窗没有状态');
  assert.match(page, /const \[callStatus, setCallStatus\] = useState/, '状态筛选没有状态');
  // 2026-11-18 筛选下推到服务端：断言从「有 useMemo 在客户端筛」改成
  // 「筛选真的下发了 + 渲染集合来自服务端结果」——本意是「控件不许是死的」，不是钉死实现。
  assert.match(page, /\.\.\.\(callStatus !== 'all' \? \{ status: callStatus \} : \{\}\)/, '筛选没有下发到服务端');
  // 表格与 KPI 都要读被筛选集合，否则筛了也看不出变化
  assert.match(page, /filteredCalls\.map\(/, '表格仍在渲染未筛选的 calls');
  // 「没有数据」与「没有匹配」必须分开
  assert.match(page, /没有命中/, '筛不到结果时没有说清「是筛选未命中」而不是「没有留档」');
});

test('宽审计表在表格内横滚，不推走整个 stage', () => {
  // 实测（2026-11-18，1024×768）：九列表比 stage 宽 94px，当时溢出交给 stage →
  // 横向滚动会把吸附的 stage 标题一起推走。宽表应在**自己**身上滚（同 antd scroll.x）。
  assert.match(css, /\.mcp-table-audit \{[^}]*overflow-x: auto/, '审计表没有局部横向滚动');
  assert.match(css, /\.mcp-audit-grid \{ grid-template-columns:/, '审计表格栅格定义被删了');
});

test('打开签发/编辑表单时要滚入视口，且不被粘性表头压住', () => {
  // 实测（2026-11-18，1440×606）：表单打开时 formTop=465、高 306 —— 落在折叠线以下，
  // 用户会以为「点了没反应」。第一版用 scrollIntoView({block:'start'})，结果表单顶部
  // 被 stage 的粘性表头压住（名称/角色/配额看不见），所以必须按表头高度手动算偏移。
  assert.match(page, /const formRef = useRef<HTMLElement \| null>\(null\)/, '缺表单容器 ref');
  assert.match(page, /stage\.scrollTop = Math\.max\(0, offset\)/, '没有按表头高度计算滚动偏移');
  assert.match(page, /querySelector\('\.mcp-stage-head'\)/, '没有读取粘性表头高度');
  assert.doesNotMatch(page, /scrollIntoView\(\{ block: 'start' \}\)/, '又用回了会被表头压住的 scrollIntoView');
  assert.match(page, /formNameRef\.current\?\.focus\(\{ preventScroll: true \}\)/, '打开表单没有聚焦名称输入');
});

test('撤销这类不可逆动作，确认框默认焦点必须在「取消」', () => {
  // antd 的 Modal.confirm 默认把焦点放在 OK 按钮上：打开后顺手回车就会撤销一把 key。
  // 撤销是**不可逆**的（文案自己写着），默认焦点必须落在取消上。
  assert.match(page, /撤销不可逆/, '撤销确认框没有说明不可逆——文案与焦点要同时成立');
  assert.match(
    page,
    /okButtonProps: \{ danger: true \},[\s\S]{0,200}?autoFocusButton: 'cancel'/,
    '撤销确认框没有把默认焦点放到「取消」',
  );
});

test('密钥卡片不许把卡片本身做成 button 再嵌套 7 个按钮', () => {
  // 实测（2026-11-18）：卡片是 role="button" tabIndex=0，里面又塞了
  // 前缀/复制 key/接入配置/审计/编辑/轮换/撤销 七个真按钮——嵌套交互是无效 ARIA，
  // 屏幕阅读器会把整卡读成一个按钮、把内层按钮读丢；Tab 次序也变成「卡 + 7 个」。
  // 正确做法：卡片是普通容器（保留鼠标点击），**名称**是唯一的选择按钮（带 aria-pressed）。
  // 判据要剥掉注释：解释「为什么不再是 role=button」的注释里就写着这四个字，
  // 不剥会把解释本身当成违规（守卫咬错人是另一种 bug）。
  const cardStart = page.indexOf('className={`mcp-key-card');
  assert.ok(cardStart > 0, '找不到密钥卡片');
  const cardSlice = page.slice(cardStart, cardStart + 700);
  assert.doesNotMatch(cardSlice, /role="button"/, '密钥卡片仍是 role=button（内部按钮会失去语义）');
  assert.doesNotMatch(cardSlice, /tabIndex=\{0\}/, '密钥卡片仍可 Tab 聚焦（与内部按钮抢焦点）');
  assert.match(page, /className="mcp-key-name-button"[\s\S]{0,160}?aria-pressed=/, '名称不是带 aria-pressed 的选择按钮');
});

test('审计行不许做成可聚焦行（table 模式下展开要有显式按钮）', () => {
  // 实测（2026-11-18）：行是 role="row" + tabIndex=0 + Enter/Space 展开，行内还有
  // requestId 复制按钮。role="table" 的 row 不该可聚焦（那是 grid 模式），
  // 且「可聚焦行 + 行内按钮」与密钥卡片同一个坑。
  const rowStart = page.indexOf('mcp-audit-grid mcp-audit-row');
  assert.ok(rowStart > 0, '找不到审计行');
  const rowSlice = page.slice(rowStart, rowStart + 500);
  assert.doesNotMatch(rowSlice, /tabIndex=\{0\}/, '审计行仍可 Tab 聚焦（与行内按钮抢焦点）');
  assert.doesNotMatch(rowSlice, /onKeyDown=/, '审计行仍自己处理 Enter/Space（应交给展开按钮）');
  // 展开必须由显式按钮承担，并被读屏识别
  assert.match(page, /className=\{`mcp-audit-expander/, '缺行首展开按钮');
  assert.match(page, /aria-expanded=\{expanded\}/, '展开按钮没有 aria-expanded');
  assert.match(page, /aria-controls=\{`mcp-call-detail-\$\{index\}`\}/, '展开按钮没有指向详情区的 aria-controls');
  assert.match(page, /id=\{`mcp-call-detail-\$\{index\}`\}/, '详情区没有对应 id');
});

test('签发表单要说清「还差哪一条」，而不是只把按钮置灰', () => {
  // 实测（2026-11-18）：提交按钮在三条件不满足时置灰，但只有一句静态说明
  // 「名称必填、至少 1 个工具、至少 1 个权限串」——用户得自己逐条比对。
  assert.match(page, /const draftMissing: string\[\] = \[\]/, '没有派生「还差什么」');
  assert.match(page, /draftMissing\.push\('名称'\)/, '缺「名称」判定');
  assert.match(page, /draftMissing\.push\('至少 1 个工具'\)/, '缺「工具」判定');
  assert.match(page, /draftMissing\.push\('至少 1 个权限串'\)/, '缺「权限串」判定');
  assert.match(page, /还差：\$\{draftMissing\.join/, '提示没有列出具体缺项');
  // 读屏要能听到条件变化
  assert.match(page, /role="status"/, '校验提示没有 role=status');
  assert.match(page, /aria-describedby="mcp-key-form-hint"/, '提交按钮没有把提示关联到自身');
});

test('客户端家数三处必须同一口径（边界说明卡不算客户端）', () => {
  // 实测（2026-11-18）：信号链写 16 家，左轨角标与矩阵表头写 17 ——
  // 因为 CLIENTS 里混着「MCP Server 不是客户端」那张卡。同一屏两个家数，读者只能猜。
  assert.match(page, /const CLIENT_COUNT = CLIENTS\.filter\(\(client\) => client\.snippet !== 'none'\)\.length/, '没有统一口径常量');
  assert.doesNotMatch(page, /CLIENTS\.length/, '仍有地方直接读 CLIENTS.length（会把边界卡算进家数）');
  assert.match(page, /`\$\{CLIENT_COUNT\} 家可选`/, '信号链没有读统一定义');
  assert.match(page, /`\$\{CLIENT_COUNT\} 家`/, '左轨角标没有读统一定义');
});

test('工具细粒度视图的选中态必须只亮被点的那一行', () => {
  // 实测（2026-11-18）：点「infra_resources search」，该工具的 refresh-single 也一起变选中态
  // ——因为细粒度行只记工具名。选中态不反映点击，等于骗人。
  assert.match(page, /const \[selectedAction, setSelectedAction\] = useState<string \| null>\(null\)/, '没有单独记录选中动作');
  assert.match(
    page,
    /activeTool\?\.name === tool\.name && selectedAction === policy\.action \? ' is-active' : ''/,
    '细粒度行的选中判定仍只看工具名',
  );
  assert.match(page, /setSelectedAction\(policy\.action\)/, '点细粒度行没有记录动作');
  // 分组视图（工具级）不受动作选中影响：否则从细粒度切回来时残留的 selectedAction
  // 会让所有分组行都不高亮（那是我第一版的回归）。
  assert.match(
    page,
    /activeTool\?\.name === tool\.name \? ' is-active' : ''/,
    '分组视图的选中判定被动作状态污染了',
  );
  assert.match(page, /setSelectedAction\(null\)/, '分组视图没有清空动作选中');
  // 右侧策略表要同步高亮同一动作
  assert.match(page, /selectedAction === policy\.action \? ' is-picked' : ''/, '右侧策略表没有同步高亮');
});

test('示例调用要跟着选中的动作走，且只有一份 JSON', () => {
  // 实测（2026-11-18）：示例固定取 actionPolicy[0]，选中 refresh-single 时示例仍写着 search。
  // 且同一份 JSON 在复制按钮与 <pre> 里各拼一遍——两处漂移只是时间问题。
  assert.match(page, /const sampleCall = useMemo\(/, '没有派生示例调用');
  assert.match(page, /selectedAction && activeTool\?\.actionPolicy\.some/, '示例没有优先采用选中动作');
  const occurrences = (page.match(/method: 'tools\/call'/g) || []).length;
  assert.equal(occurrences, 1, `示例 JSON 被拼了 ${occurrences} 遍——应共用 sampleCall`);
  assert.match(page, /copyText\(JSON\.stringify\(sampleCall, null, 2\), '示例 JSON'\)/, '复制按钮没有用同一份示例');
  // 2026-11-20：<pre> 升级为 JSON 着色渲染（renderJsonTokens 分词 + infra-ddl-token-*），
  // 意图不变——仍然只 stringify 这**同一份** sampleCall，不允许第二份手拼 JSON。
  assert.match(page, /<CodeBlock lang="json" text=\{JSON\.stringify\(sampleCall, null, 2\)\} \/>/, '示例代码块没有用共享 CodeBlock（同一份示例）');
});

test('「定位密钥」不许在台帐里找不到 key 时静默跳转', () => {
  // 实测（2026-11-18）：原先无条件 setSelectedKeyId(call.keyId ?? null) + 切页。
  // keyId 缺失时落到密钥页什么都未选中；key 已撤销/不在可见范围时同样静默——
  // 用户只能猜「是我点错了，还是这把 key 没了」。
  assert.match(page, /disabled=\{!call\.keyId\}/, '没有 keyId 时按钮仍可点');
  assert.match(page, /keys\.some\(\(key\) => key\.id === keyId\)/, '没有先确认台账里真有这把 key');
  assert.match(page, /这把 key 不在当前台账/, '找不到时没有说明原因');
  // 2026-11-19 R33：反馈已迁 notify 单源——断言从 messageApi.warning 改为 notify 在场
  //（这条 warning 没有行内承载，早退后 toast 是唯一反馈，必须钉住它仍然发得出声）。
  assert.match(page, /notify\(\s*`这把 key 不在当前台账/, '找不到时没有提示（静默跳转）');
});

test('客户端接入：片段必须排在元数据之前，且完整面不再写「P3 补齐后可见」', () => {
  // 实测（2026-11-18，1440×606）：右栏原本 7 行元数据 + 2 条说明打头，
  // `pre` 从 589 才开始（只露 7px）——这一页的核心产出根本看不见。
  // 判据必须剥注释、且用 JSX 锚点而不是裸词：解释「片段必须排在配置路径之前」的
  // 注释里就写着「配置路径」，不剥会把解释本身当成违规（第二次踩这个坑了）。
  const sectionStart = page.indexOf('aria-label="客户端详情"');
  assert.ok(sectionStart > 0, '找不到客户端详情区块');
  // 窗口 3000→5000（2026-11-20）：片段区新增 snippet==='ui' 的步骤小卡分支后，
  // mcp-code-block（pre）与「配置路径」之间多了整段三元，3000 已罩不住配置路径行。
  const section = page.slice(sectionStart, sectionStart + 5000);
  const preIdx = section.indexOf('<CodeBlock');
  const pathIdx = section.indexOf('mcp-detail-label">配置路径');
  const toggleIdx = section.indexOf('aria-label="工具面"');
  assert.ok(preIdx > 0 && pathIdx > 0 && toggleIdx > 0, '详情区块结构变了，请同步这条守卫');
  assert.ok(preIdx < pathIdx, '片段排在了「配置路径」之后（宿主高度下看不见）');
  assert.ok(preIdx < toggleIdx, '片段排在了「工具面」切换之后（宿主高度下看不见）');
  // 过期的承诺必须删掉：资源与提示词早已上线
  assert.doesNotMatch(page, /P3 补齐后可见/, '仍有「P3 补齐后可见」的过期承诺');
  assert.match(page, /overview\?\.summary\.resources \?\? 0/, '完整面没有如实报资源数');
  assert.match(page, /overview\?\.summary\.prompts \?\? 0/, '完整面没有如实报 prompts 数');
});

test('审计表必须分页——2000 条一次铺开会到 3.4 万 DOM 节点', () => {
  // 实测（2026-11-18，FLAT_PREVIEW_CALLS=2000）：一次渲染 2000 行 →
  // 34,277 个 DOM 节点、stage 滚动高度 82,891px、首屏 812ms。
  // 用户要滚 8 万像素才能看到旧记录，滚动本身也掉帧。
  // 判据：渲染按页切片（筛选仍全量），且筛选变化回到第一页。
  assert.match(page, /const CALL_PAGE_SIZE = 50;/, '没有分页常量');
  // 2026-11-18 排序引入后切片集合是 sortedCalls（排序必须先于分页）；本意是「渲染按页切片」
  assert.match(page, /const pageCalls = sortedCalls\.slice\(/, '表格没有按页切片');
  assert.match(page, /\{pageCalls\.map\(/, '表格仍在渲染未切片的集合');
  assert.match(page, /共 \{filteredCalls\.length\} 条 · 第 \{safeCallPage \+ 1\}\/\{callPageCount\} 页/, '分页条没有说清共多少条、第几页');
  assert.match(page, /setCallPage\(0\)/, '筛选变化没有回到第一页（会停在越界页，看到空表）');
  // KPI 读的仍是全量命中数：分页不该改变「命中多少」这个读数。
  // 2026-11-19：表达式外面包了「没读到就给 —」的三元（失败态不许冒充 0），
  // 所以这里匹配的是「以 filteredCalls.length 作为真值分支」，而不是裸插值。
  assert.match(
    page,
    /\{callsLoaded \? filteredCalls\.length : '—'\}\s*<\/span>\s*<span className="mcp-kpi-label">/,
    'KPI 没有读全量命中数（或没区分失败态）',
  );
});

test('留档被 limit 截断时必须说出来，不许把「最近 N 条」写成「一共 N 条」', () => {
  // 实测（2026-11-18）：后端 limit 默认 500、上限 2000，响应只给 count。
  // 面板拿 count 渲染成「调用 · 保留 30 天 500」——5000 条的账本会被说成「共 500 条」。
  // 「截断」被说成「全部」与「空 ≠ 没有」是同一类谎。
  assert.match(api, /truncated\?: boolean/, '回包类型没有 truncated');
  assert.match(api, /limit\?: number/, '回包类型没有 limit');
  assert.match(api, /truncated: body\.truncated == null \? true : Boolean\(body\.truncated\)/, '后端没给 truncated 时默认当成「可能被截断」');
  assert.match(page, /setCallsTruncated\(Boolean\(envelope\.truncated\)\)/, '页面没有接收 truncated');
  assert.match(page, /最近 \$\{calls\.length\} 条 · 可能还有更多/, 'KPI 没有在截断时改口径');
  // 提示条是 JSX 文本，插值写法是 {calls.length}（没有 $），别按模板字符串写
  assert.match(page, /仅显示最近 \{calls\.length\} 条/, '没有截断提示条');
  // 兜底数字必须走常量（CALLS_PAGE_SIZE），写死 500 会与分页漂移
  assert.match(page, /本次取回上限 \{callsLimit \?\? CALLS_PAGE_SIZE\}/, '提示没有报出真实上限（且必须引用常量）');
});

test('截断提示要能「加载更早」，不能只建议收窄筛选', () => {
  // 上一轮只做到「说出来」，但用户想看的恰恰是被截掉的那部分——提示条是死路。
  // 本轮加服务端 offset：追加而不是替换，并按 at + requestId 去重（offset 分页可能重叠）。
  assert.match(api, /offset\?: number/, 'api 没有 offset 参数');
  assert.match(page, /const loadMoreCalls = useCallback/, '没有加载更早的实现');
  assert.match(page, /offset: calls\.length/, '加载更早没有按已加载条数取 offset');
  assert.match(page, /const seen = new Set\(previous\.map\(\(call\) => `\$\{call\.at\}-\$\{call\.requestId \?\? ''\}`\)\)/, '追加时没有去重（offset 分页会重叠）');
  // 按钮文案也必须引用常量：写死 500 时，改分页大小就会变成假话
  assert.match(page, /加载更早的 \{CALLS_PAGE_SIZE\} 条/, '提示条没有可点的「加载更早」（且必须引用常量）');
});

test('筛选态读数也要按「已加载窗口」说，不许当成全量命中', () => {
  // 上一轮只修了「未筛选 + 截断」的口径；筛选态仍写「命中 · 共 N 条」，
  // 而 N 是**已加载窗口**里的命中数（后端有 limit）——同一个谎换了条路径。
  assert.match(page, /命中 · 已加载 \$\{calls\.length\} 条内/, '筛选态没有按已加载窗口说');
  assert.match(page, /\? callsTruncated && calls\.length > 0\s*\n\s*\? `命中 · 已加载/, '筛选态的两种口径没有按 truncated 分流');
  // 「没有命中」同样要说清只搜了窗口：否则用户以为「整个账本里没有这条」
  // 下推后「已加载多少条」由服务端 scanned 给出（筛前扫描行数），措辞随之调整
  assert.match(page, /扫描了 \{callsScanned\} 条留档/, '无命中提示没有说明扫了多少条');
  assert.match(page, /只扫到已加载的这一页/, '无命中提示没有说明只扫了已加载窗口');
});

test('翻页后视图要退回表格顶部（分页条在表格下方）', () => {
  // 实测：分页条在表格下方，点「下一页」时视图停在页底，新一页内容在屏幕外——
  // 用户看到第 2 页的尾部，或以为「点了没反应」。且粘性表头下不能用 scrollIntoView。
  assert.match(page, /const scrollAuditTableToTop = useCallback/, '缺翻页回顶实现');
  assert.match(page, /querySelector\('\.mcp-table-audit'\)/, '回顶没有以表格为锚点');
  assert.match(page, /querySelector\('\.mcp-stage-head'\)/, '回顶没有避开粘性表头');
  // 2026-11-26：分页条统一为共享 ConsolePager（单口 onChange）——回顶从「两个按钮
  // 各调一次」收敛为「翻页/换页长都经过 onChange 调一次」。判据同步改钉共享组件接线，
  // 不再数按钮调用次数（数次数是旧实现的形态，不是「翻页必回顶」的本质）。
  assert.match(
    page,
    /<ConsolePager[\s\S]{0,1200}?scrollAuditTableToTop\(\);/,
    '共享分页条 onChange 未接回顶——翻页后视图会停在页底',
  );
});

test('分页条要粘底常驻（长表下不能靠滚到底才够得到）', () => {
  // 实测（1440×606）：分页条原本在表格最下面，一屏只看得见 4 行左右，
  // 要翻页得先滚 50 行。粘底后常驻 stage 底部。
  assert.match(css, /\.mcp-pager \{[^}]*position: sticky/, '分页条没有粘底');
  assert.match(css, /\.mcp-pager \{[^}]*bottom: 0/, '粘底没有固定到底部');
  // 不透明底色是粘性的前提：透出来会让滚过的行与分页条叠在一起
  assert.match(css, /\.mcp-pager \{[^}]*background: var\(--qh-panel-bg\)/, '粘底没有不透明底色');
});

test('能力矩阵：把「缺哪个权限串」显示出来，而不是默默隐藏按钮', () => {
  // 2026-11-18：一位超级管理员看不到「签发密钥」，页面没有任何线索说明他缺的是
  // infra:mcp:key:issue（宿主库里根本没这一行权限点）。矩阵把缺失变成可读事实。
  assert.match(page, /aria-label="能力与权限"/, '缺能力矩阵区块');
  assert.match(page, /overview\?\.permissionMatrix\?\.length/, '矩阵没有读 overview.permissionMatrix');
  assert.match(page, /className="mcp-perm-code"/, '矩阵没有显示权限串本身');
  assert.match(page, /未授的能力按钮不显示/, '矩阵没有解释「为什么按钮不见了」');
  // 后端不知道调用者权限时不下发矩阵——页面不能凭空造
  assert.match(api, /permissionMatrix\?: McpPermissionRow\[\]/, '回包类型缺 permissionMatrix');
});

test('守卫：页面用到的 infra 权限串必须在后端常量里真实存在（不许有幽灵权限）', () => {
  // 实测缺陷：前端曾 gate 过 infra:mcp:key:audit，后端从来没有定义过它——
  // 于是页面永远告诉管理员「你缺一个无法被授予的权限」。这类串必须机械拦住。
  //
  // 参考集取**整个后端 Java 树**里的 infra: 字面量，而不只是 McpKeyPermissions：
  // 页面会引用别的域（例如 infra:connection:view 出现在工具面说明里），
  // 只认一个文件会把这些合法串误判成幽灵。
  const javaRoot = new URL('../../src/main/java/', import.meta.url);
  const declared = new Set();
  const walk = (dirUrl) => {
    for (const entry of readdirSync(dirUrl, { withFileTypes: true })) {
      const child = new URL(`${entry.name}${entry.isDirectory() ? '/' : ''}`, dirUrl);
      if (entry.isDirectory()) {
        walk(child);
      } else if (entry.name.endsWith('.java')) {
        const text = readFileSync(child, 'utf8');
        for (const m of text.matchAll(/"(infra:[a-z:\-]+)"/g)) {
          declared.add(m[1]);
        }
      }
    }
  };
  walk(javaRoot);
  assert.ok(declared.size >= 8, `后端只解析到 ${declared.size} 个权限串，判据可能失效`);

  const used = new Set([...page.matchAll(/'(infra:[a-z:\-]+)'/g)].map((m) => m[1]));
  const phantom = [...used].filter((permission) => !declared.has(permission));
  assert.deepEqual(
    phantom,
    [],
    '页面门禁用到了后端不存在的权限串——它永远无法被授予，等于把「缺权限」说成「没资格」：\n'
      + phantom.join('\n'),
  );
});

test('留档导出走后端渲染（前端只能拼「已加载的那部分」）', () => {
  // 面板一次只加载窗口内留档（limit 上限 2000）。前端拼 CSV 只能导出窗口内那部分，
  // 而导出的典型用途恰恰是「把一段时间的账交给别人」。
  assert.match(api, /export async function exportMcpCallsCsv/, 'api 缺导出函数');
  assert.match(api, /responseType: 'text'/, '导出必须按文本取，不要经 JSON 解析');
  assert.match(page, /const exportCalls = useCallback/, '页面缺导出实现');
  assert.match(page, /导出 CSV/, '审计工具条没有导出入口');
  // 导出范围要如实说明（与面板同口径），不能说成「全量导出」
  assert.match(page, /（与面板同口径）/, '导出后的提示没有交代范围口径');
});

test('请求拦截器只对 JSON 信封负责——否则 CSV/附件会被判成失败', () => {
  // 实测（2026-11-18）：导出接口返回 200 + text/csv，前端却报「导出失败」——
  // 因为拦截器把 `response.data`（字符串）当信封读 `result.code`，undefined !== 200 → reject。
  // 任何二进制的接口（CSV/文件/文本）都会踩这一条。
  const requestLayer = readFileSync(new URL('../src/api/request.ts', import.meta.url), 'utf8');
  assert.match(requestLayer, /const isJsonEnvelope = contentType\.includes\('application\/json'\) \|\| contentType\.includes\('\+json'\)/,
    '拦截器没有区分 JSON 信封与非 JSON 响应');
  assert.match(requestLayer, /if \(!isJsonEnvelope\) \{\s*\n\s*return response\.data;/, '非 JSON 响应没有被原样返回');
});

test('导出要把当前筛选一并传过去，并报真实条数', () => {
  // 不给筛选，「导出」就等于「整段账自己回 Excel 再筛一遍」。而两套实现（TS/Java）
  // 一旦不一致，会出现「面板显示 3 条、导出 47 条」——不报错，只让人开始不信数字。
  assert.match(page, /\.\.\.\(callKeyword\.trim\(\) \? \{ keyword: callKeyword \} : \{\}\)/, '页面导出没带关键字');
  assert.match(page, /\.\.\.\(callWindow !== 'all' \? \{ window: callWindow \} : \{\}\)/, '页面导出没带时间窗');
  assert.match(page, /\.\.\.\(callStatus !== 'all' \? \{ status: callStatus \} : \{\}\)/, '页面导出没带状态');
  assert.match(api, /params\.status && params\.status !== 'all'/, 'api 没有把状态透传到后端');
  // 条数从 CSV 里数，不许凭猜：说「已导出 N 条」就必须真的是 N 条
  assert.match(page, /const rows = csv\.split\('\\r\\n'\)\.filter/, '导出提示没有从 CSV 数真实条数');
  assert.match(page, /已导出当前筛选结果 \$\{rows\} 条/, '筛选导出后的提示没有说明是筛选结果');
});

test('留档按 key 汇总：服务端算、前端只渲染、口径写明窗口', () => {
  // 为什么必须在服务端算：放前端就是第二套统计口径，一旦与截断/窗口不一致，
  // 「面板 3 条」和「汇总说 47 次」会互相矛盾，而不会报错。
  // 2026-11-18：标题改成「谁在打最多 · 按 key（窗口内，点名字下钻）」——
  // 既保留口径，又把「这条读数回答什么问题 / 能不能点」说出来
  assert.match(page, /谁在打最多 · 按 key（窗口内，点名字下钻）/, '汇总标题没有写明口径与可下钻');
  assert.match(page, /callsByKey\.length > 1/, '汇总没有按「多 key 才显示」渲染');
  assert.match(page, /row\.avgMs/, '汇总没有渲染平均耗时');
  // 逐字段重建返回体时**必须显式透传**：漏一个可选字段，tsc 不会报，页面永远拿不到
  assert.match(api, /byKey: asArray<McpCallKeySummary>\(body\.byKey\)/, 'api 映射没有透传 byKey');
  assert.match(api, /byKeyScope: typeof body\.byKeyScope === "string"/, 'api 映射没有透传 byKeyScope');
  // 汇总不是装饰：点 key 名要能下钻到那把 key 的留档（看到「失败 1」的下一步就是看那一条）
  assert.match(page, /void loadCalls\(row\.keyId \?\? undefined\)/, '汇总项没有下钻到该 key 的留档');
});

test('「运行体检」必须做判定，不能只把两个响应打印出来就报通过', () => {
  // 实测缺陷：原来它只是 JSON.stringify(overview + keys) 然后无条件提示「体检通过」——
  // 零可用 key（所有请求 401）也照样「通过」。体检不体检，比没有体检更危险。
  // 2026-11-18：导入行新增 usableKeyCount（JSON 快照复用同一份判定），断言放宽到「从 mcpDoctor 导入」
  assert.match(page, /import \{[^}]*runMcpDoctor[^}]*\} from '\.\/mcpDoctor'/, '页面没有接判定模块');
  assert.match(page, /const report = runMcpDoctor\(input\)/, '体检没有调用判定函数');
  assert.match(page, /report\.verdict === 'fail'/, '体检没有按结论分流提示');
  // 结果必须显示出来（逐条「结论 + 建议」），不能只弹一条 toast
  assert.match(page, /className={`mcp-verdict is-\$\{doctorReport\.verdict\}`}/, '体检结果没有渲染成列表');
  assert.match(page, /check\.action \?/, '体检列表没有渲染「下一步做什么」');
  // 判定规则本身在独立模块里有 8 条单测（tests/mcpDoctor.test.ts）
  // 「真实调用验证」光说「去跑 probe」不够：给出带真实端点的命令，复制即可执行
  assert.match(page, /复制 probe 命令/, '体检没有提供可复制的 probe 命令');
  assert.match(page, /probe --url \$\{endpointUrl\} --token <key> --json/, 'probe 命令没有带真实端点');
});

test('留档筛选下推到服务端，前端不再筛第二遍', () => {
  // 一页 500 行带 UA/IP 接近 800KB。运维常做的动作是「只看今天失败的」，
  // 而原来的做法是把整页传到浏览器再丢进垃圾桶。
  assert.match(api, /\.\.\.\(params\.status && params\.status !== 'all' \? \{ status: params\.status \} : \{\}\)/, 'api 没有把状态透传到 /keys/calls');
  assert.match(page, /\.\.\.\(callStatus !== 'all' \? \{ status: callStatus \} : \{\}\)/, '页面没有把当前筛选下发给服务端');
  // 两套筛选实现一旦漂移，会出现「表格 3 条、提示说命中 47」这种不报错的矛盾
  assert.match(page, /const filteredCalls = calls;/, '页面仍在客户端筛第二遍');
  assert.doesNotMatch(page, /const filteredCalls = useMemo/, '客户端筛选没有删掉');
  // scanned 是「筛选没命中」与「本来没有留档」的唯一区分依据
  assert.match(page, /setCallsScanned\(envelope\.scanned \?\? envelope\.calls\.length\)/, '页面没有记录筛前扫描行数');
  assert.match(page, /callsScanned > 0 && filteredCalls\.length === 0/, '空态没有用 scanned 区分两种「空」');
});

test('审计表可按耗时/时间排序，且排序在分页之前', () => {
  // 运维问得最多的是「哪条最慢」。排序若发生在分页之后，得到的只是「这一页里最慢的」——
  // 与「整个窗口里最慢的」差很远，而且不会报错。
  assert.match(page, /const sortedCalls = useMemo/, '没有派生排好序的集合');
  assert.match(page, /const pageCalls = sortedCalls\.slice\(/, '分页仍在用未排序的集合');
  assert.match(page, /aria-sort=\{sortAria\('ms'\)\}/, '耗时列头没有 aria-sort');
  assert.match(page, /setCallPage\(0\);\s*\n\s*\};/, '切换排序后没有回到第 1 页');
  // 同值兜底：耗时相同的行不该每次重排都跳位置
  assert.match(page, /delta === 0 \? \(\(right\.at \?\? 0\) - \(left\.at \?\? 0\)\) : delta \* factor/, '排序没有稳定兜底');
});

test('「只看慢调用」阈值筛选随请求下发（客户端不再筛第二遍）', () => {
  // 「哪条慢得离谱」是面板上的常见问句；排序只把慢的排前面，阈值才能把正常的几百条去掉。
  // 2026-11-19 草稿化后初值从草稿播种（useState(0) → useState(callFiltersDraft.value.minMs)），
  // 阈值是五项草稿之一——刷新后「只看慢调用」的现场要回来。
  assert.match(page, /const \[callMinMs, setCallMinMs\] = useState\(callFiltersDraft\.value\.minMs\)/, '没有阈值状态（或初值没接草稿）');
  assert.match(page, /≥500ms/, '工具条没有慢调用阈值选项');
  assert.match(page, /\.\.\.\(callMinMs > 0 \? \{ minMs: callMinMs \} : \{\}\)/, '阈值没有随请求下发');
  assert.match(api, /params\.minMs && params\.minMs > 0 \? \{ minMs: params\.minMs \}/, 'api 没有透传 minMs');
  // 导出也要跟随阈值，否则「导出的」和「看到的」不是同一批
  assert.match(page, /\{ minMs: callMinMs \} : \{\}\)[\s\S]{0,80}?\}\);/, '导出没有带阈值');
  assert.match(page, /setCallMinMs\(0\);/, '清空筛选没有复位阈值');
});

test('按工具汇总：阈值筛出慢调用后回答「哪个工具慢」，并可下钻', () => {
  // byKey 回答「谁在打最多」，byTool 回答「哪个工具慢」——同一屏上先后出现的两个问题。
  assert.match(api, /byTool\?: McpCallToolSummary\[\]/, '类型缺 byTool');
  assert.match(api, /byTool: asArray<McpCallToolSummary>\(body\.byTool\)/, '映射没有透传 byTool');
  assert.match(page, /aria-label="按工具汇总"/, '没有渲染按工具汇总');
  assert.match(page, /慢的在前/, '没有说明排序口径（按最大耗时倒序）');
  // 2026-11-18 下钻统一走 jumpToAudit（它内部 setCallKeyword + 接管焦点）
  assert.match(page, /onClick=\{\(\) => jumpToAudit\(row\.tool \?\? ''\)\}/, '工具名不可下钻');
});

test('导出分「明细 / 汇总」两档，汇总是独立文件而不是塞前言', () => {
  // CSV 没有注释行：把汇总塞进明细开头，那一行会被解析器当成数据，列全部错位且不报错。
  assert.match(page, /导出汇总 CSV（按 key \/ 工具 \/ 小时）/, '导出菜单没有汇总档');
  assert.match(api, /format\?: 'detail' \| 'summary'/, 'api 没有 format 参数');
  // 阈值必须跟着导出走，否则「导出的」和「看到的」不是同一批
  assert.match(api, /params\.minMs && params\.minMs > 0 \? \{ minMs: params\.minMs \}/, '导出没有透传 minMs');
});

test('导出文件名带筛选条件，但关键字只留标记', () => {
  // 归档时「这是哪一批」不该靠记忆。关键字只留 kw 标记不留原值：
  // 关键字可能含路径/引号等字符，而文件名非法字符在部分系统上会让保存直接失败。
  assert.match(page, /const filterTag = \[/, '文件名没有筛选标记');
  assert.match(page, /callMinMs > 0 \? `ge\$\{callMinMs\}ms` : ''/, '文件名没有耗时阈值');
  assert.match(page, /callKeyword\.trim\(\) \? 'kw' : ''/, '关键字应当只留标记');
  assert.doesNotMatch(page, /filterTag[\s\S]{0,120}?callKeyword\.trim\(\) : ''\}/, '关键字原值不该进文件名');
});

test('工具目录 → 留档：查这个工具，且一并解掉 key 作用域', () => {
  // 看完工具策略后的下一个问题就是「它最近在干什么」。若跳过去还锁在某把 key 上，
  // 用户很可能看到 0 条并以为「没调用过」——空结果被误读成事实。
  assert.match(page, /查这个工具的留档/, '工具详情没有到留档的入口');
  assert.match(page, /setSelectedKeyId\(null\);\s*\n\s*jumpToAudit\(activeTool\.name\);/, '跳转没有解掉 key 作用域');
  // 关键字在 jumpToAudit 内部设置（统一入口）
  assert.match(page, /jumpToAudit\(activeTool\.name\)/, '跳转没有把工具名带进关键字');
  // 工具行本身是 button：入口放在详情面板，避免嵌套 button 的无效结构
  assert.match(page, /className="mcp-link-button mcp-tool-ledger-link"/, '入口应是详情面板里的链接按钮');
});

test('「复制摘要」把筛选条件与口径一起带走', () => {
  // 运维排查完要把结论发给别人。截图里的数字脱离筛选条件就无法复核——
  // 摘要必须同时带上「这是哪个范围下的数字」。
  assert.match(page, /const copyAuditDigest = useCallback/, '没有摘要生成器');
  assert.match(page, /筛选：\$\{conditions\}/, '摘要没有写筛选条件');
  assert.match(page, /扫描 \$\{callsScanned\} 条/, '摘要没有写扫描口径');
  assert.match(page, /非全量账本/, '摘要没有声明窗口口径');
});

test('留档请求必须带当前 key 作用域——裸调用会拉全部 key 却不报错', () => {
  // 实测：下拉显示 cursor-readonly、表格却是全部 key 的行，两者都「看起来正常」。
  // 是「复制摘要」把筛选写成 key=cursor-readonly、表格却列出两个 key 才暴露。
  const bare = page.match(/loadCalls\(\)/g) ?? [];
  assert.equal(bare.length, 0, `仍有 ${bare.length} 处裸 loadCalls()：作用域不跟随，会让筛选显示与数据不一致`);
  assert.match(page, /loadCalls\(selectedKeyId \?\? undefined\)/, '调用点没有带作用域');
});

test('按小时分布：回答「几点开始慢」，且不补空小时', () => {
  // 知道「哪个工具慢」之后，下一个问题就是「几点开始慢」——
  // 持续性抖动 vs 某个整点开始，决定下一步查容量还是查外部依赖。
  assert.match(api, /byHour\?: McpCallHourSummary\[\]/, '类型缺 byHour');
  assert.match(api, /byHour: asArray<McpCallHourSummary>\(body\.byHour\)/, '映射没有透传 byHour');
  assert.match(page, /aria-label="按小时分布"/, '没有渲染按小时分布');
  assert.match(page, /UTC，只列出现过的小时/, '没有说明口径（UTC / 只列出现过的小时）');
  // 空档不许补：补出来的空柱会被读成「这些小时有数据且都是 0」
  assert.match(page, /callsByHour\.length > 1/, '单桶时不该画分布图');
  assert.match(page, /只列出现过的小时/, '没有声明「不补空档」的口径');
});

test('键盘可达性：换台后焦点交给面板，筛选结果有礼貌播报', () => {
  // 跳到别的工作台时，焦点原本停在被卸载的按钮上——键盘与读屏用户会「掉在原地」。
  assert.match(page, /tabIndex=\{-1\}\s*\n\s*ref=\{stageRef\}/, '面板不可程序化聚焦');
  assert.match(page, /const jumpToAudit = useCallback/, '没有统一的跳转入口');
  assert.match(page, /pendingStageFocus\.current = true;/, '跳转没有标记要接管焦点');
  assert.match(page, /stageRef\.current\?\.focus\(\)/, '跳转后没有把焦点交给面板');
  // 视觉上 KPI 数字会跳，读屏听不到——用礼貌级播报补上，并带上「扫描了多少条」
  assert.match(page, /className="mcp-sr-only" aria-live="polite" aria-atomic="true"/, '没有结果播报');
  assert.match(page, /筛选结果 \$\{filteredCalls\.length\} 条，扫描 \$\{callsScanned\} 条/, '播报口径不完整（只说命中会被听成没有调用过）');
  // 只给读屏的文本不能用 display:none（会一起从无障碍树里删掉）
  assert.doesNotMatch(css, /\.mcp-sr-only \{[^}]*display:\s*none/, 'sr-only 不能用 display:none');
});

test('留档失败要分三态：无权限 / 未启用 / 真失败（只有最后一类给重试）', () => {
  // 403 与 404 都不会因为「再点一次重新加载」而好起来——给它们重试按钮，
  // 等于让用户在一个永远点不通的按钮上循环。
  assert.match(page, /const \[callsDenied, setCallsDenied\] = useState\(false\)/, '缺无权限态');
  assert.match(page, /const \[callsDisabled, setCallsDisabled\] = useState\(false\)/, '缺未启用态');
  assert.match(page, /setCallsDenied\(isPermissionDenied\(error\)\)/, '没有归类 403');
  assert.match(page, /setCallsDisabled\(isFeatureDisabled\(error\)\)/, '没有归类 404');
  // 无权限态要说清「授权在宿主角色模型里做」，而不是只丢一个权限串
  assert.match(page, /无调用留档查看权限[\s\S]{0,120}?授权在宿主的角色模型里做/, '无权限态没有给出可执行的下一步');
  // 空态/命中态必须与失败态互斥，否则「无权限」下面还会写「还没有留档」
  assert.match(page, /!callsFailed && !callsDenied && !callsDisabled && calls\.length === 0/, '空态没有与失败态互斥');
  // 预览要能单独把 /keys/calls 打成 403/404/500，否则这一屏无法评审
  const preview = readFileSync(new URL('../scripts/flat-preview.mjs', import.meta.url), 'utf8');
  assert.match(preview, /FLAT_PREVIEW_CALLS_STATUS/, '预览缺「只让留档失败」的开关');
});

test('用 §11 审自己：步骤名必须兑现它声称的事', () => {
  // 实测违规：03 的第三步叫「复制并验证」，而 done 只等于 copiedClientConfig——
  // 那是**复制**不是验证。拆成「复制配置」+「验证一次调用」（done 要有留档）。
  assert.doesNotMatch(page, /label: '复制并验证'/, '「复制并验证」的完成态只证明复制过');
  assert.match(page, /label: '复制配置'/, '缺「复制配置」步');
  assert.match(page, /label: '验证一次调用'/, '缺「验证一次调用」步');
  assert.match(page, /done: calls\.length > 0,/, '验证步骤的完成态必须来自留档，而不是点了复制');
  // 「即将耗尽」是判断词：判据（≥80%）要能被读到，否则读到「3」不知道按什么算的
  assert.match(page, /title="已用 ≥80% 日配额或月配额的 key 数量"/, '「即将耗尽」没有写出判据');
  // 推断列的口径要落在表头上：页脚那句「按 transport 判断、缺失按 origin 推断」要滚到表底才看得到
  assert.match(page, /title="按 transport 判断；缺失时按 origin 回退推断（推断值会如实标注）"/, '来源列没有把推断口径带到表头');
});

test('复制摘要里三张表齐全（按 key / 按工具 / 按小时）', () => {
  // 摘要贴进 IM/工单是排查结论的载体：少一张表，读的人就得回面板再问一遍。
  assert.match(page, /table\('按 key'/, '摘要缺按 key 表');
  assert.match(page, /table\('按工具（慢的在前）'/, '摘要缺按工具表');
  assert.match(page, /table\('按小时（UTC）'/, '摘要缺按小时表');
  // 小时用 HH:00 UTC，不发 epoch 数字——摘要要能直接贴进工单被读懂
  assert.match(page, /new Date\(row\.hour\)\.toISOString\(\)\.slice\(11, 16\)/, '摘要里的小时没有格式化成 HH:mm');
  assert.match(page, /callsByHour, copyText\]/, '摘要的依赖里漏了 callsByHour（改了数据不重算）');
});

test('审计表行间可用 ↑/↓ 跳转（50 行表格里 Tab 40 次不可用）', () => {
  // 展开按钮本身可达（有 aria-expanded），但「可达」不等于「可用」：
  // 要展开第 40 行只能 Tab 40 次。↑/↓ 是表格类控件的既有习惯，Home/End 直达首末。
  assert.match(page, /const onAuditExpanderKeyDown = /, '没有行间跳转处理器');
  assert.match(page, /\['ArrowDown', 'ArrowUp', 'Home', 'End'\]/, '快捷键不全');
  assert.match(page, /onKeyDown=\{onAuditExpanderKeyDown\}/, '处理器没有接到展开按钮上');
  assert.match(page, /expanders\[next\]\?\.focus\(\)/, '没有真正移动焦点');
  // 行本身仍不可聚焦：role="table" 的行不该成为 Tab 停靠点
  assert.doesNotMatch(page, /className=\{`mcp-table-row mcp-audit-grid mcp-audit-row[^`]*`\}\s*\n\s*role="row"\s*\n\s*tabIndex=/, '行不该成为 Tab 停靠点');
});

test('体检结果可复制为 JSON（机器消费者要结构化，不是 Markdown）', () => {
  // Markdown 给人看，JSON 给巡检脚本/CI 看。两者都从同一份 doctorReport 生成，不会各说一套。
  assert.match(page, /复制 JSON/, '没有 JSON 复制入口');
  // JSON 是对外契约，就该有版本号：加字段不动版本，改语义必须 +1
  assert.match(page, /schemaVersion: DOCTOR_SCHEMA_VERSION/, 'JSON 缺 schemaVersion');
  assert.match(page, /verdict: doctorReport\.verdict/, 'JSON 缺 verdict');
  assert.match(page, /checkedAt: new Date\(\)\.toISOString\(\)/, 'JSON 缺 checkedAt（巡检要能判断新鲜度）');
  // checks 的每一项都要有稳定 key：脚本按 key 断言，而不是按中文标签
  assert.match(page, /key: check\.key,[\s\S]{0,120}?level: check\.level/, 'JSON 的 checks 缺稳定键或缺级别');
  // action 只在不合格/需注意时才有：缺省不能被写成空字符串
  assert.match(page, /\.\.\.\(check\.action \? \{ action: check\.action \} : \{\}\)/, 'action 缺省时应省略而不是空串');
});

test('体检 JSON 带上下文快照（结论脱离现场就读不懂）', () => {
  // 「哪项不合格」离开「哪个端点、几个工具、几把可用 key」就没法复现。
  // 巡检脚本归档时，快照比检查项更重要——它记录了结论是在什么配置下得出的。
  assert.match(page, /snapshot: \{/, 'JSON 缺 snapshot');
  for (const field of ['endpoint', 'transport', 'protocolVersion', 'serverName', 'serverVersion', 'toolGroups', 'actions', 'resources', 'prompts', 'keys', 'usableKeys', 'productionWrite', 'auditRetentionDays']) {
    assert.ok(page.includes(`${field}:`), `snapshot 缺 ${field}`);
  }
  // usableKeys 走与体检同一份判定函数：两处各算一遍迟早不一致
  assert.match(page, /usableKeys: doctorInput \? usableKeyCount\(doctorInput\) : null/, 'usableKeys 没有复用体检的判定');
  // 体检输入要被记住，否则复制 JSON 时拿不到快照
  assert.match(page, /const \[doctorInput, setDoctorInput\] = useState<DoctorInput \| null>\(null\)/, '没有记住体检输入');
});

test('首次进入引导：只列屏幕上真有的汇总带，且筛选后自动消失', () => {
  // 引导若照抄三条，就等于**承诺屏幕上不存在的东西**——单 key 作用域下「按 key 汇总」
  // 本来就不渲染（只有一行没信息量），用户会去找那一块。
  assert.match(page, /const firstRunHints = \[/, '没有自适应引导内容');
  assert.match(page, /callsByKey\.length > 1 \? '谁在打最多 → 按 key' : null/, '引导没有按实际渲染决定是否列「按 key」');
  assert.match(page, /callsByTool\.length > 1 \? '哪个工具慢 → 按工具' : null/, '引导没有按实际渲染决定是否列「按工具」');
  assert.match(page, /callsByHour\.length > 1 \? '几点开始慢 → 按小时' : null/, '引导没有按实际渲染决定是否列「按小时」');
  // 引导段落自己不许再写死区块名：必须是 firstRunHints 拼出来的
  assert.match(page, /这块可以这样问：\{firstRunHints\.join/, '引导段落不是由 firstRunHints 生成的');
  // 自擦除：一开筛就消失，避免变成常驻噪音
  assert.match(page, /!callFilterActive && callsScanned > 0 && firstRunHints\.length/, '引导没有「未筛选」条件');
  // 措辞不能写死数量（可能只列两条）
  assert.doesNotMatch(page, /这些读数都只统计[\s\S]{0,40}?三条都/, '引导措辞写死了「三条」');
});

test('能力矩阵的权限串必须能看全、能复制（它是要拿去宿主配置的值）', () => {
  // 实测（768/390 截图）：权限串被省略成 infra:mcp:mana…，而它恰恰是用户要粘贴到
  // 宿主角色里的那个值——把关键信息藏在一个省略号后面，等于让人去猜。
  assert.match(page, /title=\{`点击复制 \$\{row\.permission\}`\}/, '权限串没有悬停显示全文');
  assert.match(page, /onClick=\{\(\) => void copyText\(row\.permission, '权限串'\)\}/, '权限串不可复制');
  // 窄档必须折行显示全文，而不是继续省略
  assert.match(css, /\.mcp-perm-code \{ white-space: normal; overflow-wrap: anywhere; overflow: visible; \}/, '窄档没有让权限串折行');
});

test('rail 窄档用正式短名，不靠省略号（「01 接…」不是信息）', () => {
  // 实测（768 截图）：rail 第一项被 text-overflow 省略成「01 接…」——
  // 那不是信息，是噪声。给每个工作台一个正式短名，按宽度切换。
  assert.match(page, /railLabel: '接入'/, '缺 01 的短名');
  assert.match(page, /railLabel: '客户端'/, '缺 03 的短名');
  assert.match(page, /railLabel: '审计'/, '缺 05 的短名');
  assert.match(page, /className="mcp-rail-label-short">\{item\.railLabel\}/, 'rail 没有渲染短名');
  // 读屏仍用全名：短名只解决排版，不该改变用户听到的名字。
  // 2026-11-26：可见的 01–05 编号按用户口味移除（「文案和元标识占用过多」），
  // 可访问名同步只读全名——编号对读屏是噪声，不是信息。
  assert.match(page, /aria-label=\{item\.label\}/, 'rail 的可访问名没有用全名');
  assert.match(css, /@media \(max-width: 900px\) \{\s*\n\s*\.mcp-rail-label \{ display: none; \}/, '没有按宽度切换全名/短名');
});

test('「即将耗尽」是可点读数：读到数字后的下一个问题就是「哪几把」', () => {
  // KPI 上那个数字是**判断词**。让它可点，用户就不必自己去下拉里拼「active + 用量≥80%」。
  assert.match(page, /const \[nearLimitOnly, setNearLimitOnly\] = useState\(false\)/, '没有「只看即将耗尽」的状态');
  assert.match(page, /\.filter\(\(key\) => !nearLimitOnly[\s\S]{0,160}?>= 80\)/, '过滤条件里没有叠加用量阈值');
  assert.match(page, /aria-pressed=\{nearLimitOnly\}/, '可点读数没有按下态');
  // 0 把时不渲染成按钮：点了没有任何事情会发生，那就是死控件
  assert.match(page, /kpi\.nearLimit > 0 \? \(/, '没有按「有数才可点」分流');
  // 生效时必须给出可见的取消出口，否则用户只看到列表变短、不知道为什么
  assert.match(page, /正在只看「即将耗尽」的 \{kpi\.nearLimit\} 把/, '没有说明「列表为什么变短」');
  assert.match(page, /取消这个筛选/, '没有取消出口');
});

test('配额读数要回答「还剩多少」与「80% 是谁的线」', () => {
  // 「402/450 · 89%」只说了用了多少。运维真正要判断的是「还能撑多久」，
  // 而 80% 这个阈值又是 KPI「即将耗尽」的判据——不写出来，两个读数的关系没人知道。
  assert.match(page, /剩 \$\{Math\.max\(0, key\.dailyQuota - \(key\.todayCount \?\? 0\)\)\} 次/, '日配额没写剩余次数');
  assert.match(page, /剩 \$\{Math\.max\(0, key\.monthlyQuota - \(key\.monthCount \?\? 0\)\)\} 次/, '月配额没写剩余次数');
  assert.match(page, /占比达到 80% 即计入上方「即将耗尽」读数；配额在 UTC 零点重置/, '没有把 80% 阈值与重置时机写出来');
});

test('「已复制」要说清复制的是哪个客户端的', () => {
  // 只记 boolean 的话，用户切到别的客户端后「已复制」这行不再指向任何具体对象——
  // 步骤说的是事实，但读者对不上号。
  assert.match(page, /const \[copiedClientName, setCopiedClientName\] = useState<string \| null>\(null\)/, '没有记住复制的是哪个客户端');
  assert.match(page, /setCopiedClientName\(client\.name\)/, '复制成功时没有记录客户端名');
  assert.match(page, /已复制 \$\{copiedClientName \?\? '配置'\}/, '步骤提示没有带出客户端名');
  // 01 的信号链用同一份信息，不许只在一处改
  assert.doesNotMatch(page, /hint: copiedClientConfig \? '已复制，粘到客户端后重启它'/, '信号链仍是旧文案');
  // 机械化的那一半：任何「已复制」反馈都必须插值，不许出现不带对象名的字面量
  // （§11 第 10 条：读数与反馈必须落到具体对象）
  assert.doesNotMatch(page, /已复制，/, '出现不带对象名的「已复制，」回执');
  assert.doesNotMatch(page, /messageApi\.success\('已复制/, '复制回执是字面量，没有说明复制了什么');
  // 2026-11-27 收敛到全站复制链：回执走 copiedToastText 单源（含内容摘要与 unverified 指引），
  // 不再自写 `${label}已复制`；失败落手动复制抽屉（含 216 批「再点一次」逃生链）。
  assert.match(page, /copiedToastText\(label, value, outcome\)/, 'copyText 回执没走 copiedToastText 单源');
  assert.doesNotMatch(page, /`\$\{label\}已复制`/, '回执又退回自写文案（与全站分叉）');
});

test('范围页签：两排 chip 必须各自带标题与口径（否则只是一堆裸名字）', () => {
  // 原来只有两个 .mcp-scope-list，没有任何标题——读者分不清哪排是工具、哪排是权限串，
  // 也不知道「空」代表什么（§11 第 10 条：读数必须落到具体对象/含义）。
  assert.match(page, /工具白名单（\{/, '工具列表没有标题与计数');
  assert.match(page, /权限串（\{\(activeKey\.permissions \?\? \[\]\)\.length\}）/, '权限串列表没有标题与计数');
  assert.match(page, /未单独限制——沿用全部 action 型工具/, '没有解释「工具白名单为空」的含义');
  assert.match(page, /宿主角色里必须同时授出这些串，否则对应动作在执行期被拒/, '没有解释权限串与宿主角色的关系');
  // chip 上的「2 · 写1」必须能自解释
  assert.match(page, /个动作\$\{writeCount \? `，其中 \$\{writeCount\} 个是写动作` : '，全部只读'\}/, 'chip 没有可读的 title 说明');
});

test('导出必须带上「面板已加载行数」，否则 1500 行眼前、500 行导出且不报错', () => {
  // 面板支持「加载更多」（每页 500，服务端上限 2000）。不传 limit 时服务端按默认 500 导。
  assert.match(page, /limit: Math\.min\(EXPORT_MAX_LIMIT, calls\.length\)/, '导出没有传已加载行数');
  // 三处引用同一个常量，不许各写一遍 2000（第 73 轮就是这样漂出 2px 的）
  assert.match(page, /const EXPORT_MAX_LIMIT = 2000;/, '没有导出上限常量');
  assert.match(page, /已达 \$\{EXPORT_MAX_LIMIT\} 条上限，更早的留档未包含/, '顶到上限时没有说明「还有更多」');
});

test('分页大小与导出上限必须是常量，不许各写一遍字面量', () => {
  // 第 73 轮的 2px 溢出、第 82 轮的导出 limit，都是「同一个数写多遍」漂出来的。
  assert.match(page, /const CALLS_PAGE_SIZE = 500;/, '没有分页大小常量');
  // 首屏与「加载更多」两处都必须引用常量
  const literalLimits = [...page.matchAll(/limit: \d+/g)].map((m) => m[0]);
  assert.deepEqual(literalLimits, [], `分页上限被写成了字面量：${literalLimits.join(' / ')}`);
  assert.doesNotMatch(page, /加载更早的 500 条/, '按钮文案写死了条数');
});

test('会话失效时按钮不许承诺「重载就能恢复」', () => {
  // 宿主端到端实测（2026-11-19，故意无效 token）：页面说「门户会话已失效，请回到门户重新进入」，
  // 唯一按钮却叫「重新加载」——重载不会把过期会话变回来。网络失败那一支重载确实有用，
  // 所以两分支必须分开（§11「不给出无法兑现的承诺」）。
  for (const file of ['McpAccessPage.tsx', 'PlatformLinksPage.tsx', 'SourcesPage.tsx']) {
    const source = readFileSync(new URL(`../src/pages/${file}`, import.meta.url), 'utf8');
    assert.match(source, /extra=\{sessionExpired \? \(/, `${file}：会话过期分支没有单独处理`);
    assert.match(source, /重新检测不会恢复过期会话；若仍不可用，请回门户重新登录后再进入本控制台/, `${file}：没有说明「重新检测」不会恢复会话`);
    assert.match(source, /重新检测/, `${file}：会话过期分支没有独立按钮文案`);
  }
  // 403 那一支仍然不给重试（§11 第 2 条），别顺手也加个按钮
  assert.doesNotMatch(page, /status="403"[\s\S]{0,200}?onClick=/, '403 分支出现了可点重试');
});

test('窄档藏了表头，列名就得跟着值走（data-label）', () => {
  // 390 实测：≤760 时 `.mcp-table-row.is-head { display: none }`，
  // 于是动作策略行堆成「list / 只读 / 不适用」——读者不知道哪个是类型、哪个是写策略。
  for (const label of ['动作', '类型', '生产写策略']) {
    assert.match(page, new RegExp(`data-label="${label}"`), `动作策略表缺 data-label="${label}"`);
  }
  assert.match(css, /\.mcp-table-row > \[role='cell'\]\[data-label\]::before/, '窄档没有把 data-label 渲染成列名');
  // 列名的取值必须与表头一致，否则两套说法
  for (const header of ['动作', '类型', '生产写策略']) {
    // 表头可能带 title 等属性，所以只要求「role=columnheader 且文本是它」；
    // 2026-11-21 波8 M1 随迁：表头文本后可能跟列宽柄（{tripleColHandle(...)}），
    // 尾部断言放宽为「文本后面是 < 或 {」，且 JSX 多行写法下 > 与文本间允许空白。
    assert.match(page, new RegExp(`role="columnheader"[^>]*>\\s*${header}\\s*(<|\\{)`), `表头缺「${header}」`);
  }
});

test('审计行窄档：只留五列并带列名，其余进排障包（不丢信息）', () => {
  // 9 列在 390 上堆成 9 行值 = 纯噪声；但收起的前提是「收起来的那些值在排障包里找得到」。
  for (const label of ['时间', 'KEY', '方法', '状态', '耗时']) {
    assert.match(page, new RegExp(`data-label="${label}"`), `审计行缺 data-label="${label}"`);
  }
  // 四列在窄档收起
  const hidden = [...page.matchAll(/data-narrow="hide"/g)].length;
  assert.ok(hidden >= 4, `只有 ${hidden} 列在窄档收起，应为 4（来源/IP/UA/requestId）`);
  // **收起不等于丢失**：这四项必须都能在排障包里看到
  for (const label of ['来源', 'requestId', 'UA', '主机']) {
    assert.match(page, new RegExp(`<span>${label}</span>`), `排障包缺「${label}」，窄档收起它就等于信息丢失`);
  }
  assert.match(css, /\[role='cell'\]\[data-narrow='hide'\] \{ display: none; \}/, '没有窄档收起规则');
});

test('2026-11-20 审计 args（前端半）：argsDigest 可选字段 + 排障包条件渲染接既有着色器', () => {
  // 契约：REST /keys/calls 与审计留档行 VO 新增 argsDigest（JSON 串、≤512 字符、
  // 敏感值服务端已打码 ***、存量 null）。后端字段上线前前端先落：可选字段渲染，
  // 不到不炸；存量 null 整节不渲染——「没留」不是「空参数」，诚实缺席。
  assert.match(api, /argsDigest\?: string/, 'McpCallRow 缺 argsDigest 可选字段');
  // 排障包「调用参数」节只在 argsDigest 存在时渲染；着色复用页内既有
  // renderJsonTokens（jsonLineTokens 分词），复制钮复制原文。
  // 2026-11-20 打通（05→连接中心）随迁：渲染调用从 renderJsonTokens(prettyArgsDigest(...))
  // 换成 renderArgsDigest(...)——着色分词原样移入该函数内部（jsonLineTokens(prettyArgsDigest(raw))，
  // 不做第二套分词器），锁从「调用处形态」改为钉「函数内部仍走同一着色器 + 调用点」两半。
  assert.match(page, /call\.argsDigest \? \(/, '调用参数节不是以 argsDigest 存在为前提的条件渲染');
  // 2026-11-21 K7 泛化随迁：链接值从 connectionArgLinks(...) 单工具裁决改为规则表
  // argLinksFor → argLinks.values/openArgLink/argLinkLabel 四参（守卫意图不变：带链接渲染）。
  assert.match(page, /renderArgsDigest\(call\.argsDigest, argLinks\?\.values \?\? \[\], openArgLink, argLinkLabel\)/, '调用参数节没有走带链接渲染');
  assert.match(page, /jsonLineTokens\(prettyArgsDigest\(raw\)\)/, 'renderArgsDigest 内部没有沿用既有 JSON 着色器');
  assert.match(page, /copyText\(call\.argsDigest \|\| '', '调用参数'\)/, '调用参数节缺复制钮');
  // 美化降级：parse 失败（截断/异形串）原样返回——着色器对非 JSON 无害降级为 plain，
  // 不做第二套分词器（与 03 客户端配置同一口径）。
  assert.match(page, /const prettyArgsDigest = \(raw: string\): string =>/, '缺 prettyArgsDigest 纯函数');
  assert.match(page, /JSON\.stringify\(JSON\.parse\(raw\), null, 2\)/, 'prettyArgsDigest 不是 parse 后 2 空格展开');
  // 密度考虑：参数只进排障包，不进九列审计表（不新增列头）
  const headerRow = page.slice(page.indexOf('role="columnheader"'), page.indexOf('role="columnheader"') + 1200);
  assert.doesNotMatch(headerRow, /调用参数/, '审计表格不得新增「调用参数」列——参数只进排障包');
});

test('rail 徽标是「状态」不是「传输方式」——否则入口项被挤到截断', () => {
  // 四档 × 五工作台走查发现：rail 第一项的徽标写过 `Streamable HTTP`，
  // 在 1440/1280 下把标签挤成 41px（文字需 52px）——**唯一被截断的导航项恰好是入口项**。
  // 传输方式在信号带的「传输」节点里有专门一格，rail 徽标该报状态。
  assert.match(page, /item\.key === 'overview' \? \(overview\?\.enabled \? '在线' : '未启用'\)/, 'rail 徽标应报状态（在线/未启用）');
  assert.doesNotMatch(page, /item\.key === 'overview' \? \(overview\?\.enabled \? 'Streamable HTTP'/, 'rail 徽标又变回传输方式了');
});

test('「生产写策略」列要能被读懂：两个取值都带解释', () => {
  // 「生产写禁止」四个字很容易被读成「写全禁」——实际是非生产白名单可执行。
  // 「不适用」也容易被读成「被禁」。两者都要能悬停看解释，列头还要说明这一列在回答什么。
  assert.match(page, /这一列回答「这个动作在生产环境能不能跑」/, '列头没有说明这一列在回答什么');
  assert.match(page, /仅 dev \/ qa \/ uat \/ test \/ sit 可执行/, '「生产写禁止」没有写出非生产白名单');
  assert.match(page, /白名单之外一律按生产拦下/, '没有体现 fail-closed 语义');
  assert.match(page, /读动作没有写策略：它不会被生产护栏拦/, '「不适用」没有解释——读者会以为是被禁');
  // 白名单必须与后端护栏一致，别在面板上编一套
  const guard = readFileSync(
    new URL('../../src/main/java/io/github/dengmeiluan/infra/mcp/McpProductionGuard.java', import.meta.url),
    'utf8',
  );
  for (const env of ['dev', 'qa', 'uat', 'test', 'testing', 'sit']) {
    assert.ok(guard.includes(`"${env}"`), `后端护栏的非生产白名单里没有 "${env}"，面板的说明要与它一致`);
  }
});

test('KEY INSPECTOR「调用」「记录」两页签要说清「这是什么」', () => {
  // 「调用」原来把两组数据挤在一起、且用「× 1204」表示次数——没单位也没口径。
  assert.match(page, /按工具（累计）/, '「调用」页签缺「按工具（累计）」标题');
  assert.match(page, /与「概览」页签里的「累计调用」同源；这里是该 key 名下的累计次数，不是本次窗口/, '没有写明口径（累计 vs 窗口）');
  assert.match(page, /\{toolName\} · <b>\{count\}<\/b> 次/, '次数没有单位（「× 1204」会被读成倍数）');
  assert.match(page, /最近调用/, '「调用」页签缺「最近调用」分组标题');
  // 源码是**模板字符串**（反引号 + 美元花括号），不是 JSX 插值——断言要按它的真实写法写
  assert.match(page, /本次已加载 \$\{calls\.length\} 条，这里只列前/, '没有说明最近调用只列前 N 条');
  // 工具与方法原来混在同一列（一条写工具名、一条写方法名）
  assert.match(page, /call\.tool && call\.method && call\.tool !== call\.method/, '工具与方法没有合并展示');

  // 「记录」只有几行动作，没有说明它在记什么
  assert.match(page, /管理动作（最近 \{Math\.min\(8, \(activeKey\.auditLog \?\? \[\]\)\.length\)\} 条，倒序）/, '「记录」页签缺标题与口径');
  assert.match(page, /调用的证据在「调用」页签与 05 调用审计/, '没有把「管理动作」与「调用留档」区分开');
});

test('「连接体检 3/4」要说清是谁的 3/4', () => {
  // 成批扫区块头时发现：这个数字单独摆在标题旁，没有单位也没有口径——
  // 读者不知道是「4 项里就绪 3 项」还是别的什么。
  assert.match(page, /\{readyCount\}\/4 项就绪/, '体检就绪数没有单位');
  assert.match(page, /四项就绪判据：端点可发现 \/ 凭证已签发 \/ 客户端配置已复制 \/ 发生过一次真实调用/, '没有说明四项判据分别是什么');
});

test('筛选入口的空态必须整页一致：没命中要说，而且不能说「左侧」', () => {
  // 2026-11-19 逐个筛选入口做了「搜一个必然不存在的值」的实验，发现两处不一致：
  // 02 说的是「左侧没有可展示的工具」——「左侧」是布局假设（≤1024 单栏时没有左）；
  // 04 台账过滤到 0 条时只剩空白，标题的「0/3」是唯一线索。
  assert.ok(!page.includes('左侧没有可展示的工具'), '「左侧」是布局假设，窄档单栏下不成立');
  assert.match(page, /没有匹配「\$\{toolKeyword\.trim\(\)\}」的工具（共 \$\{tools\.length\} 组）。/, '02 工具目录缺「没命中」空态');
  assert.match(page, /没有符合当前条件的密钥（共 \$\{keys\.length\} 把）。/, '04 台账缺「没命中」空态');
  assert.match(page, /清除过滤/, '02 空态没有出口');
  assert.match(page, /清除筛选/, '04 空态没有出口');

  // 方位词必须指向「同一视口、同一状态下」看得见的东西。
  // 「累计调用」在概览页签里，切到「调用」页签时不在屏幕上 → 不能说「上方」。
  assert.ok(!page.includes('与上方「累计调用」'), '「累计调用」在另一个页签，不能说「上方」');
  assert.match(page, /与「概览」页签里的「累计调用」同源/, '跨页签引用要用名字，不能用方位词');
});

test('客户端矩阵搜索到 0 条时必须有空态与出口', () => {
  // 2026-11-19 实测：03 客户端接入页搜索一个不存在的名字，网格**整片空白**、什么都不说——
  // 读者不知道是自己搜错了还是客户端真的没了。05 审计页早就这么做对了，这里对齐。
  assert.match(page, /没有匹配「\$\{clientKeyword\.trim\(\)\}」的客户端。/, '缺「没命中」空态（带关键字）');
  assert.match(page, /还没有可选的客户端——客户端清单来自管理端配置。/, '缺「列表本身为空」的另一半');
  assert.match(page, /清除搜索/, '空态没有出口（清不掉搜索就只能手动删字符）');
});

test('首次使用态：0 条留档时不许说「可能还有更多」', () => {
  // FLAT_PREVIEW_EMPTY_MCP=1 实测：0 条调用时页面还挂着
  // 「仅显示最近 0 条…更早的留档可能没取回来」+「加载更早的 500 条」，KPI 写「0 条 · 可能还有更多」。
  // 这会让第一次进来的人以为数据被藏起来了。截断语义只在**确实取回了数据**时才成立。
  const gates = (page.match(/callsTruncated && calls\.length > 0/g) ?? []).length;
  assert.ok(gates >= 3, `截断相关判断都应加「有数据」前置，现在只有 ${gates} 处`);
});

test('「数据口径」不许直接印服务端 token', () => {
  // 页面原来写「数据口径：{callsSource}」，读者看到的是 persistent / key-recent-calls 这种
  // 英文单词——而它决定「能不能翻到更早的留档」，必须说人话。
  assert.match(page, /describeCallsSource/, '缺口径翻译函数');
  assert.ok(!page.includes('数据口径：{callsSource}'), '口径行还在直接印 token');
  assert.match(page, /label: '持久化留档'/, 'persistent 没有中文说明');
  assert.match(page, /label: 'key 记录上的最近调用预览'/, 'key-recent-calls 没有中文说明');
  assert.match(page, /label: '服务端未标注'/, '未标注值没有兜底说明');
  assert.match(page, /翻不到更早的/, '没说清预览口径的后果');
});

test('面板的每页/上限常量必须与后端一致（跨语言两份常量）', () => {
  // `CALLS_PAGE_SIZE = 500` 与 `EXPORT_MAX_LIMIT = 2000` 是前端写的常量，后端另有权威值：
  // McpCallAuditRecorder 里 `Math.min(2000, limit)`，McpCallCsv 注释写「后端 limit 默认 500」。
  // 两边各自维护，漂了以后面板会承诺服务端不接受的值（导出 2000 行却只回来 500）。
  const recorder = readFileSync(
    new URL('../../src/main/java/io/github/dengmeiluan/infra/mcp/audit/McpCallAuditRecorder.java', import.meta.url),
    'utf8',
  );
  const serverCap = (recorder.match(/Math\.min\((\d+),\s*limit\)/) ?? [])[1];
  assert.ok(serverCap, '没在后端找到 limit 上限（判据失效，先修判据）');
  const uiCap = (page.match(/const EXPORT_MAX_LIMIT = (\d+);/) ?? [])[1];
  assert.strictEqual(uiCap, serverCap, `面板导出上限 ${uiCap} 与后端 ${serverCap} 不一致`);

  const csv = readFileSync(
    new URL('../../src/main/java/io/github/dengmeiluan/infra/mcp/audit/McpCallCsv.java', import.meta.url),
    'utf8',
  );
  const serverDefault = (csv.match(/limit 默认 (\d+)/) ?? [])[1];
  assert.ok(serverDefault, '没在后端注释里找到默认 limit（判据失效，先修判据）');
  const uiPage = (page.match(/const CALLS_PAGE_SIZE = (\d+);/) ?? [])[1];
  assert.strictEqual(uiPage, serverDefault, `面板每页 ${uiPage} 与后端默认 ${serverDefault} 不一致`);
});

test('「以此为模板签发」必须真的签发新 key，不是编辑原 key', () => {
  // 2026-11-19 实测：这个按钮原来调 openEditForm(activeKey)，点开的表单标题是
  // 「编辑「cursor-readonly」」——点保存会**改掉原来那把**，与按钮上的「签发」相反。
  assert.ok(
    !/onClick=\{\(\) => openEditForm\(activeKey\)\}>以此为模板签发/.test(page),
    '「以此为模板签发」还在调 openEditForm，会改成原 key',
  );
  assert.match(page, /onClick=\{\(\) => openIssueFormFromTemplate\(activeKey\)\}>以此为模板签发/, '按钮没指向模板签发');
  // 模板签发的第一件事必须是清掉 editingId——否则提交走的是「更新」分支
  assert.match(page, /const openIssueFormFromTemplate[\s\S]{0,400}setEditingId\(null\)/, '模板签发没有清 editingId');
  // 打开就是填好的，得说清按哪把填的
  assert.match(page, /模板 · \{templateFrom\}/, '表单没说清模板来源');
  // placeholder 不许伪装成已填好的真实 key 名
  assert.ok(!page.includes('placeholder="cursor-readonly"'), '名称 placeholder 写死成了真实 key 名');
  assert.match(page, /placeholder=\{templateFrom \? `可填 \$\{templateFrom\}-copy` : '请输入名称（必填）'\}/);
});

test('MCP 页面不许出现「能点但 Tab 摸不到」的元素', () => {
  // 2026-11-19 用真键盘走了一遍：14 次 Tab 零丢失、每个焦点都有可见焦点框、
  // rail 六个链接与信号带五个节点都在序列里。**能 Tab 到**是那条结论的前提——
  // 只要有人把 onClick 挂在 div/span 上，鼠标还能点、键盘就断了，而截图看不出来。
  const BAD = /<(div|span|li|td|tr|section|article|p)\b[^>]*\sonClick=/;
  // 先自证这条正则会咬：拿一段典型的坏写法试它
  assert.ok(BAD.test('<div className="x" onClick={() => go()}>'), '守卫的正则连坏写法都认不出，等于没守');
  assert.ok(!BAD.test('<button type="button" onClick={() => go()}>'), '正则把 button 也判成坏了');
  const offenders = page.split(/\r?\n/)
    .map((line, index) => ({ line: line.trim(), number: index + 1 }))
    .filter((row) => BAD.test(row.line));
  assert.deepEqual(
    offenders,
    [],
    `这些行把 onClick 挂在非交互元素上（键盘用户点不到）：${offenders.map((row) => `L${row.number}`).join(', ')}`,
  );
});

test('每个筛选输入框与下拉都必须有可访问名', () => {
  // 2026-11-19 用无障碍树普查：04 的搜索框与三个筛选下拉、02 的搜索框与视图下拉、
  // 03 的搜索框、05 的搜索框与四个下拉——**全都没有可访问名**，读屏只念「组合框，空白」
  // 或干脆什么都不念。它们都没有可见 label（只有占位符或当前值），所以必须显式 aria-label。
  const lines = page.split(/\r?\n/);

  /** 取一个 JSX 元素的**完整属性块**（从开标签那行到 `/>` 或 `>` 结束）。
      不能用「前后各看几行」——实测那样会被隔壁元素的 aria-label 满足，等于没守。 */
  const blockOf = (start) => {
    const collected = [lines[start]];
    for (let i = start + 1; i < Math.min(lines.length, start + 14); i += 1) {
      collected.push(lines[i]);
      if (/\/>\s*$/.test(lines[i]) || /^\s*>\s*$/.test(lines[i])) break;
    }
    return collected.join('\n');
  };

  const offenders = [];
  lines.forEach((line, index) => {
    const block = /<Input|<Select/.test(line) ? blockOf(index) : '';
    if (/<Input/.test(line) && /placeholder="/.test(block) && !block.includes('aria-label')) {
      offenders.push(`L${index + 1} 输入框只有占位符：${line.trim().slice(0, 40)}`);
    }
    // 下拉：antd 会把 aria-label 转给内层 input；没有它读屏拿不到名字。
    // 注意 `<Select` 常常就是行尾（属性从下一行开始），所以正则要允许行尾。
    if (/<Select(?:[<\s]|$)/.test(line) && !block.includes('aria-label')) {
      offenders.push(`L${index + 1} 下拉没有 aria-label：${line.trim().slice(0, 40)}`);
    }
  });

  // 先自证判据会咬：拿一段典型坏写法试它
  const dirties = '<Select\n  size="small"\n  value={x}\n/>';
  assert.ok(!dirties.includes('aria-label'), '自证失败：坏样例竟然带 aria-label');

  assert.deepEqual(offenders, [], `这些控件读屏没有名字：\n${offenders.join('\n')}`);
});

test('范围页签的权限串与工具白名单可整组复制', () => {
  // 2026-11-19：这些串要粘进宿主角色 / yml 才生效，原来只能一个个手抄。
  // 整组复制一次（按行分隔）比给每个 chip 加按钮干净。
  assert.match(page, /aria-label="复制全部权限串"/, '权限串没有整组复制入口');
  assert.match(page, /copyText\(activeKey\.permissions\.join\('\\n'\), '权限串'\)/, '权限串复制没有按行分隔地复制');
  assert.match(page, /aria-label="复制全部工具白名单"/, '工具白名单没有整组复制入口');
  // 未受限时要复制「真正生效的」那一份（全部工具名），否则复制出来是空的
  assert.match(
    page,
    /activeKey\.allowedTools\.length \? activeKey\.allowedTools : tools\.map\(\(tool\) => tool\.name\)\)\.join\('\\n'\)/,
    '白名单复制没有处理「未单独限制」的情况',
  );
});

test('客户端配置路径可复制，没有路径时不显示按钮', () => {
  // 2026-11-19：按 §11.2 新那条问句（「读者拿到之后能立刻用它做点什么吗」）扫出来的——
  // 配置路径是「粘进编辑器/终端就能用」的机器串，原来只是一段等宽文本。
  assert.match(page, /复制配置路径 \$\{client\.configPath\}/, '配置路径没有带具体路径的复制按钮');
  assert.match(page, /copyText\(client\.configPath as string, '配置路径'\)/, '复制按钮没有真的复制路径');
  assert.match(page, /\{client\.configPath \? \(/, '没有「无路径就不显示按钮」的判断');
});

test('预览取数不许依赖 loadCalls（否则每敲一个字符都重拉一次）', () => {
  // 2026-11-19 实测：快速敲 6 个字符（每 60ms）产生 **25 个请求**——overview + keys + calls
  // 每击键各来一遍，calls 还会发两次；而代码里明明有 300ms 防抖。根因是几处 effect 把
  // `loadCalls` 放进了依赖数组：它是 useCallback，identity 随 callKeyword 变，
  // 于是防抖被**架空**。修后同样操作只剩 **1 个请求**（keyword=opsbot）。
  assert.ok(
    !/\}, \[canView, loadOverview, loadKeys, loadCalls, selectedKeyId\]\);/ .test(page),
    '挂载预取又依赖了 loadCalls（每击键都会重拉 overview + keys + calls）',
  );
  assert.ok(
    !/\}, \[canView, activeTab, inspectorTab, loadCalls, selectedKeyId\]\);/ .test(page),
    '「进入审计面才拉」那条 effect 又依赖了 loadCalls',
  );
  // 防抖那条必须还在（它才是筛选变化的唯一触发点）
  assert.match(page, /window\.setTimeout\(\(\) => \{\s*void loadCalls\(selectedKeyId \?\? undefined\);\s*\}, 300\)/,
    '300ms 防抖那条 effect 不见了');
});

test('留档读取失败时 KPI 不许把「没读到」画成 0', () => {
  // 2026-11-19 用 FLAT_PREVIEW_CALLS_STATUS=500 注入故障实测：KPI 显示
  // 「0 调用 · 0 失败 · 0 来源 IP」，而同一屏下方写着「调用留档未加载」——
  // 读者先看到 0 就下结论「从没调用过」。
  //
  // 根因不在渲染，在状态：`setCallsLoaded(true)` 写在 finally 里，**失败也算「加载过」**。
  // 「已加载」只能表示真的取到了；失败由 callsFailed / callsLoading 表达。
  assert.ok(
    !/finally \{\s*setCallsLoading\(false\);\s*setCallsLoaded\(true\);/.test(page),
    'callsLoaded 又在 finally 里置真了（失败会被当成已加载）',
  );
  // 三个会误导的 KPI 必须以「已加载」为条件
  for (const field of ['filteredCalls.length', 'failed', 'ips']) {
    assert.match(
      page,
      new RegExp(`mcp-kpi-value">\\{callsLoaded \\? ${field.replace('.', '\\.')} : '—'\\}`),
      `KPI「${field}」没有区分「没读到」`,
    );
  }
});

test('耗时的单位写法必须统一（走 formatDuration，不直拼 `ms`）', () => {
  // 2026-11-19 实测：同一个页面里两种写法并存——表格是「38 ms」，而「哪个工具慢」那一行与
  // 摘要里是「38ms」。同一个单位两种写法，读者会怀疑是两个不同的量。
  // 全站唯一的耗时格式化入口是 `formatDuration`（<1000 给「38 ms」，否则「1.50 s」）——
  // 直拼 ms 还会漏掉秒级换算。
  //
  // 例外：**查询参数**允许无空格（`ge${callMinMs}ms` 是拼给后端/URL 的机器格式，不是文案）。
  const offenders = page.split(/\r?\n/)
    .map((line, index) => ({ line: line.trim(), number: index + 1 }))
    .filter((row) => /\}\s?ms\b/.test(row.line))
    // `} ms`（带空格）本来就对；只有 `}ms` 无空格才算直拼
    .filter((row) => /\}ms\b/.test(row.line))
    .filter((row) => !/minMs|ge\$/i.test(row.line));
  assert.deepEqual(
    offenders.map((row) => `L${row.number}: ${row.line.slice(0, 50)}`),
    [],
    '这些地方把 ms 直接拼在插值后面（应与 formatDuration 一致，用「N ms」）',
  );
  assert.match(page, /formatDuration\(row\.avgMs\)/, '「均」没有走 formatDuration');
  assert.match(page, /formatDuration\(row\.maxMs\)/, '「峰」没有走 formatDuration');
});

test('界面文案里不许留模板占位符（`共 N 把` 这种）', () => {
  // 2026-11-19 实测：04 的 KPI 首格标签写着「共 N 把」——`N` 是个没被替换的占位符，
  // 与左边的数字并排读成「3 · 共 N 把」。同一行其它格都是裸名词（启用 / 今日请求 / …）。
  // 这类残留只有肉眼看得见：类型系统不管字符串内容，截图也只是"一行字"。
  const strayPlaceholders = [...page.matchAll(/>[^<>{}\n]*\b[NM]\b[^<>{}\n]*</g)]
    .map((match) => match[0].trim())
    // 允许的：真正的变量插值（含 `{`）已被上面的排除；剩下的裸 N/M 都是残留
    .filter((text) => !/^>[^<]*[（(]/.test(text));
  assert.deepEqual(strayPlaceholders, [], `这些文案里还留着没替换的占位符：${strayPlaceholders.join(' / ')}`);
  assert.match(page, /<span className="mcp-kpi-label">密钥总数<\/span>/, 'KPI 首格应当写名词「密钥总数」');
});

test('提示词要写出参数名，不能只说「N 参数」', () => {
  // 2026-11-19 实测：提示词行只写「3 参数 · 只读」——说有几个、不说是哪几个，
  // 想看参数名只能自己去敲 prompts/list。参数名是管理端**已经拿到**的数据。
  // 必填要标出来：提示词缺参数不会报错（只留占位符），用户更需要知道哪些是必填。
  // 同日 chip 化升级（用户实报「扁平化不代表没有高亮区分」）：参数串从
  // `'参数：' + join(' · ')` 纯文本改为逐参数 SemanticTag，判据随之更新——
  // 「逐参数 map 渲染」与「required 分档」就是新的「列全参数名 + 标必填」。
  assert.match(page, /<>参数：\{\(prompt\.arguments \?\? \[\]\)\.map\(\(arg\) => \(/, '提示词没有逐参数列出参数名');
  assert.match(page, /tone=\{arg\.required \? 'warning' : 'neutral'\}/, '必填参数没有分档标记');
  assert.ok(
    !/\{\(prompt\.arguments \?\? \[\]\)\.length\} 参数/.test(page),
    '提示词又退回「只报数量不报名」的写法',
  );
});

test('资源地址与模板地址必须可复制', () => {
  // 2026-11-19 实测：资源行原来只是 `<code>infra://connections</code>`，得手动选中。
  // 页里其它机器串（端点、命令、key）都有复制按钮，资源 URI 却没有——**看到但拿不走**。
  // 现在每行一个 `复制资源地址 <uri>`（aria-label 带具体 URI，读屏能分清是哪一个），
  // 模板那个长串另给一个「复制模板」按钮。
  assert.match(page, /复制资源地址 \$\{resource\.uri\}/, '资源行没有带具体 URI 的复制按钮');
  assert.match(page, /copyText\(resource\.uri, '资源地址'\)/, '资源行复制按钮没有真正复制 URI');
  assert.match(page, /aria-label="复制全部资源模板地址"/, '模板串没有复制入口');
});

test('工具清单标题必须跟着筛选走，不能一直报总数', () => {
  // 2026-11-19 实测：筛「conn」后列表只剩 1 组，标题仍写「5 组 · 13 动作」——
  // 数字没说自己算的是哪一段，读者不知道谁对。
  assert.match(page, /toolFilterActive/, '缺少「是否有筛选」的判断');
  assert.match(
    page,
    /筛选后 \$\{filteredTools\.length\} 组 · \$\{filteredActionCount\} 动作，共 \$\{tools\.length\} 组/,
    '筛选态的标题没有同时给出「筛选后」与「共」两个口径',
  );
  assert.match(page, /filteredActionCount/, '没有按筛选后重算动作数');
});

test('体检报告的两个复制按钮：没有报告时必须禁用，跑完才可点', () => {
  // 2026-11-19 实测：跑之前两个都 disabled；跑完变可点，产出
  //   复制报告 → 300 字符文本（「体检结论：…」+ 每条 ✓/!/✗）
  //   复制 JSON → 1551 字符**合法 JSON**（schemaVersion / verdict / summary / checkedAt）
  // 禁用是诚实性：没有报告时让按钮可点，用户会拿到空内容还以为复制成功了。
  // 两个按钮都必须以「是否存在体检报告」为禁用条件（按出现次数判，不靠字符窗口——
  // 中间隔着整段 copyText，窗口写小了会假红）
  const guards = (page.match(/disabled=\{!doctorReport\}/g) ?? []).length;
  assert.ok(guards >= 2, `只有 ${guards} 个按钮按「有没有报告」禁用，应为 2（复制报告 / 复制 JSON）`);
  for (const label of ['复制报告', '复制 JSON']) {
    assert.ok(page.includes(label), `找不到「${label}」按钮`);
  }
});

test('信号链五节点各自跳对工作台，箭头不许可点', () => {
  // 2026-11-19 实测（逐个点）：客户端→03、传输→01、身份→04、范围→02、留档→05，箭头是 span。
  // 这条链是「读这张图的人能直接去到负责它的那一页」的唯一入口，映射错了就是死胡同。
  for (const [label, tab] of [
    ['客户端', 'clients'],
    ['传输', 'overview'],
    ['身份', 'keys'],
    ['范围', 'tools'],
    ['留档', 'audit'],
  ]) {
    assert.match(
      page,
      new RegExp(`label: '${label}'[\\s\\S]{0,400}?tab: '${tab}'`),
      `信号链「${label}」没有指向 ${tab} 工作台`,
    );
  }
  // 箭头是装饰：不该是按钮，也不该进无障碍树
  assert.match(page, /className="mcp-signal-arrow" aria-hidden="true"/, '箭头缺少 aria-hidden，读屏会念「箭头」');
  assert.ok(!/mcp-signal-arrow"[^>]*onClick/.test(page), '箭头被做成了可点元素');
});

test('信号链 grid 等宽轨道：平铺参差根治（W-B2）', () => {
  // 2026-11-22 用户主诉「平铺参差」：flex+wrap 下末行节点 grow 变宽——首行/末行不同宽；
  // 箭头又是独立 flex 项，wrap 后悬在行尾。根治 = grid 等宽轨道（同页 .mcp-check-grid
  // 判例）：repeat(auto-fit, minmax(150px, 1fr))，列数由容器宽决定，跨行也同宽。
  assert.match(css, /\.mcp-signal-chain \{[^}]*display: grid;/, '信号链应是 grid 容器');
  assert.match(
    css,
    /\.mcp-signal-chain \{[^}]*grid-template-columns: repeat\(auto-fit, minmax\(150px, 1fr\)\);/,
    '信号链缺等宽轨道模板 repeat(auto-fit, minmax(150px, 1fr))',
  );
  assert.doesNotMatch(css, /\.mcp-signal-chain \{[^}]*flex-wrap/, '信号链不应残留 flex-wrap（wrap + 末行 grow 是参差根源）');
  assert.doesNotMatch(css, /\.mcp-signal \{[^}]*flex: 1 1 150px/, '节点卡不应再带 flex 弹性基数（宽度交给轨道）');
  // 箭头裁决：不做链的独立 grid 项——收进卡内右上角（绝对定位角标），末节点不画。
  // React.Fragment 随「箭头独立项」一起退役：链的子项只剩五枚节点卡。
  assert.match(css, /\.mcp-signal \{[^}]*position: relative/, '节点卡缺定位锚（卡内箭头的绝对定位需要它）');
  assert.match(css, /\.mcp-signal-arrow \{[^}]*position: absolute/, '箭头应是卡内绝对定位角标，不再是链的独立项');
  assert.match(
    page,
    /index < signalNodes\.length - 1 \? <span className="mcp-signal-arrow" aria-hidden="true">→<\/span> : null/,
    '箭头应随卡条件渲染（末节点不画），不再做链的独立子项',
  );
  // 窄档定宽 132px 随迁 grid 列流：横向单行自滚行为不变（不许纵向堆叠，判例见 CSS 同处注释）
  assert.match(
    css,
    /\.mcp-signal-chain \{[^}]*grid-auto-flow: column; grid-auto-columns: 132px;/,
    '窄档 132px 定宽应随迁 grid 列流（单行横滚行为不变）',
  );
});

test('信号链收起钮两分支对称：同一开关同一视觉权重（W-B2）', () => {
  // 2026-11-22 用户实报：收起态是 type="text" 小钮、展开态却是默认边框钮——同一开关
  // 两种视觉权重。对称化：两分支都 text + small；文案互为镜像（展开信号链 › / 收起信号链 ‹）。
  // 2026-11-24 用户再报「展开收起按钮会偏移、与客户端接入重叠」：两态曾分居页头右簇
  // 与链尾两处。现在常驻同一行容器 .mcp-signal-row，开关钉同一右缘（收起态行高收窄），
  // 文案由 signalCollapsed 三元切换、aria-expanded 取反——一个开关一个位置。
  assert.match(
    page,
    /className=\{`mcp-signal-row\$\{signalCollapsed \? ' is-collapsed' : ''\}`\}/,
    '两态必须共用同一行容器（位置不漂移的前提）',
  );
  assert.match(
    page,
    /<Button type="text" size="small" onClick=\{toggleSignal\} aria-expanded=\{!signalCollapsed\}>/,
    '开关须为 text 小钮，且两态共用 aria-expanded',
  );
  assert.match(
    page,
    /signalCollapsed \? '展开信号链 ›' : '收起信号链 ‹'/,
    '同一按钮的文案必须互为镜像',
  );
  assert.match(
    page,
    /<\/nav>\s*\)\}\s*<Button type="text" size="small" onClick=\{toggleSignal\}/,
    '开关应在 nav 之外、由行容器统一承载',
  );
  assert.doesNotMatch(
    page,
    /page-masthead-aside[\s\S]{0,600}toggleSignal/,
    '开关不得再放页头右簇（与客户端接入抢位的漂移根因）',
  );
});

test('密钥卡片的「审计」必须真的跳去 05，而不是留在 04', () => {
  // 2026-11-19 实测：它原来 `setActiveTab('keys')` + 把检查器切到「调用」页签——**留在 04**，
  // 而按钮写的是「审计」。用户要找的台账在 05。改成带 key 跳过去后，05 的筛选显示
  // 「ops-bot（infra_mcp_rw02）」，行数也按该 key 收窄。
  assert.match(
    page,
    /setSelectedKeyId\(key\.id\); setActiveTab\('audit'\)/,
    '「审计」没有跳到 05 调用审计',
  );
  assert.ok(
    !/setInspectorTab\('calls'\); setActiveTab\('keys'\)/.test(page),
    '「审计」还留在 04（那是检查器的「调用」页签，不是审计台账）',
  );
});

test('带入了完整明文时，片段下方必须警告「这是真凭据」', () => {
  // 2026-11-19 实测：「去客户端接入」把刚生成的明文带进 03 页，片段里就是真 key
  // （下载配置写出的文件也是），而页面上原来只说「已带入完整明文」——不够，
  // 用户很容易把它贴进工单或群聊。这是安全提示，必须有守卫。
  assert.match(page, /这一段（以及「下载配置」写出的文件）里是/, '没有警示片段含真实凭据');
  assert.match(page, /不要贴进共享文档、工单或群聊/, '没有说清「别贴到哪」');
  assert.match(page, /明文只在签发 \/ 轮换时给一次，怀疑泄露就轮换/, '没有给出怀疑泄露时的动作');
  // 只在真的带入明文时显示，否则平时也挂一条警告会变成噪音
  assert.match(page, /\{onboardingSecret \?/, '警告没有以「是否带入明文」为条件');
});

test('审计表的两个可排序列：按钮能点、aria-sort 跟着走', () => {
  // 2026-11-19 实测：点「时间」内层按钮 → 升序（行序翻转）→ 再点 → 降序，`aria-sort` 同步变化。
  // 注意表头 `span` 本身没有 onClick，可点的是里面的 `.mcp-sort-button`——
  // 我第一版探针点的是 span，白跑一轮。
  for (const [key, label] of [['at', '时间'], ['ms', '耗时']]) {
    assert.match(page, new RegExp(`aria-sort=\\{sortAria\\('${key}'\\)\\}`), `${label} 列没绑 aria-sort`);
    assert.match(page, new RegExp(`onClick=\\{\\(\\) => toggleCallSort\\('${key}'\\)\\}`), `${label} 列没有排序开关`);
  }
  assert.match(page, /className="mcp-sort-button"/, '排序按钮类名丢了——样式与可点击性都挂在它上面');
  // 按钮里只有「时间 ↓」，箭头是装饰字符：读屏会念「向下箭头」，方向也只能靠字形看。
  // 给它一句完整的话，顺带让自动化探针有个稳定选择器（这张表上的探针我点错过两次）。
  assert.match(page, /aria-label=\{sortLabel\('at', '时间'\)\}/, '时间列的排序按钮没有可读名称');
  assert.match(page, /aria-label=\{sortLabel\('ms', '耗时'\)\}/, '耗时列的排序按钮没有可读名称');
  // 2026-11-27 可读名称统一走 tableSort.sortHeaderLabel（含当前态与循环语义），不再自拼。
  assert.match(page, /const sortLabel = \(by: AuditSortBy, name: string\) => \(\s*\n\s*sortHeaderLabel\(name, AUDIT_SORT_KIND\[by\], callSort\?\.by === by \? callSort\.dir : null\)/,
    '可读名称没有走统一句法（sortHeaderLabel）');
});

test('一次性明文弹层：关闭即从页面消失，全选与复制都给到那一串', () => {
  // 2026-11-19 实测（轮换后弹出）：①「全选 key」→ selection 恰好是那 34 字符明文；
  // ②「复制 key」→ 剪贴板内容与明文逐字相同，toast 说「完整 key 已复制——它只在这个窗口里出现」；
  // ③「我已保存，关闭」后 `document.body.innerText` 里**再也找不到这串明文**。
  // 第③条是安全属性，必须有守卫：明文只允许在弹层打开期间存在于 DOM 里。
  assert.match(page, /setSecretModal\(null\)/, '关闭弹层时没有清掉 secretModal（明文会留在状态里）');
  assert.match(page, /onClick=\{selectSecretText\}>全选 key/, '「全选 key」没有指向选中文案的实现');
  assert.match(page, /完整 key 已复制——它只在这个窗口里出现/, '复制反馈没说清「只在这个窗口里出现」');
});

test('所有破坏性确认框都默认聚焦「取消」（轮换和撤销一样）', () => {
  // 2026-11-19 实测：撤销有 autoFocusButton: 'cancel'，轮换没有——而轮换的文案自己写着
  // 「旧明文立即失效、所有客户端都要换」。antd 默认聚焦 OK，打开后顺手回车就轮换了。
  const confirms = (page.match(/Modal\.confirm\(\{/g) ?? []).length;
  const cancelFocus = (page.match(/autoFocusButton: 'cancel'/g) ?? []).length;
  assert.ok(confirms > 0, '没找到 Modal.confirm，判据失效');
  assert.strictEqual(cancelFocus, confirms, `${confirms} 个确认框里只有 ${cancelFocus} 个默认聚焦「取消」`);
});

test('五工作台齐全且顺序固定（01–05）', () => {
  const workbenches = arrayLiteral('WORKBENCHES');
  for (const label of ['接入总览', '工具目录', '客户端接入', '密钥', '调用审计']) {
    assert.ok(workbenches.includes(`label: '${label}'`), `WORKBENCHES 缺「${label}」工作台`);
  }
  // 顺序即 IA：用 index 关系断言，而不是数个数（数个数漏掉「顺序被调换」这种退化）
  const order = ['接入总览', '工具目录', '客户端接入', '密钥', '调用审计']
    .map((label) => workbenches.indexOf(`label: '${label}'`));
  assert.deepEqual(
    [...order].sort((a, b) => a - b),
    order,
    '五工作台的顺序被调换了——IA 是产品承诺，顺序变了等于换了一套信息架构',
  );
  // tab 内角标编号固定 01–05
  for (const no of ['01', '02', '03', '04', '05']) {
    assert.ok(workbenches.includes(`no: '${no}'`), `WORKBENCHES 缺编号 ${no}`);
  }
  assert.doesNotMatch(workbenches, /no: '06'/, '多出了第 6 个工作台——本轮口径是固定五个，不增不减');
});

test('左轨 tablist 支持 ←/→/Home/End 键切', () => {
  assert.match(page, /role="tablist"/, '左轨必须是 tablist（这是键盘用户唯一的入口语义）');
  assert.match(page, /role="tab"/, 'tab 项必须声明 role="tab"');
  for (const key of ['ArrowRight', 'ArrowLeft', 'Home', 'End']) {
    assert.ok(page.includes(`'${key}'`), `键盘切换缺少 ${key} —— 只支持方向键一半等于没有无障碍`);
  }
  // 焦点必须跟着选中项走（否则键盘用户按了键但焦点留在旧 tab 上）
  assert.match(page, /tabRefs\.current\[next\]\?\.focus\(\)/, '键盘切换后没有把焦点移过去');
});

test('信号链五节点存在，且与 tab 共用同一个 setter', () => {
  const signal = arrayLiteral('signalNodes');
  for (const label of ['客户端', '传输', '身份', '范围', '留档']) {
    assert.ok(signal.includes(`label: '${label}'`), `信号链缺「${label}」节点`);
  }
  // 每个节点都带落点 tab
  const tabTargets = [...signal.matchAll(/tab: '(\w+)'/g)].map((m) => m[1]);
  assert.equal(tabTargets.length, 5, `信号链节点没有全部声明落点 tab（只找到 ${tabTargets.length} 个）`);
  // ⚠ 关键：链路点击与 tab 点击必须是同一个 setter（setActiveTab），
  // 否则「点链路跳转」只是把某处局部状态改了，页面不动。
  assert.match(
    page,
    /onClick=\{\(\) => setActiveTab\(node\.tab\)\}/,
    '信号链节点没有调用 setActiveTab(node.tab)——链路与 tab 会是两套状态',
  );
  const setterUses = [...page.matchAll(/setActiveTab\(/g)].length;
  assert.ok(setterUses >= 5, `setActiveTab 只被调用 ${setterUses} 次，链路/快捷入口不可能都接上`);
});

test('一次性明文弹窗三铁律：不可遮罩关、不可 Esc 关、无关闭按钮', () => {
  // 明文只出现一次，误关 = 只能轮换，而轮换要改一圈客户端配置
  assert.match(page, /maskClosable=\{false\}/, '缺少 maskClosable={false}——点遮罩就能关掉明文');
  assert.match(page, /keyboard=\{false\}/, '缺少 keyboard={false}——Esc 就能关掉明文');
  assert.match(page, /closable=\{false\}/, '缺少 closable={false}——右上角 × 就能关掉明文');
  // 复制失败必须全选并提示 Ctrl+C（而不是只说一句「复制失败」）
  assert.match(page, /Ctrl\+C/, '复制失败时没有提示 Ctrl+C——用户拿不到明文');
  assert.match(page, /selectSecretText/, '缺少全选明文的落点');
  assert.match(page, /完整 key 只显示这一次/, '缺少「只显示这一次」的警示文案');
  // 下载 .env 与可粘贴配置两段都要有（§A.3）
  assert.match(page, /下载 \.env/, '缺少「下载 .env」出口');
  assert.match(page, /可直接粘贴的客户端配置/, '缺少可折叠的客户端配置段');
  assert.match(page, /我已保存，关闭/, '缺少唯一的关闭出口');
});

test('权限串门禁：无 infra:mcp:key:issue 时签发入口不渲染', () => {
  assert.match(page, /const ISSUE_PERMISSION = 'infra:mcp:key:issue'/, '签发权限串常量缺失或改名');
  assert.match(page, /const REVOKE_PERMISSION = 'infra:mcp:key:revoke'/, '撤销权限串常量缺失或改名');
  assert.match(page, /const VIEW_PERMISSION = 'infra:mcp:overview'/, '台账查看权限串常量缺失或改名');
  // 三枚权限串必须分别裁决（能看台账 ≠ 能签发 ≠ 能撤销）
  assert.match(
    page,
    /const canIssue = useAuthStore\(\(state\) => state\.permissions\.includes\(ISSUE_PERMISSION\)\)/,
    'canIssue 不是按权限串真值计算的——按钮可见性会失控',
  );
  assert.match(
    page,
    /const canRevoke = useAuthStore\(\(state\) => state\.permissions\.includes\(REVOKE_PERMISSION\)\)/,
    'canRevoke 不是按权限串真值计算的',
  );
  // 签发按钮与签发入口都必须包在 canIssue 条件里（渲染期裁决，不是点击后 403）
  const issueGates = [...page.matchAll(/\{canIssue \?/g)].length;
  assert.ok(issueGates >= 2, `签发入口只在 ${issueGates} 处受 canIssue 门禁——页头/台账/表单漏了任一处都不算裁决`);
  assert.match(page, /canRevoke \?/, '撤销入口没有按 canRevoke 门禁');
  // 反向：不许「先渲染再靠 403 兜」——页面里不得出现 disable 化的签发替代
  assert.doesNotMatch(page, /签发密钥[^\n]*\n[^\n]*disabled=\{!canIssue\}/, '签发入口是禁用而不是不渲染');
});

test('生产写禁令在页面上可见（工具目录与接入总览各一处）', () => {
  assert.match(page, /const PRODUCTION_WRITE_LABEL = '生产写禁止'/, '标签常量缺失或改名');
  const occurrences = [...page.matchAll(/\{PRODUCTION_WRITE_LABEL\}/g)].length;
  assert.ok(
    occurrences >= 3,
    `「生产写禁止」只在 ${occurrences} 处渲染——它是本项目唯一硬不变量，必须在总览/工具目录/签发表单都看得见`,
  );
  // 写动作的策略列必须逐行动态渲染，而不是一句总说明
  assert.match(page, /policy\.write\s*\n?\s*\? <span className="mcp-flag is-blocked">\{PRODUCTION_WRITE_LABEL\}<\/span>/, '写动作没有逐行显示生产写禁令');
  // 不得出现软化措辞——软一级运维就会去试
  assert.doesNotMatch(page, /建议不要|尽量避免生产写/);
});

test('密钥数据面只用台账端点，且永不回显哈希', () => {
  assert.match(api, /const BASE = '\/infrastructure\/mcp'/, 'api/mcp.ts 的端点基址被改名或删除了');
  for (const path of [
    '`${BASE}/overview`',
    '`${BASE}/keys`',
    '`${BASE}/keys/calls`',
    '`${BASE}/keys/${id}/rotate`',
    '`${BASE}/keys/${id}/revoke`',
    '`${BASE}/keys/${id}/secret`',
  ]) {
    assert.ok(api.includes(path), `api/mcp.ts 缺少端点 ${path}`);
  }
  // 永不含 keyHash / 明文：类型层就该没有这两个字段
  assert.doesNotMatch(api, /^\s*keyHash\??:/m, 'API 类型里出现了 keyHash——面板不该有这个字段');
  assert.doesNotMatch(page, /\{key\.token\}/, '页面渲染了 token 值');
  // 页面自己不拼 HTTP：写操作一律经 api/mcp.ts（拦截器负责解包与错误归一）
  assert.doesNotMatch(page, /request\.(post|put|delete|patch)\(/, '页面里直接发写请求——应经 api/mcp.ts');
});

test('四态分离：会话 / 加载 / 403 / 功能未开 / 失败各有落点', () => {
  // 2026-11-27：门禁块收进 ConsoleSessionGate（文案在组件内；页面只需接线）
  assert.match(page, /<ConsoleSessionGate \/>/);
  assert.match(page, /infra-state-loading/);
  assert.match(page, /会话或权限状态不可用/);
  assert.match(page, /无 MCP 接入查看权限/);
  assert.match(page, /MCP 功能未启用/);
  assert.match(page, /infrastructure\.mcp\.enabled=true/);
  assert.match(page, /MCP 配置读取失败/);
  // 失败必须带原因与重试
  assert.match(page, /onClick=\{\(\) => void loadOverview\(\)\}>重试<\/Button>/);
  // 空台账要说明「任何请求都会 401」，而不是留白
  assert.match(page, /fail-closed/);
  // 审计空态要区分「没有调用」与「端点坏了」
  assert.match(page, /还没有调用留档/);
});

test('客户端矩阵 ≥15 家且含配置路径与片段类型（2026-11-20 名册扩充随迁）', () => {
  const clients = arrayLiteral('CLIENTS');
  const count = [...clients.matchAll(/\{ id: '/g)].length;
  // 2026-11-20 用户实报「罗列的客户端不够全」：下限 12→15。上限 16→23 同批随迁——
  // 「矩阵退化成清单」的原担忧由既有渐进披露兜底（CLIENT_REVEAL_STEP=8 默认只列 8 家 +
  // 搜索框），上限守的是「每家都必须是核实过 configPath 的真客户端，不是凑数清单」。
  // 同日晚些时候 zcode 接入战役（与 mcp/infra-mcp-cli.mjs 同批，见下方「清单一致」用例）
  // 再 +1：23→24。上限随迁理由不变——zcode 是 CLI 侧已核实落地的真客户端，不是凑数。
  // 2026-11-21 波8 R162 名册扩展再随迁：24→29（CLI 侧核实进 5 家——continue/kilo-code/
  // q-cli/crush/warp，每家 configPath 按官方文档核实，Aider 因官方无 MCP 支持不进）。
  // 同日波9 W-F5 再随迁：29→33（copilot-cli/amp/droid/augment 四家，官方文档核实——
  // docs.github.com / ampcode.com / docs.factory.com / docs.augmentcode.com）。
  // 上限守的仍是「核实过的真客户端」而非数量本身。
  assert.ok(count >= 15, `客户端矩阵只有 ${count} 家——名册扩充后要求 ≥15 家`);
  assert.ok(count <= 33, `客户端矩阵有 ${count} 家——超过 33 家说明在往清单里凑数`);
  for (const field of ['kind:', 'configPath:', 'snippet:', 'note:']) {
    assert.ok(clients.includes(field), `客户端项缺字段 ${field}`);
  }
  // 边界块必须写成反色陈述，而不是藏起来
  assert.match(page, /MCP Server 不是客户端/);
  // 排障三段齐全
  for (const hint of ['context-path', 'Unexpected token', 'MCP_KEY_REVOKED']) {
    assert.ok(page.includes(hint), `排障段缺「${hint}」`);
  }
});

test('R168 拒写族 kind 诚实档：install --write 拒写的客户端不标「CLI 可写入」', () => {
  // CLI 侧 refusalReason 的判据：snippet==='yaml' 一律拒写（goose/deepseek-runtime/
  // continue），crush 专门拒写（crushrc Bash 语法，JSON 旧格式已 deprecated）。
  // 页面把这几家标「CLI 可写入」是失真——用户以为 install --write 能写进去，
  // 实际拿到 written:false + 拒绝理由。kilo/q-cli/warp 是 JSON 真可写，保持原档。
  const clients = arrayLiteral('CLIENTS');
  for (const id of ['crush', 'goose', 'deepseek-runtime', 'continue']) {
    const entry = clients.split('\n').find((line) => line.includes(`{ id: '${id}',`));
    assert.ok(entry, `客户端矩阵缺 ${id}`);
    assert.ok(
      !entry.includes("kind: 'CLI 可写入'"),
      `${id} 的 install --write 是拒写通道，kind 不得标「CLI 可写入」：${entry.trim()}`,
    );
  }
  // 波9（2026-11-21）随迁：copilot-cli/amp/droid/augment 四家键结构清晰、JSON 深度合并
  // 可直达（amp 是字面键 amp.mcpServers，单键链长度 2），install --write 均可写——
  // 与 kilo/q-cli/warp 同档，kind 标「CLI 可写入」。
  for (const id of ['kilo-code', 'q-cli', 'warp', 'copilot-cli', 'amp', 'droid', 'augment']) {
    const entry = clients.split('\n').find((line) => line.includes(`{ id: '${id}',`));
    assert.ok(
      entry && entry.includes("kind: 'CLI 可写入'"),
      `${id} 是 JSON 可写通道，kind 应保持「CLI 可写入」`,
    );
  }
});

test('UI 添加型客户端渲染步骤小卡，不渲染代码块（2026-11-20）', () => {
  // Cherry Studio / JetBrains 这类「设置面板里点出来」的客户端没有配置文件：
  // 给它们 mcpServers JSON 代码块，用户会去找不存在的文件。snippet: 'ui' 是第四种
  // 片段形态（json/toml/command/yaml 之外），渲染物是「界面路径 + 操作步骤」。
  const clients = arrayLiteral('CLIENTS');
  assert.ok(clients.includes("snippet: 'ui'"), '没有 snippet: \'ui\' 形态的客户端');
  assert.ok(clients.includes('uiSteps:'), 'UI 型客户端缺操作步骤字段 uiSteps');
  // 渲染分支：'ui' 走 mcp-ui-steps 小卡，其余仍走 mcp-code-block 代码块
  assert.match(page, /client\.snippet === 'ui' \?/, '渲染层没有为 ui 形态分支');
  assert.match(page, /mcp-ui-steps-list/, '缺步骤列表容器');
  assert.match(css, /\.mcp-ui-steps \{/, 'mcp-tools.css 缺 .mcp-ui-steps 样式');
  // 下载配置只对「有配置文件」的形态有意义：UI 型必须藏掉下载出口
  assert.match(page, /client\.snippet !== 'ui' \? \(\s*<Button[\s\S]{0,220}?下载配置/, 'UI 型客户端仍显示「下载配置」');
  // 片段类型行不许把 'ui' 印成生硬的 "UI"：要说清「没有配置文件」这件事
  assert.match(page, /设置面板（无配置文件）/, '片段类型行没有把 ui 形态说成人话');
});

test('样式：扁平语言 v2 合规（零硬编码色、零裸圆角、斑马承担分隔）', () => {
  assert.doesNotMatch(css, /#[0-9a-fA-F]{6}/, 'mcp-tools.css 出现硬编码色值，请走语义令牌');
  assert.doesNotMatch(css, /border-radius:\s*\d+px/, 'mcp-tools.css 出现裸圆角字面量，请走 --infra-radius-*');
  // 逐条查 box-shadow 声明：扁平语言 v2 只允许 none（浮层投影由 antd 令牌承担）
  const shadows = [...css.matchAll(/box-shadow:\s*([^;\n]+);/g)].map((match) => match[1].trim());
  assert.deepEqual(
    shadows.filter((value) => value !== 'none'),
    [],
    `出现装饰性投影（只允许 box-shadow: none）：${shadows.join(' | ')}`,
  );
  // 行线归零，分隔交给斑马（本页整表渲染，nth-child(even) 安全）。
  // 正则不绑行内格式：切片为压预算把「只含声明」的规则块写成单行，换行与否不是契约。
  assert.match(
    css,
    /:nth-child\(even\)\s*\{[^}]*background:\s*var\(--qh-row-stripe-bg\)/,
    '缺少斑马底承担行分隔',
  );
  assert.doesNotMatch(css, /td[^{]*\{\s*[^}]*border-bottom:\s*1px/, '表格单元格仍画行线');
  // 徽标族统一 md 档、无描边（F5）
  const flagBlock = /\.mcp-flag \{([\s\S]*?)\}/.exec(css);
  assert.ok(flagBlock, '找不到 .mcp-flag 规则');
  assert.match(flagBlock[1], /border-radius: var\(--infra-radius-md\)/, '徽标圆角不是 md 档');
  assert.match(flagBlock[1], /border: 0/, '徽标带描边（空心小签）');
  // 字号只走令牌
  assert.doesNotMatch(css, /font-size:\s*\d+px/, '出现裸字号，请走 --infra-font-size-*');
});

test('壳层登记了 MCP 路由、新页面名与左轨标签', () => {
  assert.match(app, /'#\/mcp'/);
  assert.match(app, /MCP 接入/);
  assert.match(app, /McpAccessPage/);
  assert.doesNotMatch(app, /McpToolsPage/, 'ConsoleApp 仍引用旧页面名——lazy import 会解析失败');
  const imports = app.split('\n').filter((line) => /^import\s+'\.\/styles\//.test(line));
  const mcpAt = imports.findIndex((line) => line.includes('mcp-tools.css'));
  const polishAt = imports.findIndex((line) => line.includes('polish.css'));
  assert.ok(mcpAt >= 0 && polishAt >= 0 && mcpAt < polishAt, 'mcp-tools.css 未接进固定级联序');
});

test('左轨可拖宽可收起：宽度/收起记忆、手柄是 grid 独立列、窄档藏手柄', () => {
  // 2026-11-19 用户实拍吐槽「全页无法收起、rail 死宽、名字看不全」。本轮补三件事，
  // 与 ConfigCenterPage 同范式——判据逐条对应：宽度钳制、双击复位、localStorage 记忆、
  // 手柄 role=separator（不是 rail 内 absolute——滚动容器会裁掉它）、收起留展开入口。
  assert.match(page, /const RAIL_DEFAULT_WIDTH = 176;/, '缺默认宽度常量');
  assert.match(page, /RAIL_MIN_WIDTH = 140/, '缺最小宽度钳制（140）');
  assert.match(page, /RAIL_MAX_WIDTH = 320/, '缺最大宽度钳制（320）');
  // 2026-11-27 统一 beginDragResize：钳制经 options（minWidth/maxWidth）传入。
  assert.match(
    page,
    /beginDragResize\(event, \{[\s\S]{0,200}?minWidth: RAIL_MIN_WIDTH,[\s\S]{0,80}?maxWidth: RAIL_MAX_WIDTH,/,
    '拖拽没有钳制在 140~320——过窄会把短名挤没、过宽吃掉台账',
  );
  assert.match(page, /infra\.mcp\.railWidth\.v1/, '宽度没有写 localStorage（刷新即丢）');
  assert.match(page, /infra\.mcp\.railCollapsed\.v1/, '收起状态没有写 localStorage');
  assert.match(page, /onDoubleClick=\{\(\) => setRailWidth\(RAIL_DEFAULT_WIDTH\)\}/, '手柄没有双击复位 176');
  // 2026-11-27 语义壳统一 SplitterHandle：role 在组件内；页面留几何类与可访问名。
  assert.match(page, /<SplitterHandle[\s\S]{0,160}?className="mcp-rail-handle"/, '拖拽手柄未使用统一分栏手柄');
  assert.match(page, /label="拖拽调整工作台导航宽度，双击恢复默认"/, '手柄缺可访问名');
  assert.match(page, /aria-label="展开工作台导航"/, '收起后没有「展开」入口');
  assert.match(page, /aria-label="收起工作台导航"/, '缺「收起」入口');
  // 列模板必须走 CSS 变量而不是内联 gridTemplateColumns：
  // 内联声明会压过 ≤1024 媒体查询的单列降级，窄档被拖出的宽度顶爆。
  // 2026-11-19 改「声明默认值 + 裸 var()」形态：var() 引用守卫要求所有引用可解析，
  // 带字面量 fallback 的写法会被 cssStructure 判红；默认值声明在 .mcp-workbench 上，
  // 不拖不收时就是默认三列，声明即文档。
  assert.match(css, /--mcp-rail-cols: 176px 6px minmax\(0, 1fr\);/, '列模板默认值没有声明在组件层');
  assert.match(css, /grid-template-columns: var\(--mcp-rail-cols\);/, '列模板没有变量化');
  assert.match(page, /'--mcp-rail-cols': railCollapsed \? 'auto minmax\(0, 1fr\)' : `\$\{railWidth\}px 6px minmax\(0, 1fr\)`/, 'JSX 没有按收起态切换列模板');
  // 手柄是 grid 独立一列（6px），且窄档藏掉：窄档 rail 是横排，没有右缘可拖，
  // 不藏会挤成第三行隐式行、把 stage 顶出滚动约束。
  assert.match(css, /\.mcp-rail-handle \{ height: 100%; cursor: col-resize; \}/, '缺手柄样式（没有 col-resize 用户不知道能拖）');
  assert.match(
    css,
    /@media \(max-width: 1024px\) \{[\s\S]{0,600}?\.mcp-rail-handle \{ display: none; \}/,
    '窄档没有藏手柄（会顶出隐式第三行）',
  );
  // 2026-11-19 兵蚁审查遗留补齐：手柄键盘调宽（纯拖拽把纯键盘用户锁死）。
  // ARIA window-splitter：separator 可调值时须可聚焦 + 播报值域（aria-valuenow），
  // ←/→ ±8px、Shift ±24px、Home 复位（与双击同语义 176）。
  // 2026-11-27 语义壳统一 SplitterHandle：tabIndex/值域在组件内单源；页面留绑定。
  assert.match(page, /<SplitterHandle[\s\S]{0,220}?className="mcp-rail-handle"[\s\S]{0,120}?value=\{railWidth\}/, '手柄不可聚焦或当前值未绑定（SplitterHandle 接线）');
  assert.match(page, /min=\{RAIL_MIN_WIDTH\}/, '手柄缺 min 绑定');
  assert.match(page, /max=\{RAIL_MAX_WIDTH\}/, '手柄缺 max 绑定');
  assert.match(page, /onKeyDown=\{onRailHandleKeyDown\}/, '手柄没有键盘处理函数');
  // 2026-11-27 键盘统一 handleResizeKeydown：←/→、Shift 加速与 Home 复位经 options。
  // 守卫守的是「←/→ 真的在调宽、Home 真的复位」，不守 if/return 的组织形态。
  const railKdAt = page.indexOf('const onRailHandleKeyDown');
  assert.ok(railKdAt > 0, '找不到 onRailHandleKeyDown');
  const railKd = page.slice(railKdAt, railKdAt + 900);
  assert.match(railKd, /handleResizeKeydown\(event, \{/, '缺 ←/→ 调宽（键盘用户调不了宽度）');
  assert.match(railKd, /step: 8,\s*shiftStep: 24,/, '缺 Shift 加速步长（±24/±8）');
  assert.match(railKd, /defaultWidth: RAIL_DEFAULT_WIDTH,/, '缺 Home 复位（与双击同语义）');
  // 可聚焦就必有可见焦点环：没有焦点环的可聚焦元素是「能到却看不见」。
  assert.match(css, /\.mcp-rail-handle:focus-visible/, '手柄缺 :focus-visible 可见焦点环');
});

test('04 读数带可收起：只藏数字格与用量图，操作按钮保留（偏好独立记忆）', () => {
  // 与连接页/服务配置页同一个 useChromeCollapse、本页自己的偏好键——
  // 在别的页收起不该把这页也收起。收起时保留身份行与刷新/签发：
  // 把操作一起藏掉等于让人没法干活（ConfigCenter 2026-11-19 同判据）。
  assert.match(page, /useChromeCollapse\('infra\.mcp\.overviewCollapsed\.v1'\)/, '没有接入收起 hook 或偏好键不是本页自己的');
  assert.match(page, /overviewCollapsed \? null : \(\s*\n\s*<>/, '收起时没有藏数字格');
  assert.match(page, /overviewCollapsed \? null : usageBars/, '收起时没有藏用量图（读数带的一半）');
  // 2026-11-19：aria-pressed 改 aria-expanded——它是展开/收起语义不是按压选中，且取值
  // 须取反（collapsed=true 时 expanded=false），与 ConfigCenter/ResourceLocator 同类开关对齐。
  assert.match(page, /aria-expanded=\{!overviewCollapsed\}/, '收起开关没有展开态语义');
  assert.match(page, /收起读数 ‹/, '缺「收起读数」入口');
  assert.match(page, /展开读数 ›/, '收起后缺「展开读数」入口');
});

test('长列表分批：默认 30 条 + 显示更多，过滤/视图变化重置', () => {
  // 工具清单（细粒度一动作一行）与密钥台账在长数据宿主里一次铺开整列——
  // 与 ConfigCenter 的 XNS_REVEAL_STEP 同范式：默认 30，按需展开，过滤变化回 30
  // （残留旧的展开量会让人以为筛漏了）。
  assert.match(page, /const LIST_REVEAL_STEP = 30;/, '缺分批步长常量');
  assert.match(page, /filteredTools\.slice\(0, toolReveal\)\.map/, '分组视图没有按批切片');
  assert.match(page, /toolActionRows\.slice\(0, toolReveal\)\.map/, '细粒度视图没有按批切片');
  assert.match(page, /filteredKeys\.slice\(0, keyReveal\)\.map/, '密钥台账没有按批切片');
  assert.match(page, /显示更多（还有 \{filteredTools\.length - toolReveal\} 组）/, '工具清单缺「显示更多（还有 N 个）」');
  assert.match(page, /显示更多（还有 \{filteredKeys\.length - keyReveal\} 把）/, '台账缺「显示更多（还有 N 个）」');
  assert.match(page, /setToolReveal\(LIST_REVEAL_STEP\);/, '工具过滤/视图变化没有重置展开量');
  assert.match(page, /setKeyReveal\(LIST_REVEAL_STEP\);/, '密钥筛选变化没有重置展开量');
});

test('截断处补 title：悬停能看到全文（chip 名/密钥名/副行/按工具累计）', () => {
  // 2026-11-19 用户实拍「名字看不全」：这些位置 CSS 已 ellipsis，但悬停看不到全文
  // 等于「知道被截断了、却不给看」。title 是最低成本的补全（数据都已在手）。
  assert.match(page, /title=\{`\$\{item\.name\}（\$\{item\.kind\}）`\}/, '客户端 chip 没有悬停全文');
  assert.match(page, /title=\{key\.name \|\| '（未命名）'\}/, '密钥名按钮没有悬停全文');
  assert.match(page, /title=\{`\$\{key\.owner\} · \$\{key\.prefix \|\| '—'\}`\}/, '密钥副行（owner·prefix）没有悬停全文');
  // 2026-11-19 R19：该 chip 变可点链接后 title 追加了「点击去 05」动线提示，
  // 结尾不再钉死 `` `} ``——前缀「哪个工具累计多少次」的口径仍是这条守卫的本体。
  assert.match(page, /title=\{`\$\{toolName\}：累计 \$\{count\} 次/, '按工具累计 chip 没有悬停全文');
});

test('检查器「最近调用」默认 10 条，可一键显示全部（数据已在手，纯前端展开）', () => {
  // 只列 10 条是排版决定——数据全量在 calls 里。没有「显示全部」出口时，
  // 读者会以为「只有这 10 条」（与「截断被说成全部」同一类谎，方向相反）。
  assert.match(page, /\(callsMiniExpanded \? calls : calls\.slice\(0, 10\)\)\.map/, '渲染没有按展开态切换切片');
  assert.match(page, /显示全部 \$\{calls\.length\} 条/, '缺「显示全部 N 条」按钮');
  assert.match(page, /setCallsMiniExpanded\(false\);/, '切换 key 后没有收起展开态（会残留上一把的展开视图）');
});

test('页头动作组是「1 主 + 次」：客户端接入/协议自检必须为 text 档', () => {
  // 2026-11-19 视觉审计（1440 实拍）：页头右上四件（签发密钥/客户端接入/HTTP 端点框/
  // 协议自检）视觉权重几乎相同，权重不分 → 主操作被平权淹没。收敛层次：
  // 签发密钥独占 primary，两个次级动作降 type="text"（零 CSS 新增，用 antd 既有档位）。
  // 反向守卫：把次级按钮改回 default 档，主操作又会被淹没——这条钉住层次。
  // 端点复制框不在守卫范围：它是信息件不是动作。
  assert.match(
    page,
    /<Button type="primary" size="small" icon=\{<SafetyCertificateOutlined \/\>} onClick=\{\(\) => \{ setActiveTab\('keys'\); openIssueForm\(\); \}\}>/,
    '签发密钥丢了 primary 档——页头唯一主操作必须保持最高视觉权重',
  );
  assert.match(
    page,
    /<Button type="text" size="small" onClick=\{\(\) => setActiveTab\('clients'\)\}>客户端接入<\/Button>/,
    '客户端接入不是 text 档（次级动作与主操作平权，主操作被淹没）',
  );
  assert.match(
    page,
    /<Button type="text" size="small" loading=\{doctorRunning\} onClick=\{\(\) => void runDoctor\(\)\}>协议自检<\/Button>/,
    '协议自检不是 text 档（次级动作与主操作平权，主操作被淹没）',
  );
});

test('五项筛选走同一 scope 的对象草稿：刷新现场回来 + 徽标可一键丢弃（2026-11-19）', () => {
  // 对标 ES 控制台法则 12/13：排障时反复重摆同一组筛选（窗口/状态/耗时/关键字/keyId）
  // 是每次刷新都付一遍的实损。五项打包进同一个 scope（infra.draft.v1:mcp.calls.filters，
  // sessionStorage、与偏好键空间分离）——恢复/清除要么五项一起、要么都不，不会出现
  // 「窗口回来了但关键字丢了」的半场。掩埋/深比较清除/restored 语义的纯逻辑由
  // useScopedDraftContract.test.ts 直接测，这里只钉页面接线。
  assert.match(
    page,
    /useScopedDraft<CallFiltersDraft>\('mcp\.calls\.filters', CALL_FILTERS_DRAFT_DEFAULT\)/,
    '五项筛选没有接入 useScopedDraft（或 scope/默认值不是同一个常量）',
  );
  // 五项初值全部从草稿播种——漏播任何一项，那一项刷新即丢，草稿就成了半场
  assert.match(page, /const \[callKeyword, setCallKeyword\] = useState\(callFiltersDraft\.value\.keyword\)/, '关键字初值没吃草稿');
  assert.match(page, /const \[callWindow, setCallWindow\] = useState<'all' \| '1h' \| '24h' \| '7d'>\(callFiltersDraft\.value\.window\)/, '时间窗初值没吃草稿');
  assert.match(page, /const \[callStatus, setCallStatus\] = useState<'all' \| 'ok' \| 'fail'>\(callFiltersDraft\.value\.status\)/, '状态筛选初值没吃草稿');
  assert.match(page, /const \[callMinMs, setCallMinMs\] = useState\(callFiltersDraft\.value\.minMs\)/, '耗时阈值初值没吃草稿');
  assert.match(page, /const \[selectedKeyId, setSelectedKeyId\] = useState<string \| null>\(callFiltersDraft\.value\.keyId \|\| null\)/, 'keyId 作用域初值没吃草稿');
  // 变更回写：五项打包写回同一个 scope（依赖数组五项 + 稳定的 setValue；
  // 2026-11-19 R52 起 setValue 提为稳定 const saveCallFiltersDraft 再调用。
  // 列头排序刀起载荷是六字段——排序态并入同一 scope，不新开草稿键）
  assert.match(
    page,
    /saveCallFiltersDraft\(\{\s*\n\s*keyword: callKeyword,\s*\n\s*window: callWindow,\s*\n\s*status: callStatus,\s*\n\s*minMs: callMinMs,\s*\n\s*keyId: selectedKeyId \?\? '',\s*\n\s*sort: callSort,\s*\n\s*\}\);/,
    '五项没有打包写回同一个草稿 scope',
  );
  // 工作台顶部（审计工具条内）挂 DraftBadge；✕ = 回默认现场，keyId 变了要重拉
  assert.match(page, /<DraftBadge\s*\n?\s*restored=\{callFiltersDraft\.restored\}/, '审计工具条没有挂草稿徽标');
  assert.match(page, /callFiltersDraft\.clearRestored\(\);/, '徽标 ✕ 没有接清稿动作');
  assert.match(page, /if \(selectedKeyId\) \{\s*\n\s*setSelectedKeyId\(null\);\s*\n\s*void loadCalls\(undefined\);/, '清草稿时 keyId 作用域没有解除并重拉');
});

/*
 * ═══════════════ 2026-11-19 两轮新令：R15（⌘K 收尾）+ R19（五台打通） ═══════════════
 *
 * <p>R19 用户原话：「MCP 本身几大板块之间的信息要打通，从用户使用定位角度做大做强做全」。
 * 五个工作台曾是五个孤岛：排障动线是「05 看到可疑调用→想知道是哪把 key（04）/哪个工具
 * （02）→手动切台自己拼筛选」。下面五条守卫钉住三条打通动线 + ⌘K 接线，全部复用既有
 * 状态与处理器——新造平行状态会让「筛选」与「选中」各说各话，那是比孤岛更糟的假打通。
 */

test('R15: ⌘K 面板接线——五台切换/签发/刷新全走既有处理器（2026-11-19）', () => {
  // 接入与规则/平台链接两页已接（pageQuickPaletteContract 守卫），MCP 页是第三块，
  // 漏了它 R15 就没收口。
  assert.match(page, /<PageQuickPalette actions=\{quickActions\} \/>/, 'MCP 页没有挂 ⌘K 面板');
  // 五条切台动作：与 rail/信号链共用同一个 setActiveTab（不是第二套导航状态）
  for (const [key, no] of [['overview', '01'], ['tools', '02'], ['clients', '03'], ['keys', '04'], ['audit', '05']]) {
    assert.match(
      page,
      new RegExp(`id: 'mcp/tab/${key}', label: '切到 ${no}[^']+', run: \\(\\) => setActiveTab\\('${key}'\\)`),
      `缺「切到 ${no}」动作或没走 setActiveTab`,
    );
  }
  // 签发：先切 04 再开表单（表单挂在 04 的渲染里，不切台就是「开了个看不见的表单」），
  // 且与页头签发按钮同一条链、按 canIssue 门禁
  assert.match(page, /canIssue \? \[\{/, '签发动作没有按权限串门禁（无 issue 权限不该给动作）');
  assert.match(page, /run: \(\) => \{ setActiveTab\('keys'\); openIssueForm\(\); \}/, '签发动作没有走「切 04 + openIssueForm」既有链');
  // 刷新留档：复用 05 刷新按钮的处理器（带当前 key 作用域，不是裸 loadCalls()）
  assert.match(
    page,
    /id: 'mcp\/audit\/refresh'[^}]{0,160}?void loadCalls\(selectedKeyId \?\? undefined\)/,
    '刷新留档动作没有复用 05 的既有处理器（或丢了 key 作用域）',
  );
});

test('R19: 留档行 keyId 可点——与「定位密钥」共用同一道台账守卫后跳 04（2026-11-19）', () => {
  // 动线：05 一条可疑调用 → 点行内 keyId → 04 选中这把 key（配额/白名单/轮换都在那）。
  // 守卫必须两处共用：行内点了静默白跳、排障包点了有警告，就是两套行为。
  assert.match(page, /const locateKeyFromLedger = useCallback/, '台账守卫没有抽成公共跳转器（两处入口会漂移）');
  assert.match(page, /locateKeyFromLedger[\s\S]{0,400}?keys\.some\(\(key\) => key\.id === keyId\)/, '公共跳转器丢了「台账里真有才跳」守卫');
  assert.match(page, /onClick=\{\(\) => locateKeyFromLedger\(call\.keyId \|\| '', call\.keyName\)\}/, '排障包「定位密钥」没改用公共跳转器');
  assert.match(
    page,
    /data-label="KEY"[\s\S]{0,700}?event\.stopPropagation\(\); locateKeyFromLedger\(call\.keyId \|\| '', call\.keyName\)/,
    '留档行 keyId 没接公共跳转器（或没截断整行展开）',
  );
});

test('R19: 留档行 tool 可点——跳 02 选中该工具，动作选中位清空（2026-11-19）', () => {
  // 动线：05 一条调用 → 点行内工具名 → 02 选中该工具（动作策略/生产写禁令）。
  // 动作位必须清空：点的是工具整体，残留上一动作的选中态就是骗人（2026-11-18 已修过同款）。
  assert.match(
    page,
    /data-label="方法"[\s\S]{0,700}?setSelectedTool\(call\.tool \|\| ''\);\s*\n\s*setSelectedAction\(null\);\s*\n\s*setActiveTab\('tools'\);/,
    '留档行 tool 没有跳 02 选中该工具（或动作选中位没清空）',
  );
  // 换台必须接管焦点：否则键盘用户掉在已卸载的行内按钮上
  assert.match(page, /pendingStageFocus\.current = true;\s*\n\s*setSelectedTool\(call\.tool/, 'tool 跳台没有标记焦点交接');
});

test('R19: 密钥卡「审计」跳 05 并把 keyId 灌进留档筛选——05 的 key 下拉读的就是这把（2026-11-19）', () => {
  // 动线闭环：04 卡上「今日 402/450」这类读数引出「这 402 次都是什么」→ 点「审计」。
  // setSelectedKeyId 同时是 04 选中态与 05 的 keyId 筛选态（同一个状态，不是平行筛选），
  // 跳过去后 05 的 key 下拉必须显示这把 key——这是「灌进筛选」的可验证落点。
  assert.match(
    page,
    /setSelectedKeyId\(key\.id\); setActiveTab\('audit'\)/,
    '「审计」没有把 keyId 灌进留档筛选并跳 05',
  );
  assert.match(page, /value=\{selectedKeyId \?\? ''\}/, '05 的 key 筛选下拉没有读 selectedKeyId（筛选与选中必须同状态）');
});

test('R19: 「按工具累计」chip 可点——带着 key 作用域跳 05 按该工具下钻（2026-11-19）', () => {
  // 动线：04 检查器「按工具（累计）」chip（原纯展示）→ 点它去 05 看这把 key 上该工具的调用。
  // 下钻必须复用 jumpToAudit（与 02「查这个工具的留档」、05 按工具汇总同一套交互），
  // 且这里**保留** key 作用域——语境是「当前这把 key 名下」，与 02 入口解 key 的差别是有意的。
  assert.match(
    page,
    /title=\{`\$\{toolName\}：累计 \$\{count\} 次（点击去 05 看这把 key 上该工具的调用）`\}/,
    '按工具累计 chip 没变成可点链接（或悬停提示丢了累计口径）',
  );
  assert.match(
    page,
    /className="mcp-link-button"\s*\n\s*key=\{toolName\}\s*\n\s*title=\{`\$\{toolName\}：累计[^\n]*\n\s*onClick=\{\(\) => jumpToAudit\(toolName\)\}/,
    'chip 点击没有走 jumpToAudit（三处工具下钻必须同一套）',
  );
  assert.doesNotMatch(
    page,
    /toolCounts[\s\S]{0,600}?setSelectedKeyId\(null\)/,
    '检查器 chip 下钻时解掉了 key 作用域——这里语境就是当前这把 key，解掉会答非所问',
  );
});

/*
 * ═══════════════ 2026-11-19 R33：MCP 页通知收编（最后一批）═══════════════
 *
 * <p>本页是全站 toast 反馈迁 notify 单源（ConsoleApp 挂载的 <NoticeHost />）的收尾页。
 * 为什么必须收编：message.useMessage() 与 NoticeHost 并存就是两条反馈链路——
 * 位置、时长、语气档各自演化，同一个「已复制」在两页长得不一样只是时间问题；
 * 且附动作 toast（R11/R24 的能力）只有 notify 有载体。文案逐字不变；error 档
 * notify 无对应语气，统一落最近警示档 warning（R23a 同口径）。
 */

test('R33: 反馈单源——页面不再 useApp/messageApi，antd 也不引入 message（2026-11-19）', () => {
  // import 清净 = 行为层再无第二条 toast 通道可走；holder 渲染（messageHolder）
  // 一并拆除，否则留下的是「挂了却不响」的死渲染。
  assert.doesNotMatch(page, /message\.useMessage/, '仍保留 message.useMessage——通知必须单源走 notify');
  assert.doesNotMatch(page, /\bmessageApi\b/, '仍残留 messageApi 调用——旧通道没有拆干净');
  assert.doesNotMatch(page, /\bmessageHolder\b/, '仍渲染 messageHolder——死渲染会随迁移腐烂');
  assert.doesNotMatch(page, /import \{[^}]*\bmessage\b[^}]*\} from 'antd'/, 'antd 导入里还留着 message（回流即静默坑）');
  assert.match(page, /import \{ notify \} from '\.\.\/components\/NoticeHost';/, '没有接入 notify 单源入口');
});

test('R33: notify 接线在场——文案不变，tone 按语义分流（error 档落 warning）', () => {
  // success 档代表：撤销是用户主动动作的完成回执
  assert.match(page, /notify\('已撤销', \{ tone: 'success' \}\)/, '撤销回执没有走 notify（或丢了 success 语气）');
  // 体检结论按 verdict 分流（fail=warning / 过=success）——分流被抹平就成了「全绿」
  assert.match(page, /notify\(report\.summary, \{ tone: 'warning' \}\)/, '体检 fail 结论没有落 warning 档');
  assert.match(page, /notify\(report\.summary, \{ tone: 'success' \}\)/, '体检通过结论没有落 success 档');
  // 错误文案全部落最近警示档 warning（notify 无 error 档，R23a 口径）：
  // 五条单行 errorText 路由（更早留档/导出/签发保存/轮换/撤销）一条都不许丢
  const routed = [...page.matchAll(/notify\(errorText\([^)]*\), \{ tone: 'warning' \}\)/g)].length;
  assert.ok(routed >= 5, `errorText 错误只有 ${routed} 条按 warning 档走 notify——应有 5 条（含附动作那条为多行形态）`);
});

test('R33: 「复制 key 失败」toast 附「轮换」动作——提示即出口，轮换成功不叠 toast（2026-11-19）', () => {
  // 对齐 R24 先例（保存成功附「打开」）：错误文案本来就以「请轮换一次」收尾，
  // 动作按钮把这句话变成可点的出口，直接进 runRotate 的确认框（默认焦点仍在「取消」）。
  assert.match(
    page,
    /action: \{ label: '轮换', onAction: \(\) => runRotate\(key\) \}/,
    '复制 key 失败的 toast 没有附「轮换」动作——用户得自己回密钥卡找按钮',
  );
  assert.match(page, /无法取回明文：该 key 没有可回显的密文，请轮换一次/, '错误文案被改动了（R33 要求逐字不变）');
  // 反向守卫：轮换成功**不**加 toast——新明文已由一次性弹窗（secretModal，标题「密钥已轮换」）
  // 承载，再弹一条「已轮换…」是叠床架屋。只禁 toast 形态：弹窗标题是设计内承载，不算违规。
  assert.doesNotMatch(page, /notify\('已轮换/, '轮换成功多出了一条 toast——明文弹窗已是承载，不叠床架屋');
});

/*
 * ═══════════════ 2026-11-19 R40：liveCall 粘贴回填（面板体检最后一环闭环） ═══════════════
 *
 * <p>斥候档案 P1 项：liveCall 检查恒 warn——面板不持明文密钥无法真实 probe，只能提示
 * 用 CLI；而 CLI probe 的输出结果没法回到面板，这项永远停在「待人工验证」。
 * R40 给 liveCall 行一条粘贴通道（文本框 + 确认）。安全红线：**只吃结果不吃密钥**——
 * 粘贴框只收 probe 输出，页面不得出现任何密钥输入，面板永持明文的既定设计不破。
 */

test('R40: liveCall 行有「粘贴 probe 结果」入口——只吃结果，不吃密钥（2026-11-19）', () => {
  assert.match(page, /import \{[^}]*parseProbeOutput[^}]*\} from '\.\/mcpDoctor'/, '页面没有接 probe 输出解析器（回填通道断在解析层）');
  // 入口必须在 liveCall 行上：贴到别处等于让读者自己找哪项能回填
  assert.match(page, /check\.key === 'liveCall' \? \([\s\S]{0,900}?粘贴 probe 结果/, '粘贴入口不在 liveCall 行上');
  // 粘贴框要有可访问名（读屏念得出它收的是什么），placeholder 只描述输出形态
  assert.match(page, /aria-label="粘贴 probe --json 的输出"/, '粘贴框没有可访问名');
  assert.match(page, /placeholder="粘贴 probe --json 打出的完整 JSON 输出"/, '粘贴框的占位符没有说清收什么');
  // 认不出时的行内错误必须存在且留在原地（不动体检结论，见下一条的解析器接线）
  assert.match(page, /setProbePasteError\('这不是 probe 输出/, '认不出时没有行内错误提示');
  // 安全红线：全页不得出现密码型输入；粘贴通道的边界 = 只收 probe 输出，不收密钥
  assert.doesNotMatch(page, /type="password"/, '出现了密码型输入——R40 的边界是只吃结果不吃密钥');
});

test('R40: 证据注入路径——确认后 liveCall 项就地重算，重跑体检不丢证据（2026-11-19）', () => {
  // 确认动作必须走解析器，且认不出时不碰体检结论（只报行内错误）
  assert.match(page, /const evidence = parseProbeOutput\(probeDraft\)/, '确认动作没有走 probe 输出解析器');
  assert.match(page, /if \(!evidence\) \{/, '认不出时没有早退——硬解会污染 7 项判定');
  // 证据状态 + 注入路径：确认后用当前体检输入就地重算（不必重发 overview/keys 两个请求）
  assert.match(page, /const \[probeEvidence, setProbeEvidence\] = useState<ProbeEvidence \| null>\(null\)/, '没有已确认证据的状态');
  assert.match(page, /const nextInput: DoctorInput = \{ \.\.\.doctorInput, liveCallEvidence: evidence \};/, '确认后没有把证据注进体检输入');
  assert.match(page, /setDoctorReport\(runMcpDoctor\(nextInput\)\)/, '确认后没有经判定函数重算体检');
  // 重跑体检也要带上已确认的证据：否则「粘贴完再点运行体检」会把 liveCall 打回 warn，
  // 用户会以为粘贴丢了（两个接口数据重拉，但证据只来自粘贴，别处无从恢复）
  assert.match(page, /\.\.\.\(probeEvidence \? \{ liveCallEvidence: probeEvidence \} : \{\}\),/, '重跑体检没有带上已确认的证据');
});

/*
 * ═══════════════ 2026-11-19 三轮小令：R55（长名下拉可检索）+ R56（截断补 title）+ R62（白名单逐 chip） ═══════════════
 *
 * <p>用户实报原文：「很多下拉和列表信息…展示名字都看不全」。三个缺口的共同根因是
 * <b>数据已在手、展示层却把它截断或不给检索</b>——修复全部零新增状态、零新增样式类。
 */

test('R55: 长名下拉可检索（key 筛选 + 签发角色），短枚举下拉保持无检索（2026-11-19）', () => {
  // key 筛选下拉：key 多时只能翻页找；label 本就是 `name（prefix）` 拼接，
  // optionFilterProp="label" 让一次检索同时命中名字与前缀（antd 默认忽略大小写）。
  assert.match(
    page,
    /aria-label="按密钥筛选调用留档"[\s\S]{0,120}?showSearch[\s\S]{0,80}?optionFilterProp="label"/,
    'key 筛选下拉没有检索（key 多时只能翻页找）',
  );
  // 选中态在收窄宽度里被截断：外层 Tooltip 给完整 `name（prefix）`。
  // 未选中（全部 key）时派生为空串——antd 对空 title 不弹，不多出无意义悬浮框。
  assert.match(
    page,
    /const selectedKeyFullLabel = selectedKeyRow \? `\$\{selectedKeyRow\.name\}（\$\{selectedKeyRow\.prefix\}）` : '';?/,
    '没有派生选中 key 的完整名（Tooltip 的 title 来源）',
  );
  assert.match(
    page,
    /<Tooltip title=\{selectedKeyFullLabel\}>[\s\S]{0,120}?aria-label="按密钥筛选调用留档"/,
    'key 下拉没有被 Tooltip 包住（选中态长名看不全）',
  );
  // 签发表单的角色下拉同判据：角色档位来自宿主 roleCaps，家数不受本页控制
  assert.match(
    page,
    /aria-label="新密钥的角色"[\s\S]{0,120}?showSearch[\s\S]{0,80}?optionFilterProp="label"/,
    '签发表单的角色下拉没有检索',
  );
  // 反向守卫「保持克制」：时间窗/状态/耗时这类四五项短枚举加检索只会多一个空输入框。
  // 全页 showSearch 恰好 4 处（key 筛选/签发角色 + 覆盖条件工具全集/签发权限串全集——
  // 2026-11-22 W-A1 两处点名补齐，两者都是不受本页控制的长名集合，非短枚举）。
  // 出现第 5 处就是把检索撒给了短枚举。
  const searchable = (page.match(/showSearch/g) ?? []).length;
  assert.strictEqual(searchable, 4, `全页 showSearch 应恰好 4 处（key 筛选/签发角色/覆盖条件工具/权限串），实际 ${searchable} 处`);
});

test('R56: 被省略号截断的读数补 title——信号链节点/体检读数/最近调用工具名（2026-11-19）', () => {
  // 信号链 main/sub 都是 ellipsis（窄档 sub 甚至整行隐藏）：悬停必须能看到全文
  assert.match(page, /className="mcp-signal-main" title=\{node\.main\}/, '信号链主行没有悬停全文');
  assert.match(page, /className="mcp-signal-sub" title=\{node\.sub\}/, '信号链副行没有悬停全文');
  // 体检读数 4 格同判据（协议版本号是最容易被截的那个值）
  // 2026-11-21 K7 随迁：值行接 numeric tone（doctorValueToneStyle 的 style 前置于
  // title），title 语义不变——显示与悬停仍同一份表达式。
  assert.match(
    page,
    /className="mcp-doctor-value" style=\{doctorValueToneStyle\(overview\?\.protocolVersion \?\? '—'\)\} title=\{overview\?\.protocolVersion \?\? '—'\}/,
    '体检读数（协议）没有悬停全文',
  );
  // 最近调用 mini 列表：完整串先拼进 toolLabel，显示与 title 共用同一份拼法（不会漂移）
  assert.match(
    page,
    /const toolLabel = call\.tool && call\.method && call\.tool !== call\.method/,
    '没有先拼好完整工具串（title 与显示会变成两套拼法）',
  );
  assert.match(
    page,
    /className="mcp-call-mini-tool" title=\{toolLabel\}>\{toolLabel\}/,
    '最近调用的工具名没有悬停全文',
  );
});

test('R62: 白名单逐工具一个 chip（可换行、带 title），不再 join 成单个 nowrap 长串（2026-11-19）', () => {
  // 原来 join(' · ') 把整个白名单拼成一个 nowrap chip：工具一多名字被挤窄看不全。
  // 逐工具 chip 与上一行 permissions、检查器「按工具累计」同形态；容器 mcp-key-scope
  // 本就 flex-wrap，多 chip 自动换行——零 CSS 改动。
  // 2026-11-22 波11 R192 同步：条目拆分（splitAllowedToolEntry）后 chip 改为
  // 「工具名 + 可选动作段」两节点，key/title 仍逐条目一 chip 挂 wire 原值——
  // R62 的实质（逐条目 chip、可换行、title 悬停看全名）不变。
  assert.match(
    page,
    /key\.allowedTools\.map\(\(entry\) => \{\s*\n\s*const \{ tool, action \} = splitAllowedToolEntry\(entry\);\s*\n\s*return \(\s*\n\s*<span className="mcp-flag" key=\{entry\} title=\{entry\}>/,
    '白名单不是逐条目 chip（或 chip 没带 title）',
  );
  // 反向：整页不得再把 allowedTools 直接 join 成单串
  //（检查器「整组复制」是对三元结果 join('\n')，与展示无关，不受这条约束）
  assert.doesNotMatch(page, /allowedTools\.join/, '白名单又回到了 join 单串形态');
});

/*
 * ═══════════════ 2026-11-19 布局调整三刀：检查器拖宽 + 审计表九列列宽 + 三列表高度视口自适应 ═══════════════
 *
 * <p>用户实报：「无法展开收起、拉伸等布局调整」。rail 已有同款；三刀把同一语言
 * （CSS 变量下发列模板 + role=separator 手柄 + localStorage 记忆 + 键盘路径 + 窄档藏柄）
 * 扩到其余写死处。判据逐条对齐 rail 手柄的既有守卫（见「左轨可拖宽可收起」一节）。
 */

test('刀1：检查器可拖宽——手柄 separator 全套 + 宽度变量默认值 + 窄档藏柄（2026-11-19）', () => {
  assert.match(page, /const INSPECTOR_DEFAULT_WIDTH = 320;/, '缺检查器默认宽度常量');
  assert.match(page, /INSPECTOR_MIN_WIDTH = 260/, '缺最小宽度钳制（260）');
  assert.match(page, /INSPECTOR_MAX_WIDTH = 560/, '缺最大宽度钳制（560）');
  assert.match(page, /infra\.mcp\.inspectorWidth\.v1/, '宽度没有写 localStorage（刷新即丢）');
  // 2026-11-27 语义壳统一 SplitterHandle：值域在组件内，页面留绑定与几何类。
  const inspAt = page.indexOf('label="拖拽调整检查器宽度，双击恢复默认"');
  assert.ok(inspAt > 0, '检查器手柄缺可访问名');
  const inspSlice = page.slice(Math.max(0, inspAt - 400), inspAt + 700);
  assert.match(inspSlice, /<SplitterHandle/, '检查器手柄未使用统一分栏手柄');
  assert.match(inspSlice, /className="mcp-inspector-handle"/, '检查器手柄几何类丢失');
  assert.match(inspSlice, /min=\{INSPECTOR_MIN_WIDTH\}/, '检查器手柄缺钳制下界绑定');
  assert.match(inspSlice, /max=\{INSPECTOR_MAX_WIDTH\}/, '检查器手柄缺钳制上界绑定');
  assert.match(inspSlice, /value=\{inspectorWidth\}/, '检查器手柄缺当前值绑定');
  assert.match(page, /onDoubleClick=\{\(\) => setInspectorWidth\(INSPECTOR_DEFAULT_WIDTH\)\}/, '手柄没有双击复位 320');
  assert.match(page, /onKeyDown=\{onInspectorHandleKeyDown\}/, '手柄没有键盘处理函数');
  // 检查器在右栏：← 是加宽（delta 取正）——方向与 rail 相反但与「箭头=手柄几何移动」一致。
  // 钉这条是实现本体，防止将来被「统一成 ←收窄」改反。
  // 2026-11-27 键盘统一 handleResizeKeydown：方向经 leftDelta 传入（+1 = ← 加宽）。
  const inspKdAt = page.indexOf('const onInspectorHandleKeyDown');
  assert.ok(inspKdAt > 0, '找不到 onInspectorHandleKeyDown');
  assert.match(page.slice(inspKdAt, inspKdAt + 900), /leftDelta: 1,/, '键盘方向被改反（← 应加宽右栏检查器）');
  // 宽度经 CSS 变量下发：默认值声明在组件层（var() 引用守卫要求可解析），JSX 只下发取值
  // ——直接内联 gridTemplateColumns 会压过 ≤1024 媒体查询的单列降级。
  assert.match(css, /--mcp-inspector-w: 320px;/, '检查器宽度默认值没有声明在组件层');
  assert.match(css, /grid-template-columns: minmax\(0, 1fr\) 6px var\(--mcp-inspector-w\);/, '台账列模板没有变量化（或缺 6px 手柄列）');
  assert.match(page, /'--mcp-inspector-w': `\$\{inspectorWidth\}px`/, 'JSX 没有下发检查器宽度变量');
  // 窄档（≤1024 检查器折单列）手柄必须藏：单列模板下 6px 手柄列会折成隐式行白吃 gap
  assert.match(css, /\.mcp-inspector-handle \{ display: none; \}/, '窄档没有藏检查器手柄');
  assert.match(css, /\.mcp-inspector-handle:focus-visible/, '检查器手柄缺 :focus-visible 可见焦点环');
  // 可聚焦 + 值域绑定在专用类上（裸查 tabIndex={0} 会被 rail 手柄误满足）
  assert.match(page, /<SplitterHandle[\s\S]{0,220}?className="mcp-inspector-handle"/, '检查器手柄不可聚焦（键盘用户到不了它；SplitterHandle 自带 tabIndex）');
});

test('刀2：审计表九列列宽可拖——逐列变量下发 + 表头柄在场 + 整组持久化（2026-11-19）', () => {
  // 全列实现（不降档三组）：九列逐列变量，默认值 = 原 minmax 最小宽（col1=120/col9=90 钉口径）
  assert.match(css, /--mcp-audit-col-1: 120px;/, 'col1 默认宽不是 120（与原 minmax 最小宽漂移）');
  assert.match(css, /--mcp-audit-col-9: 90px;/, 'col9 默认宽不是 90');
  // 列模板吃变量且保住弹性上限：纯 px 会把表钉死九段固定宽，宽屏时右侧留白
  assert.match(css, /minmax\(var\(--mcp-audit-col-1\), 1fr\)/, '列模板没有吃 col1 变量（或丢了 1fr 弹性上限）');
  assert.match(css, /minmax\(var\(--mcp-audit-col-9\), 0\.9fr\)/, '列模板没有吃 col9 变量');
  // 默认值必须声明在表容器 .mcp-table-audit 上：写在行类 .mcp-audit-grid 上会压过
  // JSX 从表容器下发的继承值（同元素自身声明 > 父继承），拖拽就「看着动了、松手弹回去」。
  assert.match(css, /\.mcp-table-audit \{[^}]*--mcp-audit-col-1: 120px;/, '九列默认值没有声明在表容器上（写错位置拖拽不生效）');
  assert.match(page, /'--mcp-audit-col-1': `\$\{auditColWidths\[0\]\}px`/, 'JSX 没有下发 col1 宽度变量');
  // 表头每格右缘柄：真 span（可聚焦、进无障碍树），九处使用 + 一处定义
  const handleUses = (page.match(/auditColHandle\(\d, '/g) ?? []).length;
  assert.strictEqual(handleUses, 9, `九列应有九处调宽柄调用，实际 ${handleUses}`);
  // 2026-11-27：role/aria 收进 <ColumnResizeHandle />（单例契约锁）；页面留几何类与值域绑定。
  assert.match(page, /<ColumnResizeHandle\s+className="mcp-audit-col-handle"/, '列宽柄未使用统一组件');
  assert.match(page, /min=\{AUDIT_COL_MIN_WIDTH\}/, '列宽柄缺钳制下界绑定');
  assert.match(page, /width=\{auditColWidths\[index\]\}/, '列宽柄缺当前宽度绑定');
  assert.match(page, /AUDIT_COL_MIN_WIDTH = 60/, '缺列宽最小钳制（60）');
  assert.match(page, /AUDIT_COL_MAX_WIDTH = 420/, '缺列宽最大钳制（420）');
  // 键盘步长 ±16 / Shift ±48（列宽尺度比 rail 的 ±8/±24 大一档，钉住防漂移）
  // 2026-11-27 键盘统一 handleResizeKeydown：步长走 options。
  const auditKdAt = page.indexOf('const onAuditColHandleKeyDown');
  assert.ok(auditKdAt > 0, '找不到 onAuditColHandleKeyDown');
  assert.match(page.slice(auditKdAt, auditKdAt + 900), /step: 16,\s*shiftStep: 48,/, '缺键盘步长（±16 / Shift ±48）');
  assert.match(page, /const AUDIT_COL_DEFAULT_WIDTHS = \[120, 110, 140, 64, 64, 110, 120, 64, 90\];/, '默认列宽数组与原 minmax 最小宽不一致');
  // 九列整组打包持久化（JSON 数组），读回逐项过钳制（老载荷越界就地拉回，不整组丢弃）
  assert.match(page, /JSON\.parse\(window\.localStorage\.getItem\('infra\.mcp\.auditColWidths\.v1'\)/, '数组载荷没有按 JSON 读回');
  assert.match(page, /JSON\.stringify\(auditColWidths\)/, '列宽没有整组写 localStorage');
  // 紧凑形态（≤900 单列堆叠）柄藏掉——显式写，不依赖表头隐藏连带
  assert.match(css, /\.mcp-audit-col-handle \{ display: none; \}/, '紧凑形态没有藏列宽柄');
  assert.match(css, /\.mcp-audit-col-handle:focus-visible/, '列宽柄缺 :focus-visible 可见焦点环');
});

test('刀3：三列表高度视口自适应——clamp(基础值, 视口比例, 上限) 形态钉住（2026-11-19）', () => {
  // 大屏浪费：三处固定 max-height 在高视口下仍只给旧固定值。clamp 三段的取舍：
  // 基础值 = 旧固定值（宿主 iframe 606px 内高下 clamp 恰取它——小屏不比原来差）、
  // 中段视口比例（大屏多给）、上限（列表不能吞掉整屏，同屏还有别的区块）。
  assert.match(css, /\.mcp-tool-list \{[^}]*max-height: clamp\(420px, 52vh, 720px\)/, '工具列表不是 clamp 形态（或基础值/比例/上限被改）');
  assert.match(css, /\.mcp-client-grid \{[^}]*max-height: clamp\(380px, 44vh, 640px\)/, '客户端矩阵不是 clamp 形态');
  assert.match(css, /\.mcp-key-list \{[^}]*max-height: clamp\(620px, 66vh, 860px\)/, '密钥台账不是 clamp 形态');
  // 反向：三规则里不许残留裸固定 max-height（改回写死会静默回退、守卫不响）
  for (const cls of ['mcp-tool-list', 'mcp-client-grid', 'mcp-key-list']) {
    const rule = new RegExp(`\.${cls} \{[^}]*max-height: ([^;]+);`).exec(css);
    assert.ok(rule, `找不到 .${cls} 规则`);
    assert.match(rule[1], /^clamp\(/, `.${cls} 的 max-height 不是 clamp（实际 ${rule[1]}）`);
  }
});

test('布局三刀的偏好键已登记：检查器宽度 + 审计列宽数组（2026-11-19）', () => {
  // prefsAllowlist 双向对账之外再钉一眼：两把新键必须在注册表里（用户拖出的布局跨会话保持）
  const prefs = readFileSync(new URL('../src/features/prefsKeys.ts', import.meta.url), 'utf8');
  assert.match(prefs, /'infra\.mcp\.inspectorWidth\.v1'/, '检查器宽度键没有登记进 prefsKeys');
  assert.match(prefs, /'infra\.mcp\.auditColWidths\.v1'/, '审计列宽键没有登记进 prefsKeys');
});

/*
 * ═══════════════ 2026-11-19 板块打通两刀：参数 chip 化 + 02→04 定向签发 ═══════════════
 *
 * <p>用户两诉求：①「扁平化不代表没有高亮区分——属性定义、键值配置要区分」；
 * ②「MCP 几大板块信息要打通，从用户使用定位角度做大做强」。
 * 刀1 把提示词参数串从一行纯文本改为逐参数语义 chip；刀2 给 02 工具详情卡加
 * 「为此工具签发密钥」定向入口（预填走受控 draft 链路 + 焦点交接）。
 */

test('打通刀1：提示词参数逐个 chip（必填 warning / 可选 neutral + mono + title），不再 join 成一行纯文本（2026-11-19）', () => {
  // 语义档由 required 决定；warning 而非 error 是刻意的——缺必填参数并不报错，
  // 只渲染出占位符（与页面底部「根本差别」说明同口径），error 档会读成「错误」。
  assert.match(
    page,
    /tone=\{arg\.required \? 'warning' : 'neutral'\}/,
    '提示词参数没有按必填/可选给语义档（warning/neutral）',
  );
  assert.match(
    page,
    /<SemanticTag\s*\n\s*key=\{arg\.name\}/,
    '参数不是逐个 SemanticTag chip（一刀一个，而不是 join 成串）',
  );
  // 每个 chip 带悬停说明：缺参会发生什么（说明口径与代码注释一致，不许只写名字）
  assert.match(page, /必填参数 \$\{arg\.name\}：缺了它提示词只会渲染出/, '必填 chip 的 title 没有说明缺参后果');
  assert.match(page, /可选参数 \$\{arg\.name\}：不填时保留/, '可选 chip 的 title 没有说明缺参后果');
  // 参数名是长蛇形标识，mono 是阅读锚点（对标 mcp-cell-mono / ES chip 范式）
  assert.match(
    css,
    /\.mcp-prompt-args \.infra-semantic-tag \{ font-family: var\(--qh-mono\); \}/,
    '参数 chip 没有走 mono 等宽',
  );
  // 反向：旧的「a（必填） · b」join 纯文本形态不许回潮
  assert.doesNotMatch(
    page,
    /arg\.required \? `\$\{arg\.name\}（必填）` : arg\.name/,
    '参数串又回到了 join 单串纯文本形态',
  );
});

test('打通刀2：02 工具详情卡有「为此工具签发密钥」入口，权限门对齐降隐先例（2026-11-19）', () => {
  assert.match(page, /为此工具签发密钥/, '02 工具详情卡缺「为此工具签发密钥」按钮');
  // 权限门：与 03 客户端「去签发密钥」同一先例——canIssue 不足时不渲染（降隐），
  // 而不是渲染出来点了再 403。窗口收紧在按钮附近，防止被别处 canIssue 三元误满足。
  assert.match(
    page,
    /\{canIssue \? \(\s*\n\s*<Button size="small" onClick=\{\(\) => openIssueFormForTool\(activeTool\.name\)\}>\s*\n\s*为此工具签发密钥/,
    '按钮没有走 canIssue 权限门（或没带当前工具名定向）',
  );
  // 按钮必须带工具名定向预填，不是只切台的裸跳（03 已有裸跳，这里要有增量）
  assert.match(
    page,
    /onClick=\{\(\) => openIssueFormForTool\(activeTool\.name\)\}/,
    '按钮没有指向 openIssueFormForTool 的定向签发',
  );
});

test('打通刀2：签发预填走受控 draft 链路——清 editingId + EMPTY_DRAFT + 白名单收窄 + 焦点交接（2026-11-19）', () => {
  // 预填必须与 openIssueForm / openIssueFormFromTemplate 同一条链路（EMPTY_DRAFT +
  // setDraft + setFormOpen），不许旁路出第二套草稿来源
  const fn = /const openIssueFormForTool = useCallback\(\(toolName: string\) => \{([\s\S]{0,700}?)\}, \[/.exec(page);
  assert.ok(fn, '找不到 openIssueFormForTool 的定义（定向签发链路被拆）');
  const body = fn[1];
  // 编辑中点它必须先退出编辑：同一个受控 draft，不清 editingId 会把预填写进别人
  // 正在编辑的那把 key（一次静默的权限面改写）
  assert.match(body, /setEditingId\(null\)/, '预填前没有退出编辑态（会覆盖正在编辑的草稿）');
  assert.match(body, /\.\.\.EMPTY_DRAFT,/, '预填没有以 EMPTY_DRAFT 为底（旁路了 draft 链路）');
  // 白名单收窄到该工具：按钮说「为此工具签发」，默认全勾与语义相反
  assert.match(body, /allowedTools: \[toolName\],/, '白名单没有收窄到该工具');
  assert.match(body, /setFormOpen\(true\)/, '预填后没有打开表单');
  // 焦点交接对齐 jumpToAudit / locateKeyFromLedger 模式（切台后焦点落进表单锚点）
  assert.match(body, /pendingStageFocus\.current = true;/, '跳台没有标记焦点接管');
  assert.match(body, /setActiveTab\('keys'\);/, '没有切到 04 密钥台');
  assert.match(body, /revealIssueForm\(\)/, '切台后没有滚入表单并聚焦（焦点掉在已卸载的 02 按钮上）');
});

/*
 * ═══════════════ 2026-11-19 布局调整三刀：矩阵渐进 + 筛选分簇 + 工具名软断行 ═══════════════
 *
 * <p>用户实报「很多下拉和列表信息，而且无法展开收起」+「布局调整」。刀1 给 03 客户端
 * 矩阵补渐进展开（对齐 toolReveal / callsMiniExpanded 既有范式）；刀2 把 05 筛选行
 * 10+ 控件按语义分「筛选 / 操作」两簇（窄档折行不再交错）；刀3 收口工具名词中撕裂。
 */

test('布局刀1：客户端矩阵默认 8 家渐进，显示全部/收起切换，选中项被藏时自动展开（2026-11-19）', () => {
  assert.match(page, /const CLIENT_REVEAL_STEP = 8;/, '缺客户端矩阵渐进步长常量');
  // 渲染按展开态切片（同 toolReveal 的 slice 先例；默认 8 家，展开取全量）
  assert.match(
    page,
    /filteredClients\.slice\(0, clientExpanded \? filteredClients\.length : CLIENT_REVEAL_STEP\)\.map/,
    '客户端矩阵没有按展开态切片',
  );
  // 出口按钮「显示全部 N 家 / 收起」对齐 callsMiniExpanded 先例，且带 aria-expanded 展开语义
  assert.match(
    page,
    /clientExpanded \? '收起（只列前 8 家）' : `显示全部 \$\{filteredClients\.length\} 家`/,
    '缺「显示全部 N 家 / 收起」切换出口',
  );
  assert.match(page, /aria-expanded=\{clientExpanded\}/, '展开出口没有展开态语义（aria-expanded）');
  // 搜索变化重置回收起：残留展开量会把「搜出 2 家」也铺满全屏，看不出命中了什么
  assert.match(page, /setClientExpanded\(false\);/, '搜索变化没有重置矩阵展开态');
  // 选中项落在渐进截断之外时自动展开：右侧详情写着某家被选中，左边矩阵却看不到它亮
  assert.match(
    page,
    /if \(filteredClients\.findIndex\(\(item\) => item\.id === selectedClient\) >= CLIENT_REVEAL_STEP\) \{\s*\n\s*setClientExpanded\(true\);/,
    '选中项被渐进藏住时没有自动展开',
  );
});

test('布局刀2：审计筛选行分「筛选/操作」两簇，各带 group aria，簇间竖分隔线（2026-11-19）', () => {
  // 两簇容器各带 role="group" + aria-label（读屏按组感知，对齐「工具视图」group 先例）
  assert.match(page, /<div className="mcp-filter-cluster" role="group" aria-label="筛选">/, '缺「筛选」簇容器（或没挂 group aria）');
  assert.match(page, /<div className="mcp-filter-cluster" role="group" aria-label="操作">/, '缺「操作」簇容器（或没挂 group aria）');
  // 归属钉死：控件放错簇 = 分组失效还白加一层 DOM。窗口化取两簇各自的内容段。
  const filterAt = page.indexOf('aria-label="筛选"');
  const opsAt = page.indexOf('aria-label="操作"');
  assert.ok(filterAt > 0 && opsAt > filterAt, '「操作」簇不在「筛选」簇之后（或其一缺失）');
  const clusterA = page.slice(filterAt, opsAt);
  const clusterB = page.slice(opsAt, opsAt + 3000);
  assert.match(clusterA, /<DraftBadge/, '草稿徽标没有跟「筛选」簇');
  assert.match(clusterA, /清空筛选/, '清空筛选没有跟「筛选」簇');
  assert.match(clusterA, /按耗时筛选调用留档/, '耗时下拉没有跟「筛选」簇');
  assert.match(clusterB, /mcp-live-toggle/, '实时开关没有跟「操作」簇');
  assert.match(clusterB, /导出 CSV/, '导出下拉没有跟「操作」簇');
  assert.match(clusterB, /刷新<\/Button>/, '刷新按钮没有跟「操作」簇');
  // CSS：簇容器自带 wrap（窄档整簇换行、不与另一簇交错就靠它）
  assert.match(css, /\.mcp-filter-cluster \{[^}]*flex-wrap: wrap;/, '簇容器没有自带 wrap');
  // 簇间 1px 语义分隔线（--qh-border 实线档：分组是语义边界不是拖拽刻度）
  assert.match(css, /\.mcp-filter-cluster \+ \.mcp-filter-cluster \{[^}]*border-left: 1px solid var\(--qh-border\);/, '簇间缺竖分隔线');
  // 窄档撤掉行首竖线：折行后竖线落在行首不像边界像毛刺
  assert.match(css, /\.mcp-filter-cluster \+ \.mcp-filter-cluster \{[^}]*border-left: 0;/, '窄档没有撤掉行首竖线');
});

test('布局刀3：工具名软断行 break-word——只在连字符等自然断点后断，不再词中撕裂（2026-11-19）', () => {
  // 工具名都是 snake/snake 形态，连字符已是天然断点；anywhere 连「config-cen/ter」
  // 这类词中撕裂也放行。钉住规则本体，防止改回 anywhere 或被删。
  const rule = /\.mcp-tool-name \{[^}]*\}/.exec(css);
  assert.ok(rule, '找不到 .mcp-tool-name 规则');
  assert.match(rule[0], /overflow-wrap: break-word;/, '工具名断行没有收到 break-word');
  assert.doesNotMatch(rule[0], /anywhere/, 'anywhere（词中可断）不许回潮——名字里的连字符已是天然断点');
});

/* ══ 2026-11-19 列头排序刀 + 密度刀（对标 ES 控制台表格内核：列头排序 + 视图密度）══ */

test('审计表列头排序：五列可排、三态循环、aria-sort 与按钮同列共存（2026-11-19 列头排序刀）', () => {
  // 背景：R67 只做了九列调宽，排序此前仅有 时间/耗时 两列（并行会话先落了半刀）——
  // 「最近发生了什么（时间）」「最慢的几条（耗时）」之外，「失败都发生在哪把 key /
  // 哪个工具」只能肉眼扫。本刀补齐到五列（时间/KEY/方法·工具/状态/耗时），并把
  // 循环从两态翻转改成 R60 配置中心的 升→降→默认序 三态。
  for (const [key, label] of [['at', '时间'], ['key', 'KEY'], ['tool', '方法·工具'], ['ok', '状态'], ['ms', '耗时']]) {
    assert.match(page, new RegExp(`aria-sort=\\{sortAria\\('${key}'\\)\\}`), `${label} 列没绑 aria-sort`);
    assert.match(page, new RegExp(`onClick=\\{\\(\\) => toggleCallSort\\('${key}'\\)\\}`), `${label} 列没有排序开关`);
    assert.match(page, new RegExp(`aria-label=\\{sortLabel\\('${key}', '${label}'\\)\\}`), `${label} 列排序按钮没有可读名称`);
  }
  // 三态循环：换列 asc 起步，同列 asc→desc→null（null = 默认序，数据面返回序）。
  // 停在降序会让「找回去」变成再点两下——R60 的判词，同一个循环语言只写一遍。
  // 2026-11-26：三态与首点方向收敛到共享 tableKit（全表同一语义）——
  // 首点按列类型：时间/数值降序（先看最新/最慢）、状态升序（失败在前）、文本升序。
  assert.match(
    page,
    /nextSortDirection\(currentDir, AUDIT_SORT_KIND\[by\]\)/,
    '三态循环没有走共享 nextSortDirection（会与其它表方向语言分叉）',
  );
  assert.match(
    page,
    /const AUDIT_SORT_KIND: Record<AuditSortBy, SortKind> = \{\s*at: 'time',\s*key: 'text',\s*tool: 'text',\s*ok: 'status',\s*ms: 'number',/,
    '首点方向语义未声明（时间/数值=降序、状态/文本=升序）',
  );
  // 默认序必须原样返回：没开排序时表格就是数据面顺序，不该有隐藏重排
  assert.match(page, /if \(!callSort\) \{[\s\S]{0,220}?return filteredCalls;/, '默认序没有原样返回（数据面返回序被静默重排）');
  // 稳定次序回落：同键行按时间倒序兜底，不该每次重排跳来跳去
  assert.match(page, /delta === 0 \? \(\(right\.at \?\? 0\) - \(left\.at \?\? 0\)\) : delta \* factor/, '同值行没有时间倒序兜底（稳定次序回落丢了）');
  // 2026-11-26：列头符号与 antd 表格统一为双三角（共享 SortCaret），不再用文本 ↕/↑/↓。
  assert.match(
    page,
    /<SortCaret direction=\{callSort\?\.by === 'at' \? callSort\.dir : null\} \/>/,
    '列头没有使用共享排序符号（与 antd 表格的三角形态分叉）',
  );
  // 排序按钮与调宽柄并存、键盘两路不串：按钮先（列头先读、独立 focusable），柄后
  // （role=separator，值域播报在柄上）——顺序翻过来读屏就会先念「拖拽调整」再念列名。
  assert.match(
    page,
    /时间<SortCaret direction=\{callSort\?\.by === 'at' \? callSort\.dir : null\} \/>[\s\S]{0,80}?auditColHandle\(0, '时间'\)/,
    '排序按钮与调宽柄没有同列头共存（或顺序反了）',
  );
});

test('审计排序态并入 mcp.calls.filters 草稿（不新开键），坏值回落默认序', () => {
  // 排序是「我在怎么读这张表」现场的一部分：刷新后与五项筛选一起回来、一起丢弃——
  // 并入同一 scope 而不是另开草稿键，防止出现「筛选回来了、排序丢了」的半场恢复。
  assert.match(page, /sort: \{ by: AuditSortBy; dir: 'asc' \| 'desc' \} \| null;/, '草稿形状缺 sort 字段');
  assert.match(page, /sort: callSort,[\s\S]{0,200}?callSort, saveCallFiltersDraft\]/, '回写 effect 没把排序态写进草稿');
  assert.match(page, /normalizeAuditSort\(callFiltersDraft\.value\.sort\)/, '排序态初值没从草稿播种（或没消毒）');
  assert.match(page, /setCallSort\(null\);[\s\S]{0,300}?setSelectedKeyId\(null\)/, '丢弃恢复草稿时排序没跟着复位');
  // 消毒：旧载荷（本刀之前存的五项草稿没有 sort 字段）与手改脏值都不许进排序比较器
  assert.match(page, /const normalizeAuditSort = \(value: unknown\)/, '缺排序态消毒函数');
  assert.match(page, /AUDIT_SORT_KEYS\.includes\(sort\.by as AuditSortBy\)/, '消毒没有校验列名白名单（脏 by 会进比较器）');
});

test('04 台账双视图：segmented 切换对齐 02 先例，偏好记 infra.mcp.keyView.v1（已登记）', () => {
  // 卡片流一把 key 七行元素，长台账纵向扫十几把要滚几屏（密度缺口）；表格视图一屏扫完。
  // 切换语言对齐 02 工具目录「分组/细粒度」：mcp-segmented + aria-pressed，同一位置
  // （card-head 之下、filter-row 之上）。
  assert.match(page, /<div className="mcp-segmented" role="group" aria-label="台账视图">/, '缺台账视图切换组');
  assert.match(page, /aria-pressed=\{keyView === 'card'\}/, '「卡片视图」分段没有 aria-pressed');
  assert.match(page, /aria-pressed=\{keyView === 'table'\}/, '「表格视图」分段没有 aria-pressed');
  // 默认卡片（现状不动）：盘上没有/脏值一律回 'card'
  assert.match(
    page,
    /const \[keyView, setKeyView\] = useState<'card' \| 'table'>\(\(\) => \{[\s\S]{0,220}\? 'table' : 'card';/,
    '视图偏好没有回落默认卡片流',
  );
  assert.match(page, /localStorage\.setItem\(keyViewPrefKey, keyView\)/, '视图偏好没有写回 localStorage');
  // 键名 + 登记：Lead 已补进 prefsKeys.ts（2026-11-19），双向钉住——页面常量与
  // 注册表键名字面量必须同在，谁单方面改名/删除都会红。
  const pageRaw = readFileSync(new URL('../src/pages/McpAccessPage.tsx', import.meta.url), 'utf8').replace(/\r\n/g, '\n');
  assert.match(pageRaw, /const keyViewPrefKey = 'infra\.mcp\.keyView\.v1';/, '视图偏好键名不是 infra.mcp.keyView.v1');
  const prefsRaw = readFileSync(new URL('../src/features/prefsKeys.ts', import.meta.url), 'utf8').replace(/\r\n/g, '\n');
  assert.match(prefsRaw, /'infra\.mcp\.keyView\.v1'/, 'prefsKeys.ts 缺 infra.mcp.keyView.v1 注册（Lead 已登记，不许删）');
});

test('04 表格视图：自绘 grid、行点击选中进检查器、键盘走名称按钮、撤销收行尾', () => {
  // 与卡片同一链路：行 onClick → setSelectedKeyId（检查器换 key）；键盘/读屏路径是
  // 行内「名称」按钮——行不可聚焦（role=table 的行不是 Tab 停靠点，与审计行同裁决）。
  const tableStart = page.indexOf('mcp-key-table');
  assert.ok(tableStart > 0, '找不到台账表格视图');
  const tableSlice = page.slice(tableStart, tableStart + 4200);
  // 自绘 grid（本页零 antd Table 是既有纪律）：role=table + columnheader
  assert.match(tableSlice, /role="table" aria-label="密钥台账表格"/, '表格视图不是自绘 role=table');
  assert.match(tableSlice, /role="columnheader">名称 · 前缀/, '表格缺列头');
  // 行链路：点击选中 + is-picked 选中态；行本身不可聚焦（与行内按钮抢焦点是无效 ARIA）
  assert.match(tableSlice, /className=\{`mcp-table-row mcp-key-grid mcp-key-row\$\{selectedKeyId === key\.id \? ' is-picked' : ''\}`\}/, '表格行没有选中态（is-picked）');
  assert.match(tableSlice, /onClick=\{\(\) => setSelectedKeyId\(key\.id\)\}/, '行点击没有选中进检查器');
  const rowStart = tableSlice.indexOf('mcp-key-row${selectedKeyId');
  assert.ok(rowStart > 0, '找不到表格数据行');
  const rowSlice = tableSlice.slice(rowStart, rowStart + 700);
  assert.doesNotMatch(rowSlice, /tabIndex=\{0\}/, '表格行可 Tab 聚焦（与行内按钮抢焦点）');
  assert.match(rowSlice, /className="mcp-key-name-button"[\s\S]{0,160}?aria-pressed=\{selectedKeyId === key\.id\}/, '名称按钮不是带 aria-pressed 的键盘入口');
  // 行尾操作：明文路径（复制 key）/编辑/轮换保主要按钮，撤销（不可逆）收在行尾最末
  // 且保留 is-danger；权限门禁与卡片同源（canIssue/canRevoke 分别裁决）。
  const actionsStart = tableSlice.indexOf('mcp-key-row-actions');
  const actionsSlice = tableSlice.slice(actionsStart, actionsStart + 1600);
  assert.match(actionsSlice, /copyKeySecret\(key\)/, '行尾缺「复制 key」（明文路径主要按钮）');
  assert.match(actionsSlice, /canIssue \? \([\s\S]{0,200}?openEditForm\(key\)/, '编辑按钮没有走 canIssue 门禁');
  assert.match(actionsSlice, /canIssue \? \([\s\S]{0,400}?runRotate\(key\)/, '轮换按钮没有走 canIssue 门禁');
  assert.match(actionsSlice, /canRevoke \? \([\s\S]{0,300}?is-danger[\s\S]{0,200}?runRevoke\(key\)/, '撤销没收进行尾（或丢了 is-danger）');
  // 表格视图同样吃分批（keyReveal）：不切片会一次铺开整列，长台账又回到扫不动
  assert.match(tableSlice, /filteredKeys\.slice\(0, keyReveal\)\.map/, '表格视图没有按 keyReveal 分批切片');
});

test('04 双视图不改变默认：卡片流仍是默认渲染路径，分批与空态两种视图共用', () => {
  // 视图切换是「加选项」不是「改默认」：卡片渲染钉在 keyView === 'card' 分支里
  // （互斥分支，不是双渲染），「显示更多」与空态留在分支外（两视图共用的台账骨架）。
  assert.match(page, /keyView === 'card' \? \(filteredKeys\.slice\(0, keyReveal\)\.map/, '卡片流没有钉在 card 分支（默认路径被动了）');
  const cardAt = page.indexOf("keyView === 'card' ?");
  const moreAt = page.indexOf('filteredKeys.length > keyReveal ?');
  assert.ok(cardAt > 0 && moreAt > cardAt, '「显示更多」不在卡片分支之外（两视图应共用分批骨架）');
});

/*
 * ═══════════════ 2026-11-20 W8 同页双标收口：密钥表列拖宽 + 02 分栏拖拽 ═══════════════
 *
 * <p>审计列（刀2）与台账/检查器分栏（刀1）落地后，同页还有两处没吃这套语言：
 * 04 表格视图七轨固定、02 工具目录 1fr/1.5fr 锁死。本批把「CSS 变量下发 +
 * role=separator 手柄 + localStorage 记忆 + 键盘路径 + 窄档藏柄」扩到这两处，
 * 判据逐条对齐刀1/刀2 的既有守卫。两把新键（infra.mcp.keyColWidths.v1 /
 * infra.mcp.toolsSplitWidth.v1）由 Lead 登记 prefsKeys，本文件只钉页面侧用法。
 */

test('W8：密钥表格视图可拖轨——变量下发 + 表头柄 + 整组持久化（2026-11-20；R185 刀6 扩四轨）', () => {
  // 七轨里名称·前缀（轨1）/状态（轨2）/角色（轨3）/最近使用（轨6）四列可拖
  // （R185 W-F1 刀6：状态叠「临时口径」第二行、角色是 OPERATOR 黑话 token，
  // 72/88 死宽常截）；柄也只挂这四列——多挂是死柄，少挂是缺口。
  const handleUses = (page.match(/keyColHandle\(\d, '/g) ?? []).length;
  assert.strictEqual(handleUses, 4, `四条可拖轨应有四处列宽柄调用，实际 ${handleUses}`);
  assert.match(page, /keyColHandle\(0, '名称 · 前缀'\)/, '轨1（名称·前缀）没有挂柄');
  assert.match(page, /keyColHandle\(1, '状态'\)/, '轨2（状态）没有挂柄（R185 刀6）');
  assert.match(page, /keyColHandle\(2, '角色'\)/, '轨3（角色）没有挂柄（R185 刀6）');
  assert.match(page, /keyColHandle\(3, '最近使用'\)/, '轨6（最近使用）没有挂柄');
  assert.match(page, /const KEY_COL_DEFAULT_WIDTHS = \[160, 72, 88, 120\];/, '默认列宽数组缺失（或与内容常见宽漂移）');
  // 列模板吃变量且保住 1.5fr/1fr 弹性上限（对齐审计刀2 的 minmax(var, fr) 形态：
  // 纯 px 会把表钉死七段固定宽，宽屏右侧留白）；状态/角色两轨是 var 直出
  // （定宽内容列，minmax(var, fr) 的 fr 档会抢弹性轨的份额）。
  assert.match(css, /minmax\(var\(--mcp-key-col-1\), 1\.5fr\)/, '轨1 没有吃变量（或丢了弹性上限）');
  assert.match(css, /var\(--mcp-key-col-2\) var\(--mcp-key-col-3\)/, '轨2/轨3（状态/角色）没有吃变量（R185 刀6）');
  assert.match(css, /minmax\(var\(--mcp-key-col-6\), 1fr\)/, '轨6 没有吃变量');
  // 默认值必须声明在表容器 .mcp-key-table：写在行类 .mcp-key-grid 上会被自身声明
  // 压过 JSX 下发的继承值（同审计刀2 的位置裁决，写错位置拖拽不生效）。
  assert.match(css, /\.mcp-key-table \{[^}]*--mcp-key-col-1: 160px;/, '默认值没有声明在表容器上');
  assert.match(css, /\.mcp-key-table \{[^}]*--mcp-key-col-2: 72px; --mcp-key-col-3: 88px;/, '轨2/轨3 默认值没有声明在表容器上');
  assert.match(page, /'--mcp-key-col-1': `\$\{keyColWidths\[0\]\}px`/, 'JSX 没有下发轨1 宽度变量');
  assert.match(page, /'--mcp-key-col-2': `\$\{keyColWidths\[1\]\}px`/, 'JSX 没有下发轨2 宽度变量（R185 刀6）');
  assert.match(page, /'--mcp-key-col-3': `\$\{keyColWidths\[2\]\}px`/, 'JSX 没有下发轨3 宽度变量（R185 刀6）');
  assert.match(page, /'--mcp-key-col-6': `\$\{keyColWidths\[3\]\}px`/, 'JSX 没有下发轨6 宽度变量');
  assert.match(page, /className="mcp-table mcp-key-table" role="table" aria-label="密钥台账表格" style=\{keyColStyle\}/, '变量没有挂在表容器上');
  // 柄全套 ARIA + 双击复位：切片钉在 keyColHandle 定义上（裸查会被审计柄误满足）
  const handleDefAt = page.indexOf('const keyColHandle');
  assert.ok(handleDefAt > 0, '找不到 keyColHandle 定义');
  const handleSlice = page.slice(handleDefAt, handleDefAt + 900);
  // 2026-11-27：role/tabIndex/aria 收进 <ColumnResizeHandle />（单例契约锁）；页面留绑定。
  assert.match(handleSlice, /<ColumnResizeHandle/, '未使用统一列宽手柄组件');
  assert.match(handleSlice, /className="mcp-audit-col-handle"/, '柄没有复用审计列柄几何（同一列宽柄语言）');
  assert.match(handleSlice, /min=\{AUDIT_COL_MIN_WIDTH\}/, '柄没有复用审计列钳制下界（两套边界迟早漂移）');
  assert.match(handleSlice, /max=\{AUDIT_COL_MAX_WIDTH\}/, '柄没有复用审计列钳制上界');
  assert.match(handleSlice, /width=\{keyColWidths\[index\]\}/, '柄缺当前宽度绑定');
  assert.match(handleSlice, /onDoubleClick=\{\(\) => setKeyColWidth\(index, KEY_COL_DEFAULT_WIDTHS\[index\]\)\}/, '柄没有双击复位该列默认');
  // 整组 JSON 数组读写（读回逐项过钳制），键名与登记的 infra.mcp.keyColWidths.v1 一致
  assert.match(page, /JSON\.parse\(window\.localStorage\.getItem\('infra\.mcp\.keyColWidths\.v1'\)/, '列宽数组没有按 JSON 读回');
  assert.match(page, /JSON\.stringify\(keyColWidths\)/, '列宽没有整组写 localStorage');
  // 表头格必须有 relative 锚：柄绝对定位在列边界（right:-7px），没有锚就锚到最近的定位祖先
  assert.match(css, /\.mcp-key-grid\.mcp-table-row\.is-head > \[role='columnheader'\] \{ position: relative; \}/, '表头格缺 relative 定位锚');
});

test('W8：02 工具目录分栏可拖——手柄 separator 全套 + 变量下发 + 窄档藏柄（2026-11-20）', () => {
  assert.match(page, /const TOOLS_DEFAULT_WIDTH = 560;/, '缺详情栏默认宽度常量');
  assert.match(page, /TOOLS_MIN_WIDTH = 320/, '缺最小宽度钳制（320）');
  assert.match(page, /TOOLS_MAX_WIDTH = 860/, '缺最大宽度钳制（860）');
  assert.match(page, /infra\.mcp\.toolsSplitWidth\.v1/, '宽度没有写 localStorage（刷新即丢）');
  // 手柄复用 .mcp-inspector-handle 几何（02/04 两处分栏同一手柄语言）：切片钉在
  // 工具手柄的 aria-label 上（裸查 className/role 会被台账检查器手柄误满足）。
  const toolsHandleAt = page.indexOf('label="拖拽调整工具详情宽度');
  assert.ok(toolsHandleAt > 0, '找不到工具分栏手柄');
  const handleSlice = page.slice(Math.max(0, toolsHandleAt - 400), toolsHandleAt + 700);
  // 2026-11-27 语义壳统一 SplitterHandle：role/tabIndex/值域在组件内；页面留绑定。
  assert.match(handleSlice, /<SplitterHandle/, '工具手柄未使用统一分栏手柄');
  assert.match(handleSlice, /className="mcp-inspector-handle"/, '手柄没有复用检查器手柄几何类');
  assert.match(handleSlice, /min=\{TOOLS_MIN_WIDTH\}/, '手柄缺钳制下界绑定');
  assert.match(handleSlice, /max=\{TOOLS_MAX_WIDTH\}/, '手柄缺钳制上界绑定');
  assert.match(handleSlice, /value=\{toolsWidth\}/, '手柄缺当前值绑定');
  assert.match(handleSlice, /onDoubleClick=\{\(\) => setToolsWidth\(TOOLS_DEFAULT_WIDTH\)\}/, '手柄没有双击复位 560');
  // 详情在右栏：← 是加宽（与检查器同向、与 rail 相反）——钉住方向防被「统一成 ←收窄」改反。
  const keyDefAt = page.indexOf('const onToolsHandleKeyDown');
  assert.ok(keyDefAt > 0, '找不到 onToolsHandleKeyDown 定义');
  const keySlice = page.slice(keyDefAt, keyDefAt + 900);
  // 2026-11-27 键盘统一 handleResizeKeydown：方向/步长/复位全走 options。
  assert.match(keySlice, /leftDelta: 1,/, '键盘方向被改反（← 应加宽右栏详情）');
  assert.match(keySlice, /step: 16,\s*shiftStep: 48,/, '缺键盘步长（±16 / Shift ±48）');
  assert.match(keySlice, /defaultWidth: TOOLS_DEFAULT_WIDTH,/, 'Home 缺复位默认');
  // 变量下发纪律：默认值声明在 CSS 组件层（内联 gridTemplateColumns 会压过 ≤1024 单列降级）
  assert.match(css, /--mcp-tools-w: 560px;/, '详情栏宽默认值没有声明在组件层');
  assert.match(css, /\.mcp-split-tools \{[^}]*grid-template-columns: minmax\(0, 1fr\) 6px var\(--mcp-tools-w\);/, '分栏模板没有变量化（或缺 6px 手柄列）');
  assert.match(page, /'--mcp-tools-w': `\$\{toolsWidth\}px`/, 'JSX 没有下发详情栏宽度变量');
  // 窄档（≤1024 单列）手柄必须藏：02 复用 .mcp-inspector-handle 的既有藏柄规则
  assert.match(css, /\.mcp-inspector-handle \{ display: none; \}/, '窄档没有藏分栏手柄（02/04 共用此规则）');
  // 03 客户端分栏变量化（2026-11-21 波6 W-MCP-A 改约：用户令「可拉伸」推翻锁死比例
  // 旧裁决；并回原行后与 02 工具分栏同款——变量默认值声明在 CSS 组件层 + 6px 手柄列）
  assert.match(css, /\.mcp-split-clients \{ --mcp-clients-w: 640px; grid-template-columns: minmax\(0, 1fr\) 6px var\(--mcp-clients-w\); \}/, '03 客户端分栏模板没有变量化（或缺 6px 手柄列）');
});

test('凭据口径四档：控件/文案/徽标/透传/预填五处齐备（2026-11-20 credentialScope）', () => {
  // 后端 McpCredentialScope 已全链落地（签发 POST /keys 与更新 PUT /keys/{id} 收
  // credentialScope，非法值 400 回四档全集；key VO 同名回显）。前端消费五处契约：
  // ① 类型面 ② 表单控件与四档文案 ③ 徽标条件渲染 ④ 请求透传 ⑤ 编辑预填。
  // ① 类型面：请求体与 key VO 都得有这个字段——漏了 VO 徽标永远不亮，漏了请求体
  //    表单就是「看着能改、实际没改」的死控件。
  assert.match(api, /credentialScope\?: string/, 'api 的请求体或 key VO 缺 credentialScope 字段');
  const scopeTypeCount = [...api.matchAll(/credentialScope\?: string/g)].length;
  assert.ok(scopeTypeCount >= 2, `credentialScope 类型只出现 ${scopeTypeCount} 处——请求体与 key VO 各要一处`);
  // ② 表单：四档单选在场，每档一句中文说明（wireName 与后端逐字一致，错一个字就是 400）
  for (const wire of ["value: 'full'", "value: 'endpoint-account'", "value: 'endpoint'", "value: 'meta'"]) {
    assert.ok(page.includes(wire), `四档常量缺 ${wire}——wireName 与后端不一致会直接 400`);
  }
  assert.match(page, /aria-label="新密钥的凭据口径"/, '签发表单缺凭据口径控件（含可访问名）');
  for (const phrase of ['连接串与账号可见，配置细节与揭示能力不透', '仅元数据']) {
    assert.ok(page.includes(phrase), `四档说明缺文案「${phrase}」`);
  }
  // ③ 徽标条件渲染：full 不渲染（默认档挂牌会把真受限的几把淹没），文案用中文口径
  assert.match(page, /const credentialScopeFlag = \(scope\?: string\) =>/, '缺口径徽标渲染函数');
  assert.match(page, /scope && scope !== 'full' && CREDENTIAL_SCOPE_BADGES\[scope\]/, '徽标没有按「非 full 才渲染」收口');
  assert.match(page, /CREDENTIAL_SCOPE_BADGES: Record<string, string>/, '缺徽标文案表');
  assert.match(css, /\.mcp-flag\.is-scope \{/, 'css 缺口径徽标样式');
  // 卡片与表格两视图都要挂徽标（切片防把 inspector 的口径行误当徽标）
  const cardHeadAt = page.indexOf('mcp-key-head');
  assert.ok(cardHeadAt > 0, '找不到密钥卡头部');
  assert.match(page.slice(cardHeadAt, cardHeadAt + 900), /credentialScopeFlag\(key\.credentialScope\)/, '密钥卡缺口径徽标');
  const tableCellAt = page.indexOf('data-label="状态"');
  assert.ok(tableCellAt > 0, '找不到表格视图状态列');
  assert.match(page.slice(tableCellAt, tableCellAt + 400), /credentialScopeFlag\(key\.credentialScope\)/, '表格视图缺口径徽标');
  // ④ 请求透传：spec 里带 credentialScope——漏了它，表单选择静默失效（后端缺省=不改）
  assert.match(page, /credentialScope: draft\.credentialScope,/, '提交的 spec 没有透传凭据口径');
  // ⑤ 编辑预填：打开编辑表单回填现口径，缺省按 full（与后端解析口径一致）
  assert.match(page, /credentialScope: key\.credentialScope \?\? 'full',/, '编辑表单没有预填现口径');
  // 检查器概览的「事实清单」要有一行口径（full 也如实写全——徽标的克制不等于藏事实）
  assert.match(page, /凭据口径 \{CREDENTIAL_SCOPES\.find/, '检查器概览缺「凭据口径」行');
});

test('W20 总览 tab 读数带：复用 mcp-kpi-row 形态（工具组/动作/客户端）', () => {
  // 斥候G 双证审计 TOP5-7：「N 组 · M 动作 · N 家」从 rail 角落提为台面读数带
  // （rail 计数属已达标面不动）。工具组为 0（未启用/未加载）时不铺零——与
  // 密钥台 firstRun 不铺零同纪律；写动作恒禁令只在确有写动作时随带出现。
  assert.match(page, /<div className="mcp-kpi-row" aria-label="接入面读数">/, '总览台缺读数带');
  assert.match(page, /<span className="mcp-kpi-label">工具组<\/span>/, '读数带缺「工具组」格');
  assert.match(page, /<span className="mcp-kpi-label">动作<\/span>/, '读数带缺「动作」格');
  assert.match(page, /<span className="mcp-kpi-label">客户端<\/span>/, '读数带缺「客户端」格');
  assert.match(
    page,
    /tools\.length > 0 \? \(\s*<div className="mcp-kpi-row"/,
    '读数带必须以工具组非 0 为前置——总览台不铺零',
  );
});

test('zcode 只给 stdio 桥形态，桥环境变量名统一 INFRA_*（2026-11-20 zcode 接入战役）', () => {
  // 与 CLI（mcp/infra-mcp-cli.mjs）同批：ZCode 的服务器清单嵌在 mcp.servers 且 http 直连
  // 会被其严格校验拒绝——页面片段若给 http 形态是「看着能配、实则连不上」的误导。
  assert.match(page, /id: 'zcode', name: 'ZCode'[^}]*configPath: '~\/\.zcode\/cli\/config\.json'/, '缺 zcode 条目（configPath 未指向 ~/.zcode/cli/config.json）');
  assert.match(
    page,
    /client\.id === 'zcode'[\s\S]{0,500}?mcp: \{ servers: \{ infrastructure:/,
    'zcode 片段不在 mcp.servers 层（粘错层级不报错、只是不加载）',
  );
  assert.match(
    page,
    /client\.id === 'zcode'[\s\S]{0,700}?infra-mcp-stdio\.mjs/,
    'zcode 片段没有走 stdio 桥',
  );
  // es-rebuild 拷贝残留的变量名一度混进本页三处（note/接入面 identity/明文弹窗提示）：
  // 桥实际读 INFRA_MCP_*——名字写错客户端照抄就连不上，全页不许再出现 ESQ_MCP。
  assert.doesNotMatch(page, /ESQ_MCP/, 'es-rebuild 的 ESQ_MCP_* 变量名残留又回来了');
});

test('签发默认档读后端 defaultCredentialScope，三道回落 full（2026-11-20）', () => {
  // 宿主 infrastructure.mcp.default-credential-scope 可把默认档收紧（overview 端点随总览
  // 回 defaultCredentialScope，wire 名）。三道回落（字段缺失/请求失败/值不在四档）必须
  // 一律 full——坏值拦住签发表单比默认档多露一次更糟。
  assert.match(page, /const defaultCredentialScope = useMemo/, '缺 defaultCredentialScope 派生');
  assert.match(page, /CREDENTIAL_SCOPES\.find\(\(scope\) => scope\.value === raw\)/, '默认档没有按四档白名单校验');
  assert.match(page, /return matched \? matched\.value : 'full';/, '默认档没有回落 full');
  // 两个签发入口（空白签发/为工具签发）都要接默认档；模板签发继承模板 key 现值不受此约束
  const occurrences = [...page.matchAll(/credentialScope: defaultCredentialScope,/g)].length;
  assert.ok(occurrences >= 2, `签发入口接默认档的落点只有 ${occurrences} 处——空白签发与为工具签发都要接`);
  // 非 full 时口径说明要写明「默认档由谁定」，否则「完整（默认）」会被读成本页硬编码
  assert.match(page, /default-credential-scope 决定/, '口径说明缺「默认档由宿主决定」标注');
});

test('审计 argsDigest 的参数链接按工具规则表收口：infra_connections 原样 + infra_resources → 资源中心 + infra_config_center → 配置中心（2026-11-21 K7 随迁 / 波8 M3）', () => {
  // 动线：留档详情里「这次调用碰了哪条连接/哪个资源/哪条配置」的线索是 connectionId/keyword、
  // resourceKey/keyword 与 dataId 参数值。2026-11-20 只对 infra_connections 做；2026-11-21 K7
  // 泛化为按工具的规则表（ARG_LINK_RULES）；波8 M3 补 infra_config_center → 配置中心
  // （dataId 可点，坐标齐时拼 cc-ns/cc-group）。仍然只对表内工具做：其它工具的参数值
  // 点了没有落点，全变链接是噪声。
  assert.match(page, /const CONNECTION_ARG_LINK_KEYS = \['connectionId', 'keyword'\]/, '连接侧待链接参数集缺失或被扩大');
  assert.match(page, /const RESOURCE_ARG_LINK_KEYS = \['resourceKey', 'keyword'\]/, '资源侧待链接参数集缺失或被扩大');
  assert.match(page, /const CONFIG_ARG_LINK_KEYS = \['dataId'\] as const;/, '配置侧待链接参数集缺失或被扩大');
  // 规则表收口：三个工具各一条，target 决定落点；argLinksFor 对表外工具返回空集
  assert.match(page, /const ARG_LINK_RULES: Record<string, \{ keys: readonly string\[\]; target: 'connections' \| 'resources' \| 'config' \}>/, '缺按工具的链接规则表（或 target 联合类型没扩 config）');
  assert.match(page, /infra_connections: \{ keys: CONNECTION_ARG_LINK_KEYS, target: 'connections' \}/, '连接侧规则条缺失或落点被改');
  assert.match(page, /infra_resources: \{ keys: RESOURCE_ARG_LINK_KEYS, target: 'resources' \}/, '资源侧规则条缺失或落点被改');
  assert.match(page, /infra_config_center: \{ keys: CONFIG_ARG_LINK_KEYS, target: 'config' \}/, '配置侧规则条缺失（波8 M3）');
  // 惰性裁决：只在展开行才 argLinksFor（内部 JSON.parse）——一页 500 行不该行行白 parse
  assert.match(page, /const argLinks = expanded \? argLinksFor\(call\.tool, call\.argsDigest \?\? ''\) : null;/, '留档行没有走规则表裁决（或丢了惰性化）');
  assert.match(page, /renderArgsDigest\(call\.argsDigest, argLinks\?\.values \?\? \[\], openArgLink, argLinkLabel\)/, '留档详情没有走带链接渲染（四参形态）');
  // config 落点的伴生坐标：argLinksFor 从 argsDigest 抽 namespaceId/group（坐标齐时拼深链）
  assert.match(page, /configNs: typeof args\.namespaceId === 'string' \? args\.namespaceId : undefined/, 'config 落点没抽 namespaceId 伴生坐标');
  assert.match(page, /configGroup: typeof args\.group === 'string' \? args\.group : undefined/, 'config 落点没抽 group 伴生坐标');
  // 连接侧出口必须与 Sources/平台链接同一条双轨（postMessage 请门户切 tab + shim navigate 兜底），
  // 检索词作 c-q 子串由 buildConnectionUrlQuery 统一序列化，不许手拼 query
  assert.match(page, /buildConnectionUrlQuery\(\{ keyword, from: \{ path: '\/mcp', label: 'MCP 接入' \} \}\)/, '跳转 query 没有走 buildConnectionUrlQuery（from 缺 /mcp 来源条就断了）');
  assert.match(page, /postCrossModuleNavToHost\(url\);\s*\n\s*navigate\(url\);/, '缺 postMessage+navigate 双轨出口');
  // 资源侧出口：q 裸参（parseLocatorQuery 认）+ RESOURCE_LOCATOR_PATH 常量（不手拼路径串）。
  // 2026-11-22 W-A1 补 from=/mcp（资源页来源条回本页）：q/from 同走 URLSearchParams 序列化
  // （与 buildResourceLocatorUrl 同构——该构造器未导出，手拼口径钉在这里），from 是
  // 裸参 JSON、刻意不进资源页认领集（认领后首轮回写即抹掉，crossModuleNav 裁决）。
  assert.match(page, /new URLSearchParams\(\{ q: keyword \}\)/, '资源中心跳转没有走 q 裸参（URLSearchParams 序列化）');
  assert.match(page, /`\$\{RESOURCE_LOCATOR_PATH\}\?\$\{params\.toString\(\)\}`/, '资源中心跳转没有走路径常量拼接');
  assert.match(page, /params\.set\('from', JSON\.stringify\(\{ path: '\/mcp', label: 'MCP 接入' \}\)\)/, '资源中心跳转缺 from=/mcp（来源条断链）');
  // 配置侧出口（波8 M3）：cc-kw=dataId + 坐标齐时拼 cc-ns/cc-group。2026-11-22 W-A1
  // 改经 buildConfigCenterUrl 收口（带 from 的配置深链唯一构造器，cc-* 三键 + from JSON
  // 的拼装与编码由它统一，crossModuleNavA3 另钉）——本页不再手拼 cc-* 串。
  assert.match(page, /buildConfigCenterUrl\(\{/, '配置中心深链没有走 buildConfigCenterUrl 收口');
  assert.match(page, /keyword: dataId,/, '配置中心深链没走 cc-kw=dataId');
  assert.match(page, /namespaceId: ns \?\? null,/, '配置中心深链没接 namespaceId 坐标');
  assert.match(page, /from: \{ path: '\/mcp', label: 'MCP 接入' \},/, '配置中心深链缺 from=/mcp（来源条断链）');
  assert.match(page, /openConfigCenterFromAudit\(dataId, argLinks\?\.configNs, argLinks\?\.configGroup\)/, 'config 落点没接伴生坐标');
});

test('凭据细粒度收窄：签发表单三件套 + 试算面板 + 四处接线（2026-11-21 K7）', () => {
  // 用户原话驱动：「我只希望最多能查到连接串/账号，暂时不提供密码——这类细粒度控制」。
  // 后端契约（K3 子波2）：McpKeySpecInput 增 fieldAllowlist/namespaces（null/空=不限制）；
  // POST /keys/scope-preview 回合成样例 before/after；McpKeyRecord 回显同名字段。
  // ① 类型面：请求体与 key VO 都要有两个可选字段（漏了 VO 回显永远空、漏了请求体表单是死控件）
  assert.match(api, /fieldAllowlist\?: string\[\]/, 'api 请求体缺 fieldAllowlist');
  assert.match(api, /namespaces\?: string\[\]/, 'api 请求体缺 namespaces');
  assert.match(api, /fieldAllowlist\?: string\[\] \| null/, 'api key VO 缺 fieldAllowlist 回显字段');
  assert.match(api, /keys\/scope-preview/, '缺 scope-preview 端点');
  assert.match(api, /connectionBefore/, 'scope-preview 响应缺 before/after 对照字段');
  assert.match(api, /fieldVerdicts/, 'scope-preview 响应缺字段裁决');
  // ② 表单三件套：可折叠区（details）+ 字段勾选组（三组分组，仿工具白名单）+ ns tags
  assert.match(page, /<details className="mcp-details">/, '字段级收窄没有用可折叠 details（默认收起）');
  assert.match(page, /字段级收窄（\{draft\.fieldAllowlist\.length/, '折叠摘要没有显示已勾数');
  for (const phrase of ['只收不放', '未勾任何 = 不限制', '密码/secret 永不在可选列表']) {
    assert.ok(page.includes(phrase), `收窄区缺文案「${phrase}」——勾选语义不说清就是盲勾`);
  }
  // 字段目录来自纯函数层（三组分档），勾选 checkbox 绑 draft.fieldAllowlist
  assert.match(page, /SCOPE_FIELD_GROUPS\.map\(\(group\) =>/, '字段勾选组没有按目录三组渲染');
  assert.match(page, /aria-label="新密钥的命名空间限定"/, 'ns tags 输入缺可访问名');
  assert.ok(page.includes('仅约束连接与配置查询'), 'ns 输入缺「资源面不适用」的如实标注');
  // ③ 试算面板：按需按钮 + before/after 对照 + fieldVerdicts 小表 + 合成样例口径
  assert.match(page, /runScopePreview/, '缺试算 handler');
  assert.match(page, /试算当前组合/, '缺试算按钮');
  assert.ok(page.includes('合成样例，非真实数据'), '试算面板没标「合成样例」口径');
  assert.match(page, /scopePreviewModel\.connectionRows/, '试算面板缺连接行对照');
  assert.match(page, /scopePreviewModel\.fieldVerdicts/, '试算面板缺字段裁决小表');
  assert.match(page, /scopePreviewModel\.configBefore/, '试算面板缺配置片段打码对照');
  // ④ 四处接线：提交透传（空不带字段）、编辑预填、模板继承；空白/定向签发走 EMPTY_DRAFT
  assert.match(page, /scopePayloadForSubmit\(draft\.fieldAllowlist, draft\.namespaces\)/, '提交没有走归一载荷（空=不带字段）');
  assert.match(page, /fieldAllowlist: normalizeFieldSelection\(key\.fieldAllowlist \?\? \[\]\)/, '编辑/模板预填没有回填收窄现值');
  assert.match(page, /namespaces: normalizeNamespaces\(key\.namespaces \?\? \[\]\)/, '编辑/模板预填没有回填 ns 现值');
  // 表单重开作废旧试算：换一把 key 编辑还显示上一把的对照是张冠李戴
  assert.match(page, /if \(formOpen\) \{\s*\n\s*setScopePreviewData\(null\);/, '表单重开没有作废旧试算');
});

test('细粒度收窄回显：inspector 概览/管理动作/审计行三处补缺（2026-11-21 K7）', () => {
  // 后端已存（key VO 回显 + auditLog 条目 + 调用留档行 credentialScope），前端缺的是渲染。
  // ① 检查器概览「事实清单」：收窄摘要（有才渲染，空=一行不出）；
  //   2026-11-21 波8 随迁：摘要第三参带覆盖条目计数（scopeNarrowingSummary 三参形态）；
  //   2026-11-24 波9：第四参带 key 的环境限定（一键环境标识必须在概览可见）
  assert.match(
    page,
    /scopeNarrowingSummary\(\s*activeKey\.fieldAllowlist,\s*activeKey\.namespaces,\s*\(activeKey\.scopeOverrides \?\? \[\]\)\.length,\s*activeKey\.environments,\s*\)/,
    '检查器概览缺收窄摘要行（或漏了环境维度）',
  );
  // ② 管理动作页签：entry.credentialScope 徽标（复用 credentialScopeFlag）+ 收窄摘要
  assert.match(page, /credentialScopeFlag\(entry\.credentialScope\)/, '管理动作行没有渲染当时的凭据口径');
  assert.match(
    page,
    /scopeNarrowingSummary\(entry\.fieldAllowlist, entry\.namespaces, undefined, entry\.environments\)/,
    '管理动作行没有渲染收窄摘要（或漏了环境维度）',
  );
  // 审计徽标要报清收的是哪几维（字段/ns/环境），不能一句含糊的「已收窄」
  assert.match(
    page,
    /scopeNarrowingSummary\(undefined, undefined, undefined, entry\.environments\)\.length \? '环境' : null/,
    '审计行徽标没有单列环境维度',
  );
  // ③ 调用留档行（McpCallRow.credentialScope）：徽标挂 KEY 列（口径属于那把 key，不新增第十列）
  assert.match(api, /credentialScope\?: string;\n\}/, 'McpCallRow 缺 credentialScope 字段');
  assert.match(page, /credentialScopeFlag\(call\.credentialScope\)/, '调用留档行没有挂口径徽标');
});

test('资源面高亮分层 + 体检值 numeric tone（2026-11-21 K7，用户令「扁平化不代表所有信息没有高亮区分」）', () => {
  // 资源行三档分层：URI（等宽坐标 + title 全文）/ 权限串（键值 chip 档）/ 描述（散文 muted 档）。
  assert.match(page, /<code className="mcp-cell-mono" title=\{resource\.uri\}>/, 'URI 长串缺 title 悬停全文');
  // 权限串换 infra-code-chip 键值档（与描述段拉开灰阶差），且保留 mono（mcp-resource-perm）
  assert.match(page, /className="infra-code-chip mcp-resource-perm" title=\{`读取该资源需要的权限串/, '权限串没有换键值 chip 档或缺 title');
  // 体检值走 panelCellTone 同款判据（跨域纯函数复用，零新 CSS）
  assert.match(page, /import \{ panelCellStyle, panelCellTone \} from '\.\.\/features\/resource-locator\/panelCellTone';/, '没有复用 panelCellTone（判据/取色同源）');
  assert.match(page, /doctorValueToneStyle\(String\(tools\.length\)\)/, '体检值没有接 numeric tone');
});

/* ═══════════ 波8 B1（2026-11-21）：R163 凭据口径细粒度控制——预设档位 / 临时口径 / 按连接覆盖 / M1-M3 ═══════════ */

test('波8：口径预设钮一排四枚（mcp-link-button）+ 激活态判定走 matchScopePreset + 点击同落两维', () => {
  // 预设钮渲染在勾选组上方（details-body 内）：一组 role=group 的 mcp-link-button，
  // 点击同时 set credentialScope 与 fieldAllowlist（等价于手动选档+逐组勾选的快捷方式）
  assert.match(page, /aria-label="凭据口径预设"/, '预设钮组缺 group 可访问名');
  assert.match(page, /SCOPE_PRESETS\.map\(\(preset\) => \{/, '预设钮没有按 SCOPE_PRESETS 渲染');
  assert.match(page, /className=\{`mcp-link-button\$\{active \? ' is-active' : ''\}`\}/, '预设钮缺 is-active 激活态');
  assert.match(page, /const active = matchScopePreset\(draft\.credentialScope, draft\.fieldAllowlist\) === preset\.key;/, '激活判定没走 matchScopePreset（集合相等语义）');
  assert.match(page, /aria-pressed=\{active\}/, '预设钮缺 aria-pressed（激活态对读屏可播报）');
  // 点击同时落两维：credentialScope 与 fieldAllowlist（null=不限制 → 空勾选集）
  assert.match(page, /credentialScope: preset\.credentialScope,/, '预设点击没落 credentialScope');
  assert.match(page, /fieldAllowlist: preset\.fieldAllowlist \? \[\.\.\.preset\.fieldAllowlist\] : \[\],/, '预设点击没落 fieldAllowlist（或没按 null→空集归一）');
  // 激活态样式只动字重/明度（mcp-tools.css），不引入底色块
  assert.match(css, /\.mcp-link-button\.is-active \{[^}]*font-weight: 600; \}/, '预设钮激活态样式缺失或形态超纲');
});

test('波8 任务3：临时口径快捷签发——现有 expiresInDays 机制表达 + 到期提醒文案', () => {
  // 快捷入口在有效期输入框区：一次点击同时落「窄口径 + 短命」
  assert.match(page, /const TEMP_SCOPE_DAYS = 7;/, '临时口径默认天数常量缺失（应为 7）');
  assert.match(page, /临时口径（\{TEMP_SCOPE_DAYS\} 天\）/, '临时口径入口按钮缺失');
  assert.match(page, /const applyTempScope = useCallback/, '缺 applyTempScope handler');
  // 短命：expiresInDays 预填 7（用现有 key 级机制，不动 schema——grep 不到第二套到期判定）
  assert.match(page, /expiresInDays: TEMP_SCOPE_DAYS,/, '临时口径没预填短有效期');
  // 窄口径：预设选中的收窄集优先，未勾任何则套「仅连接串」；meta 档保持（只收不放）
  assert.match(page, /SCOPE_PRESETS\.find\(\(preset\) => preset\.key === 'conn-only'\)/, '未勾任何字段时没有回落「仅连接串」预设');
  assert.match(page, /current\.credentialScope === 'meta'\s*\?\s*current\.fieldAllowlist/, 'meta 档被临时口径放宽（只收不放被破坏）');
  // 到期提醒文案：N 天后自动失效（N=当前 draft.expiresInDays），仅点击后显示（tempScopeApplied）
  assert.match(page, /\{draft\.expiresInDays\} 天后自动失效，到期请重新签发/, '到期提醒文案缺失');
  assert.match(page, /tempScopeApplied \? \(/, '提醒文案没有挂在 tempScopeApplied 条件上（手填 7 天不该被误标）');
  // 表单重开/换入口即摘（四个签发入口都要重置，否则上一把的提醒文案张冠李戴）
  const resets = page.match(/setTempScopeApplied\(false\);/g) ?? [];
  assert.ok(resets.length >= 4, `四个签发入口（空白/定向/模板/编辑）都要重置临时口径标记，实际 ${resets.length} 处`);
});

test('波8 任务4 + 2026-11-22 扩键：按连接覆盖编辑器——match 五选一 + 23 键勾选组 + expiresAt + 删除/添加', () => {
  // 编辑器骨架：条目计数 + 添加按钮 + 只收不放说明（语义写在面板里，盲填必错）
  assert.match(page, /按连接覆盖（\{draft\.scopeOverrides\.length\} 条/, '覆盖编辑器缺条目计数');
  assert.match(page, /matchKey: 'productType', matchValue: '', fieldAllowlist: \[\], expiresAt: ''/, '「添加覆盖」没有追加空白条目（默认按产品类型）');
  for (const phrase of ['基线 ∩ 覆盖清单，只收不放', 'expiresAt 到期自动回基线', '密码任何口径/覆盖都不可见']) {
    assert.ok(page.includes(phrase), `覆盖编辑器缺文案「${phrase}」——交集/到期/红线语义不说清就是盲填`);
  }
  // match 五选一（2026-11-22 扩 tool/action）：下拉 options 从五键目录生成（单一真相，
  // 字面量三选一形态已随扩键退役），每键一句说明挂 option title（判例同权限串下拉）
  assert.match(page, /options=\{SCOPE_OVERRIDE_MATCH_KEYS\.map\(\(meta\) => \(\{/, 'match 维度下拉没有走五键目录');
  assert.match(page, /value: meta\.key,\s*\n\s*label: meta\.label,\s*\n\s*title: meta\.hint,/, 'match 维度 option 缺「键=标签=说明」三件（或没挂 title 悬停说明）');
  // 值输入按 matchKey 分档：tool=工具目录单选 Select（等值匹配，可清空回落空串）；
  // action=AutoComplete 自由输入（候选只是已知动作并集，不是全集）；三键保持自由 Input
  assert.match(page, /options=\{overrideToolOptions\}/, 'tool 维度没有复用工具目录清单（同白名单数据源）');
  assert.match(page, /matchValue: value \?\? ''/, 'tool Select 清空（allowClear）没回落空串');
  assert.match(page, /options=\{overrideActionOptions\}/, 'action 维度缺 AutoComplete 已知动作候选');
  assert.match(page, /const overrideToolOptions = useMemo\(/, '缺工具候选 useMemo（tools 变化才重建）');
  assert.match(page, /const overrideActionOptions = useMemo\(/, '缺动作候选 useMemo');
  // tool/action 空值=不可保存（提交侧会静默过滤，用户以为生效实际没有）：
  // 保存闸走 draftMissing（与名称/工具/权限串同一道闸），行内再给一条 mcp-field-error
  assert.match(
    page,
    /draft\.scopeOverrides\.some\(\(item\) => \(item\.matchKey === 'tool' \|\| item\.matchKey === 'action'\) && !item\.matchValue\.trim\(\)\)/,
    'tool/action 空值没有进提交闸（draftMissing）',
  );
  assert.match(page, /scopeOverrideMatchSummary\(item\.matchKey, item\.matchValue\)/, '条目缺 match 摘要行（工具=infra_connections 这类短名形态）');
  assert.match(page, /placeholder=\{OVERRIDE_VALUE_PLACEHOLDERS\[item\.matchKey\]\}/, '三键值输入没有走按键 placeholder 目录');
  assert.match(page, /placeholder="到期（可选，ISO-8601 如 2026-12-01T00:00:00Z）"/, 'expiresAt 输入缺格式示例');
  assert.match(page, /scopeOverrides: draft\.scopeOverrides\.filter\(\(_, i\) => i !== index\),/, '缺条目删除路径');
  // 条目清单复用 23 键目录（SCOPE_FIELD_GROUPS + normalizeFieldSelection 归一，与基线勾选同词汇表）
  assert.match(page, /覆盖放行 · \{group\.label\}/, '条目勾选组没有按目录分组渲染');
  assert.match(page, /fieldAllowlist: normalizeFieldSelection\(event\.target\.checked/, '条目勾选没有走目录归一（与基线同款）');
  // 预填：编辑/模板回显 wire 形 → 编辑器形状（脏条目丢弃不放大）
  assert.match(page, /scopeOverrides: normalizeScopeOverrides\(key\.scopeOverrides \?\? \[\]\),/, '编辑/模板预填没回填覆盖条目');
});

test('波8 任务4：覆盖条目四处接线——试算透传 / 提交载荷 / 编辑清空 / inspector 计数摘要', () => {
  // ① 试算透传（命中合成样例 productType=MYSQL 时对照即收窄后口径）
  assert.match(page, /\.\.\.scopeOverridesForSubmit\(draft\.scopeOverrides\),\s*\n\s*\}\);/s, '试算请求没带覆盖条目');
  // ② 提交载荷：有效条目才带（scopeOverridesForSubmit）
  assert.match(page, /\.\.\.scopeOverridesForSubmit\(draft\.scopeOverrides\),/, '提交没走覆盖条目归一载荷');
  // ③ 编辑保存的清空路径：后端「不带=不改、空数组=清空」——删光条目保存必须显式传空数组
  assert.match(page, /editingId && draft\.scopeOverrides\.every\(\(item\) => !item\.matchValue\.trim\(\)\)/, '编辑删光条目没有显式传空数组（口径会留在旧值）');
  // ④ inspector 事实清单：override 计数行（scopeNarrowingSummary 第三参）
  assert.match(page, /\(activeKey\.scopeOverrides \?\? \[\]\)\.length,/, '检查器摘要没带覆盖计数');
  // ⑤ api 类型面：请求体/key VO/试算响应三处都要有 scopeOverrides（漏一处就是死控件或恒空回显）
  assert.match(api, /scopeOverrides\?: Array<\{ match: Record<string, string>; fieldAllowlist\?: string\[\]; expiresAt\?: string \}>;/, 'api 请求体缺 scopeOverrides');
  assert.match(api, /scopeOverrides\?: Array<Record<string, unknown>> \| null;/, 'api key VO 缺 scopeOverrides 回显字段');
  assert.match(api, /scopeOverrideCount\?: number;/, 'scope-preview 响应缺覆盖计数');
});

test('波8 补偏：scope-preview 的 connectionBefore/After 兼容后端对象形（detailFields Map 展开成行）', () => {
  // 后端 view(row) 回的是对象（detailFields 键值 Map）而非 [{field,value}] 数组——
  // 原 asFields 只认数组，连接行对照恒空（试算面板长期只显示配置片段与裁决表）。
  assert.match(api, /detailFields/, 'asFields 没有处理对象形的 detailFields');
  assert.match(api, /Object\.entries\(details\)\.map\(\(\[field, item\]\) => \(\{ field, value: String\(item\) \}\)\)/, '对象形没有展开成 {field,value} 行');
});

test('波8 M1：02 工具详情两张三列表列宽可拖——容器变量 + 三轨模板 + 表头柄', () => {
  // CSS：两张表各配三列变量（默认 = 原 minmax 最小宽），形态同刀2 审计列
  assert.match(css, /\.mcp-table-actions \{\s*\n\s*--mcp-actions-col-1: 120px; --mcp-actions-col-2: 80px; --mcp-actions-col-3: 120px;/, '动作策略表缺列宽变量');
  assert.match(css, /\.mcp-table-params \{\s*\n\s*--mcp-params-col-1: 120px; --mcp-params-col-2: 80px; --mcp-params-col-3: 120px;/, '参数定义表缺列宽变量');
  assert.match(css, /\.mcp-table-actions \.mcp-table-row-3 \{ grid-template-columns: var\(--mcp-actions-col-1\) var\(--mcp-actions-col-2\) minmax\(var\(--mcp-actions-col-3\), 1fr\); \}/, '动作策略表列模板没吃变量（前后轨定宽）');
  assert.match(css, /\.mcp-table-params \.mcp-table-row-3 \{ grid-template-columns: var\(--mcp-params-col-1\) var\(--mcp-params-col-2\) minmax\(var\(--mcp-params-col-3\), 1fr\); \}/, '参数定义表列模板没吃变量（前后轨定宽）');
  // 2026-11-24：第二轨不得再是 auto——每行独立 grid 时 auto 按行内内容定宽，
  // 「类型」列宽逐行不同、说明列起位漂移（用户实报「类列表格式不对齐」）。
  assert.doesNotMatch(css, /minmax\(var\(--mcp-(?:actions|params)-col-2\), auto\)/, '第二轨为 auto（跨行错位根因）');
  // 表头柄的定位锚（columnheader 补 relative——同 .mcp-audit-grid 判例）
  assert.match(css, /\.mcp-table-actions \.mcp-table-row-3\.is-head > \[role='columnheader'\],\s*\n\.mcp-table-params \.mcp-table-row-3\.is-head > \[role='columnheader'\] \{ position: relative; \}/, '两张表的表头缺定位锚');
  // 页面：容器挂变量（inline style 盖过类规则，拖拽值才生效）+ 表头三格右缘柄
  assert.match(page, /'--mcp-actions-col-1': `\$\{actionsCols\.widths\[0\]\}px`/, '动作策略表容器没下发变量');
  assert.match(page, /'--mcp-params-col-1': `\$\{paramsCols\.widths\[0\]\}px`/, '参数定义表容器没下发变量');
  assert.match(page, /const tripleColHandle = \(/, '缺 M1 表头柄包装（几何应复用 .mcp-audit-col-handle）');
  assert.match(page, /className="mcp-audit-col-handle"[\s\S]{0,400}onMouseDown=\{\(event\) => cols\.startResize\(event, index\)\}/, 'M1 柄没有复用 .mcp-audit-col-handle 几何');
  // 宽度整组持久化（localStorage）+ 默认值常量在模块层（useCallback 依赖不吃重建字面量）
  assert.match(page, /const ACTIONS_COL_DEFAULT_WIDTHS = \[120, 80, 120\];/, '动作策略表默认列宽常量缺失');
  assert.match(page, /const PARAMS_COL_DEFAULT_WIDTHS = \[120, 80, 120\];/, '参数定义表默认列宽常量缺失');
  assert.match(page, /useTripleColWidths\('infra\.mcp\.actionsColWidths\.v1', ACTIONS_COL_DEFAULT_WIDTHS\)/, '动作策略表宽度没走整组持久化');
  assert.match(page, /useTripleColWidths\('infra\.mcp\.paramsColWidths\.v1', PARAMS_COL_DEFAULT_WIDTHS\)/, '参数定义表宽度没走整组持久化');
});

test('波8 M2：审计表 KEY 列 keyName 裸文本补 title 悬停全文', () => {
  // keyName 是 KEY 列首行的裸文本（后接口径徽标与可点 keyId）——长名被 ellipsis
  // 截断时悬停看全文，与同列 keyId/time 的 title 先例同款。
  assert.match(page, /\{call\.keyName\s*\n\s*\? <span title=\{call\.keyName\}>\{call\.keyName\}<\/span>\s*\n\s*: '—'\}/, 'keyName 裸文本没有挂 title');
});

test('波11 R192：action 级白名单条目（tool:action）在台账卡与检查器按「工具 · 动作」胶囊展示', () => {
  // 后端 allowedTools 支持 "infra_connections:get" 形态（API 直签；面板勾选仍是工具级，
  // 不会产出这种条目）。展示层必须认得它，否则：卡片显示裸 wire 串、检查器按整串 find
  // 定义永远 miss、title 误报「当前工具面里没有它的定义」。
  // ① 拆分单点 + 判据与后端 McpPrincipal.parseAllowedToolEntry 同款（取首个冒号）。
  assert.match(page, /const splitAllowedToolEntry = \(entry: string\): \{ tool: string; action: string \| null \} =>/, '缺展示拆分单点');
  assert.match(page, /const separator = entry\.indexOf\(':'\);/, '拆分判据必须是首个冒号（与后端同判据，别处不得再写 indexOf）');
  // ② 卡片 chip：key/title 挂 wire 原值（它是调用方要粘回 API 的值，不能只剩友好形态）。
  assert.match(page, /key\.allowedTools\.map\(\(entry\) => \{\s*\n\s*const \{ tool, action \} = splitAllowedToolEntry\(entry\);/, '卡片白名单 chip 没走拆分');
  assert.match(page, /<span className="mcp-flag" key=\{entry\} title=\{entry\}>/, '卡片 chip 的 key/title 没挂 wire 原值');
  // ③ 检查器：按拆分后的工具名 find 定义；动作段标「仅<action>」；纯工具条目形态不变。
  assert.match(page, /const \{ tool: toolName, action \} = splitAllowedToolEntry\(name\);/, '检查器没按条目拆分');
  assert.match(page, /tools\.find\(\(item\) => item\.name === toolName\)/, '检查器没按拆分后的工具名找定义（action 条目会永远 miss）');
  assert.match(page, /\{` · 仅\$\{action\}`\}/, 'action 段缺「仅<action>」胶囊');
  assert.match(page, /\{` · \$\{tool \? tool\.actionPolicy\.length : '—'\}`\}/, '纯工具条目的动作计数形态被改（既有形态不破坏）');
  // ④ 勾选交互保持工具级：勾选列表仍只出现工具名（不因展示支持 action 条目而产出新形态）
  assert.match(page, /\? \[\.\.\.draft\.allowedTools, tool\.name\]/, '勾选仍必须按工具名整只加入');
});
