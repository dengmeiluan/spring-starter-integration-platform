import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import test from 'node:test';
import { fileURLToPath } from 'node:url';
import { stripComments } from './helpers/sourceText.ts';
import { RESOURCE_DEFAULT_COLUMNS } from '../src/features/resource-locator/resourceTablePrefs.ts';

/**
 * 2026-11-22 V21：资源 owner/备注标注（infra_resource_note）前端契约。
 *
 * 覆盖三块：
 * <ol>
 *   <li>api 层：suggest 结构化收窄的参数注入（空过滤不追加=向后兼容）与
 *       GET/PUT note 端点形态；</li>
 *   <li>渲染层（ResourceDetailPanels）：「负责人 / 备注」分节的权限门（无 config
 *       写权只读、不显编辑钮）与 inline 编辑小形态（保存/取消/失败草稿保留）；</li>
 *   <li>列体系：「负责人」列默认显示 + 列偏好可关 + 空值 '—' 弱化。</li>
 * </ol>
 * 断言方式与 resourceLocatorPageContract 同款：源码经 stripComments 后做文本断言
 * （注释里的相同字样不算数，防假绿）。
 */
const here = path.dirname(fileURLToPath(import.meta.url));

const panelsSource = stripComments(fs.readFileSync(
  path.resolve(here, '../src/components/ResourceDetailPanels.tsx'), 'utf8'));
const apiSource = stripComments(fs.readFileSync(
  path.resolve(here, '../src/api/infrastructure.ts'), 'utf8'));
const columnsSource = stripComments(fs.readFileSync(
  path.resolve(here, '../src/features/resource-locator/resourceColumns.tsx'), 'utf8'));

/**
 * 提取 ResourceNoteSection 组件全文（声明起至下一个顶层 function 声明）。
 * 非贪婪正则会截断在组件 props 类型的第一个换行+}上，这里用 indexOf 切片。
 */
const noteSectionSource = (): string => {
  const start = panelsSource.indexOf('function ResourceNoteSection');
  assert.ok(start >= 0, 'ResourceNoteSection should exist');
  const end = panelsSource.indexOf('\nfunction ', start + 1);
  return panelsSource.slice(start, end > start ? end : undefined);
};

// ---------------------------------------------------------------- api 层

test('suggest api appends structured filters only when present (backward compatible)', () => {
  // 参数注入是条件式的：两维全空不追加（与旧请求逐字一致——旧后端与旧调用方
  // 零感知）；非空才带（建议与列表过滤态同构）。
  const fn = apiSource.match(/export function suggestResources\([\s\S]*?\n\}/);
  assert.ok(fn, 'suggestResources should exist');
  assert.match(fn[0], /filters\?: \{ environments\?: string\[\]; productTypes\?: string\[\] \}/);
  assert.match(fn[0], /if \(filters\?\.environments\?\.length\) params\.environments = filters\.environments;/);
  assert.match(fn[0], /if \(filters\?\.productTypes\?\.length\) params\.productTypes = filters\.productTypes;/);
  // 适配层把 filters 透传给 suggestResources（limit 仍钉 8）
  const adapter = apiSource.match(/export function fetchResourceSuggestions\([\s\S]*?\n\}/);
  assert.ok(adapter, 'fetchResourceSuggestions should exist');
  assert.match(adapter[0], /return suggestResources\(keyword, 8, signal, filters\);/);
});

test('note api uses GET/PUT on /note with resourceKey in the query string', () => {
  // PUT 语义：目标由 URL 指定（resourceKey 进 query），body 只携带内容两字段；
  // 操作人（updated_by）由服务端取——请求体形状上就没有第三个字段。
  const get = apiSource.match(/export function getInfrastructureResourceNote\([\s\S]*?\n\}/);
  assert.ok(get, 'getInfrastructureResourceNote should exist');
  assert.match(get[0], /`\/infrastructure\/resource-locator\/note`/);
  assert.match(get[0], /params: \{ resourceKey \}/);
  const put = apiSource.match(/export function saveInfrastructureResourceNote\([\s\S]*?\n\}/);
  assert.ok(put, 'saveInfrastructureResourceNote should exist');
  assert.match(put[0], /request\.put/);
  assert.match(put[0], /\{ ownerName, note \}/);
  assert.match(put[0], /params: \{ resourceKey \}/);
});

