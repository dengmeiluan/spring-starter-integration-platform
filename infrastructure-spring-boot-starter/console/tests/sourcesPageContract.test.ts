import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

/**
 * 接入与规则页的机械守卫（2026-11-13 坐标台）。
 *
 * 这一页是「多源 SPI」在产品里的唯一可见面：来源目录、每个来源的匹配规则、
 * 可直接复制的契约骨架、以及新增来源的四步。所以它钉的不是样式，而是**事实源纪律**：
 * 数据只来自公开端点、写操作不存在、单源部署要降级而不是报错。
 */

const page = readFileSync(new URL('../src/pages/SourcesPage.tsx', import.meta.url), 'utf8').replace(/\r\n/g, '\n');
const app = readFileSync(new URL('../src/ConsoleApp.tsx', import.meta.url), 'utf8').replace(/\r\n/g, '\n');
const css = readFileSync(new URL('../src/styles/sources.css', import.meta.url), 'utf8').replace(/\r\n/g, '\n');
const api = readFileSync(new URL('../src/api/infrastructure.ts', import.meta.url), 'utf8').replace(/\r\n/g, '\n');

test('数据只来自公开的来源声明端点，页面不写任何来源配置', () => {
  assert.match(page, /getLocatorSources\(\)/);
  assert.match(api, /'\/infrastructure\/resource-locator\/sources'/, '端点路径漂移了——它是公开契约');
  // 只读面：页面里不得出现任何写请求（POST/PUT/DELETE）
  assert.doesNotMatch(page, /request\.(post|put|delete|patch)/);
  assert.doesNotMatch(page, /createPlatformLink|refreshAll|saveSource/);
});

test('单源部署按约定降级：404/405 不当作加载失败', () => {
  assert.match(page, /httpStatus/);
  assert.match(page, /missingEndpoint = status === 404 \|\| status === 405/);
  assert.match(page, /setLoadFailed\(!missingEndpoint\)/);
  // 降级态有明确说明与下一步，而不是红条
  assert.match(page, /当前部署未声明多源目录/);
  assert.match(page, /InfrastructureSourceProvider/);
});

test('来源目录渲染优先级/匹配字段/关键字模式/命中项/规则数五列', () => {
  for (const anchor of ['sources-row-priority', 'sources-row-fields', 'sources-row-mode', 'sources-row-ident']) {
    assert.ok(page.includes(anchor), `目录行缺少 ${anchor}`);
  }
  assert.match(page, /P\{item\.priority\}/, '优先级以 P{n} 呈现');
  assert.match(page, /KEYWORD_MODE_LABEL\[item\.keywordMode\]/, '关键字模式走标签映射');
  assert.match(page, /item\.itemCount\.toLocaleString\(\)/);
  assert.match(page, /item\.rules\.length\.toLocaleString\(\)/);
  // 排序契约：优先级小的先命中（与合并规则同一事实）
  assert.match(page, /a\.priority - b\.priority/);
});

