import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { stripComments } from './helpers/sourceText.ts';
import { connectionsImplementationSource } from './helpers/connectionsSource.ts';
import { mcpAccessImplementationSource } from './helpers/mcpAccessSource.ts';
import { resourceLocatorImplementationSource } from './helpers/resourceLocatorSource.ts';
import test from 'node:test';

/**
 * 「未建立控制台会话」整页门禁单例契约（2026-11-27「同类数据同一组件」）。
 *
 * 此前来源页 / 平台链接页 / MCP 接入页各手写一份**逐字相同**的 Result 块
 * （标题/副标题/重新加载钮），改口径要改三处。现三页只留页面外层 div +
 * <ConsoleSessionGate />，文案与按钮在组件内单源。
 *
 * 2026-11-27 补齐：连接中心 / 资源中心 / 服务配置三页也挂同一门禁（此前无 token
 * 时直接进页面、显示接口错误态）。六页现在同形：无会话 → 同一 Result 块。
 */
const read = (file: string) => (file === 'pages/ConnectionsPage.tsx'
  ? connectionsImplementationSource()
  : file === 'pages/McpAccessPage.tsx'
    ? mcpAccessImplementationSource()
    : file === 'pages/ResourceLocatorPage.tsx'
      ? resourceLocatorImplementationSource()
      : stripComments(readFileSync(new URL(`../src/${file}`, import.meta.url), 'utf8')))
  .replace(/\r\n/g, '\n');

const HOSTS = [
  'pages/SourcesPage.tsx',
  'pages/PlatformLinksPage.tsx',
  'pages/McpAccessPage.tsx',
  'pages/ConnectionsPage.tsx',
  'pages/ResourceLocatorPage.tsx',
  'pages/ConfigCenterPage.tsx',
];

test('六页门禁走 ConsoleSessionGate，不再各写一份 Result', () => {
  for (const file of HOSTS) {
    const source = read(file);
    assert.match(source, /import ConsoleSessionGate from/, `${file}：未 import ConsoleSessionGate`);
    assert.match(source, /<ConsoleSessionGate \/>/, `${file}：没有 <ConsoleSessionGate /> 使用点`);
    assert.doesNotMatch(source, /title="未建立控制台会话"/, `${file}：又手写了一份门禁 Result`);
  }
});

test('组件单源：文案 / 下一步指引 / 重新加载按钮都在 ConsoleSessionGate', () => {
  const gate = read('components/ConsoleSessionGate.tsx');
  assert.match(gate, /title="未建立控制台会话"/, '缺标题');
  assert.match(gate, /请从门户「基础设施控制台」入口进入；直接打开本页不带会话凭据。/, '缺下一步指引（只说未登录不给出路）');
  assert.match(gate, /window\.location\.reload\(\)/, '重新加载必须真的重载');
  assert.match(gate, /status="warning"/, '门禁档位是 warning（非错误红）');
});
