import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { stripComments } from './helpers/sourceText.ts';

import { draftToStored, readScopedDraft, redactDraftJson } from '../src/hooks/useScopedDraft.ts';

/**
 * useScopedDraft（React 版草稿三件套之一）的机器守卫（2026-11-19）。
 *
 * <p>对标 ES 控制台法则 12/13：草稿让「排障现场」活过刷新（法则 12 的实损），
 * 凭据样值永不落盘（法则 13）。hook 本体是 React 状态（本仓测试不引渲染器），
 * 所以纯逻辑（掩埋正则 / 深比较清除 / restored 语义）抽成纯函数在这里直接测，
 * 生命周期契约（挂载读一次、此后只写不读）用源码文本断言钉住。
 * 页面接线（五项筛选吃草稿 + DraftBadge 在场）由 mcpAccessPageContract.test.ts 守。
 */

const hookSource = stripComments(readFileSync(new URL('../src/hooks/useScopedDraft.ts', import.meta.url), 'utf8'));
const semanticTagSource = stripComments(readFileSync(new URL('../src/components/SemanticTag.tsx', import.meta.url), 'utf8'));
const badgeSource = semanticTagSource.slice(semanticTagSource.indexOf('export function DraftBadge'));

const FILTERS_DEFAULT = { keyword: '', window: 'all', status: 'all', minMs: 0, keyId: '' };

test('掩埋：password/secret/token/api[-_]key 样键的值写盘前替换为 ***', () => {
  const masked = redactDraftJson('{"password":"p@ss","token":"tk-1","api_key":"k1","api-key":"k2","secret":"s1"}');
  assert.equal(masked, '{"password":"***","token":"***","api_key":"***","api-key":"***","secret":"***"}');
});

test('掩埋只咬凭据样键：普通键原样保留，前后缀凭据键也咬', () => {
  const raw = '{"keyword":"connection refused","window":"24h","minMs":500}';
  assert.equal(redactDraftJson(raw), raw);
  // 键名大小写不敏感 + 子串命中：dbPassword / API_KEY 这类前后缀键正是最该咬的
  assert.equal(
    redactDraftJson('{"dbPassword":"x","API_KEY":"y"}'),
    '{"dbPassword":"***","API_KEY":"***"}',
  );
  // 宁枉勿纵的边界：tokenize 含 token 子串也会被掩——错掩代价是草稿里多一个 ***，
  // 漏掩代价是凭据落盘；本仓草稿形状里没有合法的 token* 键（钉住语义，改需评审）
  assert.equal(redactDraftJson('{"tokenize":"abc"}'), '{"tokenize":"***"}');
});

test('掩埋发生在写盘前：draftToStored 落的是已掩埋的 JSON（明文永不落盘）', () => {
  const stored = draftToStored(JSON.stringify({ keyword: '', window: '1h', status: 'all', minMs: 0, keyId: '', password: 'live-secret' }), JSON.stringify(FILTERS_DEFAULT));
  assert.ok(stored != null, '与默认不同的草稿应当落盘');
  assert.match(stored as string, /"password":"\*\*\*"/, '落盘内容里 password 值没被掩埋');
  assert.ok(!(stored as string).includes('live-secret'), '明文凭据落了盘（法则 13 失守）');
});

test('深比较清除：回写值与默认序列化相等 → 不落盘（null = 等价清除，不留陈稿）', () => {
  // 键序不同的等价对象：默认常量键序固定，深比较以序列化口径为准
  assert.equal(draftToStored(JSON.stringify(FILTERS_DEFAULT), JSON.stringify(FILTERS_DEFAULT)), null);
  // 清空筛选后的现场就是默认 → 陈稿必须被清掉，否则下次刷新「清空」会被恢复回来
  assert.equal(draftToStored(JSON.stringify({ keyword: '', window: 'all', status: 'all', minMs: 0, keyId: '' }), JSON.stringify(FILTERS_DEFAULT)), null);
});

