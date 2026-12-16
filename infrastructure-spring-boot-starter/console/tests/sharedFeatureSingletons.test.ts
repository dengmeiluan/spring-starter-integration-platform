import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { stripComments } from './helpers/sourceText.ts';
import { isFeatureDisabled, isPermissionDenied } from '../src/features/apiError.ts';
import { savedViewNotifier } from '../src/features/savedViewsFeedback.ts';
import { connectionsImplementationSource } from './helpers/connectionsSource.ts';
import { resourceLocatorImplementationSource } from './helpers/resourceLocatorSource.ts';
import { mcpAccessImplementationSource } from './helpers/mcpAccessSource.ts';

/**
 * 跨页共享职责单源契约（2026-12-02「多套相同职责组件必须合并单一组件」）。
 * 两组：API 错误语义（403/404）、保存视图反馈通道。
 */
const read = (file: string) => (file === 'pages/McpAccessPage.tsx'
  ? mcpAccessImplementationSource()
  : stripComments(readFileSync(new URL(`../src/${file}`, import.meta.url), 'utf8')))
  .replace(/\r\n/g, '\n');

test('403/404 识别只剩 apiError 一份，两页 import 且不再本地定义', () => {
  for (const file of ['pages/ConfigCenterPage.tsx', 'pages/McpAccessPage.tsx']) {
    const source = read(file);
    assert.match(source, /import \{\s*isFeatureDisabled\s*,\s*isPermissionDenied\s*\} from '(?:\.\.\/)+features\/apiError'/, `${file}：未 import 单源`);
    assert.doesNotMatch(source, /const isPermissionDenied = \(error: unknown\): boolean =>/, `${file}：还本地定义 isPermissionDenied`);
    assert.doesNotMatch(source, /const isFeatureDisabled = \(error: unknown\): boolean =>/, `${file}：还本地定义 isFeatureDisabled`);
  }
});

test('isPermissionDenied：403 与 200+AccessDenied 报文都算没权限', () => {
  assert.equal(isPermissionDenied({ httpStatus: 403 }), true);
  assert.equal(isPermissionDenied({ httpStatus: 200, message: 'Access is denied' }), true);
  assert.equal(isPermissionDenied({ httpStatus: 200, message: '没有权限' }), true);
  assert.equal(isPermissionDenied({ httpStatus: 500, message: 'boom' }), false);
  assert.equal(isPermissionDenied(null), false);
  assert.equal(isFeatureDisabled({ httpStatus: 404 }), true);
  assert.equal(isFeatureDisabled({ httpStatus: 403 }), false);
});

test('保存视图反馈只剩 savedViewsFeedback 一份（接口+构造，通用 useSavedViews 单源）', () => {
  const hookSource = read('hooks/useSavedViews.ts');
  assert.doesNotMatch(hookSource, /export interface SavedViewsFeedback/, 'hooks/useSavedViews.ts：还本地定义反馈接口');
  assert.match(hookSource, /import type \{ SavedViewsFeedback \} from '\.\.\/features\/savedViewsFeedback'/, 'hooks/useSavedViews.ts：未 import 单源类型');
  for (const [file, source] of [
    ['pages/ConnectionsPage.tsx', connectionsImplementationSource()],
    ['pages/ResourceLocatorPage.tsx', resourceLocatorImplementationSource()],
  ]) {
    assert.match(source, /useSavedViews(?:<[^>]+>)?\(/, `${file}：未使用统一 useSavedViews hook`);
    assert.match(source, /savedViewNotifier\(notify\)/, `${file}：未用单源构造`);
    assert.doesNotMatch(source, /success: \(text\) => notify\(text, \{ tone: 'success' \}\)/, `${file}：还本地拼反馈通道`);
  }
});

test('savedViewNotifier：success→success 档，error→warning 档（tone 无 error）', () => {
  const calls: Array<[string, string | undefined]> = [];
  const feedback = savedViewNotifier((text, opts) => { calls.push([text, opts?.tone]); });
  feedback.success('已保存');
  feedback.error('保存失败');
  assert.deepEqual(calls, [['已保存', 'success'], ['保存失败', 'warning']]);
});