test('契约骨架可复制，规则以 KV 展开（约定是可读原文，不是形容词）', () => {
  // 复制一律走 copyWithManualFallback（剪贴板被拒时落手动复制抽屉），与另三页同一条纪律
  assert.match(page, /copyWithManualFallback\(value, label\)/);
  assert.match(page, /void copy\(selected\.contract/);
  assert.match(page, /<pre className="sources-contract-code">\{selected\.contract\}<\/pre>/);
  assert.match(page, /sources-rule-field/);
  assert.match(page, /sources-rule-op/);
  assert.match(page, /sources-rule-value/);
  assert.match(page, /复制契约/);
});

test('读数带与接入步骤：四步是真实序列，SPI 三接口在界面里点名', () => {
  assert.match(page, /infra-readout-band/);
  assert.match(page, /已登记来源/);
  assert.match(page, /命中规则/);
  assert.match(page, /优先级跨度/);
  for (const step of ['实现 Provider', '实现 Scanner', '声明规则', '登记来源']) {
    assert.ok(page.includes(step), `接入步骤缺少「${step}」`);
  }
  for (const spi of ['InfrastructureSourceProvider', 'InfrastructureResourceScanner', 'ResourceDetailPanelProvider']) {
    assert.ok(page.includes(spi), `SPI 接口清单缺少 ${spi}`);
  }
});

test('来源行带扫描状态点：颜色只表达「要不要人管」，状态词在 title 里', () => {
  // 后端 /sources 默认实现会下发 scanStatus / lastSuccessAt（见 docs/SPI-CONTRACT.md）
  assert.match(api, /scanStatus\?: string \| null/, 'API 类型未声明 scanStatus');
  assert.match(api, /lastSuccessAt\?: string \| null/, 'API 类型未声明 lastSuccessAt');
  assert.match(page, /function scanTone\(status\?: string \| null\)/);
  assert.match(page, /status === 'SUCCESS'\) return 'ok'/);
  assert.match(page, /status === 'PARTIAL'\) return 'warn'/);
  assert.match(page, /status === 'FAILED'\) return 'error'/);
  assert.match(page, /sources-row-dot is-\$\{scanTone\(item\.scanStatus\)\}/);
  assert.match(css, /\.sources-row-dot\.is-ok \{/);
  assert.match(css, /\.sources-row-dot\.is-warn \{/);
  assert.match(css, /\.sources-row-dot\.is-error \{/);
});

test('权限四态各有落点：未登录 / 加载中 / 加载失败 / 明确无权限', () => {
  // 2026-11-13（失败态评审）：此前只有「无权限」一条路径——首屏瞬间与网络故障
  // 都会被说成授权问题；无 token 时还会永远转骨架。
  assert.match(page, /const token = useAuthStore\(\(state\) => state\.token\)/);
  assert.match(page, /if \(!token\) \{[\s\S]{0,200}?未建立控制台会话/);
  assert.match(page, /if \(!permissionsLoaded && !sessionExpired\) \{[\s\S]{0,200}?infra-state-loading/);
  assert.match(page, /permissionsFailed \|\| sessionExpired \?/);
  assert.match(page, /会话或权限状态不可用/);
  assert.match(page, /无来源目录查看权限/);
});

test('权限门禁复用资源目录 view 权限串', () => {
  assert.match(page, /'infra:resource-locator:view'/);
  assert.match(page, /无来源目录查看权限/);
});

test('壳层登记了接入与规则路由与左轨导航项', () => {
  assert.match(app, /'#\/sources'/);
  assert.match(app, /接入与规则/);
  assert.match(app, /SourcesPage/);
  // 导入序：sources.css 必须排在 polish.css 之前（共享层最后覆盖）
  const importOrder = app.split('\n').filter((line) => /^import\s+'\.\/styles\//.test(line));
  const sourcesAt = importOrder.findIndex((line) => line.includes('sources.css'));
  const polishAt = importOrder.findIndex((line) => line.includes('polish.css'));
  assert.ok(sourcesAt >= 0 && polishAt >= 0 && sourcesAt < polishAt, 'sources.css 未接进固定级联序');
});

test('样式：目录行/选中左缘/契约块/窄视口降级都在', () => {
  assert.match(css, /\.sources-row \{/);
  assert.match(css, /\.sources-row\.is-active \{[\s\S]{0,120}?inset 2px 0 0 var\(--qh-primary\)/, '选中态缺少左缘信号条');
  assert.match(css, /\.sources-row:focus-visible \{/, '行不可键盘聚焦');
  assert.match(css, /\.sources-contract-code \{/);
  assert.match(css, /@media \(max-width: 760px\) \{[\s\S]{0,200}?\.sources-row \{[\s\S]{0,80}?display: flex/, '窄视口未改两行制');
  // 样式零硬编码色
  assert.doesNotMatch(css, /#[0-9a-fA-F]{6}/, 'sources.css 出现硬编码色，请走语义令牌');
});

// ══ 匹配规则编辑面（2026-11-13）════════════════════════════════════════════
// 规则是本页唯一需要人反复调的东西，所以它是唯一可编辑区块。下面几条守的是「可编辑」
// 之所以成立的前提：口径只有一处、错在本地就挡住、生成的 yml 与后端同形。

test('命中字段白名单只有一处定义：页面不得再抄一份', () => {
  // 上一版页面里复制了 SEARCHABLE_FIELDS，与 api 层同时过期——字段口径复制一次就多一个漂移源
  assert.match(api, /export const SEARCHABLE_KEYWORD_FIELDS = \[/);
  assert.match(api, /export const KNOWN_KEYWORD_FIELDS = \[/);
  assert.match(page, /const SEARCHABLE_FIELDS = SEARCHABLE_KEYWORD_FIELDS;/);
  assert.match(page, /const KNOWN_FIELDS = KNOWN_KEYWORD_FIELDS;/);
  // 页面里不得再出现一个裸的字面量数组当白名单
  assert.doesNotMatch(page, /const SEARCHABLE_FIELDS = \['resourceName'/,
    '页面又在本地抄了一份检索字段白名单');
});

test('后端白名单在契约层下发：注释型常量不参与装配，只用于报错清单', () => {
  // 认识的字段 ⊇ 可检索字段，且 width 方向不能反（否则报错会把可检索字段说成不认识）
  const known = api.slice(api.indexOf('export const KNOWN_KEYWORD_FIELDS'));
  assert.match(known, /\.\.\.SEARCHABLE_KEYWORD_FIELDS/, 'KNOWN 必须包含 SEARCHABLE');
});

test('规则编辑：字段/模式/参与检索三组控件，且都有 aria-pressed 与 focus 环', () => {
  assert.match(page, /role="group" aria-label="命中字段"/);
  assert.match(page, /role="group" aria-label="关键字模式"/);
  assert.match(page, /aria-pressed=\{picked\}/);
  assert.match(page, /aria-pressed=\{\(draft as RuleDraft\)\.mode === mode\}/);
  assert.match(css, /\.sources-rule-chip:focus-visible \{[\s\S]{0,80}?box-shadow/, '芯片无键盘焦点环');
  // 「认识但不可检索」的字段必须有视觉区分（虚线）与被拒后果的说明
  assert.match(page, /is-inert/);
  assert.match(css, /\.sources-rule-chip\.is-inert \{[\s\S]{0,60}?border-style: dashed/);
});

test('规则校验在本地就挡住：未知字段与不可检索字段分别给不同修法', () => {
  assert.match(page, /function validateDraft/);
  assert.match(page, /不认识的字段 \$\{unknown\.join[\s\S]{0,60}?可能是名字拼错，也可能是 yml 里的旧配置/,
    '未知字段必须说清两种可能，否则会被当成页面的锅');
  assert.match(page, /不在检索投影口径内（BM25 只检索 search_text）/, '不可检索字段必须给引擎级理由');
  assert.match(page, /至少选一个命中字段/, '空选要被当成「关掉命中」而不是合法配置');
  // 有错就禁止复制：给出能跑的 yml 才算「可配」
  assert.match(page, /disabled=\{!!draftError\}/);
  assert.match(page, /role="alert"/);
});

test('生成的 yml 与后端同形：完整前缀 + fields/keyword-mode/enabled', () => {
  assert.match(page, /function draftToYaml/);
  for (const anchor of [
    "'infrastructure:'",
    "'  resource-catalog:'",
    "'    source-match-rules:'",
    'fields: [',
    'keyword-mode: ',
    'enabled: ',
  ]) {
    assert.ok(page.includes(anchor), `draftToYaml 缺少 ${anchor}——粘贴出去会是一份跑不了的 yml`);
  }
});

test('规则来源标注：未声明必须说「内置默认」，不得冒充已配置', () => {
  assert.match(page, /selected\.ruleDeclared \? '已声明' : '内置默认'/);
  assert.match(page, /selected\.matchEnabled === false/);
  // 切来源要丢草稿，否则两个来源的规则互相污染
  assert.match(page, /const selectSource = \(sourceId: string\) => \{[\s\S]{0,160}?setDraft\(null\)/);
});

test('≤1180 读序修正：目录与侧栏相邻，四步指引排在最后', () => {
  // 此前 .sources-main（目录+指引）与侧栏是 grid 两格，收成一列后侧栏被推到 ~1500px
  assert.match(css, /@media \(max-width: 1180px\) \{[\s\S]{0,200}?\.sources-main \{[\s\S]{0,40}?display: contents/);
  assert.match(css, /\.sources-directory \{[\s\S]{0,40}?order: 1/);
  assert.match(css, /\.sources-contract \{[\s\S]{0,80}?order: 2/);
  assert.match(css, /\.sources-guide \{[\s\S]{0,40}?order: 3/);
});

test('接入四步：已有来源时折叠（背景知识不占屏），单源降级态展开', () => {
  // 四步是「接新来源才用得上」的背景知识；此前它常驻页面下半屏，把规则挤到首屏之外
  assert.match(page, /<details className="sources-guide-fold"/);
  assert.match(page, /ordered\.length \? \([\s\S]{0,160}?<details/, '有来源时必须走折叠分支');
  // 没有来源时（单源降级）它就是整页内容，不能折叠
  assert.match(page, /\) : \(\s*<>[\s\S]{0,120}?新增一个来源，四步/, '降级态四步必须展开');
  // 折叠用原生 details：键盘可达、无 JS 状态
  assert.match(css, /\.sources-guide-fold > summary\.sources-guide-title:focus-visible/);
});

test('两列底部对齐：左列必须 stretch，否则 margin-top:auto 无处可推', () => {
  // 实测：grid item 默认 align-self:start → 列高=内容高 → auto 被解析成 0px（踩过两次）。
  // 断言按「规则块」而不是跨注释的贪婪匹配：块内含注释时 `[\s\S]{n}` 的窗口很容易不够。
  const mainBlock = /\.sources-main \{([^}]*)\}/.exec(css);
  assert.ok(mainBlock, 'sources.css 缺少 .sources-main 规则');
  assert.match(mainBlock[1], /align-self: stretch/, '.sources-main 必须 align-self: stretch，否则列高=内容高');
  assert.match(mainBlock[1], /flex-direction: column/);
  const guidePush = /\.sources-main > \.sources-guide \{([^}]*)\}/.exec(css);
  assert.ok(guidePush, '缺少「折叠头下沉」规则');
  assert.match(guidePush[1], /margin-top: auto/);
  // 间距意图只留一处：**独立的** `.sources-guide { ... }` 块里不得再写 margin-top
  // （会覆盖上面的 auto）。注意不能用 /\.sources-guide \{([^}]*)\}/ 直接抓第一处——
  // 那会命中 `.sources-main > .sources-guide {`（它本来就该有 auto）。
  const standalone = /(^|\n)\.sources-guide \{([^}]*)\}/.exec(css);
  assert.ok(standalone, 'sources.css 缺少独立的 .sources-guide 规则块');
  assert.doesNotMatch(standalone[2], /margin-top/,
    '.sources-guide 又写了 margin-top，会覆盖 auto 的列底对齐');
});
