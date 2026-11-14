import assert from 'node:assert/strict';
import test from 'node:test';
import type { InfrastructurePlatformLinkVO } from '../src/api/infrastructure.ts';
import {
  buildPlatformLinkSavePayload,
  filterPlatformLinks,
  formatPlatformLinkUpdatedAt,
  groupPlatformLinks,
  platformLinkEnvironmentTone,
  platformLinkErrorText,
} from '../src/pages/platformLinksView.ts';

function link(overrides: Partial<InfrastructurePlatformLinkVO> = {}): InfrastructurePlatformLinkVO {
  return {
    id: 1,
    platformGroup: 'hermes',
    linkName: 'Hermes 大盘-QA',
    environment: 'qa',
    url: 'https://hermes-qa.example.com',
    account: 'hermes_qa_ro',
    hasSecret: true,
    remark: null,
    sortNo: 0,
    updatedBy: 'deng_test',
    updatedAt: '2026-08-11T02:00:00Z',
    ...overrides,
  };
}

test('groupPlatformLinks sorts groups lexicographically and items by sortNo then id', () => {
  const groups = groupPlatformLinks([
    link({ id: 3, platformGroup: 'sonar', linkName: 'SonarQube' }),
    link({ id: 2, platformGroup: 'hermes', linkName: 'B', sortNo: 1 }),
    link({ id: 1, platformGroup: 'hermes', linkName: 'A', sortNo: 0 }),
    link({ id: 4, platformGroup: 'hermes', linkName: 'C', sortNo: 0 }),
  ]);
  assert.deepEqual(groups.map((group) => group.group), ['hermes', 'sonar']);
  assert.deepEqual(groups[0].items.map((item) => item.id), [1, 4, 2]);
});

test('filterPlatformLinks matches group/name/environment/url case-insensitively', () => {
  const items = [
    link({ id: 1, platformGroup: 'hermes', linkName: 'Hermes 大盘-QA', environment: 'qa' }),
    link({
      // account 显式置 null：本测试只钉 group/name/environment/url 四字段语义，
      // 默认值 hermes_qa_ro 含 hermes/qa 会随账号字段纳入搜索而干扰断言
      id: 2, platformGroup: 'loki', linkName: 'Loki 日志', environment: '',
      url: 'https://loki.example.com', account: null,
    }),
  ];
  assert.deepEqual(filterPlatformLinks(items, '  HERMES ').map((item) => item.id), [1]);
  assert.deepEqual(filterPlatformLinks(items, '日志').map((item) => item.id), [2]);
  assert.deepEqual(filterPlatformLinks(items, 'qa').map((item) => item.id), [1]);
  assert.deepEqual(filterPlatformLinks(items, 'loki.example').map((item) => item.id), [2]);
  assert.equal(filterPlatformLinks(items, '').length, 2);
  assert.equal(filterPlatformLinks(items, '不存在的平台').length, 0);
});

test('filterPlatformLinks matches account case-insensitively and tolerates null account', () => {
  const items = [
    link({ id: 1, account: 'hermes_qa_ro' }),
    link({
      id: 2, platformGroup: 'loki', linkName: 'Loki 日志', environment: '',
      url: 'https://loki.example.com', account: 'loki_viewer',
    }),
    link({
      id: 3, platformGroup: 'skywalking', linkName: 'SkyWalking', environment: '',
      url: 'https://sky.example.com', account: null,
    }),
  ];
  assert.deepEqual(filterPlatformLinks(items, 'HERMES_QA_RO').map((item) => item.id), [1]);
  assert.deepEqual(filterPlatformLinks(items, 'loki_view').map((item) => item.id), [2]);
  // null account 不炸且不误命中
  assert.deepEqual(filterPlatformLinks(items, 'sky').map((item) => item.id), [3]);
});

test('platformLinkEnvironmentTone aligns with the production environment convention', () => {
  assert.equal(platformLinkEnvironmentTone('prd'), 'production');
  assert.equal(platformLinkEnvironmentTone('PROD'), 'production');
  assert.equal(platformLinkEnvironmentTone('qa'), 'test');
  assert.equal(platformLinkEnvironmentTone('uat'), 'uat');
  assert.equal(platformLinkEnvironmentTone('UAT'), 'uat');
  assert.equal(platformLinkEnvironmentTone(''), 'neutral');
  assert.equal(platformLinkEnvironmentTone('staging'), 'neutral');
});

