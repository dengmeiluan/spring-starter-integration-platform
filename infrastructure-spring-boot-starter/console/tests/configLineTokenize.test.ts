import assert from 'node:assert/strict';
import test from 'node:test';
import { classifyConfigLine, configValueKind, jsonLineTokens } from '../src/features/config-center/configLineTokenize.ts';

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

/*
 * configValueKind（2026-11-19，口径变更：「全部做完，全部升级」推翻「不做值内部
 * 语法高亮」）：值类型三态——布尔（大小写不敏感）/数字（整数+小数+负号）/字符串。
 * 只锁类型级判据；空值归字符串（无字符可着色）。
 */

test('值类型：布尔 true/false 小写', () => {
  assert.equal(configValueKind('true'), 'boolean');
  assert.equal(configValueKind('false'), 'boolean');
});

test('值类型：布尔大小写不敏感（TRUE/False/TrUe）', () => {
  assert.equal(configValueKind('TRUE'), 'boolean');
  assert.equal(configValueKind('False'), 'boolean');
  assert.equal(configValueKind('TrUe'), 'boolean');
});

test('值类型：yaml 值带前导空格仍判得出（判定前 trim）', () => {
  assert.equal(configValueKind(' true'), 'boolean');
  assert.equal(configValueKind('  8080'), 'number');
});

test('值类型：整数', () => {
  assert.equal(configValueKind('8080'), 'number');
  assert.equal(configValueKind('0'), 'number');
});

test('值类型：负数（可选负号，正号不认）', () => {
  assert.equal(configValueKind('-30'), 'number');
  assert.equal(configValueKind('-0.5'), 'number');
  // 正号不认：properties 里 +5 多半是拼出来的串，宁可少标不可错标
  assert.equal(configValueKind('+5'), 'string');
});

test('值类型：小数（前导点不算——JSON 同款口径）', () => {
  assert.equal(configValueKind('3.14'), 'number');
  assert.equal(configValueKind('.5'), 'string');
});

test('值类型：混合串（字母+数字/双点版本号）不是数字', () => {
  assert.equal(configValueKind('abc123'), 'string');
  assert.equal(configValueKind('v2.0.1'), 'string');
  assert.equal(configValueKind('3.14.15'), 'string');
});

test('值类型：带=的值整体是字符串（首个=才是分隔符）', () => {
  const token = classifyConfigLine('pass=a=b');
  assert.equal(token.value, 'a=b');
  assert.equal(configValueKind(token.value), 'string');
});

test('值类型：纯字符串与 URL/镜像地址', () => {
  assert.equal(configValueKind('hello world'), 'string');
  assert.equal(configValueKind('jdbc:mysql://host:3306/db'), 'string');
});

test('值类型：空值归字符串（裸键/行尾冒号，无字符可着色）', () => {
  assert.equal(configValueKind(''), 'string');
  assert.equal(configValueKind('   '), 'string');
  assert.equal(configValueKind(classifyConfigLine('spring.datasource:').value ?? ''), 'string');
});

test('值类型：科学计数不认（1e3 多半是版本号片段，宁可少标不可错标）', () => {
  assert.equal(configValueKind('1e3'), 'string');
});

/*
 * jsonLineTokens（2026-11-19）：复制自资源中心 jsonHighlightTokens（复制原因见
 * configLineTokenize.ts 头注释）。契约：四态分色（identifier/string/number/keyword）
 * + plain 降级 + **拼接无损**（分词不能丢字/改字，否则原文抽屉复制检索全错）。
 */

test('json：字符串后跟冒号是键名（identifier），跟逗号是字符串值（string）', () => {
  const tokens = jsonLineTokens('"flowRules": [{"a": 1}, "b"],');
  assert.deepEqual(
    tokens.filter((t) => t.kind === 'identifier').map((t) => t.text),
    ['"flowRules"', '"a"'],
  );
  assert.ok(tokens.some((t) => t.kind === 'string' && t.text === '"b"'));
});

test('json：整数/负数/小数/科学计数都是 number', () => {
  const kinds = new Map(jsonLineTokens('"n": -12.5e-3, "m": 8080').map((t) => [t.text, t.kind]));
  assert.equal(kinds.get('-12.5e-3'), 'number');
  assert.equal(kinds.get('8080'), 'number');
});

test('json：true/false/null 是 keyword，其它小写词是 plain', () => {
  const tokens = jsonLineTokens('true false null enabled');
  assert.deepEqual(
    tokens.map((t) => t.kind),
    ['keyword', 'plain', 'keyword', 'plain', 'keyword', 'plain', 'plain'],
  );
  assert.deepEqual(
    tokens.map((t) => t.text),
    ['true', ' ', 'false', ' ', 'null', ' ', 'enabled'],
  );
});

test('json：转义引号 \\" 不提前断串，键名判定仍看转义串之后的冒号', () => {
  const tokens = jsonLineTokens('"say\\"hi": "v\\"2"');
  assert.deepEqual(
    tokens.map((t) => ({ text: t.text, kind: t.kind })),
    [
      { text: '"say\\"hi"', kind: 'identifier' },
      { text: ': ', kind: 'plain' },
      { text: '"v\\"2"', kind: 'string' },
    ],
  );
});

test('json：键名与冒号之间有空白仍是 identifier（格式化 JSON 常见）', () => {
  const tokens = jsonLineTokens('"key"  :  "value"');
  assert.equal(tokens[0].kind, 'identifier');
  assert.equal(tokens[tokens.length - 1].kind, 'string');
});

test('json：结构符 { } [ ] , : 与空白落到 plain', () => {
  const tokens = jsonLineTokens('{["x"]},:');
  assert.ok(tokens.length > 0);
  assert.ok(tokens.every((t) => t.kind === 'string' || t.kind === 'plain'));
});

test('json：未闭合字符串无害降级为 string，不抛错不吞字', () => {
  const tokens = jsonLineTokens('"broken');
  assert.deepEqual(tokens, [{ text: '"broken', kind: 'string' }]);
});

test('json：非 JSON 文本不误标（yaml/properties 行误入时最多种 plain，绝无 identifier/string/number/keyword）', () => {
  for (const alien of ['a.b=c', 'url: jdbc:mysql://host', '# comment']) {
    const tokens = jsonLineTokens(alien);
    assert.ok(tokens.length > 0, alien);
    assert.ok(tokens.every((t) => t.kind === 'plain'), alien);
    assert.equal(tokens.map((t) => t.text).join(''), alien);
  }
});

test('json：孤立的负号/连字符不当 number（后面必须跟数字）', () => {
  const tokens = jsonLineTokens('a-b');
  assert.ok(tokens.every((t) => t.kind === 'plain'));
});

test('json：空串与空行返回空数组', () => {
  assert.deepEqual(jsonLineTokens(''), []);
});

test('json：分词拼接必须无损——丢字会让原文抽屉的检索/复制错位', () => {
  const samples = [
    '{"flowRules":[{"resource":"demo"},{"count":-1}],"b":true}',
    '  "indented.key" : [1.5e-3, null, "x\\"y"] ,',
    'plain yaml line: not json at all',
  ];
  for (const sample of samples) {
    const joined = jsonLineTokens(sample).map((t) => t.text).join('');
    assert.equal(joined, sample, `拼接不等于原文: ${sample}`);
  }
});