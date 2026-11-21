import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

import { stripComments } from './helpers/sourceText.ts';
import {
  SCOPE_FIELD_GROUPS,
  SCOPE_FIELD_ORDER,
  buildScopePreviewModel,
  normalizeFieldSelection,
  normalizeNamespaces,
  scopeNarrowingSummary,
  scopePayloadForSubmit,
  type ScopePreviewInput,
} from '../src/features/mcp/scopePolicyView.ts';

/**
 * 凭据口径细粒度收窄（fieldAllowlist / namespaces）的纯函数视图层守卫。
 * 用户原话驱动：「我只希望最多能查到连接串/账号，暂时不提供密码——这类细粒度控制」。
 * 这里直测纯函数（不渲染 UI）；涉及源码文本的断言一律过 stripComments（仓规）。
 */

test('字段目录按「坐标类/账号类/其他」三组分档，密码永不在目录里', () => {
  assert.deepEqual(SCOPE_FIELD_GROUPS.map((group) => group.key), ['coordinates', 'account', 'misc']);
  // 用户点名的两个必选项：连接串（url）与账号（username/rwUser/accessKey）各自在档
  assert.ok(SCOPE_FIELD_ORDER.includes('url'), '目录缺 url（连接串）——用户原话的第一诉求');
  for (const accountField of ['username', 'rwUser', 'accessKey']) {
    assert.ok(SCOPE_FIELD_ORDER.includes(accountField), `目录缺账号字段 ${accountField}`);
  }
  // 密码/secret 永不可选：列出来本身就是误导（任何口径都不透）
  for (const banned of ['password', 'secret', 'passphrase']) {
    assert.ok(!SCOPE_FIELD_ORDER.includes(banned), `目录混入了敏感字段 ${banned}`);
  }
  // 目录序与全集一致（归一的稳定输出依赖它）
  assert.deepEqual(
    SCOPE_FIELD_ORDER,
    SCOPE_FIELD_GROUPS.flatMap((group) => group.fields.map((item) => item.field)),
  );
  // 全集与后端 McpKeyFieldCatalog 的 23 键逐字对齐（波7 Lead 对齐判例：前端目录
  // 是后端全集的登记面，少一个键=「后端可签、面板勾不到」的静默缺口）
  assert.deepEqual([...SCOPE_FIELD_ORDER].sort(), [
    'accessKey', 'accesskey', 'addresses', 'bucket', 'credentialMode', 'database',
    'endpointHost', 'host', 'integrationType', 'namespace', 'namesrvaddr', 'port',
    'proxyPort', 'roHost', 'roUser', 'rwUser', 'scheme', 'serviceName', 'ssl',
    'uris', 'url', 'username', 'virtualHost',
  ]);
});

test('字段勾选归一：trim、大小写不敏感去重并收编回目录标准名、按目录序输出', () => {
  assert.deepEqual(
    normalizeFieldSelection([' username ', 'rwUser', 'RWUSER', 'url', 'not-a-field', 42, null, '']),
    ['url', 'username', 'rwUser'],
  );
  // 大小写漂的后端回显值收编回标准 wire 名（否则勾选框对不上号）
  assert.deepEqual(normalizeFieldSelection(['URL', 'AccessKey']), ['url', 'accessKey']);
  // accessKey/accesskey 是两个不同 wire 键（RocketMQ 小写形态），精确命中优先、
  // 不被大小写回退折叠——大小写回退只兜真正的拼写漂移（如全大写）
  assert.deepEqual(normalizeFieldSelection(['accesskey', 'accessKey']), ['accessKey', 'accesskey']);
  assert.deepEqual(normalizeFieldSelection(['ACCESSKEY']), ['accessKey']);
  // 空输入（旧 key 无此字段）与空数组（=不限制）都归空
  assert.deepEqual(normalizeFieldSelection(null), []);
  assert.deepEqual(normalizeFieldSelection([]), []);
});

test('命名空间归一：trim、大小写不敏感去重、保留首见原样', () => {
  assert.deepEqual(
    normalizeNamespaces([' prod ', 'PROD', 'dev', '', '  ', 7, 'dev']),
    ['prod', 'dev'],
  );
  assert.deepEqual(normalizeNamespaces(undefined), []);
});

test('提交载荷：归一后为空 = 不带字段（后端 null/空 = 不限制）', () => {
  assert.deepEqual(scopePayloadForSubmit([], []), {});
  assert.deepEqual(scopePayloadForSubmit(null, undefined), {});
  assert.deepEqual(scopePayloadForSubmit(['url', 'username'], ['prod']), {
    fieldAllowlist: ['url', 'username'],
    namespaces: ['prod'],
  });
});

