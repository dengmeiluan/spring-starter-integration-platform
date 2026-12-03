import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { stripComments } from './helpers/sourceText.ts';
import { normalizeConfigFormat } from '../src/features/config-center/configFormat.ts';

/**
 * 配置格式归一单一实现契约（2026-12-02）。
 * `(format ?? '').trim().toLowerCase()` 此前在 5 个文件共 9 处各写一遍——
 * 大小写/空格口径漂移就会让「格式化/下载扩展名/体检/JSON 视图」分流错档。
 */
const read = (file: string) => stripComments(
  readFileSync(new URL(`../src/${file}`, import.meta.url), 'utf8'),
).replace(/\r\n/g, '\n');

test('normalizeConfigFormat：大小写/空格/null 归一', () => {
  assert.equal(normalizeConfigFormat('JSON'), 'json');
  assert.equal(normalizeConfigFormat('  Yaml '), 'yaml');
  assert.equal(normalizeConfigFormat(null), '');
  assert.equal(normalizeConfigFormat(undefined), '');
});

test('五个消费方都用单源，不再各自 trim().toLowerCase()', () => {
  for (const file of [
    'features/config-center/contentExport.ts',
    'features/config-center/contentValidator.ts',
    'features/config-center/groupExport.ts',
    'features/config-center/ConfigContentDrawer.tsx',
  ]) {
    const source = read(file);
    assert.match(source, /from '\.\/configFormat(\.ts)?'/, `${file}：未 import 单源`);
    assert.doesNotMatch(source, /\.trim\(\)\.toLowerCase\(\) === 'json'/, `${file}：还本地判 JSON 格式`);
  }
  const format = read('features/config-center/configFormat.ts');
  assert.match(format, /export const normalizeConfigFormat/, '单源函数被删/改名');
  assert.ok((format.match(/normalizeConfigFormat\(format\)/g) ?? []).length >= 2, 'configFormat 自身未复用单源');
  // 归一表达式只允许出现在单源函数本体里（一处）
  const normalizations = format.match(/\(format \?\? ''\)\.trim\(\)\.toLowerCase\(\)/g) ?? [];
  assert.equal(normalizations.length, 1, `configFormat 里归一表达式出现 ${normalizations.length} 次（应只有单源本体一处）`);
});
