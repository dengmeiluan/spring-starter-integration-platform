import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { stripComments } from './helpers/sourceText.ts';
import { mcpAccessImplementationSource } from './helpers/mcpAccessSource.ts';

/**
 * MCP 面板的「生产导出令牌」入口（2026-11-24）。
 *
 * 能力只存在于 API 层时，超管在 MCP 页面上**做不了**这件事——用户诉求是
 * 「某台机器拿生产配置导入自己的 DBX」，入口必须在他眼前。这里钉住：
 * 入口在、权限门控、走 OAuth 两步、audience=mcp、明文只显示一次且不冒充 key。
 */
const page = stripComments(mcpAccessImplementationSource());

test('入口与权限门控都在', () => {
  assert.match(page, /EXPORT_PROD_PERMISSION = 'infra:connection:export-production'/,
    '权限串必须与后端一字不差');
  assert.match(page, /canExportProd/, '必须按权限门控（无权限不渲染）');
  assert.match(page, /生产导出令牌/, '按钮文案要说明它是什么');
});

test('走 OAuth 两步且 audience=mcp', () => {
  assert.match(page, /authorizeDbxExport\(\)/);
  assert.match(page, /exchangeDbxExportToken\(code, 'mcp'\)/, '必须换成 MCP 用途的令牌');
});

test('明文只显示一次，且不冒充 MCP key', () => {
  assert.match(page, /用掉即失效/, '必须说明一次性');
  assert.match(page, /它<b>不是<\/b> MCP key/, '必须与 key 明文区分，避免混用');
  assert.match(page, /不含密码/, '必须重申导出不含密码');
});