test('buildPlatformLinkSavePayload encodes the password tri-state honestly', () => {
  const base = {
    platformGroup: ' hermes ',
    linkName: ' Hermes 大盘-QA ',
    environment: ' qa ',
    url: ' https://hermes-qa.example.com ',
    account: '  ',
    remark: '',
    sortNo: undefined,
  };
  // 留空（缺省）= 不改动/不设置：password 为 null；account/remark 空白归一为 null
  assert.deepEqual(buildPlatformLinkSavePayload(base), {
    platformGroup: 'hermes',
    linkName: 'Hermes 大盘-QA',
    environment: 'qa',
    url: 'https://hermes-qa.example.com',
    account: null,
    remark: null,
    sortNo: 0,
    password: null,
  });
  // clearSecret=true = 显式清除：password 为空串（即使同时填了新密码，清除优先）
  assert.equal(
    buildPlatformLinkSavePayload({ ...base, clearSecret: true, password: 'ignored' }).password,
    '',
  );
  // 非空 = 重设：原样透传（密码不去首尾空白，trim 只用于判空）
  assert.equal(
    buildPlatformLinkSavePayload({ ...base, password: 'Xk9# mQ' }).password,
    'Xk9# mQ',
  );
});

test('platformLinkErrorText prefers the code text table over the fallback', () => {
  assert.equal(
    platformLinkErrorText('PLATFORM_LINK_NO_SECRET', 'some fallback'),
    '该条目未登记密码',
  );
  assert.equal(
    platformLinkErrorText('PLATFORM_LINK_INVALID_URL', '后端安全归因文案'),
    '链接地址仅支持 http/https，请检查后重试',
  );
});

test('platformLinkErrorText passes through bounded Chinese fallback only', () => {
  const withinLimit = '操'.repeat(60); // 精确 60 字，边界内透传
  assert.equal(platformLinkErrorText('xx', withinLimit), withinLimit);
  const beyondLimit = '操'.repeat(61); // 精确 61 字，超界不透传
  assert.equal(
    platformLinkErrorText('xx', beyondLimit),
    '操作未能完成，请检查网络后重试',
  );
  // 纯英文 fallback 不透传（axios 网络层原文纪律）
  assert.equal(
    platformLinkErrorText('xx', 'some english fallback'),
    '操作未能完成，请检查网络后重试',
  );
});

test('platformLinkErrorText attributes unknown codes with the domain code shape', () => {
  assert.equal(
    platformLinkErrorText('SOME_UNKNOWN_CODE', undefined),
    '操作未能完成（未知状态：SOME_UNKNOWN_CODE）',
  );
  // 口径对齐 apiError.ts DOMAIN_CODE_PATTERN：字母开头、总长 2-64，
  // 2 字符字母码可归因（旧口径 {3,64} 会漏掉）
  assert.equal(
    platformLinkErrorText('AB', undefined),
    '操作未能完成（未知状态：AB）',
  );
  // 数字开头不合法，不归因，落通用兜底
  assert.equal(
    platformLinkErrorText('1AB', undefined),
    '操作未能完成，请检查网络后重试',
  );
});

test('platformLinkErrorText falls back to the generic hint when nothing matches', () => {
  assert.equal(
    platformLinkErrorText('', ''),
    '操作未能完成，请检查网络后重试',
  );
  assert.equal(
    platformLinkErrorText('  ', undefined),
    '操作未能完成，请检查网络后重试',
  );
});

test('platformLinkErrorText pins the domain-code regex upper bound at 64 chars', () => {
  // 钉死正则 {1,63} 上界：64 字符总长可归因、65 不可
  assert.equal(
    platformLinkErrorText('A'.repeat(64), undefined),
    `操作未能完成（未知状态：${'A'.repeat(64)}）`,
  );
  assert.equal(
    platformLinkErrorText('A'.repeat(65), undefined),
    '操作未能完成，请检查网络后重试',
  );
});

const pad2 = (n: number) => String(n).padStart(2, '0');
const localMdHm = (iso: string) => {
  const d = new Date(iso);
  return `${pad2(d.getMonth() + 1)}-${pad2(d.getDate())} ${pad2(d.getHours())}:${pad2(d.getMinutes())}`;
};

test('formatPlatformLinkUpdatedAt renders same-year timestamps without the year', () => {
  const iso = '2026-08-11T02:00:00Z';
  // 期望值用同一 Date 的本地分量推导，断言与运行环境时区无关
  assert.equal(formatPlatformLinkUpdatedAt(iso, new Date(2026, 0, 1)), localMdHm(iso));
});

test('formatPlatformLinkUpdatedAt keeps the year for cross-year timestamps', () => {
  const iso = '2025-06-30T16:00:00Z';
  const expected = `${new Date(iso).getFullYear()}-${localMdHm(iso)}`;
  assert.equal(formatPlatformLinkUpdatedAt(iso, new Date(2026, 0, 1)), expected);
});

test('formatPlatformLinkUpdatedAt returns empty string for null/blank/invalid input', () => {
  assert.equal(formatPlatformLinkUpdatedAt(null), '');
  assert.equal(formatPlatformLinkUpdatedAt(''), '');
  assert.equal(formatPlatformLinkUpdatedAt('not-a-date'), '');
});

test('groupPlatformLinks returns an empty array for empty input', () => {
  assert.deepEqual(groupPlatformLinks([]), []);
});
