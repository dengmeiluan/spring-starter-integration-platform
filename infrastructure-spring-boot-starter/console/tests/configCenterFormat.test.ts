// 2026-11-21 写侧闭环·编辑器格式化 spec：格式化**改写用户草稿**，写错一行等于静默改
// 配置——支持矩阵（properties 排序 / json 美化 / yaml 如实不支持）与解析失败不动草稿
// 这两条安全阀必须钉住。
import assert from 'node:assert/strict';
import test from 'node:test';
import {
  beautifyJson,
  formatConfigContent,
  isFormatSupported,
  sortProperties,
} from '../src/features/config-center/configFormat.ts';

test('sortProperties：按 key 字典序排序，注释跟随其后第一条数据行', () => {
  const input = [
    'zeta=1',
    '# db section',
    'db.host=localhost',
    'alpha=2',
    '',
    'db.port=5432',
  ].join('\n');
  const sorted = sortProperties(input);
  assert.equal(sorted, [
    'alpha=2',
    '# db section',
    'db.host=localhost',
    '',
    'db.port=5432',
    'zeta=1',
  ].join('\n'), '# db section 注释跟着 db.host 走，空行跟着 db.port 走，zeta 排最后');
});

test('sortProperties：冒号分隔的 yaml 风格 key 也按 key 排（键提取容错）', () => {
  const sorted = sortProperties('b.key: v2\na.key: v1');
  assert.ok(sorted.indexOf('a.key') < sorted.indexOf('b.key'));
});

test('beautifyJson：2 空格缩进美化，key 顺序保持', () => {
  assert.equal(beautifyJson('{"b":1,"a":{"c":[1,2]}}'), '{\n  "b": 1,\n  "a": {\n    "c": [\n      1,\n      2\n    ]\n  }\n}\n');
});

test('beautifyJson：解析失败返回 null（绝不返回原样内容冒充格式化成功）', () => {
  assert.equal(beautifyJson('{"b":1,'), null);
  assert.equal(beautifyJson(''), null);
});

test('formatConfigContent：支持矩阵——properties/json/yaml 均走解析器格式化', () => {
  assert.ok(formatConfigContent('b=1\na=2', 'properties') !== null);
  assert.ok(formatConfigContent('{"a":1}', 'JSON') !== null, 'format 大小写不敏感');
  assert.equal(formatConfigContent('a: "unfinished', 'yaml'), null, '无效 YAML 不格式化');
  assert.equal(formatConfigContent('a: 1', 'yaml')?.content, 'a: 1\n', 'YAML 通过 AST 后可格式化');
  assert.equal(formatConfigContent('plain', 'text'), null);
  assert.equal(formatConfigContent('plain', ''), null);
});

test('formatConfigContent：json 解析失败时返回 null（按钮成了死键也比静默不动好——界面另有禁用态）', () => {
  assert.equal(formatConfigContent('{bad json}', 'json'), null);
});

test('isFormatSupported：与 formatConfigContent 的支持矩阵同源', () => {
  assert.equal(isFormatSupported('properties'), true);
  assert.equal(isFormatSupported('json'), true);
  assert.equal(isFormatSupported('JSON'), true);
  assert.equal(isFormatSupported('yaml'), true);
  assert.equal(isFormatSupported(''), false);
});
