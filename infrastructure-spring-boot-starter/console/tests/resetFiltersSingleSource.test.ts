import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import test from 'node:test';
import { fileURLToPath } from 'node:url';
import { stripComments } from './helpers/sourceText.ts';

/**
 * 「清除全部筛选」动作单源守卫（2026-12-03）。
 *
 * <p>事故现场：同一动作在 12 处有多种文案（清除筛选 / 清空筛选 / 清除全部筛选 /
 * 重置筛选 / 清除过滤 / 清除搜索，后两种在 2026-12-03 收编时补入）与三种形态
 * （默认钮+清除图标 / 默认小钮 / text·link 文字钮）。
 * 用户无法确认「清除」是否连关键词一起清（实际都清）。资源中心早已定口径
 * 「全站同一动作同一词——清除全部筛选」，但其余页仍是各写一份。</p>
 *
 * <p>判据：产品代码里除 components/console/ResetFiltersButton.tsx 外，任何
 * `<Button>` 元素体内不得出现 `清除筛选` / `清空筛选` / `清除全部筛选` / `重置筛选`。
 * 单维度清空（「清除来源筛选」）不在此列。</p>
 */
const here = path.dirname(fileURLToPath(import.meta.url));
const SRC = path.resolve(here, '../src');

const RESET_LABEL = /(清除筛选|清空筛选|清除全部筛选|重置筛选|清除过滤|清空过滤|清除搜索|清空搜索|清筛选)/;
const BUTTON_ELEMENT = /<Button\b[\s\S]{0,600}?<\/Button>/g;

const listSources = (): string[] => fs.readdirSync(SRC, { recursive: true })
  .map((p) => String(p).replace(/\\/g, '/'))
  .filter((p) => p.endsWith('.tsx'));

const handwrittenResets = (source: string): string[] => {
  const found: string[] = [];
  for (const match of source.matchAll(BUTTON_ELEMENT)) {
    if (RESET_LABEL.test(match[0])) {
      found.push(match[0].replace(/\s+/g, ' ').slice(0, 120));
    }
  }
  return found;
};

test('「清除全部筛选」只允许 ResetFiltersButton 渲染', () => {
  const offenders: string[] = [];
  for (const rel of listSources()) {
    if (rel === 'components/console/ResetFiltersButton.tsx') continue;
    const src = stripComments(fs.readFileSync(path.join(SRC, rel), 'utf8'));
    for (const block of handwrittenResets(src)) {
      offenders.push(`${rel} :: ${block}`);
    }
  }
  assert.deepEqual(offenders, [], `手写重置筛选钮回潮（改用 components/console/ResetFiltersButton）：\n${offenders.join('\n')}`);
});

test('ResetFiltersButton 契约：唯一文案 + 两档形态 + 图标只在一处', () => {
  const src = fs.readFileSync(path.join(SRC, 'components/console/ResetFiltersButton.tsx'), 'utf8');
  assert.match(src, /清除全部筛选/, '缺统一文案');
  assert.match(src, /variant\?: 'action' \| 'quiet';/, '缺两档形态');
  assert.match(src, /icon=\{<ClearOutlined \/>\}/, 'action 档缺清除图标');
  assert.match(src, /type="text"/, 'quiet 档不是 text 钮');
});

test('守卫带牙：手写 <Button>清空筛选</Button> 必须被抓到（负向对照）', () => {
  const legacy = '<Button size="small" onClick={go}>清空筛选</Button>';
  assert.equal(handwrittenResets(legacy).length, 1);
  assert.equal(handwrittenResets('<Button size="small" onClick={go}>清除搜索</Button>').length, 1);
});

test('Sources 筛选态工具栏常驻清除入口（恢复路径不能只在空态）', () => {
  const src = stripComments(fs.readFileSync(path.join(SRC, 'pages/SourcesPage.tsx'), 'utf8'));
  const block = /normalizedSourceQuery \? \([\s\S]{0,700}?\) : null/.exec(src)?.[0] ?? '';
  assert.match(block, /sources-dir-find-count/, '筛选态缺命中计数');
  assert.match(block, /<ResetFiltersButton variant="quiet"/, '筛选态工具栏缺清除全部筛选（有命中时没有显式恢复路径）');
});

