// K2F（2026-11-21）写路径四步走的纯函数层 spec：configPublishFlow。
//
// 为什么直接 import 纯函数：组件文件 import 了 antd 组件树，node:test 无浏览器环境
// （diffView/groupDiff/contentValidator spec 同款裁决）。这里钉的判据都是「写路径」
// 的安全阀：校验门拦不拦、冲突态会不会被伪装成网络错误、回执坐标会不会 undefined、
// 草稿 diff 的 +/−/~ 计数与行号准不准——写错的表现都是「该拦没拦」或「静默错发」。
import assert from 'node:assert/strict';
import test from 'node:test';
import {
  canPublish,
  canEnterPublishConfirm,
  contentChanged,
  createRemoteSnapshot,
  diffDraftAgainstRemote,
  nextPublishStep,
  normalizePublishReceipt,
  publishBlockNotice,
  resolvePublishStep,
  summarizeDraftDiff,
  DIFF_LCS_LINE_LIMIT,
} from '../src/features/config-center/configPublishFlow.ts';
import type { ContentIssue } from '../src/features/config-center/contentValidator.ts';

const issue = (level: ContentIssue['level'], line = 1): ContentIssue => ({ level, line, message: 'x' });

/* ── 校验门 ─────────────────────────────────────────────────────────── */

test('canPublish：无 error 级问题才放行（warn/info 是建议不是事故，不拦）', () => {
  assert.equal(canPublish([]), true);
  assert.equal(canPublish([issue('warn'), issue('info')]), true);
  assert.equal(canPublish([issue('warn'), issue('error', 3)]), false);
});

test('canEnterPublishConfirm：内容已变 且 过校验门，缺一不可', () => {
  assert.equal(canEnterPublishConfirm({ contentChanged: true, issues: [] }), true);
  // 没改就发是无效请求（还会白推一版历史）——必须拦
  assert.equal(canEnterPublishConfirm({ contentChanged: false, issues: [] }), false);
  // 有 error：改了也不许发
  assert.equal(canEnterPublishConfirm({ contentChanged: true, issues: [issue('error')] }), false);
});

test('contentChanged：严格不等即语义不等（textarea 不改行尾符）', () => {
  assert.equal(contentChanged('a=1\n', 'a=1\n'), false);
  assert.equal(contentChanged('a=1\n', 'a=2\n'), true);
  assert.equal(contentChanged('', ''), false);
});

/* ── 步骤状态机 ─────────────────────────────────────────────────────── */

test('状态机单向三步：edit→preview→publish，publish 无后继（不许跳步成环）', () => {
  assert.equal(nextPublishStep('edit'), 'preview');
  assert.equal(nextPublishStep('preview'), 'publish');
  assert.equal(nextPublishStep('publish'), null);
});

test('resolvePublishStep：UI 布尔态映射步骤（确认弹层优先于对比开关）', () => {
  assert.equal(resolvePublishStep({ diffOpen: false, confirmOpen: false }), 'edit');
  assert.equal(resolvePublishStep({ diffOpen: true, confirmOpen: false }), 'preview');
  assert.equal(resolvePublishStep({ diffOpen: true, confirmOpen: true }), 'publish');
});

/* ── ETag 持有态 ────────────────────────────────────────────────────── */

test('createRemoteSnapshot：原文/ETag/时刻三件套齐全，ETag 可为 null（旧网关无此头）', () => {
  const snap = createRemoteSnapshot('a=1', '"abc"');
  assert.equal(snap.content, 'a=1');
  assert.equal(snap.etag, '"abc"');
  assert.ok(Number.isFinite(snap.fetchedAtEpochMs));
  assert.equal(createRemoteSnapshot('a=1', null).etag, null);
});

/* ── 冲突文案归一 ───────────────────────────────────────────────────── */

test('publishBlockNotice：409 冲突给「重取远端」出口，refetchable=true', () => {
  const notice = publishBlockNotice('PUBLISH_CONFLICT');
  assert.match(notice.title, /409/);
  assert.match(notice.description, /重新拉取远端/);
  assert.equal(notice.refetchable, true);
});

test('publishBlockNotice：生产拒发说人话——宿主开 allow-publish-production，不是权限问题', () => {
  const notice = publishBlockNotice('PRODUCTION_PUBLISH_FORBIDDEN');
  assert.match(notice.description, /allow-publish-production/);
  assert.equal(notice.refetchable, false);
});

test('publishBlockNotice：未知错误不冒充冲突（重取动作无意义）', () => {
  const notice = publishBlockNotice(null);
  assert.notEqual(notice.title, publishBlockNotice('PUBLISH_CONFLICT').title);
  assert.equal(notice.refetchable, false);
});

/* ── 发布回执归一 ───────────────────────────────────────────────────── */

