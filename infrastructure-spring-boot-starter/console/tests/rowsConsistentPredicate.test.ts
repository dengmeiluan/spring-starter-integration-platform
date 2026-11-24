import assert from 'node:assert/strict';
import { test } from 'node:test';
import { rowsConsistent } from '../scripts/predicates.mjs';

/**
 * 假空态判据的自证（2026-11-24）。
 *
 * <p>为什么必须单独测这个两行函数：资源表曾「页脚 15 条、表体 0 行」，而 2s 门禁
 * 的 READY_SIGNALS 把 `.ant-empty` 也算就绪 → 缺陷长期全绿。补上的守卫如果判据
 * 本身写错（第一版就把 `total` 恒读成 null），会出现「有守卫但永不咬」的假安全。
 *
 * <p>而且那个缺陷是**竞态**：负控时把首窗改回 0 也未必复现，所以只能靠**判据级**
 * 自证——喂「总数 15、行 0」必须判假。
 */
test('有 15 条却渲染 0 行 → 必须判为不一致（假空态）', () => {
  assert.equal(rowsConsistent(15, 0), false);
  assert.equal(rowsConsistent(1, 0), false);
  assert.equal(rowsConsistent(100000, 0), false);
});

test('总数与行数一致时放行', () => {
  assert.equal(rowsConsistent(15, 15), true);
  assert.equal(rowsConsistent(22, 22), true);
  // 窗口化渲染会少渲染行（虚拟窗口），只要不是 0 行就允许
  assert.equal(rowsConsistent(1000, 20), true);
});

test('没数据（total=0）是合法空态，不该报警', () => {
  assert.equal(rowsConsistent(0, 0), true);
});

test('该页不声明总数（total=null）时不做判断', () => {
  assert.equal(rowsConsistent(null, 0), true);
});
