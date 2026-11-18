import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

const REPO = new URL('../../..', import.meta.url);
const read = (rel) => readFileSync(new URL(rel, REPO), 'utf8');

/**
 * 文档不得落后于实现：控制器里登记过的 MCP 端点，`docs/MCP.md` 必须写到。
 *
 * <p>为什么需要这条：2026-11-18 之前 MCP.md 只写了 6 个端点，而实现里已经有导出、
 * 筛选参数、三条汇总——文档看着很完整，实际是上一版的快照。
 * 这类落后的害处是**误导**：别人按文档接，会以为「没有导出」「筛选是前端做的」。
 */
test('MCP 端点全部写进 docs/MCP.md', () => {
  const doc = read('docs/MCP.md');
  const controllers = [
    read('infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/mcp/McpAdminController.java'),
    read('infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/mcp/key/McpKeyAdminController.java'),
  ];

  const paths = new Set();
  for (const source of controllers) {
    const classBase = (source.match(/@RequestMapping\("([^"]*)"\)/) ?? [])[1] ?? '';
    for (const match of source.matchAll(/@(?:Get|Post|Put|Delete)Mapping\(\s*(?:value\s*=\s*)?"([^"]*)"/g)) {
      const own = match[1];
      const full = (classBase + own).replace(/\/+/g, '/');
      if (full.length > 1) paths.add(full);
    }
  }

  assert.ok(paths.size >= 6, `只解析到 ${paths.size} 个端点，解析逻辑可能失效`);

  const missing = [...paths].filter((path) => {
    // 文档里参数可能写成 {id} 或占位名不同：按「路径段逐段前缀」比对
    const segments = path.split('/').filter(Boolean);
    const pattern = new RegExp(segments.map((seg) => (seg.startsWith('{') ? '[^/]+' : seg)).join('/'));
    return !pattern.test(doc);
  });

  assert.deepEqual(missing, [], '这些 MCP 端点没有写进 docs/MCP.md：\n  ' + missing.join('\n  '));
});

test('docs/MCP.md 写到筛选参数与三条汇总的口径', () => {
  const doc = read('docs/MCP.md');
  // 参数名与字段名都是对外契约：漏写会让接入方以为「没有这个能力」
  for (const token of ['minMs', 'scanned', 'filtered', 'format=summary', 'byKey', 'byTool', 'byHour']) {
    assert.ok(doc.includes(token), `docs/MCP.md 没有写到 ${token}`);
  }
  // 口径声明比字段名更重要：不写「窗口内」「不补空档」，读者会把它当全量账本
  assert.match(doc, /byKeyScope/, '没有写汇总的口径字段');
  assert.match(doc, /不补空档/, '没有写「按小时不补空档」这条口径');
});