test('restored 语义（盘上恢复）：恢复过且≠默认才亮，等于默认不亮', () => {
  // 盘上没有 → 默认值 + 不亮
  const empty = readScopedDraft(null, FILTERS_DEFAULT);
  assert.deepEqual(empty.value, FILTERS_DEFAULT);
  assert.equal(empty.restored, false);
  // 恢复了非默认草稿 → 值吃草稿 + 亮
  const restored = readScopedDraft(JSON.stringify({ ...FILTERS_DEFAULT, window: '24h', minMs: 500 }), FILTERS_DEFAULT);
  assert.equal(restored.value.window, '24h');
  assert.equal(restored.value.minMs, 500);
  assert.equal(restored.restored, true);
  // 恢复的恰好是默认（深比较相等）→「恢复了一个默认值」不叫恢复，不亮
  const restoredDefault = readScopedDraft(JSON.stringify(FILTERS_DEFAULT), FILTERS_DEFAULT);
  assert.equal(restoredDefault.restored, false);
});

test('restored 语义（坏值回落）：JSON 坏 / 形状对不上默认时回落默认且不亮', () => {
  const broken = readScopedDraft('{"window":"24h",,}', FILTERS_DEFAULT);
  assert.deepEqual(broken.value, FILTERS_DEFAULT);
  assert.equal(broken.restored, false);
  // 对象草稿读出标量（键空间被别的东西占用/手改过）：当坏值处理
  const scalar = readScopedDraft('123', FILTERS_DEFAULT);
  assert.deepEqual(scalar.value, FILTERS_DEFAULT);
  assert.equal(scalar.restored, false);
});

test('生命周期契约：挂载读一次（useState 惰性初始化里读），此后只写不读', () => {
  // 读只允许出现在挂载初始化里：异步回填后再读会覆盖用户刚改的内容
  assert.match(hookSource, /useState\(\(\) => \{[\s\S]{0,200}?readScopedDraft\(sessionStorage\.getItem\(storageKey\), defaultValue\)/, '草稿读取不在挂载惰性初始化里');
  // setValue 里只有写（setItem/removeItem），不允许再 getItem
  const setValueBlock = /const setValue = useCallback\(([\s\S]*?)\n  \}, \[storageKey, initial\]\);/.exec(hookSource)?.[1] ?? '';
  assert.ok(setValueBlock, '找不到 setValue 定义');
  assert.ok(!setValueBlock.includes('getItem'), 'setValue 里出现了回读——违反「此后只写不读」');
  // 用户 set 置 false 的语义 + 回声守卫（播种同步/StrictMode 双跑不误杀徽标）
  assert.match(hookSource, /setRestored\(\(prev\) => \(json === initial\.json \? prev : false\)\);/, '缺「真实变更才撤徽标」的回声守卫');
  // 键空间约定：与偏好键空间分离的独立前缀
  assert.match(hookSource, /const DRAFT_KEY_PREFIX = 'infra\.draft\.v1';/, '草稿键前缀不是 infra.draft.v1');
});

test('DraftBadge 契约：收编进 SemanticTag、restored 才渲染、纯展示不持状态、样式在统一表样式中定义', () => {
  assert.match(badgeSource, /if \(!restored\) return null;/, '徽标没有按 restored 条件渲染');
  assert.match(badgeSource, /<SemanticTag tone="neutral" className="infra-draft-badge">/, '徽标未复用 SemanticTag 单源');
  assert.match(badgeSource, /已恢复上次筛选/, '徽标文案不是「已恢复上次筛选」');
  assert.match(badgeSource, /onClick=\{onClear\}/, '✕ 没有接 onClear 回调（清稿动作应归调用方）');
  assert.ok(!badgeSource.includes('useState'), 'DraftBadge 应为纯展示组件，不持有内部状态');
  const tableCss = readFileSync(new URL('../src/styles/console-table.css', import.meta.url), 'utf8');
  assert.match(tableCss, /\.infra-draft-badge\s*\{/, 'console-table.css 缺少 .infra-draft-badge 样式定义');
});