test('MCP 密钥台账：工具栏常驻清除 + 空态区分无数据与筛选归零', () => {
  const src = stripComments(fs.readFileSync(path.join(SRC, 'pages/McpAccessPage.tsx'), 'utf8'));
  const row = /ariaLabel="按名称、前缀或归属搜索密钥"[\s\S]{0,2000}?<\/div>/.exec(src)?.[0] ?? '';
  assert.match(row, /<ResetFiltersButton[\s\S]{0,200}?variant="quiet"/, '筛选行缺常驻清除入口');
  assert.match(row, /keyStatusFilter !== 'all'/, '筛选行清除入口条件漏了状态筛选');
  const empty = /emptyText=\{keys\.length === 0 \? \([\s\S]{0,1600}?<\/EmptyState>\s*\)\}/.exec(src)?.[0] ?? '';
  assert.match(empty, /还没有任何 key/, '零数据空态文案缺失');
  assert.match(empty, /没有符合当前条件的密钥/, '筛选归零空态未与「还没有任何 key」区分');
  assert.match(empty, /<ResetFiltersButton[\s\S]{0,240}?setKeyStatusFilter\('all'\)/, '空态缺清除入口或漏清状态筛选');
});

test('MCP 工具目录：读写筛选参与空态并且可一次清除', () => {
  const src = stripComments(fs.readFileSync(path.join(SRC, 'pages/McpAccessPage.tsx'), 'utf8'));
  const row = /ariaLabel="按工具名或动作名过滤工具"[\s\S]{0,1600}?<\/div>/.exec(src)?.[0] ?? '';
  assert.match(row, /<ResetFiltersButton[\s\S]{0,200}?variant="quiet"/, '工具筛选行缺常驻清除入口');
  assert.match(row, /setToolFilter\('all'\)/, '清除入口漏清读写筛选');
  const tableEmpty = /emptyText=\{tools\.length === 0 \? \([\s\S]{0,900}?<\/EmptyState>\s*\)\}/.exec(src)?.[0] ?? '';
  assert.match(tableEmpty, /toolFilter === 'readonly'/, '表格空态未把读写筛选纳入文案判断');
  assert.match(tableEmpty, /<ResetFiltersButton[\s\S]{0,180}?setToolFilter\('all'\)/, '表格空态缺统一清除入口');
  const detailEmpty = /description=\{toolKeyword\.trim\(\)[\s\S]{0,700}?toolFilter !== 'all'[\s\S]{0,500}?<\/EmptyState>/.exec(src)?.[0] ?? '';
  assert.match(detailEmpty, /toolFilter !== 'all'/, '详情区空态未把读写筛选纳入判断');
  assert.match(detailEmpty, /<ResetFiltersButton/, '详情区空态缺统一清除入口');
});

test('平台链接：工具栏与空态共用统一清除入口（词 + 环境）', () => {
  const src = stripComments(fs.readFileSync(path.join(SRC, 'pages/PlatformLinksPage.tsx'), 'utf8'));
  const toolbar = /keyword\.trim\(\) \|\| envFilter \? \([\s\S]{0,500}?\) : null/.exec(src)?.[0] ?? '';
  assert.match(toolbar, /<ResetFiltersButton[\s\S]{0,200}?variant="quiet"/, '工具栏缺常驻清除入口');
  assert.match(toolbar, /setEnvFilter\(''\)/, '清除入口漏清环境筛选');
  assert.match(toolbar, /platform-links-reset-quiet/, '清除入口未包窄档隐藏壳');
  const empty = /没有匹配\$\{[\s\S]{0,1600}?<\/EmptyState>/.exec(src)?.[0] ?? '';
  assert.match(empty, /<ResetFiltersButton/, '空态仍是手写清除钮');
});

test('平台链接窄档：次级清除入口隐藏且页头收缩链完整', () => {
  const css = fs.readFileSync(path.join(SRC, 'styles/platform-links.css'), 'utf8');
  assert.match(css, /\.platform-links-reset-quiet \{[\s\S]{0,40}?display: none;/, '窄档未隐藏次级清除入口');
  assert.match(css, /\.page-masthead-aside > \.ant-space \{[\s\S]{0,80}?min-width: 0;/, 'aside 内层 Space 不可收缩（新增钮会被推出视口）');
});

test('配置中心工具栏常驻清除入口，且覆盖内容检索两状态', () => {
  const src = stripComments(fs.readFileSync(path.join(SRC, 'pages/ConfigCenterPage.tsx'), 'utf8'));
  const block = /keyword\.trim\(\) \|\| contentKeyword\.trim\(\)[\s\S]{0,900}?\) : null\}/.exec(src)?.[0] ?? '';
  assert.match(block, /<ResetFiltersButton/, '工具栏缺常驻清除入口');
  for (const call of [
    "setKeyword('')",
    "setContentKeyword('')",
    'setContentSearchGroup(null)',
    "setGroupFilter('')",
    'setXnsNamespaceFilter([])',
    'setXnsPrefixFilter({})',
  ]) {
    assert.ok(block.includes(call), `清除入口漏清 ${call}`);
  }
});
