import assert from 'node:assert/strict';
import { readFileSync, statSync } from 'node:fs';
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';
import { mcpAccessImplementationSource } from './helpers/mcpAccessSource.ts';
import { connectionsImplementationModuleFiles } from './helpers/connectionsSource.ts';

const read = (file: string) => readFileSync(new URL(`../src/${file}`, import.meta.url), 'utf8');

test('U3-Split 的三个页面入口保持在约定的字节预算内', () => {
  for (const [page, limit] of [
    ['McpAccessPage', 120_000],
    ['ResourceLocatorPage', 150_000],
    ['ConnectionsPage', 110_000],
  ] as const) {
    const size = statSync(new URL(`../src/pages/${page}.tsx`, import.meta.url)).size;
    assert.ok(size < limit, `${page} 为 ${size} bytes，预算为 < ${limit} bytes`);
  }
});

test('MCP 查询复用会话作用域并由 Query 管理前台轮询', () => {
  const queries = read('features/mcp/mcpQueries.ts');
  const hook = read('pages/mcp/useMcpWorkbench.tsx');
  assert.match(queries, /getSourcesSessionScope/);
  assert.match(hook, /refetchIntervalInBackground: false/);
  assert.match(hook, /refetchInterval:/);
  assert.doesNotMatch(mcpAccessImplementationSource(), /\bsetInterval\s*\(/);
});

test('MCP 两处趋势使用共享的懒加载图表', () => {
  assert.match(read('pages/mcp/McpKeysWorkbench.tsx'), /<TrendBarChart/);
  assert.match(read('pages/mcp/McpAuditTab.tsx'), /<TrendBarChart/);
});

test('连接中心抽出的模块由源码 helper 收集且依赖无环', () => {
  const consoleRoot = fileURLToPath(new URL('../', import.meta.url));
  const modules = connectionsImplementationModuleFiles().map((file) => resolve(consoleRoot, file));
  const moduleSet = new Set(modules);
  const sourceOf = new Map(modules.map((file) => [file, readFileSync(file, 'utf8')]));
  const dependencies = new Map(modules.map((file) => {
    const imports = [...sourceOf.get(file)!.matchAll(/from\s+['"](\.[^'"]+)['"]/g)];
    const targets = imports.flatMap(([, specifier]) => {
      const base = resolve(dirname(file), specifier);
      const target = [base, `${base}.ts`, `${base}.tsx`].find((candidate) => moduleSet.has(candidate));
      return target ? [target] : [];
    });
    return [file, targets];
  }));
  const visiting = new Set<string>();
  const visited = new Set<string>();
  const visit = (file: string) => {
    assert.ok(!visiting.has(file), `连接中心拆出的模块出现循环引用：${file}`);
    if (visited.has(file)) return;
    visiting.add(file);
    for (const dependency of dependencies.get(file) ?? []) visit(dependency);
    visiting.delete(file);
    visited.add(file);
  };
  modules.forEach(visit);
});
