// 表格排序能力单源守卫（2026-12-02）。
//
// <h3>为什么要守卫</h3> 同一引擎两个入口曾排序能力不对等：`sortKind` 只在声明式
// `ConsoleTable` 里被消费，而 `ConsoleTableSurface`（配置四面板/审计/监听者等宿主）
// 走 antd 原生列根本读不到——用户在这些表上点表头没有排序，是「表格交互未统一」
// 的实际病灶。现在 Surface 也读 `sortKind`/`sortValue`，两入口同一套判据（三态
// 循环 + 首点方向按 kind + aria-sort 三态），这里钉住「能力对等」与「不许自拼」。
//
// <h3>判据</h3>
// ① Surface 必须声明并消费 sortKind/sortValue；aria-sort 三态映射两条路径都有。
// ② 宿主不许再手写 sorter/sortDirections/sortOrder（自拼排序即第二套语义）。
// ③ 配置四面板：时间/状态/文本列必须带 sortKind（数据多时快速定位）。
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import test from 'node:test';
import { fileURLToPath } from 'node:url';
import { stripComments } from './helpers/sourceText.ts';

const here = path.dirname(fileURLToPath(import.meta.url));
const SRC = path.resolve(here, '../src');
const read = (rel: string) => stripComments(fs.readFileSync(path.join(SRC, rel), 'utf8'));

test('两入口排序能力对等：Surface 读 sortKind/sortValue + aria-sort 三态（两条路径）', () => {
  const engine = read('components/table/ConsoleTable.tsx');
  assert.match(engine, /sortKind\?: SortKind;/, 'ConsoleTableColumn 缺 sortKind');
  assert.match(engine, /export type ConsoleSurfaceColumn<Row>[\s\S]{0,200}?sortKind\?: SortKind;/, 'Surface 列类型缺 sortKind（能力不对等的根因）');
  assert.match(engine, /surfaceSortKind/, 'Surface 未消费 sortKind');
  /* 2026-12-02 收编后：三态映射只允许存在一份（在 Surface），声明式经 surfaceColumns
     把 sortKind/sortOrder/sortExternal 委托下去即获得同一能力。故改为「唯一映射 +
     链路完整 + 禁止第二处」——比数出现两次更严：出现两次反而判失败（那就是重复实现回潮）。 */
  assert.match(
    engine,
    /'aria-sort': order === 'ascend' \? 'ascending' : order === 'descend' \? 'descending' : 'none'/,
    'Surface 缺三态 aria-sort 映射（ascending/descending/none）',
  );
  const tri = (engine.match(/'none'/g) ?? []).length;
  assert.equal(tri, 1, `三态映射必须唯一在 Surface（实得 ${tri} 处）——第二处即重复实现回潮`);
  assert.match(
    engine,
    /const surfaceColumns = useMemo<ConsoleSurfaceColumn<Row>\[\]>[\s\S]{0,1200}?sortOrder:/,
    '声明式未把 sortOrder 经 surfaceColumns 委托给 Surface（能力对等的唯一通路断了）',
  );
  assert.match(
    engine,
    /const surfaceColumns = useMemo<ConsoleSurfaceColumn<Row>\[\]>[\s\S]{0,1200}?sortExternal: true/,
    '声明式未声明 sortExternal（数据已在本层排好，不该再让 antd 二次比较）',
  );
  assert.match(engine, /consoleSortIcon/, '排序图标必须走 tableKit 单源');
});

test('宿主不许自拼排序：sortDirections/sortOrder 只许在引擎里出现', () => {
  // 白名单（合法写法）：tableKit 是排序工厂本身；连接/资源两张主表是**受控排序**
  // （sortOrder 由宿主状态/URL 驱动，不是本地三态），该路径本就不走 sortKind。
  const whitelist = new Set([
    'components/console/tableKit.tsx',
    'features/connections/connectionColumns.tsx',
    'pages/ConnectionsPage.tsx',
    'pages/ResourceLocatorPage.tsx',
  ]);
  const offenders: string[] = [];
  const walk = (dir: string): string[] => {
    const out: string[] = [];
    for (const name of fs.readdirSync(dir)) {
      const full = path.join(dir, name);
      if (fs.statSync(full).isDirectory()) out.push(...walk(full));
      else if (/\.tsx?$/.test(name) && !name.endsWith('.d.ts')) out.push(full);
    }
    return out;
  };
  for (const full of walk(SRC)) {
    const rel = path.relative(SRC, full).replace(/\\/g, '/');
    if (rel === 'components/table/ConsoleTable.tsx' || whitelist.has(rel)) continue;
    const src = stripComments(fs.readFileSync(full, 'utf8'));
    if (/sortDirections\s*:|sortOrder\s*:/.test(src)) offenders.push(rel);
  }
  assert.deepEqual(offenders, [], `手写排序态回潮（列声明 sortKind 即可）：${offenders.join(', ')}`);
});

test('配置四面板：时间/状态/文本列带 sortKind（数据多时可排序定位）', () => {
  const cases: Array<[string, RegExp]> = [
    ['features/config-center/ConfigHistoryPanel.tsx', /key: 'version'[\s\S]{0,200}?sortKind: 'time'/],
    ['features/config-center/ConfigListenersPanel.tsx', /key: 'status'[\s\S]{0,200}?sortKind: 'status'/],
    ['features/config-center/ConfigPublishAuditPanel.tsx', /key: 'at'[\s\S]{0,200}?sortKind: 'time'/],
    ['features/config-center/ConfigReferencingResourcesPanel.tsx', /key: 'name'[\s\S]{0,200}?sortKind: 'text'/],
  ];
  for (const [rel, re] of cases) {
    assert.match(read(rel), re, `${rel}：列缺 sortKind`);
  }
});
