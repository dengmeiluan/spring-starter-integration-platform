import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { stripComments } from './helpers/sourceText.ts';

const read = (file: string) => stripComments(readFileSync(new URL(file, import.meta.url), 'utf8'));

test('配置中心将筛选、命名空间、列表、跨空间分组与抽屉宿主拆为独立组件', () => {
  const page = read('../src/pages/ConfigCenterPage.tsx');
  for (const component of ['ConfigCenterToolbar', 'ConfigNamespaceBar', 'ConfigEntriesPanel', 'ConfigGroupsPanel', 'ConfigDrawerHost']) {
    assert.match(page, new RegExp(`<${component}\\b`));
  }
});

test('配置中心命名空间、列表与详情由 Query 管理请求身份和取消', () => {
  const page = read('../src/pages/ConfigCenterPage.tsx');
  assert.match(page, /useConfigCenterCatalog\(/);
  assert.match(page, /useQuery\(/);
  assert.match(page, /configContentQueryOptions\(/);
  assert.doesNotMatch(page, /setEntriesLoading|setNamespacesLoading|setContentLoading/);
});
