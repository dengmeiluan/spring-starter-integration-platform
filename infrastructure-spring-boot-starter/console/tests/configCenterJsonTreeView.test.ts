import assert from 'node:assert/strict';
import fs from 'node:fs';
import test from 'node:test';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { stripComments } from './helpers/sourceText.ts';
import {
  JSON_TREE_NODE_LIMIT,
  collectContainerPaths,
  findJsonTreeHits,
  parseJsonTree,
} from '../src/features/config-center/jsonTreeView.ts';

/*
 * JSON 树视图（2026-11-22，对标 ES SettingsGrid 层级可折叠）的契约锁。
 *
 * <h3>两层判据</h3>
 * 1. 纯函数直测（jsonTreeView.ts）：嵌套对象/数组/标量三形态、非法 JSON 降级、
 *    节点计数、容器路径全集、命中路径带祖先链——每个边界一条生产实况形态。
 * 2. 源码接线锚点（ConfigContentDrawer）：两态切换钮、阈值禁用、非法降级回文本态
 *    +提示、复制仍是原文、折叠记忆会话态。node:test 无浏览器环境，与
 *    configCenterContentValidator.test.ts 同一裁决：读源码断言接线，不拉起 antd 组件树。
 *    一律先 stripComments（注释文化会把同样的字面量写进解释文字，不去注释就是假绿）。
 */

const here = path.dirname(fileURLToPath(import.meta.url));
const read = (rel: string) => stripComments(
  fs.readFileSync(path.resolve(here, rel), 'utf8'),
);
const drawer = read('../src/features/config-center/ConfigContentDrawer.tsx');

/* ── parse 纯函数 ───────────────────────────────────────────────────── */

test('嵌套对象：类型/深度/键名/索引链路径逐层正确', () => {
  const { ok, root } = parseJsonTree('{"a":{"b":1}}');
  assert.equal(ok, true);
  assert.ok(root);
  assert.equal(root.type, 'object');
  assert.equal(root.count, 1);
  assert.equal(root.depth, 0);
  assert.equal(root.path, '');
  const a = root.children[0];
  assert.equal(a.key, 'a');
  assert.equal(a.type, 'object');
  assert.equal(a.depth, 1);
  assert.equal(a.path, '.0');
  const b = a.children[0];
  assert.equal(b.key, 'b');
  assert.equal(b.type, 'number');
  assert.equal(b.value, '1');
  assert.equal(b.depth, 2);
  assert.equal(b.path, '.0.0');
});

test('数组：下标即键、混合标量（布尔/null/字符串去引号/小数）', () => {
  const { ok, root } = parseJsonTree('[true, null, "x", 1.5, "true"]');
  assert.equal(ok, true);
  assert.ok(root);
  assert.equal(root.type, 'array');
  assert.equal(root.count, 5);
  assert.deepEqual(root.children.map((c) => c.key), ['0', '1', '2', '3', '4']);
  const [boolVal, nullVal, strVal, numVal, strTrue] = root.children;
  assert.equal(boolVal.type, 'boolean');
  assert.equal(boolVal.value, 'true');
  assert.equal(nullVal.type, 'null');
  assert.equal(nullVal.value, 'null');
  assert.equal(strVal.type, 'string');
  assert.equal(strVal.value, 'x', '字符串值必须去引号（显示层不再看到原始引号）');
  assert.equal(numVal.type, 'number');
  assert.equal(numVal.value, '1.5');
  assert.equal(strTrue.type, 'string');
  assert.equal(strTrue.value, 'true', '字符串 "true" 的类型必须是 string（与布尔区分）');
});

test('非法 JSON：ok=false（树态据此降级回文本态）', () => {
  assert.equal(parseJsonTree('{"a":}').ok, false);
  assert.equal(parseJsonTree("{'a':1}").ok, false, '单引号不是合法 JSON');
  assert.equal(parseJsonTree('{"a":1,}').ok, false, '尾逗号不是合法 JSON');
  assert.equal(parseJsonTree('[1,2').ok, false);
  assert.equal(parseJsonTree('').ok, false, '空串按失败处理——空配置没有树可言');
});

