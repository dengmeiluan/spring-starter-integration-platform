import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

import { stripComments } from './helpers/sourceText.ts';
import {
  SCOPE_FIELD_GROUPS,
  SCOPE_FIELD_ORDER,
  SCOPE_OVERRIDE_MATCH_KEYS,
  SCOPE_PRESETS,
  buildScopePreviewModel,
  matchScopePreset,
  normalizeFieldSelection,
  normalizeNamespaces,
  normalizeScopeOverrides,
  scopeNarrowingSummary,
  scopeOverrideMatchSummary,
  scopeOverridesForSubmit,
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
  // 全集与后端 McpKeyFieldCatalog 的 24 键逐字对齐（波7 Lead 对齐判例：前端目录
  // 是后端全集的登记面，少一个键=「后端可签、面板勾不到」的静默缺口；endpoint 为
  // 波11 补收的解析器真实产出键）
  assert.deepEqual([...SCOPE_FIELD_ORDER].sort(), [
    'accessKey', 'accesskey', 'addresses', 'bucket', 'credentialMode', 'database',
    'endpoint', 'endpointHost', 'host', 'integrationType', 'namespace', 'namesrvaddr',
    'port', 'proxyPort', 'roHost', 'roUser', 'rwUser', 'scheme', 'serviceName', 'ssl',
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

/* ───────────── 波8 B1：预设档位 + 按连接覆盖（2026-11-21） ───────────── */

test('预设档位：四档映射钉死——坐标 17 键 / 坐标∪账号 22 键 / 全量不限制 / meta 零清单', () => {
  const byKey = Object.fromEntries(SCOPE_PRESETS.map((preset) => [preset.key, preset]));
  const coordinates = SCOPE_FIELD_GROUPS[0].fields.map((item) => item.field);
  const accounts = SCOPE_FIELD_GROUPS[1].fields.map((item) => item.field);
  // 「仅连接串」= full + 坐标族 17 键（用户原话第一诉求：连到哪可见，用谁连不可见）
  assert.equal(byKey['conn-only'].credentialScope, 'full');
  assert.deepEqual(byKey['conn-only'].fieldAllowlist, coordinates);
  assert.equal(byKey['conn-only'].fieldAllowlist.length, 17, '坐标族应是 17 键（目录分组是唯一真相）');
  // 「连接串+账号」= full + 坐标∪账号 22 键（用户原话：最多查到连接串/账号）
  assert.equal(byKey['conn-account'].credentialScope, 'full');
  assert.deepEqual(byKey['conn-account'].fieldAllowlist, [...coordinates, ...accounts]);
  assert.equal(byKey['conn-account'].fieldAllowlist.length, 22);
  // 「全量」= full + 不限制（null，不是空数组——空数组在勾选集语义里等价，预设用 null 明示）
  assert.equal(byKey.full.credentialScope, 'full');
  assert.equal(byKey.full.fieldAllowlist, null);
  // 「完全脱敏」= meta + 零清单（语义约束：非 full 档 fieldVisible 恒 false，
  // allowlist 只能在 full 档内收窄——「meta+挑字段」是自相矛盾组合，预设不提供）
  assert.equal(byKey.meta.credentialScope, 'meta');
  assert.equal(byKey.meta.fieldAllowlist, null);
  // 密码/secret 永不在任何预设清单里（红线：任何口径不透密码）
  for (const preset of SCOPE_PRESETS) {
    for (const banned of ['password', 'passwd', 'secretKey', 'token']) {
      assert.ok(
        !(preset.fieldAllowlist ?? []).includes(banned),
        `预设 ${preset.key} 混入了敏感字段 ${banned}`,
      );
    }
  }
});

test('预设激活判定：集合相等即命中（手工勾到同集合也亮）、自定义组合不亮', () => {
  const connOnly = SCOPE_PRESETS.find((preset) => preset.key === 'conn-only')!;
  const connAccount = SCOPE_PRESETS.find((preset) => preset.key === 'conn-account')!;
  // 顺序无关：乱序勾选集与预设清单集合相等即命中（预设是快捷方式不是专属态）
  assert.equal(matchScopePreset('full', [...connOnly.fieldAllowlist!].reverse()), 'conn-only');
  assert.equal(matchScopePreset('full', connAccount.fieldAllowlist!), 'conn-account');
  // full + 空 = 全量预设；meta = 完全脱敏预设
  assert.equal(matchScopePreset('full', []), 'full');
  assert.equal(matchScopePreset('meta', []), 'meta');
  // 自定义组合（子集/超集/口径不匹配）如实不亮——「不亮」本身就是信息（自定义）
  assert.equal(matchScopePreset('full', ['url']), null, '只勾 url 不是任何预设');
  assert.equal(matchScopePreset('full', [...connAccount.fieldAllowlist!, 'credentialMode']), null);
  assert.equal(matchScopePreset('endpoint', connOnly.fieldAllowlist!), null, 'endpoint 档不在预设词汇表');
  assert.equal(matchScopePreset('full', null as unknown as string[]), 'full');
});

test('覆盖条目归一：wire 形收编为编辑器形状、match 全缺丢弃、脏值容错', () => {
  // 合法 wire 形：match 单键 + 清单 + 到期 → trim 收编、清单走目录白名单。
  // 2026-11-22 扩键：tool/action（调用面两键）与连接面三键同款收编
  assert.deepEqual(
    normalizeScopeOverrides([
      { match: { productType: ' MYSQL ' }, fieldAllowlist: ['url', 'not-a-field', 'url'], expiresAt: ' 2026-12-01T00:00:00Z ' },
      { match: { environment: 'prod' }, fieldAllowlist: ['username'] },
      { match: { connectionId: 'c-1' } },
      { match: { tool: ' infra_connections ' }, fieldAllowlist: ['url'] },
      { match: { action: 'get' } },
    ]),
    [
      { matchKey: 'productType', matchValue: 'MYSQL', fieldAllowlist: ['url'], expiresAt: '2026-12-01T00:00:00Z' },
      { matchKey: 'environment', matchValue: 'prod', fieldAllowlist: ['username'], expiresAt: '' },
      { matchKey: 'connectionId', matchValue: 'c-1', fieldAllowlist: [], expiresAt: '' },
      { matchKey: 'tool', matchValue: 'infra_connections', fieldAllowlist: ['url'], expiresAt: '' },
      { matchKey: 'action', matchValue: 'get', fieldAllowlist: [], expiresAt: '' },
    ],
  );
  // match 全缺（永真覆盖形状）/ 空白值 / 非 match 值：条目丢弃（后端已 400，前端防御不放大）
  assert.deepEqual(
    normalizeScopeOverrides([
      { fieldAllowlist: ['url'] },
      { match: { productType: '   ' }, fieldAllowlist: ['url'] },
      { match: { productType: 42 }, fieldAllowlist: ['url'] },
      { match: { tool: '   ' }, fieldAllowlist: ['url'] },
      null,
      'garbage',
    ]),
    [],
  );
  // 多键 match 收编为按序首个命中键（productType 优先于 environment/connectionId；
  // tool 优先于 action——目录序即收编序，新旧键同一规则）
  assert.equal(
    normalizeScopeOverrides([{ match: { environment: 'prod', productType: 'MYSQL' } }])[0].matchKey,
    'productType',
  );
  assert.equal(
    normalizeScopeOverrides([{ match: { action: 'get', tool: 'infra_connections' } }])[0].matchKey,
    'tool',
  );
  // 空输入（旧 key 无此字段）与后端 null 回显都归空
  assert.deepEqual(normalizeScopeOverrides(null), []);
  assert.deepEqual(normalizeScopeOverrides([]), []);
});

test('覆盖条目提交载荷：有效条目才带、清单空不带 fieldAllowlist、到期空不带 expiresAt', () => {
  // match 值空白的条目是「编辑中」状态，不进载荷（后端会 400，前端先拦）
  assert.deepEqual(
    scopeOverridesForSubmit([
      { matchKey: 'productType', matchValue: ' MYSQL ', fieldAllowlist: ['url', 'host'], expiresAt: '2026-12-01T00:00:00Z' },
      { matchKey: 'environment', matchValue: '', fieldAllowlist: ['url'], expiresAt: '' },
      { matchKey: 'connectionId', matchValue: 'c-1', fieldAllowlist: [], expiresAt: '' },
      { matchKey: 'tool', matchValue: 'infra_connections', fieldAllowlist: [], expiresAt: '' },
      { matchKey: 'action', matchValue: 'get', fieldAllowlist: [], expiresAt: '' },
    ]),
    {
      scopeOverrides: [
        { match: { productType: 'MYSQL' }, fieldAllowlist: ['url', 'host'], expiresAt: '2026-12-01T00:00:00Z' },
        // match-only 条目：清单空不带 fieldAllowlist 键（与后端「无清单=不收窄」语义一致）
        { match: { connectionId: 'c-1' } },
        // 2026-11-22 扩键：tool/action 是单值等值匹配，wire 形态与三键同构
        { match: { tool: 'infra_connections' } },
        { match: { action: 'get' } },
      ],
    },
  );
  // 全空 = 不带 scopeOverrides 键（编辑保存的显式清空由页面按 editingId 传空数组）
  assert.deepEqual(scopeOverridesForSubmit([]), {});
  assert.deepEqual(
    scopeOverridesForSubmit([{ matchKey: 'productType', matchValue: '  ', fieldAllowlist: [], expiresAt: '' }]),
    {},
  );
  // tool/action 空值同判例（编辑中状态不进载荷——页面侧另有保存闸，见契约测试）
  assert.deepEqual(
    scopeOverridesForSubmit([{ matchKey: 'tool', matchValue: '  ', fieldAllowlist: [], expiresAt: '' }]),
    {},
  );
  assert.deepEqual(
    scopeOverridesForSubmit([{ matchKey: 'action', matchValue: '', fieldAllowlist: [], expiresAt: '' }]),
    {},
  );
});

test('match 键目录五键（2026-11-22 扩 tool/action）：连接面三键 + 调用面两键，每键有标签与一句说明', () => {
  // 目录序即收编序（多键条目取首个命中键），五键与后端 ScopeOverride 的 match 键逐字一致
  assert.deepEqual(
    SCOPE_OVERRIDE_MATCH_KEYS.map((meta) => meta.key),
    ['productType', 'environment', 'connectionId', 'tool', 'action'],
  );
  const byKey = Object.fromEntries(SCOPE_OVERRIDE_MATCH_KEYS.map((meta) => [meta.key, meta]));
  // 每键一句说明，新两键说清「调用面」语义（调哪个工具/哪个动作时收窄）
  assert.match(byKey.tool.hint, /仅该 MCP 工具调用时收窄/, 'tool 键说明没说清「仅该工具调用时收窄」');
  assert.match(byKey.action.hint, /仅该工具动作调用时收窄/, 'action 键说明没说清「仅该工具动作时收窄」');
  // 下拉 label「按…」与摘要短名（「工具=infra_connections」）都在目录里（编辑器词汇表单源）
  for (const meta of SCOPE_OVERRIDE_MATCH_KEYS) {
    assert.ok(meta.label.startsWith('按'), `${meta.key} 的 label 不是「按…」形态`);
    assert.ok(meta.shortLabel.length > 0, `${meta.key} 缺摘要短名`);
    assert.ok(meta.hint.length > 0, `${meta.key} 缺一句说明`);
  }
  // 摘要：trim 后的值 + 短名；空值如实「待填」（编辑中状态不说谎）
  assert.equal(scopeOverrideMatchSummary('tool', ' infra_connections '), '工具=infra_connections');
  assert.equal(scopeOverrideMatchSummary('action', 'get'), '动作=get');
  assert.equal(scopeOverrideMatchSummary('productType', 'MYSQL'), '产品类型=MYSQL');
  assert.equal(scopeOverrideMatchSummary('connectionId', 'c-1'), '连接 ID=c-1');
  assert.equal(scopeOverrideMatchSummary('environment', '  '), '环境=待填');
});

test('回显摘要第四维：环境限定行（波9 一键环境标识）', () => {
  // 未填/空数组不渲染（默认态不挂牌）
  assert.deepEqual(scopeNarrowingSummary(null, null, undefined, []), []);
  assert.deepEqual(scopeNarrowingSummary(null, null, undefined, ['  ']), []);
  // 有环境追加一行，并写明「三面生效」——key 的环境限定不只管连接列表
  assert.deepEqual(scopeNarrowingSummary(null, null, undefined, ['qa', 'uat']), [
    '环境限定 2 个（qa、uat）——连接/配置/导出三面生效',
  ]);
  // 四维共存顺序：字段 → ns → 环境 → 覆盖计数
  assert.deepEqual(scopeNarrowingSummary(['url'], ['prod'], 2, ['qa']), [
    '字段级收窄 1 项（url）',
    '命名空间限定 1 个（prod）——仅约束连接与配置查询',
    '环境限定 1 个（qa）——连接/配置/导出三面生效',
    '按连接覆盖 2 条（命中行再收窄，只收不放）',
  ]);
});

test('回显摘要第三维：按连接覆盖计数行（波8）', () => {
  // 计数 0 / undefined 不渲染（默认态不挂牌，判例同口径徽标）
  assert.deepEqual(scopeNarrowingSummary(['url'], [], 0), ['字段级收窄 1 项（url）']);
  assert.deepEqual(scopeNarrowingSummary(null, null, undefined), []);
  // 有覆盖追加一行：报计数与只收不放语义（明细在签发表单，摘要不展开）
  assert.deepEqual(scopeNarrowingSummary(['url'], ['prod'], 3), [
    '字段级收窄 1 项（url）',
    '命名空间限定 1 个（prod）——仅约束连接与配置查询',
    '按连接覆盖 3 条（命中行再收窄，只收不放）',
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
