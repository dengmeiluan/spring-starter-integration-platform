import { describe, expect, it } from 'vitest';
import Papa from 'papaparse';
import { strFromU8, strToU8, unzipSync, zipSync } from 'fflate';
import { createGroupExportZip } from '../features/config-center/groupExport';
import { parseConfigImportZip, sniffImportFormat } from '../features/config-center/configImport';
import { entriesToCsv, xnsGroupsToCsv } from '../features/config-center/listExport';

describe('配置 ZIP 导出与导入', () => {
  it('保留命名空间、分组、原始 Data ID、格式与 UTF-8 原文', () => {
    const files = [
      { namespaceId: 'qa', group: 'DEFAULT_GROUP', dataId: 'app.yaml', format: 'yaml', content: '标题: 配置\n', masked: false },
      { namespaceId: 'qa', group: 'a/b', dataId: '../jdbc', format: 'properties', content: 'jdbc.url=jdbc:mysql://host:3306/db\r\n', masked: false },
      { namespaceId: '', group: '', dataId: 'values', format: 'json', content: '[1,2]', masked: false },
    ];
    const archive = createGroupExportZip(files);
    const unpacked = unzipSync(archive);
    expect(strFromU8(unpacked['qa/DEFAULT_GROUP/app.yaml'])).toBe(files[0].content);
    expect(Object.keys(unpacked)).toContain('qa/a%2Fb/..%2Fjdbc');
    expect(parseConfigImportZip(archive).map(({ fileName: _fileName, sizeBytes: _sizeBytes, path: _path, ...file }) => file)).toEqual(files);
  });

  it('脱敏 JSON 从归档导入后继续携带禁发标识', () => {
    const archive = createGroupExportZip([
      { namespaceId: 'qa', group: 'G', dataId: 'secret.json', format: 'json', content: '{"password":"******"}', masked: true },
    ]);
    expect(parseConfigImportZip(archive)[0].masked).toBe(true);
  });

  it('拒绝重复坐标、路径穿越和超限解压文件', () => {
    const file = { namespaceId: 'qa', group: 'G', dataId: 'app.yaml', format: 'yaml', content: 'a: b', masked: false };
    expect(() => createGroupExportZip([file, file])).toThrow(/重复/);
    expect(() => parseConfigImportZip(zipSync({
      'config-manifest.json': strToU8('{}'),
      '../unsafe.yaml': strToU8('a: b'),
    }))).toThrow(/路径不安全/);
    const largeManifest = { version: 1, files: [{ path: 'qa/G/large.txt', namespaceId: 'qa', group: 'G', dataId: 'large.txt', format: 'text', masked: false }] };
    expect(() => parseConfigImportZip(zipSync({ 'config-manifest.json': strToU8(JSON.stringify(largeManifest)), 'qa/G/large.txt': new Uint8Array(512 * 1024 + 1) }))).toThrow(/512K/);
  });

  it('字段错误包含 manifest 文件名和具体字段路径', () => {
    const manifest = { version: 1, files: [{ path: 'qa/G/a.txt', namespaceId: 'qa', group: 'G', dataId: 42, format: 'text', masked: false }] };
    const archive = zipSync({ 'config-manifest.json': strToU8(JSON.stringify(manifest)), 'qa/G/a.txt': strToU8('hello') });
    expect(() => parseConfigImportZip(archive)).toThrow(/config-manifest\.json.*files\.0\.dataId/);
  });

  it('拒绝 manifest 未登记的额外文件，避免 ZIP 中夹带不透明内容', () => {
    const manifest = { version: 1, files: [{ path: 'qa/G/a.txt', namespaceId: 'qa', group: 'G', dataId: 'a.txt', format: 'text', masked: false }] };
    const archive = zipSync({
      'config-manifest.json': strToU8(JSON.stringify(manifest)),
      'qa/G/a.txt': strToU8('hello'),
      'qa/G/hidden.txt': strToU8('hidden'),
    });
    expect(() => parseConfigImportZip(archive)).toThrow(/未列入 config-manifest\.json/);
  });

  it('数组内容和 BOM 前缀都识别为 JSON', () => {
    expect(sniffImportFormat('config.txt', '[1,2]')).toBe('json');
    expect(sniffImportFormat('config', '\uFEFF  [{"a":1}]')).toBe('json');
  });
});

describe('CSV RFC 4180 与公式注入防护', () => {
  it('对全部 OWASP 危险前缀加单引号，同时保持逗号、引号和换行内容', () => {
    const prefixes = ['=', '+', '-', '@', '\t', '\r'];
    const rows = prefixes.map((prefix) => ({ dataId: `${prefix}danger,"\nvalue`, group: `${prefix}group`, publicGroup: false, format: 'text', sizeBytes: null }));
    const csv = entriesToCsv(rows);
    const parsed = Papa.parse<string[]>(csv).data;
    expect(parsed.slice(1).map((row) => row[0])).toEqual(rows.map((row) => `'${row.dataId}`));
    expect(parsed.slice(1).map((row) => row[1])).toEqual(rows.map((row) => `'${row.group}`));
  });

  it('跨命名空间 CSV 使用相同的公式防护', () => {
    const csv = xnsGroupsToCsv([{ namespaceId: '=cmd()', group: '@evil', configCount: 1, staleAfterMillis: 0 }]);
    expect(Papa.parse<string[]>(csv).data[1]).toEqual(["'=cmd()", "'@evil", '1']);
  });
});

