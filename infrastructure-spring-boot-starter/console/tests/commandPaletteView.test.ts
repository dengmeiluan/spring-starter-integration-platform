import assert from 'node:assert/strict';
import test from 'node:test';
// @ts-expect-error Node's native TypeScript test runner requires the explicit extension.
import {
  EMPTY_STATE_COMMANDS,
  PALETTE_OBJECT_TYPES,
  PALETTE_SYNTAX_HINTS,
  paletteObjectTypeLabel,
  paletteStateOf,
  recentPaletteItems,
  secondaryActionsFor,
  visibleResultGroups,
} from '../src/pages/commandPaletteView.ts';

/**
 * Plan2-C3：命令面板四态的纯逻辑守卫——状态判定、对象类型闭合（RESOURCE 可渲染，
 * 数据源限 resource-locator 端点）、最近使用映射、二级动作清单。
 * 2.0.53 契约修复：objectType 与后端 V11 chk 约束逐字一致（SCREAMING_SNAKE）——
 * 此前前端写 camelCase，统一搜索结果分组被 fail-closed 全量丢弃（面板对象搜索
 * 自上线起静默空转）。本文件所有字面量按后端契约书写；再回退 camelCase 会红。
 */

const item = (objectType: string, key: string) => ({ objectType, objectKey: key, title: key, subtitle: null });

test('对象类型闭集与后端 V11 chk 约束逐字一致', () => {
  assert.deepEqual(PALETTE_OBJECT_TYPES, ['CONNECTION', 'PLATFORM_LINK', 'RESOURCE']);
});

test('四态判定：空态/输入态/筛选流/二级', () => {
  assert.equal(paletteStateOf({ keyword: '', groups: [], suggestItems: [], selected: null }), 'empty');
  assert.equal(
    paletteStateOf({ keyword: 'orders', groups: [{ objectType: 'CONNECTION', label: '连接', items: [item('CONNECTION', 'c1')] }], suggestItems: [], selected: null }),
    'input',
  );
  assert.equal(paletteStateOf({ keyword: '生产', groups: [], suggestItems: [{ dimension: 'environment' }], selected: null }), 'filter');
  assert.equal(
    paletteStateOf({ keyword: 'orders', groups: [{ objectType: 'CONNECTION', label: '连接', items: [item('CONNECTION', 'c1')] }], suggestItems: [], selected: item('CONNECTION', 'c1') }),
    'secondary',
  );
  // 空白关键词即空态（哪怕残留候选）；无对象命中但有候选 → 筛选流
  assert.equal(paletteStateOf({ keyword: '   ', groups: [], suggestItems: [{}], selected: null }), 'empty');
});

test('对象类型闭合：未登记类型 fail-closed 丢弃；空组收敛', () => {
  const groups = visibleResultGroups([
    { objectType: 'CONNECTION', label: '连接', items: [item('CONNECTION', 'c1')] },
    { objectType: 'SECRET_STORE', label: '密钥', items: [item('SECRET_STORE', 's1')] },
    { objectType: 'PLATFORM_LINK', label: '平台链接', items: [] },
    { objectType: 'PLATFORM_LINK', label: '平台链接', items: [item('PLATFORM_LINK', 'p1')] },
  ]);
  assert.deepEqual(groups.map((group) => group.objectType), ['CONNECTION', 'PLATFORM_LINK']);
  assert.ok(groups.every((group) => group.items.every((it) => PALETTE_TYPE_GUARD(it.objectType))), '未登记类型漏出');
});

const PALETTE_TYPE_GUARD = (type: string) => ['CONNECTION', 'PLATFORM_LINK', 'RESOURCE'].includes(type);

test('最近使用映射：未登记类型与重复 key 丢弃', () => {
  const items = recentPaletteItems([
    { objectType: 'CONNECTION', objectKey: 'conn-1', useCount: 3 },
    { objectType: 'CONNECTION', objectKey: 'conn-1', useCount: 3 },
    { objectType: 'SECRET_STORE', objectKey: 's9' },
    { objectType: 'PLATFORM_LINK', objectKey: 'wiki' },
  ]);
  assert.deepEqual(items.map((it) => `${it.objectType}:${it.objectKey}`), [
    'CONNECTION:conn-1',
    'PLATFORM_LINK:wiki',
  ]);
});

test('二级动作清单与常用命令', () => {
  assert.deepEqual(secondaryActionsFor(item('CONNECTION', 'c1')).map((a) => a.key), ['open-connections', 'open-resources']);
  assert.deepEqual(secondaryActionsFor(item('PLATFORM_LINK', 'p1')).map((a) => a.key), ['open-platform-links']);
  assert.deepEqual(secondaryActionsFor(item('unknown', 'x')), []);
  assert.ok(EMPTY_STATE_COMMANDS.some((command) => command.label === '只看异常'));
  assert.ok(PALETTE_SYNTAX_HINTS.join(' ').includes('~ 容错'));
  assert.ok(PALETTE_SYNTAX_HINTS.join(' ').includes('空格 AND'));
});

// Task 4：RESOURCE 若返回空数组，二级面板只剩标题、无处可去——「搜到→点开」主流程
// 就断在二级态，onOpenItem 仅剩空态最近使用一条路。此断言钉住该分支不许退回空。
test('RESOURCE 二级动作有唯一出口：打开资源定位抽屉', () => {
  assert.deepEqual(
    secondaryActionsFor(item('RESOURCE', 'MYSQL|qa|bond_info')).map((a) => a.key),
    ['open-resource-detail'],
  );
  assert.equal(
    secondaryActionsFor(item('RESOURCE', 'MYSQL|qa|bond_info'))[0].label,
    '打开资源定位抽屉',
  );
});

test('keeps RESOURCE groups so the resource palette can render results', () => {
  const groups = visibleResultGroups([
    {
      objectType: 'RESOURCE',
      label: '资源',
      items: [{
        objectType: 'RESOURCE',
        objectKey: 'MYSQL|qa|bond_info',
        title: 'bond_info',
        subtitle: 'qa · MYSQL',
        environment: 'qa',
        productType: 'MYSQL',
      }],
    },
  ]);
  assert.equal(groups.length, 1);
  assert.equal(groups[0].objectType, 'RESOURCE');
  assert.equal(groups[0].items[0].objectKey, 'MYSQL|qa|bond_info');
});

test('still drops unknown object types fail-closed', () => {
  const groups = visibleResultGroups([
    { objectType: 'SECRET_STORE', label: '密钥', items: [
      { objectType: 'SECRET_STORE', objectKey: 'k1', title: 't', subtitle: null,
        environment: null, productType: null },
    ] },
  ]);
  assert.equal(groups.length, 0);
});

test('对象类型标签函数覆盖三类已登记类型与未登记回退', () => {
  assert.equal(paletteObjectTypeLabel('CONNECTION'), '连接');
  assert.equal(paletteObjectTypeLabel('PLATFORM_LINK'), '平台链接');
  assert.equal(paletteObjectTypeLabel('RESOURCE'), '资源');
  assert.equal(paletteObjectTypeLabel('SECRET_STORE'), 'SECRET_STORE', '未登记类型原文直出');
});
