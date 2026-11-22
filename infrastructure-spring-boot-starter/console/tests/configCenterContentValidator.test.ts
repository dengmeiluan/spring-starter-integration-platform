import assert from 'node:assert/strict';
import fs from 'node:fs';
import test from 'node:test';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { stripComments } from './helpers/sourceText.ts';
import { validateConfigContent } from '../src/features/config-center/contentValidator.ts';
import { PREF_KEYS } from '../src/features/prefsKeys.ts';

/*
 * 配置原文校验器（2026-11-21 W-CFG，标杆法则 ConfigValidator 移植）的契约锁。
 *
 * <h3>两层判据</h3>
 * 1. 纯函数直测（validateConfigContent）：三格式每条规则对一条生产事故形态——
 *    重复键静默覆盖、yaml tab 缩进、JSON 尾逗号；边界锁空文件/纯注释/超长行/CRLF。
 * 2. 源码接线锚点（ConfigContentDrawer）：开关持久化、行号槽标色、问题面板全量
 *    列出与点击跳转、顶部徽标 tone 判定——node:test 无浏览器环境，与
 *    configCenterContentSearch.test.ts 同一裁决：读源码断言接线，不拉起 antd 组件树。
 *    一律先 stripComments（注释文化会把同样的字面量写进解释文字，不去注释就是假绿）。
 *
 * <h3>为什么锁「只读不阻断」</h3>
 * 抽屉是查看器不是编辑器——校验是「这份配置有什么坑」的体检，不是保存门禁。
 * 面板不得出现任何阻断动作（确认弹窗/禁用其它按钮），这条口径写进断言。
 */

const here = path.dirname(fileURLToPath(import.meta.url));
const read = (rel: string) => stripComments(
  fs.readFileSync(path.resolve(here, rel), 'utf8'),
).replace(/\r\n/g, '\n');
const drawer = read('../src/features/config-center/ConfigContentDrawer.tsx');

/* ── properties ─────────────────────────────────────────────────────── */

test('properties：重复键报 warn，报在第二次出现处并指明首次行号', () => {
  const issues = validateConfigContent('a=1\nb=2\na=3', 'properties');
  assert.equal(issues.length, 1, '只有重复键一个问题');
  assert.equal(issues[0].level, 'warn');
  assert.equal(issues[0].line, 3, '报在第二次出现（后出现的覆盖先出现的）');
  assert.match(issues[0].message, /第 1 行重复/, '必须指明首次定义行号——读者要对比两处值');
  assert.ok(issues[0].hint, '重复键必须带可执行修法（确认覆盖还是改名）');
});

test('properties：非键值行报 error（缺 = 分隔符），注释与续行不误报', () => {
  const issues = validateConfigContent('# 注释行\njust a line\nkey=1', 'properties');
  assert.equal(issues.length, 1);
  assert.equal(issues[0].level, 'error');
  assert.equal(issues[0].line, 2);
  assert.match(issues[0].message, /没有 = 分隔符/);
  // 续行符：上一行以单个 \ 结尾时本行是值的延续，不按「缺 =」报
  assert.deepEqual(validateConfigContent('a=long \\\ncontinued', 'properties'), [], '续行被误报为缺 = 分隔符');
});

test('properties：行尾空白 info / 非 ASCII 键 warn / 值含冒号 info，三档齐全', () => {
  const issues = validateConfigContent('a=1 \n中文键=值\nurl=jdbc:mysql://h:3306/db', 'properties');
  assert.equal(issues.filter((i) => i.level === 'info' && i.line === 1).length, 1, '第1行行尾空白 info');
  assert.equal(issues.filter((i) => i.level === 'warn' && i.line === 2).length, 1, '第2行非 ASCII 键 warn');
  assert.equal(issues.filter((i) => i.level === 'info' && i.line === 3).length, 1, '第3行值含冒号 info（合法但不声不响）');
  // 值里冒号是 info 不是 error：properties 里它本来就合法，报错就是狼来了
  assert.equal(issues.filter((i) => i.level === 'error').length, 0, '值含冒号不得报 error');
});

/* ── yaml ───────────────────────────────────────────────────────────── */

