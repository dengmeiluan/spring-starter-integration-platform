// 2026-11-21 波10 终审守卫锚（W-F5）：relatedConnections 两态渲染语义（R184）+
// 矩阵 onPickCell 页面接线（R187）。防回归点：null 与空数组是两种语义（反查不可得
// ≠ 查过没有），被人改丢条件挂载或把 onPickCell 双维下推简化掉时这里直接红。
// node:test 无浏览器环境，按本仓惯例锁源码文本（configCenterDrawerContract 判例）
// ——一律 stripComments，注释里写着不算数；mock 层是纯 .mjs 函数可直测。
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import test from 'node:test';
import { fileURLToPath } from 'node:url';
import { stripComments } from './helpers/sourceText.ts';
import { resourceDetailMock } from '../scripts/design-mock-data.mjs';
import { resourceLocatorImplementationSource } from './helpers/resourceLocatorSource.ts';

const here = path.dirname(fileURLToPath(import.meta.url));
const read = (rel: string) => stripComments(
  fs.readFileSync(path.resolve(here, rel), 'utf8'),
).replace(/\r\n/g, '\n');
const locatorPage = resourceLocatorImplementationSource();

test('relatedConnections 两态渲染：null 整节不渲染、空数组显示「无关联连接」、有值出按钮', () => {
  // 条件挂载锚：null（反查不可得）整节消失——绝不冒充「无连接」
  const at = locatorPage.indexOf('detail.relatedConnections ? (');
  assert.ok(at > 0, '缺 relatedConnections 条件挂载（null 态必须整节不渲染）');
  const slice = locatorPage.slice(at, at + 1800);
  assert.match(slice, /: '无关联连接'/, '空数组态必须如实显示「无关联连接」（查过了确实没有）');
  assert.match(slice, /条连接引用该资源`/, '非空态必须给连接计数');
  assert.match(slice, /detail\.relatedConnections\.map\(\(conn\) =>/, '有值态必须逐条渲染按钮');
  assert.match(slice, /keyword: conn\.name/, '按钮跳连接中心必须按 name 作 keyword 检索');
});

test('relatedConnections mock 三态演示：REDIS=null / MILVUS=[] / 其余有值且形状为 {id,name,provider}', () => {
  // REDIS 组（res-009）：null = 模拟旧宿主没回这字段
  assert.equal(resourceDetailMock('res-009').relatedConnections, null, 'REDIS 组应演示 null（反查不可得）');
  // MILVUS 组（res-011）：[] = 查过了确实没有
  const milvus = resourceDetailMock('res-011').relatedConnections;
  assert.ok(Array.isArray(milvus) && milvus.length === 0, 'MILVUS 组应演示空数组（无关联连接）');
  // MYSQL 组（res-001）：有值出按钮，VO 形状 {id,name,provider}
  const mysql = resourceDetailMock('res-001').relatedConnections;
  assert.ok(Array.isArray(mysql) && mysql.length > 0, 'MYSQL 组应演示有值形态');
  for (const conn of mysql) {
    assert.equal(typeof conn.id, 'string', 'id 必须是 string');
    assert.equal(typeof conn.name, 'string', 'name 必须是 string');
    assert.equal(typeof conn.provider, 'string', 'provider 必须是 string');
  }
});

test('onPickCell 页面接线：双维下推 updateFilter(keyword=实例名)+resourceTypes，近似检索措辞不回退', () => {
  const at = locatorPage.indexOf('onPickCell={(instanceName: string, resourceType: string) => {');
  assert.ok(at > 0, '缺 onPickCell 页面接线（双维下推被改丢即红）');
  const slice = locatorPage.slice(at, at + 700);
  assert.match(slice, /updateFilter\('keyword', instanceName\);/, '实例名必须经 updateFilter(keyword) 下推（近似检索接线）');
  assert.match(slice, /updateFilter\('resourceTypes', \[resourceType\] as InfrastructureResourceQuery\['resourceTypes'\]\);/, '类型必须经 updateFilter(resourceTypes) 下推');
  assert.match(slice, /已按实例名近似检索 \+ 类型筛选/, 'notify 措辞必须诚实（keyword 是近似检索不是实例维精确筛选）');
  // 抽屉组件侧双维优先（onPickCell 存在时不走单维降级）
  const drawers = read('../src/features/resource-locator/ResourceDistributionDrawers.tsx');
  assert.match(drawers, /if \(onPickCell\) onPickCell\(row\.instanceName, type\.resourceType\);/, '抽屉点格必须双维优先（R187）');
});