test('normalizePublishReceipt：坐标缺省回落请求参数，数值/空串防御', () => {
  const coords = { namespaceId: 'qa', group: 'DEFAULT_GROUP', dataId: 'app.properties' };
  const full = normalizePublishReceipt(
    { namespaceId: 'qa', group: 'DEFAULT_GROUP', dataId: 'app.properties', md5: 'd41d8', publishedAtEpochMs: 1732195200000 },
    coords,
  );
  assert.deepEqual(full, { namespaceId: 'qa', group: 'DEFAULT_GROUP', dataId: 'app.properties', md5: 'd41d8', publishedAtEpochMs: 1732195200000 });
  // 旧网关只回 md5：坐标回落请求参数而不是 undefined（渲染层不炸）
  const partial = normalizePublishReceipt({ md5: 'd41d8' }, coords);
  assert.equal(partial.namespaceId, 'qa');
  assert.equal(partial.group, 'DEFAULT_GROUP');
  assert.equal(partial.dataId, 'app.properties');
  // 空/null 体不炸：publishedAtEpochMs 归 0（展示层按「时间未知」降级，不编造）
  const empty = normalizePublishReceipt(null, coords);
  assert.equal(empty.publishedAtEpochMs, 0);
  assert.equal(empty.md5, '');
});

/* ── 草稿 vs 远端 本地 diff ─────────────────────────────────────────── */

test('diffDraftAgainstRemote：内容一致 → 全 EQUAL，summarize 判 identical', () => {
  const lines = diffDraftAgainstRemote('a=1\nb=2', 'a=1\nb=2');
  assert.ok(lines.every((line) => line.kind === 'EQUAL'));
  const summary = summarizeDraftDiff(lines);
  assert.deepEqual({ added: summary.added, removed: summary.removed, changed: summary.changed }, { added: 0, removed: 0, changed: 0 });
  assert.equal(summary.identical, true);
});

test('diffDraftAgainstRemote：改一行 → 一行 CHANGED（不是一删一增），行号并排', () => {
  const lines = diffDraftAgainstRemote('a=1\nb=2\nc=3', 'a=1\nb=9\nc=3');
  const changed = lines.filter((line) => line.kind === 'CHANGED');
  assert.equal(changed.length, 1);
  assert.equal(changed[0].leftNumber, 2);
  assert.equal(changed[0].rightNumber, 2);
  assert.equal(changed[0].left, 'b=2');
  assert.equal(changed[0].right, 'b=9');
  const summary = summarizeDraftDiff(lines);
  assert.deepEqual({ added: summary.added, removed: summary.removed, changed: summary.changed }, { added: 0, removed: 0, changed: 1 });
});

test('diffDraftAgainstRemote：纯增/纯删的行号与 null 侧（该侧没有这行）', () => {
  // 纯增：尾部加两行 → ADDED 行 leftNumber=0/left=null
  const added = diffDraftAgainstRemote('a=1', 'a=1\nx=2\ny=3');
  assert.deepEqual(added.filter((l) => l.kind === 'ADDED').map((l) => [l.leftNumber, l.rightNumber, l.left, l.right]), [
    [0, 2, null, 'x=2'],
    [0, 3, null, 'y=3'],
  ]);
  // 纯删：删中间行 → REMOVED 行 rightNumber=0/right=null
  const removed = diffDraftAgainstRemote('a=1\nb=2\nc=3', 'a=1\nc=3');
  const rm = removed.filter((l) => l.kind === 'REMOVED');
  assert.equal(rm.length, 1);
  assert.equal(rm[0].leftNumber, 2);
  assert.equal(rm[0].rightNumber, 0);
  assert.equal(rm[0].right, null);
});

test('diffDraftAgainstRemote：CRLF 与 LF 行尾差异不算差异（对比判定不受行尾符干扰）', () => {
  const lines = diffDraftAgainstRemote('a=1\r\nb=2\r\n', 'a=1\nb=2\n');
  assert.equal(summarizeDraftDiff(lines).identical, true);
});

test('diffDraftAgainstRemote：跨位插入不误报 CHANGED（LCS 对齐而非同位对齐）', () => {
  // 在头部插入一行：a=1/b=2 各自对上（EQUAL），新行 ADDED——朴素同位对齐会把
  // 三行全报 CHANGED，LCS 不会。
  const lines = diffDraftAgainstRemote('a=1\nb=2', 'new=0\na=1\nb=2');
  const summary = summarizeDraftDiff(lines);
  assert.equal(summary.added, 1);
  assert.equal(summary.changed, 0);
  assert.equal(summary.removed, 0);
  const addedLine = lines.find((line) => line.kind === 'ADDED');
  assert.equal(addedLine?.right, 'new=0');
  assert.equal(addedLine?.rightNumber, 1);
});

test('diffDraftAgainstRemote：超长配置降级朴素对齐（不跑 4000² LCS），语义仍完整', () => {
  const big = Array.from({ length: DIFF_LCS_LINE_LIMIT + 1 }, (_, i) => `k${i}=v${i}`).join('\n');
  // 尾部加一行 + 改首行
  const draft = `k0=changed\n${big.split('\n').slice(1).join('\n')}\nextra=1`;
  const lines = diffDraftAgainstRemote(big, draft);
  const summary = summarizeDraftDiff(lines);
  assert.equal(summary.added, 1);
  assert.equal(summary.changed, 1);
  assert.equal(summary.removed, 0);
});