test('yaml：tab 缩进 error（纯 tab 与 tab/空格混用分别给修法）', () => {
  const tab = validateConfigContent('a: 1\n\tb: 2', 'yaml');
  assert.equal(tab.length, 1);
  assert.equal(tab[0].level, 'error');
  assert.match(tab[0].message, /tab/, '消息必须点名 tab（yaml 禁 tab 缩进）');
  const mixed = validateConfigContent('a: 1\n \tb: 2', 'yaml');
  assert.equal(mixed.length, 1);
  assert.equal(mixed[0].level, 'error');
  assert.match(mixed[0].message, /混用/, '混用场景要单独说清（不同解析器量出的层级不一样）');
});

test('yaml：同级重复键 warn，不同层级同名键不误报', () => {
  const dup = validateConfigContent('root:\n  a: 1\n  a: 2', 'yaml');
  assert.equal(dup.length, 1);
  assert.equal(dup[0].level, 'warn');
  assert.equal(dup[0].line, 3);
  assert.match(dup[0].message, /同级键 a 与第 2 行重复/);
  // 子层级同 key 是合法嵌套，报了就是误报
  assert.deepEqual(validateConfigContent('a: 1\nb:\n  a: 2', 'yaml'), [], '不同层级同名键被误报重复');
});

test('yaml：兄弟子树同名键不误报（redis/mysql 各有 host），真同级重复仍报（2026-11-21 W-FIX-B）', () => {
  // 原缺陷：dedupeKey 只看「缩进长度|键名」，不跟踪父级——两个子树的 host 同缩进
  // 就撞指纹。这是配置文件的常态形态（每个数据源下都有 host），误报会让人关掉体检。
  assert.deepEqual(
    validateConfigContent('redis:\n  host: a\nmysql:\n  host: b', 'yaml'),
    [],
    '兄弟子树下的同名键 host 被误报重复',
  );
  // 回到同一父级下连续写两遍 host 才是真重复（多数加载器报错/静默覆盖）
  const dup = validateConfigContent('a:\n  host: x\n  host: y', 'yaml');
  assert.equal(dup.length, 1);
  assert.equal(dup[0].level, 'warn');
  assert.equal(dup[0].line, 3);
  assert.match(dup[0].message, /同级键 host 与第 2 行重复/);
  // 嵌套数组项（- item）下的键按同缩进层级处理：不同数组项里的同名键不是重复
  //（- 条目行本身是 plain，但它的 indent 回浅要弹掉上一条目挂的键层）
  assert.deepEqual(
    validateConfigContent('list:\n  - name: a\n    host: x\n  - name: b\n    host: y', 'yaml'),
    [],
    '不同数组项下的同名键 host 被误报重复',
  );
  // 兄弟子树走完再回顶级：顶级已见记录不被弹掉，顶级真重复仍要报
  const topDup = validateConfigContent('a:\n  host: x\nb:\n  host: y\na: 1', 'yaml');
  assert.equal(topDup.filter((i) => i.level === 'warn').length, 1, '顶级重复键 a 没有报（同级重置误伤了自己）');
  assert.equal(topDup[0].line, 5);
});

test('yaml：合法文件零误报——url 冒号/列表项/注释都不碰', () => {
  const clean = 'a: 1\n# 注释\nb:\n  - x\n  - y\nurl: jdbc:mysql://host:3306/db';
  assert.deepEqual(validateConfigContent(clean, 'yaml'), [], '合法 yaml 被误报（误报会让人把体检当噪音关掉）');
  // yml 与 yaml 同等归一
  assert.deepEqual(validateConfigContent('a: 1', 'yml'), [], 'yml 后缀没归一成 yaml');
});

/* ── json ───────────────────────────────────────────────────────────── */

test('json：解析失败报 error，带行号与原始原因消息', () => {
  const issues = validateConfigContent('{\n  "a": 1,\n}', 'json');
  const errors = issues.filter((i) => i.level === 'error');
  assert.equal(errors.length, 1);
  assert.equal(errors[0].line, 3, 'Node 24 的报错带 (line 3 column 1)，行号必须抠出来而不是落回第 1 行');
  assert.match(errors[0].message, /JSON 解析失败/, '必须带中文定性前缀——原始英文消息读者不一定认识');
  assert.match(errors[0].message, /Expected|Unexpected|position/i, '原始原因消息必须保留（别翻译丢信息）');
});

