import assert from 'node:assert/strict';
import { Children, createElement, isValidElement } from 'react';
// @ts-expect-error Node's native TypeScript test runner requires the explicit extension.
import { mapMeasureRowKey } from '../src/utils/measureRowChildren.ts';
import test from 'node:test';

// Children.map 会给返回元素加 `.$` 前缀——断言只认「包含我们写入的 key 片段」
const keyOf = (c: unknown) => (isValidElement(c) ? String(c.key ?? '') : null);
const contains = (key: string | null, frag: string) => key !== null && key.includes(frag);

const measureRow = (key?: string) =>
  createElement('tr', { key, className: 'ant-table-measure-row', 'aria-hidden': 'true' }, createElement('td'));
const dataRow = (key: string) =>
  createElement('tr', { key, className: 'ant-table-row' }, createElement('td', null, 'cell'));

test('mapMeasureRowKey：测量行 key 按签名重写（表头 colgroup 随宽度变更收敛的机制）', () => {
  const children = [measureRow('m0'), dataRow('rk-1'), dataRow('rk-2')];
  const out = Children.toArray(mapMeasureRowKey(children, 'sig-A')).map((c) =>
    isValidElement(c) ? String(c.key ?? '') : null,
  );
  assert.ok(out[0].includes('measure-sig-A'), `测量行 key 应含签名: ${out[0]}`);
  assert.ok(!out[1].includes('measure'), '数据行 key 不受影响');
});

test('mapMeasureRowKey：签名变更 → 测量行 key 变化（触发重挂重报列宽）', () => {
  const children = [measureRow('m0'), dataRow('rk-1')];
  const a = String(
    (Children.toArray(mapMeasureRowKey(children, 'sig-A'))[0] as { key?: string })?.key ?? '',
  );
  const b = String(
    (Children.toArray(mapMeasureRowKey(children, 'sig-B'))[0] as { key?: string })?.key ?? '',
  );
  assert.notEqual(a, b);
  assert.match(a, /measure-sig-A/);
  assert.match(b, /measure-sig-B/);
});

test('mapMeasureRowKey：非测量行（数据行/占位行）key 不受影响', () => {
  const children = [
    createElement('tr', { key: 'spacer', className: 'infra-window-spacer' }),
    dataRow('rk-9'),
  ];
  const out = Children.toArray(mapMeasureRowKey(children, 'sig')).map((c) =>
    isValidElement(c) ? String(c.key ?? '') : null,
  );
  assert.ok(out.every((k) => !k.includes('measure-')), '非测量行 key 不应被改写');
});

test('mapMeasureRowKey：数据行与测量行共存时只改写测量行', () => {
  const children = [measureRow('m0'), dataRow('rk-1')];
  const out = Children.toArray(mapMeasureRowKey(children, 'sig-X')).map((c) =>
    isValidElement(c) ? String(c.key ?? '') : null,
  );
  assert.match(out[0], /measure-sig-X/);
  assert.equal(out.length, 2);
  assert.ok(!out[1].includes('measure-'));
});

/* 二百七十三批（守卫批）：测量行重挂的架构裁决防拆——
   246 批根治（MeasureCell 挂载一次性量宽→签名重挂）经 267 批去重为共享工具，
   双页必须继续经 utils/measureRowChildren 接入；任何一页私联 inline 实现即红。 */
test('架构守卫：测量行重挂必须双页共用共享工具（267 去重裁决防回潮）', async () => {
  const { readFileSync } = await import('node:fs');
  const { fileURLToPath } = await import('node:url');
  const path = await import('node:path');
  const here = path.dirname(fileURLToPath(import.meta.url));
  const read = (p: string) => readFileSync(path.join(here, p), 'utf8').replace(/\r\n/g, '\n');
  for (const page of ['../src/pages/ResourceLocatorPage.tsx', '../src/pages/ConnectionsPage.tsx']) {
    const src = read(page);
    assert.ok(
      src.includes("from '../utils/measureRowChildren'") && src.includes('mapMeasureRowKey('),
      `${page} 未接共享测量行重挂工具——246 根治/267 去重架构被拆`,
    );
  }
  const util = read('../src/utils/measureRowChildren.ts');
  assert.ok(util.includes('ant-table-measure-row'), '共享工具本体被改名/掏空');
});