// ---------------------------------------------------------------- 渲染层（分节）

test('owner/note section renders read-only values with em-dash placeholders', () => {
  // 缺席=null 是合法业务态：只读态经共享 KeyValueList 展示，空值以 '—' 弱化（secondary），不造默认；
  // 有值正色展示（备注保留 pre-wrap——用户写的换行是内容的一部分）。
  const section = noteSectionSource();
  assert.ok(section, 'ResourceNoteSection should exist');
  assert.match(section, /负责人 \/ 备注/);
  assert.match(section, /<KeyValueList/);
  assert.match(section, /note\.ownerName\s*\?\s*<Typography\.Text>\{note\.ownerName\}<\/Typography\.Text>/);
  assert.match(section, /note\.note\s*\?\s*<Typography\.Text style=\{\{ whiteSpace: 'pre-wrap' \}\}>\{note\.note\}<\/Typography\.Text>/);
  assert.equal((section.match(/type="secondary">—</g) ?? []).length, 2,
    '负责人与备注两行空值都要有弱化占位');
  assert.match(section, /whiteSpace: 'pre-wrap'/);
});

test('edit button is gated on canEdit; save round-trips and refreshes detail via callback', () => {
  const section = noteSectionSource();
  assert.ok(section, 'ResourceNoteSection should exist');
  // 权限门：编辑钮只在 canEdit 时渲染（无 config 写权=纯只读，后端 PUT 双权兜底）
  assert.match(section, /\{!editing && canEdit \? \(/);
  assert.match(section, /data-testid="resource-note-edit"/);
  // 保存走 PUT note：trim 后空串归 null（清空标注是合法写）
  assert.match(section, /saveInfrastructureResourceNote\(/);
  assert.match(section, /ownerDraft\.trim\(\) \|\| null/);
  assert.match(section, /noteDraft\.trim\(\) \|\| null/);
  // 成功：退出编辑态 + onNoteSaved（页面重拉 detail，分节与主表列同源同步）
  assert.match(section, /setEditing\(false\);\s*\n\s*onSaved\?\.\(\);/);
  // 失败：草稿保留（重试不必重敲），内联提示不冒充成功
  assert.match(section, /setSaveFailed\(true\);/);
  assert.match(section, /保存失败，可重试/);
  // 输入层按后端列宽先挡一轮（owner 128 / note 1024）
  assert.match(section, /maxLength=\{NOTE_OWNER_MAX_LENGTH\}/);
  assert.match(section, /maxLength=\{NOTE_TEXT_MAX_LENGTH\}/);
});

test('note section is data-driven from props, not fetched inside the renderer', () => {
  // 分节数据由页面从 detail VO 传入（catalog 级标注随 detail 到达）；渲染器不
  // 自行拉 GET note——双取会让「detail 的值」与「分节的值」出现两个真相源。
  assert.match(panelsSource, /resourceNote \? \(/);
  assert.doesNotMatch(noteSectionSource(), /getInfrastructureResourceNote/);
});

// ---------------------------------------------------------------- 列体系

test('owner is annotation detail, not a main-table column (2026-11-23 user decision)', () => {
  // 用户实报：主表多出一列「负责人」，目录 15 行全是「—」。负责人是用户标注，
  // 不是目录固有字段——主表不再给列；详情抽屉「负责人 / 备注」分节仍可查看与编辑。
  assert.equal(
    RESOURCE_DEFAULT_COLUMNS.some((column) => column.key === 'ownerName'),
    false,
    '主表列注册表不得再有 ownerName',
  );
  assert.doesNotMatch(columnsSource, /title: '负责人'/, 'resourceColumns 不得再装配负责人列');
  // 详情分节仍在（标注的查看/编辑入口没有被一起删掉）。
  assert.match(noteSectionSource(), /负责人 \/ 备注/);
  assert.match(noteSectionSource(), /note\.ownerName\s*\?\s*<Typography\.Text>\{note\.ownerName\}<\/Typography\.Text>/);
});
