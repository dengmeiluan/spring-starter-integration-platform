import assert from 'node:assert/strict';
import test from 'node:test';
// @ts-expect-error Node's native TypeScript test runner requires the explicit extension.
import {
  alertType,
  consolePageType,
  displayValue,
  panelAgeText,
} from '../src/features/resource-locator/resourcePagePresentation.ts';

test('displayValue renders a dash for null/undefined/empty and String otherwise', () => {
  assert.equal(displayValue(null), '-');
  assert.equal(displayValue(undefined), '-');
  assert.equal(displayValue(''), '-');
  assert.equal(displayValue(0), '0');
  assert.equal(displayValue('x'), 'x');
});

test('consolePageType maps streaming/index types to themselves, others to INSTANCE', () => {
  for (const type of ['TOPIC', 'CONSUMER_GROUP', 'INDEX', 'ALIAS', 'DATA_STREAM']) {
    assert.equal(consolePageType(type as never), type);
  }
  assert.equal(consolePageType('DATABASE' as never), 'INSTANCE');
  assert.equal(consolePageType('TABLE' as never), 'INSTANCE');
});

test('alertType collapses forbidden/error to error, everything else to warning', () => {
  assert.equal(alertType('forbidden'), 'error');
  assert.equal(alertType('error'), 'error');
  assert.equal(alertType('warning'), 'warning');
});

test('panelAgeText never shows four-digit seconds — minutes/hours/days as it ages', () => {
  assert.equal(panelAgeText(null), null);
  assert.equal(panelAgeText(5), '5 秒前生成');
  assert.equal(panelAgeText(59), '59 秒前生成');
  assert.equal(panelAgeText(90), '2 分钟前生成');
  assert.equal(panelAgeText(3600), '1 小时前生成');
  assert.equal(panelAgeText(23611), '7 小时前生成');
  assert.equal(panelAgeText(172800), '2 天前生成');
});
