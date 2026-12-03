import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import test from 'node:test';
import { fileURLToPath } from 'node:url';
import { stripComments } from './helpers/sourceText.ts';

/*
 * 「会话或权限状态不可用」单源守卫（2026-12-03 收编）。
 *
 * 收编前来源页 / 平台链接页 / MCP 接入页各手写一份 Result 块，三份切片 sha 相同
 * （标题、两条副标题、两枚按钮与 tooltip 逐字一致）。改口径要改三处，漏一处
 * 就出现两种文案。
 *
 * 收编后契约：
 *   · 文案与分支纪律只在 src/components/PermissionStateResult.tsx；
 *   · 三页只接线 `<PermissionStateResult sessionExpired={sessionExpired} />`。
 *
 * 守卫带牙：负控证明代码里的重复文案会被抓、注释里的说明不算。
 */

const HERE = path.dirname(fileURLToPath(import.meta.url));
const SRC = path.resolve(HERE, '../src');

function walk(dir: string, out: string[] = []): string[] {
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) {
      walk(full, out);
    } else if (/\.(ts|tsx)$/.test(entry.name)) {
      out.push(full);
    }
  }
  return out;
}

/** 纯函数：给定「文件 → 源码」，返回仍在代码里写「会话或权限状态不可用」的文件。 */
export function findPermissionStateDuplicates(sources: Record<string, string>): string[] {
  return Object.keys(sources)
    .filter((file) => stripComments(sources[file]).includes('会话或权限状态不可用'))
    .sort();
}

test('负控：代码里的重复文案被抓到，注释里的不算', () => {
  assert.deepEqual(
    findPermissionStateDuplicates({
      'Page.tsx': 'const title = "会话或权限状态不可用";',
    }),
    ['Page.tsx'],
    '负控失效：重复的权限状态文案抓不到',
  );
  assert.deepEqual(
    findPermissionStateDuplicates({
      'Doc.tsx': [
        '// 历史：会话或权限状态不可用曾手写三份',
        '/* 说明：会话或权限状态不可用 → PermissionStateResult */',
        'export const A = 1;',
      ].join('\n'),
    }),
    [],
    '负控失效：注释里的说明被误判（注释文化会制造假红）',
  );
});

test('文案唯一：会话或权限状态不可用只在 PermissionStateResult', () => {
  const sources: Record<string, string> = {};
  for (const full of walk(SRC)) {
    sources[path.relative(SRC, full).replace(/\\/g, '/')] = fs.readFileSync(full, 'utf8');
  }
  assert.ok(Object.keys(sources).length > 100, '源码扫描集异常小——walk 没扫到东西（防空跑假绿）');
  assert.deepEqual(
    findPermissionStateDuplicates(sources),
    ['components/PermissionStateResult.tsx'],
    '权限状态不可用出现第二份文案——必须收敛到 PermissionStateResult',
  );
});

test('三页只接线共享组件，不再自带 Result 块', () => {
  for (const rel of ['pages/McpAccessPage.tsx', 'pages/PlatformLinksPage.tsx', 'pages/SourcesPage.tsx']) {
    const code = stripComments(fs.readFileSync(path.join(SRC, rel), 'utf8'));
    assert.match(
      code,
      /<PermissionStateResult sessionExpired=\{sessionExpired\} \/>/,
      `${rel} 没有接线 PermissionStateResult——手写 Result 块回潮`,
    );
    assert.match(code, /import \{ PermissionStateResult \} from '\.\.\/components\/PermissionStateResult'/, `${rel} 缺少共享组件导入`);
  }
});

test('共享组件保留两分支纪律（过期不等于重载可恢复）', () => {
  const shared = fs.readFileSync(path.join(SRC, 'components/PermissionStateResult.tsx'), 'utf8');
  assert.match(shared, /extra=\{sessionExpired \? \(/, '会话过期分支没有单独处理');
  assert.match(shared, /重新检测不会恢复过期会话/, '缺少「重新检测」不恢复会话的说明');
  assert.match(shared, /重新加载/, '网络异常分支缺少「重新加载」');
  assert.match(shared, /status="warning"/, '权限状态不可用应为 warning 态');
});
