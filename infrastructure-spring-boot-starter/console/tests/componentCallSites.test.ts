import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';
import ts from 'typescript';

/**
 * 2026-11-13：工具栏调用点改成 `<ToolbarFilters {...toolbarProps} />` —— 属性名不再出现在 JSX 上，
 * 而是由 `useConnectionToolbarProps` 组装。所以守卫要比对的是「装配处传的字段」，
 * 不是「调用点写了几个 =」。这里同时抓两处并求并集：
 *   - 页面调用点上**显式**写的属性（插槽）；
 *   - 装配 hook 的 return 对象里的字段（`useConnectionToolbarProps`）。
 * 断言语义不变：契约里的每一项都必须在这两处之一出现。
 */
function assembledProps(file) {
  const text = readFileSync(file, 'utf8');
  const start = text.indexOf('return useMemo<ToolbarFiltersProps>(() => ({');
  if (start < 0) return [];
  const bodyStart = text.indexOf('({', start) + 2;
  let depth = 1;
  let end = bodyStart;
  for (let i = bodyStart; i < text.length; i += 1) {
    if (text[i] === '{') depth += 1;
    if (text[i] === '}') {
      depth -= 1;
      if (depth === 0) { end = i; break; }
    }
  }
  // 装配对象里既有 `xxx:` 也有 ES6 简写 `xxx,`——**两种都得算**。
  // 第一版只抓 `^\s{4}(name):`，把 23 个简写字段全漏了，于是报「漏传了 23 项」：
  // 页面是清白的，是守卫的读取口径太窄。（与上一轮「越界读取」是同一类错误的另一面：读取不全。）
  const shorthand = [...text.slice(bodyStart, end).matchAll(/^\s{4}([A-Za-z_][\w]*),\s*$/gm)]
    .map((m) => m[1]);
  const explicit = [...text.slice(bodyStart, end).matchAll(/^\s{4}([A-Za-z_][\w]*):/gm)]
    .map((m) => m[1]);
  return [...explicit, ...shorthand];
}


/**
 * 调用点 → 契约 守卫（2026-11-13）。
 *
 * <h3>它补的是上一轮留下的洞</h3>
 * 上一轮把 `ToolbarFilters` 的 41 个 `any` 冻结成了类型契约。但**类型只保证「传的东西对」**，
 * 保证不了「该传的都传了」：页面少传一个回调时 TypeScript 仍然通过（传 undefined 在 JSX 里合法），
 * 直到运行时才炸。本守卫把每个调用点**实际传的属性名**抓出来，与契约比对：
 * 少一个就红，多一个（契约里没有的名字）也红——后者意味着契约漏登记了。
 *
 * <h3>为什么用 TypeScript 编译器 API 而不是正则</h3>
 * JSX 属性值里有对象字面量、箭头函数、嵌套组件，正则一定会被某个 `/>` 或 `}` 骗到
 * （我第一版正则只抓到 1 个属性名，实际是 41 个）。
 */
const HERE = dirname(fileURLToPath(import.meta.url));
const CONSOLE_ROOT = resolve(HERE, '..');
const PAGE = join(CONSOLE_ROOT, 'src/pages/ConnectionsPage.tsx');
/** 连带读取调用点所在的下沉模块：组件可能在页面里，也可能在页面挂载的区域壳里。 */
const REGION = join(CONSOLE_ROOT, 'src/features/connections/ConnectionTableRegion.tsx');

function parseFile(file) {
  const text = readFileSync(file, 'utf8');
  return { text, sf: ts.createSourceFile(file, text, ts.ScriptTarget.Latest, true, ts.ScriptKind.TSX) };
}

/** 抓某个文件里某组件所有调用点实际传的属性名。 */
function callSitePropsIn(parsed, tagName) {
  const found = [];
  const visit = (node) => {
    if (ts.isJsxElement(node) || ts.isJsxSelfClosingElement(node)) {
      const opening = ts.isJsxElement(node) ? node.openingElement : node;
      if (opening.tagName.getText(parsed.sf) === tagName) {
        found.push(opening.attributes.properties
          .filter((property) => ts.isJsxAttribute(property))
          .map((property) => property.name.getText(parsed.sf)));
      }
    }
    ts.forEachChild(node, visit);
  };
  visit(parsed.sf);
  return found;
}