test('深嵌套不炸：语法合法但 build 递归爆栈 → ok=false 降级（不抛 RangeError 炸抽屉）', () => {
  // 2026-11-22 终审 P1：数万层嵌套 JSON.parse 成功、build 递归先于节点数阈值爆栈——
  // 不接住就炸整抽屉。50 万层纯嵌套数组只有 500001 个节点但深度爆栈，无论爆在 parse
  // 还是 build，对外契约一致：不抛异常、ok=false（组件层回文本态）。
  const deep = '['.repeat(250_000) + ']'.repeat(250_000);
  let result: ReturnType<typeof parseJsonTree> | null = null;
  assert.doesNotThrow(() => { result = parseJsonTree(deep); }, '深嵌套必须降级，不得抛出');
  assert.equal(result!.ok, false);
  assert.equal(result!.nodeCount, 0);
  // 合理深度不受牵连（500 层正常建树——降级不能过度）
  assert.equal(parseJsonTree(`${'['.repeat(500)}1${']'.repeat(500)}`).ok, true);
});

test('节点计数：nodeCount 与 subtreeSize 嵌套累计一致', () => {
  const { ok, root, nodeCount } = parseJsonTree('{"a":[1,{"b":2}],"c":3}');
  assert.equal(ok, true);
  // root(1) + a(1) + a[0] 标量(1) + a[1] 对象(1) + b(1) + c(1) = 6
  assert.equal(nodeCount, 6);
  assert.equal(root?.subtreeSize, 6, '根的 subtreeSize 即全树节点数（阈值判定口径）');
  const a = root?.children[0];
  assert.equal(a?.subtreeSize, 4, 'a 子树 = a + 1 + 内层对象 + b');
  assert.equal(a?.children[1].subtreeSize, 2, '内层对象子树 = 对象 + b');
});

test('collectContainerPaths：容器路径全集（标量不含），DFS 序', () => {
  const { root } = parseJsonTree('{"a":{"b":[1]}}');
  assert.ok(root);
  assert.deepEqual(collectContainerPaths(root), ['', '.0', '.0.0']);
});

test('findJsonTreeHits：键/值命中、大小写不敏感、祖先链完整、空词不命中', () => {
  const { root } = parseJsonTree('{"timeout":30,"nested":{"TimeoutMs":5},"url":"jdbc:x"}');
  assert.ok(root);
  const keyHits = findJsonTreeHits(root, 'timeout');
  assert.deepEqual(keyHits.map((h) => h.path), ['.0', '.1.0'], '键名命中（含大小写变体）');
  assert.deepEqual(keyHits[1].ancestors, ['', '.1'], '祖先链从根起、不含自身（展开命中路径用）');
  const valueHits = findJsonTreeHits(root, 'jdbc');
  assert.deepEqual(valueHits.map((h) => h.path), ['.2'], '标量值命中');
  assert.deepEqual(findJsonTreeHits(root, 'zzz'), []);
  assert.deepEqual(findJsonTreeHits(root, ''), [], '空检索词不命中（与 needle.trim() 口径一致）');
});

test('findJsonTreeHits：根伪键 (root) 不参与键命中', () => {
  const { root } = parseJsonTree('{"a":1}');
  assert.ok(root);
  assert.deepEqual(findJsonTreeHits(root, 'root'), [], '根的 (root) 是展示伪键，检索命中会高亮整个根行——必须排除');
});

test('阈值常量：5000（超限禁树态，与 4000 行窗口化上限同一防闸语言）', () => {
  assert.equal(JSON_TREE_NODE_LIMIT, 5000);
});

/* ── 源码契约（ConfigContentDrawer 接线）───────────────────────────── */

