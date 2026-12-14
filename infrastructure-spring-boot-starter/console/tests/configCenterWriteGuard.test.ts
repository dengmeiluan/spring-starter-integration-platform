// 2026-11-21 写侧闭环·写卫兵 spec：public 红线文案、写侧预判、public 命名空间判据、
// 最近变更列的排序与相对时间。判据直接 import 纯函数（configCenterEditFlow 同款裁决
// ——组件 import 链碰 antd 就测不了）。这些是「用户红线」的前端镜像：
// public 禁写的入口置灰、文案说清「无开关可放行」、排序不把「没给时间」冒充新/旧。
import assert from 'node:assert/strict';
import test from 'node:test';
import { readFileSync } from 'node:fs';
import {
  isPublicNamespaceShape,
  publishBlockNotice,
  writePrecheckNotice,
} from '../src/features/config-center/configPublishFlow.ts';
import { applyListSort } from '../src/features/config-center/listSort.ts';
import { formatRelativeTime } from '../src/features/config-center/history.ts';
import { stripComments } from './helpers/sourceText.ts';

const pageSrc = stripComments(
  readFileSync(new URL('../src/pages/ConfigCenterPage.tsx', import.meta.url), 'utf8'),
).replace(/\r\n/g, '\n');
const editDrawerSrc = stripComments(
  readFileSync(new URL('../src/features/config-center/ConfigEditDrawer.tsx', import.meta.url), 'utf8'),
).replace(/\r\n/g, '\n');

/* ── public 命名空间判据（三形态，与服务端 isPublicNamespace 同源） ───────── */

test('isPublicNamespaceShape：空串 / 字面 public / 显示名 public 三形态都认', () => {
  assert.equal(isPublicNamespaceShape('', null), true, '空 namespaceId（Nacos 无 tenant 默认落 public）');
  assert.equal(isPublicNamespaceShape(null, null), true);
  assert.equal(isPublicNamespaceShape('public', null), true);
  assert.equal(isPublicNamespaceShape(' PUBLIC ', null), true, '大小写不敏感、忽略首尾空白');
  assert.equal(isPublicNamespaceShape('shared-1234', 'public'), true, '显示名 public 形态');
  assert.equal(isPublicNamespaceShape('ns-qa', 'qa'), false);
  assert.equal(isPublicNamespaceShape('ns-qa', 'qa-publications'), false, '显示名仅含 public 子串不算');
});

/* ── 发布被拒文案：public 红线必须与「生产找开关」分得开 ─────────────────── */

test('publishBlockNotice：public 禁写说清「无任何开关可放行」，不引导找开关', () => {
  const notice = publishBlockNotice('PUBLIC_WRITE_FORBIDDEN');
  assert.match(notice.title, /public 命名空间严格禁止写入/);
  assert.match(notice.description, /无任何开关可放行/);
  assert.equal(notice.refetchable, false, '重取远端对这个态没有意义');
  // 与生产拒（找宿主开 allow-publish-production）必须可区分
  const production = publishBlockNotice('PRODUCTION_PUBLISH_FORBIDDEN');
  assert.notEqual(notice.title, production.title);
  assert.notEqual(notice.description, production.description);
});

test('publishBlockNotice：未知错误不冒充红线（三种态的 title 互不相等）', () => {
  const conflict = publishBlockNotice('PUBLISH_CONFLICT');
  const production = publishBlockNotice('PRODUCTION_PUBLISH_FORBIDDEN');
  const publicBan = publishBlockNotice('PUBLIC_WRITE_FORBIDDEN');
  const unknown = publishBlockNotice(null);
  const titles = [conflict.title, production.title, publicBan.title, unknown.title];
  assert.equal(new Set(titles).size, 4, '四种失败态文案必须四样，不得归并');
});

/* ── 写侧预判（打开编辑抽屉即示警，不等 403 撞了才知道） ─────────────────── */

test('writePrecheckNotice：public 给确定性禁令（文案含「无条件拒绝」）', () => {
  const notice = writePrecheckNotice({ namespaceIsPublic: true, namespaceIsProduction: false });
  assert.ok(notice, 'public 必有预判');
  assert.match(notice.title, /public 命名空间严格禁止写入/);
  assert.match(notice.description, /无条件拒绝/);
});

test('writePrecheckNotice：生产给诚实口径（开关前端不可见，以实际发布结果为准）', () => {
  const notice = writePrecheckNotice({ namespaceIsPublic: false, namespaceIsProduction: true });
  assert.ok(notice);
  assert.match(notice.description, /allow-publish-production/);
  assert.match(notice.description, /以实际发布结果为准/, '预判 ≠ 结论：不许把默认拒说成必然拒');
});

test('writePrecheckNotice：普通命名空间无预判（null，不制造噪声）', () => {
  assert.equal(writePrecheckNotice({ namespaceIsPublic: false, namespaceIsProduction: false }), null);
});

test('writePrecheckNotice：public 优先于生产（public 的生产命名空间按 public 说话）', () => {
  const notice = writePrecheckNotice({ namespaceIsPublic: true, namespaceIsProduction: true });
  assert.match(notice.title, /public/);
});

/* ── 最近变更列：排序白名单 + null 恒最后 ────────────────────────────────── */

