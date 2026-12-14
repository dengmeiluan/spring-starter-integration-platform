import { describe, expect, it } from 'vitest';
import { parseAllDocuments } from 'yaml';
import { validateConfigContent } from '../features/config-center/contentValidator';
import { formatConfigContent, sortProperties } from '../features/config-center/configFormat';
import { jsonLineTokens } from '../features/config-center/configLineTokenize';

const errors = (text: string, format: string) => validateConfigContent(text, format)
  .filter((issue) => issue.level === 'error');

describe('配置 AST 校验', () => {
  it('按 YAML 文档隔离 profile 的同名键', () => {
    expect(validateConfigContent('spring:\n  application:\n    name: one\n---\nspring:\n  application:\n    name: two\n', 'yaml')).toEqual([]);
  });

  it('块标量中的重复文本、冒号和引号保持为字符串', () => {
    const yaml = 'literal: |\n  a: first\n  a: second\n  "unfinished\nfolded: >\n  one:two\n  next line\nflow: {a: 1, b: [2, 3]}\n';
    expect(validateConfigContent(yaml, 'yaml')).toEqual([]);
  });

  it.each(['a: "unfinished', 'a: [1, 2', 'a:\n  b: 1\n c: 2', 'a:b'])('拦截损坏的 Spring YAML %s', (yaml) => {
    expect(errors(yaml, 'yaml').length).toBeGreaterThan(0);
  });

  it('YAML 同文档重复键作为语法错误定位第二次定义', () => {
    const issues = validateConfigContent('root:\n  a: 1\n  a: 2\n', 'yaml');
    expect(issues).toHaveLength(1);
    expect(issues[0]).toMatchObject({ level: 'error', line: 3 });
    expect(issues[0].message).toContain('重复');
  });

  it('JSON 一次返回多个语法错误', () => {
    const issues = errors('{\n "a": ,\n "b": ,\n "c" 2\n}', 'json');
    expect(issues.length).toBeGreaterThanOrEqual(3);
    expect(issues.map((issue) => issue.line)).toEqual(expect.arrayContaining([2, 3, 4]));
  });

  it('JSON 通过 AST 在各对象内识别转义后的重复键', () => {
    const issues = errors('{"a": 1, "\\u0061": 2, "nested": {"a": 3, "a": 4}}', 'json');
    expect(issues).toHaveLength(2);
    expect(issues.every((issue) => issue.message.includes('重复'))).toBe(true);
    expect(validateConfigContent('{"a":1,"nested":{"a":2}}', 'json')).toEqual([]);
  });

  it('JSON 数组及单位数字完整识别', () => {
    expect(validateConfigContent('[1,2]', 'json')).toEqual([]);
    expect(jsonLineTokens('[0,1,2,3,4,5,6,7,8,9]').filter((token) => token.kind === 'number').map((token) => token.text))
      .toEqual(['0', '1', '2', '3', '4', '5', '6', '7', '8', '9']);
  });

  it('Properties 奇数反斜杠续行，续行中含等号也保持为值', () => {
    expect(validateConfigContent(`a=value${'\\'.repeat(3)}\na=continued`, 'properties')).toEqual([]);
    expect(errors(`a=value${'\\'.repeat(2)}\ncontinued`, 'properties')).toHaveLength(1);
    expect(validateConfigContent(`a=value\\ \ncontinued`, 'properties')).toEqual([]);
  });
});

describe('配置格式化保持语义', () => {
  it('YAML 格式化保留多文档、注释、锚点与块标量', () => {
    const input = '# header\ndefault: &default {a: 1, b: 2}\ncopy: *default\ntext: |\n  a:b\n---\nprofile: test\n';
    const result = formatConfigContent(input, 'yaml');
    expect(result).not.toBeNull();
    expect(result?.content).toContain('# header');
    expect(result?.content).toContain('&default');
    expect(result?.content).toContain('*default');
    const values = (source: string) => parseAllDocuments(source).map((document) => document.toJS());
    expect(values(result!.content)).toEqual(values(input));
  });

  it('无效 YAML 与重复键 JSON 格式化返回 null', () => {
    expect(formatConfigContent('a: "unfinished', 'yaml')).toBeNull();
    expect(formatConfigContent('{"a":1,"a":2}', 'json')).toBeNull();
  });

  it('Properties 排序携带整段续行，保持换行与值', () => {
    const text = 'z=last\\\n  continuation\\\n  tail\na=first';
    expect(sortProperties(text)).toBe('a=first\nz=last\\\n  continuation\\\n  tail');
  });
});
