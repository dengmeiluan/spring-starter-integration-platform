import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { stripComments } from './helpers/sourceText.ts';
import { RESOURCE_LOCATOR_VIEW_PERMISSION, secondaryActionsFor } from '../src/pages/commandPaletteView.ts';
import { useAuthStore } from '../src/store/auth.ts';

/**
 * 命令面板接线块（`ConnectionCommandPalette`）的语义守卫（2026-11-13 下沉时随实现搬走）。
 *
 * 两条都不是风格问题，看错一条用户就会「点出一个自己没预期的结果」：
 *
 * 1. **命令文案反映「点下去会发生什么」**，不是当前状态：
 *    `只看命中行` ⇄ `显示全部行（关闭只看命中行）`、`自动刷新：每 30 秒` ⇄ `关闭自动刷新`。
 * 2. **跳转优先用搜索 VO 自带的环境/产品**：命中连接常不在当前页 `records` 里，
 *    先查 records 会静默降级成「无条件跳转」——看起来跳了，其实筛选丢了。
 */
const source = stripComments(readFileSync(
  new URL('../src/features/connections/ConnectionCommandPalette.tsx', import.meta.url),
  'utf8',
)).replace(/\r\n/g, '\n');

test('开关类命令的文案反映「点下去会怎样」，不是当前状态', () => {
  // 2026-12-07：「只看命中行」已收编进 ConsoleTable 内置 TableSearchBar；命令面板的开关类命令为自动刷新。
  assert.match(
    source,
    /label: autoRefreshSec === 30 \? '关闭自动刷新（当前每 30 秒）' : '自动刷新：每 30 秒'/,
    '自动刷新的文案写反了——用户会点出预期外的结果',
  );
  const tableKit = stripComments(readFileSync(
    new URL('../src/components/table/ConsoleTable.tsx', import.meta.url),
    'utf8',
  ));
  assert.match(tableKit, /onlyMatches=\{searchState\.onlyMatches\}/, '表内查找「只看命中行」应由 ConsoleTable 内置承载');
});

test('跳转优先用搜索 VO 自带环境，records.find 只作兜底', () => {
  const envAssign = /const environment = item\.environment\s*\n?\s*\?\? records\.find\(/.exec(source);
  assert.ok(envAssign, '环境值必须先用 item.environment，再回查 records——顺序反了会静默丢筛选');
});

test('空态命令面完整：四种导出 + 自动刷新开关（不再挂退役的表内查找开关）', () => {
  for (const key of [
    'cp-export-csv',
    'cp-export-xlsx',
    'cp-export-json',
    'cp-export-md',
    'cp-auto-refresh-30',
  ]) {
    assert.match(source, new RegExp(`key: '${key}'`), `空态命令面缺少 ${key}`);
  }
  assert.doesNotMatch(source, /key: 'cp-toggle-only-matches'/, '表内查找已由 ConsoleTable 内置托管，面板不应保留重复开关');
});

test('「最近使用」记录失败不阻塞跳转', () => {
  assert.match(source, /onRecordRecentObject\(item\.objectType, item\.objectKey\)/);
  // 页面侧接的是 catch 兜底（记不上也要去）
  const page = stripComments(readFileSync(
    new URL('../src/pages/ConnectionsPage.tsx', import.meta.url),
    'utf8',
  )).replace(/\r\n/g, '\n');
  assert.match(page, /void recordRecentObject\(objectType, objectKey\)\.catch\(\(\) => undefined\)/);
});

test('模块只接线，不持有状态', () => {
  assert.doesNotMatch(source, /\buseState\(/);
  assert.doesNotMatch(source, /\bfetch\(/);
});

/**
 * 2026-11-19 R41：面板动作与页面菜单**权限同源过滤**（ES 法则 1）——无权用户不该
 * 看到「点了必落无权限页」的命令。三条契约：
 * 1. 行为面：无 infra:resource-locator:view 时跨模块动作被裁、本地动作保留；有权全量。
 * 2. 判据来源：secondaryActionsFor 只准引用导出常量 RESOURCE_LOCATOR_VIEW_PERMISSION，
 *    不许裸写权限串（页面侧改串这里才会跟着红）。
 * 3. 同源面：该常量与 PlatformLinksPage 的 VIEW_PERMISSION 字面量一致（页面常量
 *    模块私有无法 import，用源码断言钉住同源——改一处不改另一处测试即红）。
 */
test('R41 权限同源：无权裁掉跨模块动作、本地动作保留；判据走导出常量并与页面同串', () => {
  const connectionItem = { objectType: 'CONNECTION', objectKey: 'c1', title: 'c1', subtitle: null, environment: null, productType: null };
  const linkItem = { objectType: 'PLATFORM_LINK', objectKey: 'p1', title: 'p1', subtitle: null, environment: null, productType: null };
  try {
    useAuthStore.setState({ permissions: [] });
    assert.deepEqual(
      secondaryActionsFor(connectionItem).map((a) => a.key),
      ['open-connections'],
      '无权时「去资源中心查找」必须被裁——留着就是点了必落无权限页',
    );
    assert.deepEqual(secondaryActionsFor(linkItem).map((a) => a.key), [], '无权时「打开平台链接页」必须被裁');
    useAuthStore.setState({ permissions: ['infra:resource-locator:view'] });
    assert.deepEqual(
      secondaryActionsFor(connectionItem).map((a) => a.key),
      ['open-connections', 'open-resources'],
      '有权时跨模块动作齐全——门是裁无权，不是一刀切',
    );
    assert.deepEqual(secondaryActionsFor(linkItem).map((a) => a.key), ['open-platform-links']);
  } finally {
    useAuthStore.setState({ permissions: [] });
  }

  const viewModel = stripComments(readFileSync(
    new URL('../src/pages/commandPaletteView.ts', import.meta.url),
    'utf8',
  )).replace(/\r\n/g, '\n');
  assert.match(viewModel, /permission: RESOURCE_LOCATOR_VIEW_PERMISSION/, '跨模块动作的权限串必须引用导出常量，不许裸写字面量');
  const platformLinksPage = readFileSync(
    new URL('../src/pages/PlatformLinksPage.tsx', import.meta.url),
    'utf8',
  ).replace(/\r\n/g, '\n');
  const pagePermission = /const VIEW_PERMISSION = '([^']+)'/.exec(platformLinksPage);
  assert.ok(pagePermission, 'PlatformLinksPage 应保有 VIEW_PERMISSION 常量（页面侧判据）');
  assert.equal(
    RESOURCE_LOCATOR_VIEW_PERMISSION,
    pagePermission[1],
    'palette 与页面菜单的权限串必须同源——两边各写一份迟早漂移',
  );
});

test('R41 空态：二级动作被权限裁空时如实显示「当前账号没有可用动作」', () => {
  const palette = stripComments(readFileSync(
    new URL('../src/components/CommandPalette.tsx', import.meta.url),
    'utf8',
  )).replace(/\r\n/g, '\n');
  assert.match(
    palette,
    /!secondaryActionsFor\(selected\)\.length\s*\n?\s*\? \(\s*\n?\s*<Typography\.Text type="secondary" className="command-palette-hint">\s*\n?\s*当前账号没有可用动作/,
    '动作裁空必须渲染「当前账号没有可用动作」——裸空列表看起来像面板坏了',
  );
});