test('json：尾逗号报 info——行内与跨行两种形态都要抓', () => {
  const inline = validateConfigContent('{"a":1,}', 'json').filter((i) => i.level === 'info');
  assert.equal(inline.length, 1, '行内尾逗号（,}）必须提示');
  assert.match(inline[0].message, /尾逗号/);
  // 跨行：逗号在行尾、} 在下一行
  const cross = validateConfigContent('{\n  "a": 1,\n  "b": 2\n}', 'json').filter((i) => i.level === 'info');
  assert.deepEqual(cross, [], '合法 JSON（逗号后有下一项）不得提示尾逗号');
  const real = validateConfigContent('{\n  "a": 1,\n}', 'json').filter((i) => i.level === 'info');
  assert.equal(real.length, 1);
  assert.equal(real[0].line, 2, '跨行尾逗号报在逗号所在行（读者删的是这一行末尾）');
});

test('json：字符串值里的 ,} 不是尾逗号（去字符串后再判）', () => {
  assert.deepEqual(
    validateConfigContent('{"a":"x,}","b":"y,]"}', 'json'),
    [],
    '字符串内容被当尾逗号误报——宁可少报不可错报',
  );
});

/* ── 边界 ───────────────────────────────────────────────────────────── */

test('边界：空文件 / 纯注释 / text 格式一律空结论（没有语法就没有体检项）', () => {
  for (const format of ['properties', 'yaml', 'json']) {
    assert.deepEqual(validateConfigContent('', format), [], `空文件(${format})必须空结论`);
  }
  assert.deepEqual(validateConfigContent('# 只有注释\n!也是注释', 'properties'), [], '纯注释文件必须空结论');
  assert.deepEqual(validateConfigContent('anything=here', 'text'), [], 'text 格式不硬猜语法');
  assert.deepEqual(validateConfigContent('a=1', ''), [], '空 format 不硬猜');
});

test('边界：超长行（20k 字符）不炸不误报', () => {
  const longValue = 'x'.repeat(20000);
  assert.deepEqual(validateConfigContent(`a=${longValue}`, 'properties'), [], '超长合法值被误报');
  const longIssues = validateConfigContent(`${longValue}`, 'properties');
  assert.equal(longIssues.length, 1, '超长 plain 行照报缺 =（长度不影响判据）');
  assert.equal(longIssues[0].line, 1);
});

test('边界：CRLF 行尾的 \\r 不算「行尾空白」（判据不受换行风格干扰）', () => {
  assert.deepEqual(validateConfigContent('a=1\r\nb=2\r\n', 'properties'), [], 'CRLF 的 \\r 被当成行尾空白误报');
  // 行尾真实空格在 CRLF 下照样要抓：先剥 \r 再判
  const issues = validateConfigContent('a=1 \r\n', 'properties');
  assert.equal(issues.length, 1, '\\r 前的真实尾随空格不能被 \r 掩护掉');
});

/* ── 抽屉接线：开关持久化 ────────────────────────────────────────────── */

test('接线：校验开关状态入 localStorage，键已登记 prefsKeys 注册表', () => {
  assert.ok(
    PREF_KEYS.some((entry) => entry.key === 'infra.config.contentValidate.v1'),
    'prefsKeys.ts 未登记 infra.config.contentValidate.v1——prefsAllowlist 守卫会全仓红',
  );
  assert.match(drawer, /useState\(readValidatePref\)/, '开关初值必须惰性读偏好（不是每次渲染读存储）');
  assert.match(drawer, /persistValidatePref\(!current\)/, '切换时必须写回偏好（下次开抽屉保持）');
});

/* ── 抽屉接线：行号槽标色 + 点击跳转 ────────────────────────────────── */

