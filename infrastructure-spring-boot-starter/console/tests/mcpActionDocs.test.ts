import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

/**
 * MCP action 与文档的一致性守卫（2026-11-19）。
 *
 * <h3>为什么需要</h3>
 * 仓库已有 `mcpDocsDrift.test.ts` 守着「HTTP 端点必须全部写进 docs/MCP.md」，
 * 但 **action 层面没有对应守卫**：`infra_config_center` 新增 `list-groups` 时，
 * 代码、注册表、契约测试三处都同步了，文档却静静漏了——对外能力没有文档等于只做了一半。
 *
 * <h3>怎么判</h3>
 * 从 `McpToolRegistry.java` 解析出每个工具的 action 集合（`register("名字", ... Arrays.asList(...)`），
 * 再要求 docs/MCP.md 的工具表格里**同一行**出现每个 action 名。
 * 只看「文档里出现过这个词」不够——一个词可能出现在别的小节里，工具行仍旧缺它。
 */
const REGISTRY = new URL(
  '../../src/main/java/io/github/dengmeiluan/infra/mcp/McpToolRegistry.java',
  import.meta.url,
).pathname.replace(/^\/([A-Za-z]:)/, '$1');
// console/tests → console → infrastructure-spring-boot-starter → 仓根（三级，不是四级）
const DOC = new URL('../../../docs/MCP.md', import.meta.url).pathname.replace(/^\/([A-Za-z]:)/, '$1');

/** 从注册表源码解析 v2 12 工具 → actions（支持 TOOL_* 常量与 Collections.singletonList/Arrays.asList）。 */
function registryActions(): Map<string, string[]> {
  const source = readFileSync(REGISTRY, 'utf8');
  const constants = new Map<string, string>();
  for (const m of source.matchAll(/public static final String (TOOL_[A-Z_]+)\s*=\s*"([a-z_]+)"/g)) {
    constants.set(m[1], m[2]);
  }
  const result = new Map<string, string[]>();
  const pattern = /register(?:ReadOnly|WriteOnly|TaskTool|AdminReadOnly)?\(\s*(TOOL_[A-Z_]+|"[a-z_]+"),[\s\S]*?(?:Arrays\.asList|Collections\.singletonList)\(([^)]*)\)/g;
  for (const match of source.matchAll(pattern)) {
    const rawTool = match[1];
    const tool = rawTool.startsWith('"') ? rawTool.slice(1, -1) : (constants.get(rawTool) ?? rawTool);
    const actions = [...match[2].matchAll(/"([^"]+)"/g)].map((m) => m[1]);
    result.set(tool, actions);
  }
  return result;
}

/**
 * 取文档里该工具的**动作列**（表格第 2 列）。
 *
 * 2026-11-19 教训：第一版直接 `row.includes(action)` 判断，结果把 `list-groups` 从动作列删掉后
 * 守卫仍然绿——因为我在同一行的**描述文字**里也写了「`list-groups` 按关键字跨命名空间列出分组」。
 * 一个只在散文里出现过的 action 不算"文档里登记了动作"。所以只认动作列。
 */
function docActionCell(doc: string, tool: string): string | undefined {
  const row = doc.split(/\r?\n/).find((line) => line.startsWith(`| \`${tool}\``));
  if (!row) {
    return undefined;
  }
  const cells = row.split('|');
  // cells[0] 为空（行首 |），cells[1] = 工具名，cells[2] = 动作列
  return (cells[2] ?? '').trim();
}

test('注册表里每个 action 都写在该工具的文档行里', () => {
  const doc = readFileSync(DOC, 'utf8');
  const tools = registryActions();
  assert.ok(tools.size >= 5, `只解析到 ${tools.size} 个工具，解析逻辑可能失效`);

  const missing: string[] = [];
  for (const [tool, actions] of tools) {
    const cell = docActionCell(doc, tool);
    if (cell === undefined) {
      missing.push(`${tool}（整个工具没有文档行）`);
      continue;
    }
    for (const action of actions) {
      if (!cell.includes(`\`${action}\``)) {
        missing.push(`${tool}.${action}`);
      }
    }
  }
  assert.deepEqual(missing, [], '这些 action 没有写进 docs/MCP.md 对应工具行：\n  ' + missing.join('\n  '));
});

test('不把已废弃的 action 留在文档里（文档只能比代码少，不能多）', () => {
  const doc = readFileSync(DOC, 'utf8');
  const tools = registryActions();
  const stale: string[] = [];
  for (const [tool, actions] of tools) {
    const cell = docActionCell(doc, tool);
    if (cell === undefined) {
      continue;
    }
    for (const match of cell.matchAll(/`([a-z][a-z-]*)`/g)) {
      const candidate = match[1];
      if (!actions.includes(candidate)) {
        stale.push(`${tool}.${candidate}`);
      }
    }
  }
  assert.deepEqual(stale, [], '这些 action 已不在注册表里，但仍写在文档：\n  ' + stale.join('\n  '));
});
