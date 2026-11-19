import assert from 'node:assert/strict';
import test from 'node:test';
import { classifyConfigLine } from '../src/features/config-center/configLineTokenize.ts';

/** 配置行分类（2026-11-19）：properties 与 yaml 都要识别出键值，且不能把 URL 里的冒号当分隔符。 */

test('properties：key=value', () => {
  assert.deepEqual(classifyConfigLine('a.b=1'), { kind: 'kv', key: 'a.b', value: '1', separator: '=' });
});

test('yaml：key: value（本轮新增的主目标）', () => {
  assert.deepEqual(classifyConfigLine('server.port: 8080'), {
    kind: 'kv', key: 'server.port', value: ' 8080', separator: ':',
  });
});

test('yaml：值为空的键（行尾即冒号）也要算键', () => {
  assert.deepEqual(classifyConfigLine('spring.datasource:'), {
    kind: 'kv', key: 'spring.datasource', value: '', separator: ':',
  });
});

test('yaml：值里再有冒号不影响——首个冒号才是分隔符', () => {
  const token = classifyConfigLine('url: jdbc:mysql://host:3306/db');
  assert.equal(token.kind, 'kv');
  assert.equal(token.key, 'url');
  assert.equal(token.value, ' jdbc:mysql://host:3306/db');
});

test('紧贴冒号（无空白）不当作键值——否则 jdbc:mysql 会被拆成 jdbc + mysql://', () => {
  assert.equal(classifyConfigLine('jdbc:mysql://host').kind, 'plain');
  assert.equal(classifyConfigLine('registry:5000/app:latest').kind, 'plain');
});

test('注释行优先：# 与 ! 开头', () => {
  assert.equal(classifyConfigLine('# a=b').kind, 'comment');
  assert.equal(classifyConfigLine('   # indented').kind, 'comment');
  assert.equal(classifyConfigLine('!yaml-tag').kind, 'comment');
});

test('列表项与含空白的键不当键值（避免把句子拆成 k/v）', () => {
  assert.equal(classifyConfigLine('- name: value').kind, 'plain');
  assert.equal(classifyConfigLine('some sentence here').kind, 'plain');
});

test('空行与纯空白', () => {
  assert.equal(classifyConfigLine('').kind, 'plain');
  assert.equal(classifyConfigLine('   ').kind, 'plain');
});

test('JSON 压缩写法：冒号后紧跟 { 或 [ 也算键值', () => {
  const obj = classifyConfigLine('"flowRules":{"a":1}');
  assert.equal(obj.kind, 'kv');
  assert.equal(obj.key, '"flowRules"');
  assert.equal(obj.value, '{"a":1}');

  const arr = classifyConfigLine('"list":[1,2]');
  assert.equal(arr.kind, 'kv');
  assert.equal(arr.value, '[1,2]');
});

test('放行括号不放行字母/数字：URL 与端口仍不算键值', () => {
  assert.equal(classifyConfigLine('jdbc:mysql://h').kind, 'plain');
  assert.equal(classifyConfigLine('registry:5000/x').kind, 'plain');
});