test('接线：行号槽三档标色——error 红底 / warn 黄底 / info 青点，令牌走 --qh-*', () => {
  for (const anchor of ['var(--qh-error-bg)', 'var(--qh-warning-bg)', 'var(--qh-info)']) {
    assert.ok(drawer.includes(anchor), `行号槽标色缺令牌 ${anchor}（裸色值违反 §10.28 令牌纪律）`);
  }
  assert.match(drawer, /data-cc-line=\{lineNumber\}/, '行号槽必须挂 data-cc-line（问题面板跳转的定位锚）');
});

test('接线：问题面板行号可点跳转——全量路径查行号槽，窗口化路径复用 scrollRequest', () => {
  assert.match(drawer, /onClick=\{\(\) => jumpToIssueLine\(issue\.line\)\}/, '面板行号必须可点（跳转到该行）');
  assert.match(drawer, /querySelector\(`\[data-cc-line="\$\{target\}"\]`\)/, '全量路径必须能直达行号槽定位');
  // 窗口化路径（>4000 行）：目标行可能在渲染窗口外，scrollIntoView 够不着
  const jumpAt = drawer.indexOf('const jumpToIssueLine = ');
  assert.ok(jumpAt > 0, '找不到 jumpToIssueLine');
  const jumpBody = drawer.slice(jumpAt, jumpAt + 900);
  assert.match(jumpBody, /setScrollRequest\(\{ line: target, seq: \(scrollRequest\?\.seq [?][?] 0\) \+ 1 \}\)/, '窗口化路径必须发 scrollRequest（复用检索跳转机制）');
  // 检索过滤态会把目标行从 DOM 滤掉——先清词再跳
  assert.match(jumpBody, /setNeedle\(''\)/, '检索过滤态跳转前必须清词（否则目标行不在 DOM 里）');
});

/* ── 抽屉接线：徽标 + 问题面板纪律 ──────────────────────────────────── */

test('接线：顶部徽标「N 错误 · M 警告」，tone 三档（有错红/无错有警黄/全清灰）', () => {
  assert.match(
    drawer,
    /tone=\{issueCounts\.errors > 0 \? 'error' : issueCounts\.warns > 0 \? 'warning' : 'neutral'\}/,
    '徽标 tone 判定缺失（error 优先于 warn，全清灰）',
  );
  assert.match(drawer, /\{issueCounts\.errors\} 错误 · \{issueCounts\.warns\} 警告/, '徽标文案必须是「N 错误 · M 警告」');
});

test('接线：问题面板全量列出（虚拟化窗口外的问题不截断）+ 只读不阻断', () => {
  assert.match(drawer, /issues\.map\(\(issue, index\)/, '面板必须全量 map issues——不随虚拟化窗口截断');
  // 2026-11-22 展开出口批：固定 220 升级为收起 220 / 展开 70vh 双档（issuesExpanded），
  // 「面板自身内滚（不是砍列表）」的语义由 overflowY: 'auto' 常驻承担
  assert.match(drawer, /maxHeight: issuesExpanded \? ISSUES_MAX_EXPANDED : ISSUES_MAX_COLLAPSED, overflowY: 'auto'/, '面板自身内滚（不是砍列表）；展开档切换不丢内滚');
  assert.match(drawer, /ISSUES_MAX_COLLAPSED = 220;/, '收起档必须保持 220（既有密度不变）');
  // 只读不阻断：体检是「有什么坑」的告知，不是保存门禁——不得出现阻断动作
  assert.ok(!drawer.includes('Popconfirm'), '体检态不得加确认弹窗（阻断）');
  assert.match(drawer, /体检结论只读不阻断/, '面板必须自述「只读不阻断」口径（读者预期管理）');
});

test('接线：hint 必须渲染（可执行修法不能只存在不展示）', () => {
  assert.match(drawer, /\{issue\.hint \? \(/, 'hint 字段渲染分支缺失——修法写了却不给人看等于没写');
  assert.match(drawer, /\{issue\.message\}/, 'message 必须渲染');
});

test('顺手刀：命名空间 SemanticTag 补 title（名字看不全的残留）', () => {
  assert.match(
    drawer,
    /<SemanticTag tone="neutral" title=\{displayed\.namespaceId\}>命名空间 · \{displayed\.namespaceId\}<\/SemanticTag>/,
    '命名空间徽标缺 title 悬停全文（超长 namespaceId 被截断后无处看全名）',
  );
});