test('契约：树/文本两态切换钮只在 format=json 渲染，会话态默认文本', () => {
  assert.match(drawer, /data-testid="cc-json-view-toggle"/, '树视图切换钮缺锚');
  assert.match(drawer, /isJsonFormat \? \(/, '切换钮必须只在 format=json 渲染');
  assert.match(
    drawer,
    /const \[viewMode, setViewMode\] = useState<'text' \| 'tree'>\('text'\)/,
    '视图模式必须会话态默认文本（树/文本是同一份数据的两种呈现，不是工作偏好）',
  );
  assert.match(drawer, /aria-pressed=\{viewMode === 'tree'\}/, '切换钮缺 aria-pressed');
});

test('契约：节点超阈值禁树态 + title 说明；非法 JSON 禁用并指路校验', () => {
  assert.match(drawer, /JSON_TREE_NODE_LIMIT/, '阈值常量必须被抽屉真实引用');
  assert.match(drawer, /treeNodeOverLimit/, '超限判定缺失');
  assert.match(drawer, /防一次铺开卡死滚动/, '超限 title 必须把停用原因说清');
  assert.match(drawer, /原文不是合法 JSON，树视图不可用/, '非法 JSON 的 title 必须指路「校验」看语法错误行');
});

test('契约：非法 JSON 在树态下强制降级回文本态 + 明示提示', () => {
  assert.match(
    drawer,
    /setViewMode\('text'\);\s*\n\s*setTreeFallbackNotice\(true\)/,
    '降级 effect 必须先回文本态再留提示——没有这条，树态渲染位拿到 ok=false 会静默空白',
  );
  assert.match(drawer, /已切回文本视图/, '降级提示文案缺失');
});

test('契约：值三态色与文本态同源令牌；复制仍是 displayed.content 原文', () => {
  assert.match(drawer, /'var\(--infra-code-type\)'/, '布尔色必须走 var(--infra-code-type)');
  assert.match(drawer, /'var\(--infra-code-string\)'/, '数字色必须走 var(--infra-code-string)');
  // 2026-12-02 复制回执单源：通道从 copyWithManualFallback 升到 copyWithToast，
  // 复制的仍是 displayed.content 原文（树态复制=原始文本，不因视图变化）。
  assert.match(
    drawer,
    /copyWithToast\(displayed\.content, displayed\.dataId\)/,
    '复制全文必须仍是 displayed.content 原文——树态复制=原始文本，不因视图变化',
  );
});

test('契约：折叠记忆会话态 + 全部展开/收起钮', () => {
  assert.match(drawer, /全部展开/, '缺「全部展开」钮');
  assert.match(drawer, /全部收起/, '缺「全部收起」钮');
  assert.match(
    drawer,
    /const \[collapsedPaths, setCollapsedPaths\] = useState<Set<string> \| null>\(null\)/,
    '折叠记忆必须会话态（null=默认档；不落盘）',
  );
});

test('契约：树态重置 effect 依赖含 activeHistory?.nid（切历史版重置折叠记忆，不串台）', () => {
  // 2026-11-22 终审 P2：同一条配置内切历史版，坐标四段不变而 displayed 内容已换——
  // 折叠记忆（索引链 path 指向旧内容的节点）与树态降级提示不重置就是旧版树态串到新版。
  assert.match(
    drawer,
    /\}, \[open, content\?\.namespaceId, content\?\.group, content\?\.dataId, activeHistory\?\.nid\]\);/,
    '树态重置 effect 必须依赖 activeHistory?.nid（切历史版 = 新内容，视图/折叠/命中/降级提示全回初始态）',
  );
  // 上面那个「历史态重置」effect 的依赖行保持四段坐标不动（configCenterListeners 契约⑥
  // 的 400 字符窗口断言锁的就是它——两个 effect 因此必须拆开，不许混入）
  assert.match(
    drawer,
    /\}, \[open, content\?\.namespaceId, content\?\.group, content\?\.dataId\]\);/,
    '历史态重置 effect 依赖行不应被本次改动牵连',
  );
});
