import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { fileURLToPath } from 'node:url';

/** Plan2-D2：资源中心对齐的页面契约——结构预览开关、空态双段叙事、Modal=0、行同构基础。 */

const page = readFileSync(
  new URL('../src/pages/ResourceLocatorPage.tsx', import.meta.url),
  'utf8',
);
// 深拆：资源表列装配下沉为纯工厂，名称 cell 类族等列内结构断言改读该模块源。
const cols = readFileSync(
  new URL('../src/features/resource-locator/resourceColumns.tsx', import.meta.url),
  'utf8',
);

test('结构预览：纵向列表与表格视图开关，主键/索引角标来自纯模块', () => {
  assert.match(page, /structureView === 'preview'/);
  assert.match(page, /normalizeStructureView\(String\(value\)\)/);
  assert.match(page, /structurePreviewItems\(filteredColumns, tableMetadata\?\.indexes\)/);
  assert.match(page, /infra-structure-preview-line/);
  assert.match(page, /'主键' \? 'gold' : 'blue'/);
  // 复制字段名动作在两种视图都保留
  assert.match(page, /aria-label=\{`复制字段名 \$\{item\.name\}`\}/);
});

test('展示类 Modal 保持为 0（2.0.36/47 的降级成果不许回潮）', () => {
  assert.doesNotMatch(page, /<Modal[\s>]/, '资源中心不得重新引入 Modal——展示类一律抽屉/行内展开');
  assert.match(page, /<Drawer/);
});

test('EmptyState 重写：为什么空与下一步成对出现', () => {
  // 库表空态
  assert.match(page, /目录中暂无该库的表：来源扫描尚未覆盖到这里，或该库确实没有建表/);
  assert.match(page, /下一步：在来源健康确认扫描完成后回到本页重新查看/);
  // 扫描状态空态
  assert.match(page, /暂无扫描状态：该来源还没有被任何一次来源刷新覆盖/);
  assert.match(page, /下一步：回到工具栏执行「刷新来源」/);
  // DDL 未加载空态
  assert.match(page, /下一步：无需操作，再次切回本 Tab 即会自动加载/);
  // 主列表空态（既有）：引导与动作按钮仍在
  assert.match(page, /emptyResultGuidance\(guidanceBreakdown/);
  assert.match(page, /infra-resource-empty-state-actions/);
});

test('卡片行与连接中心同构的结构基础：名称 cell/环境标签/紧凑行模式共用类族', () => {
  // 与连接中心同构的结构类（B3 后两页共用 compact/名称行/环境标签形态）
  const styles = readFileSync(
    new URL('../src/styles/resource-locator.css', import.meta.url),
    'utf8',
  );
  assert.match(cols, /infra-resource-name-cell/);
  assert.match(page, /infra-resource-env-tag|infra-resource-env/);
  assert.match(styles, /infra-structure-preview-row/);
});
