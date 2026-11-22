/**
 * JSON 配置的树视图 parse 层（2026-11-22，对标 ES 控制台 SettingsGrid 的层级可折叠观感）。
 *
 * <h3>为什么是独立纯函数文件</h3>
 * 抽屉组件 import 了 antd 组件树，函数放组件内无法被 node:test 直测
 * （contentValidator.ts / contentExport.ts 同款裁决）。嵌套对象/数组/标量三形态、
 * 非法 JSON 降级、节点计数阈值、命中路径带祖先链——每个边界都值得钉单测。
 *
 * <h3>语法判定与 contentValidator 同源</h3>
 * 「这份 JSON 合不合法」的判定就是 JSON.parse 的 try/catch（contentValidator.validateJson
 * 内部同款）——不重复造语法检测，也不把 validateConfigContent 拉进来（那会把逐行体检
 * 全跑一遍，只为拿一个布尔值）。非法时 ok=false，组件层据此降级回文本态 + 提示。
 *
 * <h3>为什么 path 是索引链而不是键名链</h3>
 * JSON 键名可含任意字符（引号/点/空格/中文），拿键名拼路径会让折叠 Set 的 key 与
 * data-cc-tree-path 属性选择器都要转义。索引链（'' → '.0' → '.0.0'）纯数字+点：折叠记忆、
 * 命中定位、DOM 锚三处共用零转义；键名只管展示。
 */
export type JsonTreeNodeType = 'object' | 'array' | 'string' | 'number' | 'boolean' | 'null';

export interface JsonTreeNode {
  /** 对象键名 / 数组下标（字符串形式）；根节点为 '(root)'（仅展示层，不参与命中）。 */
  key: string;
  /** 标量显示文本：字符串去引号、数字/布尔/null 原样；容器为空串。 */
  value: string;
  type: JsonTreeNodeType;
  depth: number;
  /** 子节点（容器）；标量为空数组。 */
  children: JsonTreeNode[];
  /** 容器的直接子节点数（标量为 0）——折叠摘要「{ … N 项」徽标用。 */
  count: number;
  /** 本子树节点总数（含自身）——根节点的该值即全树节点数，供阈值判定。 */
  subtreeSize: number;
  /** 索引链定位路径：根为 ''，子节点为 `${parent}.${index}`（见文件头注释）。 */
  path: string;
}

export interface JsonTreeParseResult {
  ok: boolean;
  root: JsonTreeNode | null;
  /** 全树节点总数（根的 subtreeSize）；ok=false 时为 0。 */
  nodeCount: number;
}

/**
 * 树态节点数上限：超过则禁用树视图按钮（title 说明），防一次铺开卡死——
 * 与全量结构化渲染的 4000 行上限（STRUCTURED_LINE_LIMIT）同一道防闸语言，
 * 只是树节点比文本行更重（每节点有折叠钮/键/值多个元素）。
 */
export const JSON_TREE_NODE_LIMIT = 5000;

export function parseJsonTree(raw: string): JsonTreeParseResult {
  let parsed: unknown;
  try {
    parsed = JSON.parse(raw);
  } catch {
    return { ok: false, root: null, nodeCount: 0 };
  }
  let nodeCount = 0;
  const build = (value: unknown, key: string, depth: number, path: string): JsonTreeNode => {
    nodeCount += 1;
    if (value === null) {
      return { key, value: 'null', type: 'null', depth, children: [], count: 0, subtreeSize: 1, path };
    }
    if (Array.isArray(value)) {
      const children = value.map((item, index) => build(item, String(index), depth + 1, `${path}.${index}`));
      return {
        key, value: '', type: 'array', depth, children,
        count: children.length,
        subtreeSize: 1 + children.reduce((n, c) => n + c.subtreeSize, 0),
        path,
      };
    }
    if (typeof value === 'object') {
      const children = Object.entries(value).map(([entryKey, item], index) => (
        build(item, entryKey, depth + 1, `${path}.${index}`)
      ));
      return {
        key, value: '', type: 'object', depth, children,
        count: children.length,
        subtreeSize: 1 + children.reduce((n, c) => n + c.subtreeSize, 0),
        path,
      };
    }
    // 标量：JSON.parse 只会产出 string/number/boolean（undefined 进不来）
    return {
      key, value: String(value), type: typeof value as 'string' | 'number' | 'boolean',
      depth, children: [], count: 0, subtreeSize: 1, path,
    };
  };
  /*
   * build 一并包 try/catch（2026-11-22 终审 P1）：数万层嵌套的 JSON 语法合法
   * （JSON.parse 成功），但 build 的递归会先于节点数阈值判定爆栈（RangeError）——
   * 不接住就炸整抽屉。与语法非法同路降级 ok:false（统一降级文案：组件层已有
   * 「回文本态 + 提示」路径，不为此扩 reason 字段）。
   */
  try {
    const root = build(parsed, '(root)', 0, '');
    return { ok: true, root, nodeCount };
  } catch {
    return { ok: false, root: null, nodeCount: 0 };
  }
}

/** 全部容器节点（object/array）的 path 列表——「全部收起」与默认折叠档的取材处。 */
export function collectContainerPaths(root: JsonTreeNode): string[] {
  const paths: string[] = [];
  const walk = (node: JsonTreeNode) => {
    if (node.type === 'object' || node.type === 'array') {
      paths.push(node.path);
      node.children.forEach(walk);
    }
  };
  walk(root);
  return paths;
}

export interface JsonTreeHit {
  path: string;
  /** 命中节点的全部祖先 path（根起、不含自身）——展开命中路径用。 */
  ancestors: string[];
}

/**
 * 树态检索命中（DFS 序）：键名或标量值包含检索词（大小写不敏感，与文本态
 * lowerNeedle 同口径）。容器键命中也算——「命中行的 path 节点高亮」的口径是
 * 节点级，不强求树内全文高亮。空检索词返回空（needle.trim() 后为空不进树态检索）。
 */
export function findJsonTreeHits(root: JsonTreeNode, lowerNeedle: string): JsonTreeHit[] {
  if (!lowerNeedle) {
    return [];
  }
  const hits: JsonTreeHit[] = [];
  const walk = (node: JsonTreeNode, ancestors: string[]) => {
    const isContainer = node.type === 'object' || node.type === 'array';
    const keyHit = node.depth > 0 && node.key.toLowerCase().includes(lowerNeedle);
    const valueHit = !isContainer && node.value.toLowerCase().includes(lowerNeedle);
    if (keyHit || valueHit) {
      hits.push({ path: node.path, ancestors });
    }
    if (isContainer) {
      node.children.forEach((child) => walk(child, [...ancestors, node.path]));
    }
  };
  walk(root, []);
  return hits;
}
