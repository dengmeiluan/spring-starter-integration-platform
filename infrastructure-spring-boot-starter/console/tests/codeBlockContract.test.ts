import { readFileSync } from 'node:fs';
import test from 'node:test';
import assert from 'node:assert/strict';
import { mcpAccessImplementationSource } from './helpers/mcpAccessSource.ts';

/**
 * 只读代码块统一契约（2026-11-26「同类数据同一组件」）：
 * 同一形态（只读代码/配置文本）必须用同一个 CodeBlock 与同一分词器，
 * 页面只保留布局修饰（max-height/展开态），不得再各自造容器与字号口径。
 */
const read = (rel) => readFileSync(new URL(`../src/${rel}`, import.meta.url), 'utf8');

test('共享 CodeBlock：容器类与分词器唯一', () => {
  const comp = read('components/console/CodeBlock.tsx');
  assert.match(comp, /className="console-code-block|classes = \['console-code-block'\]/);
  assert.match(comp, /classifyConfigLine/, 'properties 分词未复用 config-center 纯函数');
  assert.match(comp, /jsonLineTokens/, 'json 分词未复用共享分词器（第二套分词器会出现）');
  assert.match(comp, /infra-ddl-token-/, '词法着色未走共享 token 类');
});

test('MCP 与来源页：只读代码块都走 CodeBlock，不再自造 pre 容器', () => {
  const mcp = mcpAccessImplementationSource();
  assert.ok(mcp.includes('<CodeBlock'), 'MCP 页未使用共享 CodeBlock');
  assert.ok(!mcp.includes('className="mcp-code-block"'), 'MCP 页仍有私有代码块容器');
  const sources = read('pages/SourcesPage.tsx');
  assert.ok(sources.includes('<CodeBlock'), '来源页未使用共享 CodeBlock');
  assert.ok(!sources.includes('ContractCodeLines'), '来源页仍有第二套行渲染器');
  const css = read('styles/control-plane.css');
  assert.match(css, /\.console-code-block \{/, '共享代码块基座样式缺失');
  assert.match(css, /\.console-code-block\.is-wrap \{/, '折行档缺失');
  assert.match(css, /\.infra-ddl-token-key \{/, '属性键色缺失');
  assert.match(css, /\.infra-ddl-token-val \{/, '属性值色缺失');
});