test('试算视图模型：before/after 按 field 对齐，隐藏与打码都算 changed', () => {
  const raw: ScopePreviewInput = {
    connectionBefore: [
      { field: 'url', value: 'jdbc:mysql://prod-db:3306/orders' },
      { field: 'username', value: 'app_rw' },
      { field: 'rwUser', value: 'app_rw' },
    ],
    connectionAfter: [
      { field: 'url', value: 'jdbc:mysql://prod-db:3306/orders' },
      { field: 'rwUser', value: '***' },
    ],
    configBefore: 'password=***',
    configAfter: 'password=***',
    fieldVerdicts: [
      { field: 'url', visible: true, reason: '在放行清单' },
      { field: 'username', visible: false, reason: '不在放行清单' },
    ],
    notes: ['合成样例，非真实连接'],
  };
  const model = buildScopePreviewModel(raw);
  assert.deepEqual(model.connectionRows, [
    { field: 'url', before: 'jdbc:mysql://prod-db:3306/orders', after: 'jdbc:mysql://prod-db:3306/orders', changed: false },
    { field: 'username', before: 'app_rw', after: '—', changed: true },
    { field: 'rwUser', before: 'app_rw', after: '***', changed: true },
  ]);
  assert.equal(model.configBefore, 'password=***');
  assert.equal(model.configAfter, 'password=***');
  assert.equal(model.fieldVerdicts.length, 2);
  assert.equal(model.fieldVerdicts[1].visible, false);
  assert.deepEqual(model.notes, ['合成样例，非真实连接']);
});

test('试算视图模型：容错解析——异形/缺失字段降级为空，不抛异常', () => {
  const model = buildScopePreviewModel({
    connectionBefore: [{ field: 'url', value: 'x' }, { field: 9, value: 'y' }, 'garbage'],
    connectionAfter: [{ field: 'endpointHost', value: 'new-host' }],
    configBefore: null,
    fieldVerdicts: [{ field: 'url' }, { field: 3, visible: true }],
    notes: ['ok', 42],
  });
  // before 缺、after 有的字段也如实成行（不静默丢）
  assert.deepEqual(model.connectionRows, [
    { field: 'url', before: 'x', after: '—', changed: true },
    { field: 'endpointHost', before: '—', after: 'new-host', changed: true },
  ]);
  assert.equal(model.configBefore, '');
  assert.equal(model.configAfter, '');
  // verdict 缺 visible 按 false、缺 reason 回退空串；非字符串 field 的行被丢
  assert.deepEqual(model.fieldVerdicts, [{ field: 'url', visible: false, reason: '' }]);
  assert.deepEqual(model.notes, ['ok']);
  // 整包 null 也不炸（后端 5xx 时页面拿 undefined 进来）
  assert.deepEqual(buildScopePreviewModel(null).connectionRows, []);
});

test('回显摘要：无收窄不渲染（空数组），有则压成人读行', () => {
  assert.deepEqual(scopeNarrowingSummary(null, null), []);
  assert.deepEqual(scopeNarrowingSummary([], []), []);
  assert.deepEqual(scopeNarrowingSummary(['url', 'username'], ['prod']), [
    '字段级收窄 2 项（url、username）',
    '命名空间限定 1 个（prod）——仅约束连接与配置查询',
  ]);
  // 只有 ns 没有 field 的组合也成立（单维收窄）
  assert.deepEqual(scopeNarrowingSummary([], ['qa']), [
    '命名空间限定 1 个（qa）——仅约束连接与配置查询',
  ]);
});

test('源码契约：目录三组的组键与「只收不放」的注释口径在场（读源码断言过 stripComments）', () => {
  const source = stripComments(
    readFileSync(new URL('../src/features/mcp/scopePolicyView.ts', import.meta.url), 'utf8').replace(/\r\n/g, '\n'),
  );
  for (const key of ["key: 'coordinates'", "key: 'account'", "key: 'misc'"]) {
    assert.ok(source.includes(key), `字段目录缺分组 ${key}`);
  }
  // 归一必须走目录白名单（只收不放）：精确命中优先（accessKey≠accesskey 是两个
  // wire 键，不能被大小写回退折叠），大小写回退只兜真正的拼写漂移；lookup 不存在
  // 时 continue 丢值（2026-11-21 波7 随迁：单行 lookup 形态改为 exact-first 三元式）
  assert.match(
    source,
    /SCOPE_FIELD_ORDER\.includes\(trimmed\)\s*\?\s*trimmed\s*:\s*SCOPE_FIELD_LOOKUP\.get\(trimmed\.toLowerCase\(\)\)/,
    '字段归一没有按「精确命中优先 + 目录白名单收编」两段式处理',
  );
  // 首见优先语义由行为断言钉住（'ACCESSKEY' 回退到目录序在前的 accessKey），
  // 注释文本不进源码断言——stripComments 会把注释剥掉。
});