test('applyListSort：lastModified 按时间排序，数据面没给的行恒排最后', () => {
  const rows = [
    { dataId: 'a.properties', group: 'G', format: 'PROPERTIES', lastModifiedMillis: null },
    { dataId: 'b.properties', group: 'G', format: 'PROPERTIES', lastModifiedMillis: 3000 },
    { dataId: 'c.properties', group: 'G', format: 'PROPERTIES', lastModifiedMillis: 1000 },
    { dataId: 'd.properties', group: 'G', format: 'PROPERTIES', lastModifiedMillis: 2000 },
  ];
  const asc = applyListSort(rows, { field: 'lastModified', order: 'asc' });
  assert.deepEqual(asc.map((row) => row.dataId), ['c.properties', 'd.properties', 'b.properties', 'a.properties'],
    '升序=时间早→晚，null 的 a 恒最后');
  const desc = applyListSort(rows, { field: 'lastModified', order: 'desc' });
  assert.deepEqual(desc.map((row) => row.dataId), ['b.properties', 'd.properties', 'c.properties', 'a.properties'],
    '降序=时间晚→早，null 的 a 仍最后（不知道什么时候改的不冒充新/旧）');
});

/* ── 相对时间（最近变更列的展示格式） ────────────────────────────────────── */

test('formatRelativeTime：档位与诚实回落', () => {
  const originalNow = Date.now;
  const now = new Date(2026, 5, 15, 12).getTime();
  Date.now = () => now;
  try {
  assert.equal(formatRelativeTime(now - 5_000), '刚刚');
  assert.equal(formatRelativeTime(now - 3 * 60_000), '3 分钟前');
  assert.equal(formatRelativeTime(now - 2 * 3_600_000), '2 小时前');
  assert.equal(formatRelativeTime(now - 5 * 86_400_000), '5 天前');
  // 超过 30 天回落绝对日期（相对跨度太长失去「最近」语感）
  assert.match(formatRelativeTime(now - 45 * 86_400_000), /^\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}$/);
  // 未来时间（时钟漂移）不编造负相对值，回落绝对格式
  assert.match(formatRelativeTime(now + 60_000), /^\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}$/);
  } finally {
    Date.now = originalNow;
  }
});

/* ── 红线入口接线（读源码文本，configCenterRowActions 同款裁决） ─────────── */

test('新建配置入口：public 与生产命名空间按红线置灰（canWriteConfig 门内）', () => {
  // 权限门 + 双红线置灰：public 无条件禁建（服务端拒），生产默认禁建（开关宿主侧决策）
  assert.match(
    pageSrc,
    /canWriteConfig \? \(\s*<Tooltip title=\{activeNamespaceIsPublic\s*\?\s*'public 命名空间严格禁止写入——新建配置同样被服务端无条件拒绝'\s*: activeNamespaceIsProduction/,
    '新建配置入口缺红线 tooltip（public 禁建 / 生产默认禁建的人话说明）',
  );
  assert.match(
    pageSrc,
    // 2026-12-02：「新建配置」是本页唯一主操作（每页一实心钮，与平台链接/MCP 同纪律），
    // 置灰判据不变；断言同时钉住 primary 档位。
    /<Button (?:size="small" )?type="primary" disabled=\{activeNamespaceIsPublic \|\| activeNamespaceIsProduction\} onClick=\{openCreateConfig\}>/,
    '新建配置按钮在 public/生产命名空间没有置灰，或主操作档位丢失',
  );
  // create 模式的 target 下发（编辑抽屉据此走 CREATE 哨兵 + 预判文案）
  assert.match(pageSrc, /mode: 'create',/, 'openCreateConfig 没有下发 create 模式');
});

test('编辑抽屉：CREATE 哨兵 + 草稿保护 + Tab 缩进三件接线', () => {
  // CREATE 哨兵：新建模式发布不带乐观锁 ETag 而带 CREATE（服务端跳过 CAS 直发）
  assert.match(editDrawerSrc, /baseMd5: createMode \? BASE_MD5_CREATE : remote\.etag,/, '新建模式没有发 CREATE 哨兵');
  assert.match(editDrawerSrc, /const BASE_MD5_CREATE = 'CREATE';/, 'CREATE 哨兵常量被改动');
  // 草稿保护（2026-12-07 统一走 confirmAction）：changed 且非发布中 → 关闭先过确认弹层（放弃/继续编辑）
  assert.match(editDrawerSrc, /if \(changed && !confirmOpen\) \{[\s\S]{0,160}?confirmAction\(\{[\s\S]{0,500}?okText: '放弃修改并关闭'/, '有未发布修改时关闭没有经 confirmAction 弹出放弃确认');
  assert.match(editDrawerSrc, /cancelText: '继续编辑'/, '草稿保护弹层缺「继续编辑」取消行动');
  // Tab 键缩进由 CodeMirror 6 (@codemirror/commands indentWithTab) 原生接管，不破坏撤销栈也不逃焦点
  const cmEditorSrc = readFileSync(new URL('../src/components/code/CodeMirrorEditor.tsx', import.meta.url), 'utf8');
  assert.match(editDrawerSrc, /<CodeMirrorEditor/, '编辑抽屉必须接入 CodeMirrorEditor');
  assert.match(cmEditorSrc, /indentWithTab/, 'CodeMirrorEditor 必须接入 indentWithTab 拦截 Tab 缩进');
});