/**
 * 读契约里声明的属性名——**只取主接口体内**，不跨出到相邻的类型声明。
 *
 * 第一版用 `/^\s{2}(name)\??:/gm` 全文文件扫，把 `ConnectionSelectOption` 的
 * `label` / `value` 也当成 ToolbarFilters 的必填项，于是守卫报「漏传了 label, value」——
 * 页面其实是干净的（那两项不是它的 props）。**守卫越界读取，就会造出自己的误报。**
 */
function contractProps(file, interfaceName) {
  const text = readFileSync(join(CONSOLE_ROOT, file), 'utf8');
  const start = text.indexOf(`export interface ${interfaceName} {`);
  assert.ok(start >= 0, `契约里找不到 interface ${interfaceName}`);
  // 从接口开始花括号起，数括号找到它的闭合位置（接口体内可能有嵌套对象类型）
  let depth = 0;
  let bodyStart = -1;
  let body = '';
  for (let i = start; i < text.length; i += 1) {
    const char = text[i];
    if (char === '{') {
      depth += 1;
      if (depth === 1 && bodyStart < 0) {
        bodyStart = i + 1;
      }
    } else if (char === '}') {
      depth -= 1;
      if (depth === 0) {
        body = text.slice(bodyStart, i);
        break;
      }
    }
  }
  // 只认**顶层**成员：缩进两空格 + 名字 + 可选 `?` + 冒号
  return [...body.matchAll(/^\s{2}([A-Za-z_][\w]*)\??:\s/gm)].map((match) => match[1]);
}

const CASES = [
  {
    component: 'ToolbarFilters',
    contractFile: 'src/features/connections/toolbarFiltersProps.ts',
    interfaceName: 'ToolbarFiltersProps',
    files: [PAGE],
  },
];

for (const { component, contractFile, interfaceName, files } of CASES) {
  test(`${component}：调用点必须把契约里的每一项都传（少传 = 运行时才炸）`, () => {
    const sites = files.flatMap((file) => callSitePropsIn(parseFile(file), component));
    assert.equal(sites.length, 1, `${component} 应有一处调用`);
    const declared = new Set(contractProps(contractFile, interfaceName));
    // 装配 hook 的字段 + 调用点显式属性 一起算（spread 之后属性名不再出现在 JSX 上）
    const passed = new Set([
      ...sites[0],
      ...assembledProps(join(CONSOLE_ROOT, 'src/hooks/useConnectionToolbarProps.ts')),
    ]);

    const missing = [...declared].filter((name) => !passed.has(name));
    const undeclared = [...passed].filter((name) => !declared.has(name));

    assert.deepEqual(missing, [], `${component} 调用点漏传了：${missing.join(', ')}`);
    assert.deepEqual(undeclared, [], `${component} 传了契约里没有的属性：${undeclared.join(', ')}——契约漏登记`);
  });
}

// 2026-11-13：表格与批量条随「表格区域壳」下沉到 ConnectionTableRegion —— 调用点搬到那里了，
// 守卫跟着搬，**上限不减**：迁移中掉参数必须照样红。
const SNELL_CASES = [
  { component: 'ConnectionsTable', file: REGION, minimum: 24 },
  { component: 'ConnectionBatchBar', file: PAGE, minimum: 37 },
];

for (const { component, file, minimum } of SNELL_CASES) {
  test(`${component}：调用点传参数量下限（防止迁移中悄悄掉项）`, () => {
    const sites = callSitePropsIn(parseFile(file), component);
    assert.equal(sites.length, 1, `${component} 应有一处调用`);
    assert.ok(
      sites[0].length >= minimum,
      `${component} 传参从 ${minimum} 掉到 ${sites[0].length}——迁移中丢了参数`,
    );
  });
}