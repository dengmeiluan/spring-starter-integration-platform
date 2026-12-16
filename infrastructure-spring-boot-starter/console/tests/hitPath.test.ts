import assert from 'node:assert/strict';
import test from 'node:test';
import { configHitPath } from '../src/features/config-center/hitPath.ts';

/**
 * 检索命中路径的拼装规则（2026-11-18）。
 * 目的是「搜到之后能带走」：路径要能直接贴进聊天/工单，且四段齐全（命名空间/分组/Data ID/键）。
 */

test('四段齐全：命名空间/分组/Data ID/键', () => {
  assert.equal(
    configHitPath({ namespaceId: 'qa', group: 'DEFAULT_GROUP', dataId: 'app.properties', key: 'server.port' }),
    'qa/DEFAULT_GROUP/app.properties#server.port',
  );
});

test('没有键上下文时只给资源定位（不含 #）', () => {
  assert.equal(
    configHitPath({ namespaceId: 'qa', group: 'G', dataId: 'a.yaml' }),
    'qa/G/a.yaml',
  );
  assert.equal(
    configHitPath({ namespaceId: 'qa', group: 'G', dataId: 'a.yaml', key: '   ' }),
    'qa/G/a.yaml',
  );
});

test('键名里的空白压成单空格——贴到聊天里不该被换行截断', () => {
  assert.equal(
    configHitPath({ namespaceId: 'qa', group: 'G', dataId: 'a.properties', key: 'spring\n  datasource\turl' }),
    'qa/G/a.properties#spring datasource url',
  );
});

test('分组/Data ID 里的斜杠保持原样：它们本来就是层级的一部分', () => {
  assert.equal(
    configHitPath({ namespaceId: 'prd', group: 'svc/order', dataId: 'db/conn.properties', key: 'url' }),
    'prd/svc/order/db/conn.properties#url',
  );
});
