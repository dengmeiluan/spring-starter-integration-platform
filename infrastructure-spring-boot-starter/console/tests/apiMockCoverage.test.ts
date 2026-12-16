/**
 * 预览站能力全覆盖守卫（2026-11-24，用户要求「mock 页面全部板块全部能力可复现点击」）。
 *
 * 判据：src/api/*.ts 里出现的每个 /infrastructure 端点，都必须在 flat-preview 的
 * api()/mutate() 表里有对应分支。缺分支时预览站回 `data:null` 或吞进通用详情正则——
 * 页面表现为「点了没反应 / 面板空白 / 文案带 undefined」，在真机上却看不出来。
 *
 * 这里不校验响应形状（那是各页面契约测试的事），只保证「路由此端点存在」；
 * 端点新增而 mock 漏配时，这个文件先红。
 */
import { strict as assert } from 'node:assert';
import { readFileSync, readdirSync } from 'node:fs';
import { test } from 'node:test';

const source = (path: string) => readFileSync(path, 'utf8');

/** 从 api 模块抽取端点（`${BASE}/x` 展开；动态段归一为 `*`）。 */
function apiEndpoints(): Map<string, string> {
  const found = new Map<string, string>();
  for (const file of readdirSync('src/api').filter((name) => name.endsWith('.ts'))) {
    const text = source(`src/api/${file}`);
    const baseMatch = /const BASE = '([^']+)'/.exec(text);
    const base = baseMatch?.[1] ?? '';
    const patterns = [
      /(?:get|post|put|patch|delete)(?:<[^;]{0,600}?>)?\(\s*`([^`]+)`/gs,
      /(?:get|post|put|patch|delete)(?:<[^;]{0,600}?>)?\(\s*'([^']+)'/gs,
      /`(\/infrastructure[^`]*)`/g,
    ];
    for (const pattern of patterns) {
      for (const match of text.matchAll(pattern)) {
        let path = match[1];
        if (path.startsWith('${BASE}')) path = `${base}${path.slice('${BASE}'.length)}`;
        if (!path.startsWith('/infrastructure')) continue;
        path = path.replace(/\$\{[^}]+\}/g, '*').split('?')[0];
        found.set(path, file);
      }
    }
  }
  return found;
}

/** 预览站 mock 源码归一：反斜杠转义与动态段都折成可比文本。 */
function mockCorpus(): string {
  const text = `${source('scripts/flat-preview.mjs')}\n${source('scripts/design-mock-data.mjs')}`;
  return text
    .replace(/\\\//g, '/')
    .replace(/\(\[\^\/\]\+\)/g, '*')
    .replace(/\(\\d\+\)/g, '*')
    .replace(/\(\[\^\/\]\*\)/g, '*');
}

/** 端点判据键：最后一段（动态段则回退到前一段）。 */
function endpointKey(path: string): string {
  const segments = path.split('/').filter(Boolean);
  for (let i = segments.length - 1; i >= 0; i -= 1) {
    if (segments[i] !== '*') return segments[i];
  }
  return path;
}

test('预览站 mock 覆盖全部 /infrastructure 端点（新增端点漏 mock 即红）', () => {
  const corpus = mockCorpus();
  // 非「能力面」的路径：静态站链接/上下文前缀/根 BASE（没有独立路由，不产生点击）
  const allowlist = new Set([
    '/infrastructure-console',
    '/infrastructure/mcp',
    '/infrastructure/config-center',
    '* /infrastructure/connections/export'.replace(' ', ''),
  ]);
  const missing: string[] = [];
  for (const [path, file] of apiEndpoints()) {
    if (allowlist.has(path)) continue;
    const key = endpointKey(path);
    if (!corpus.includes(key)) missing.push(`${path}  ← ${file}（mock 缺 "${key}" 分支）`);
  }
  assert.deepEqual(missing, [], `预览站缺 ${missing.length} 个端点的 mock 分支：\n${missing.join('\n')}`);
});

test('写端点必须真改内存态：可变量表与变更分支都在', () => {
  const mock = source('scripts/flat-preview.mjs').replace(/\\\//g, '/');
  // 读列表消费可变量（否则删了/发布后一刷新就还原，演示站教出错误预期）
  assert.match(mock, /if \(path\.endsWith\('\/infrastructure\/platform-links'\)\) return platformLinks;/);
  assert.match(mock, /if \(path\.endsWith\('\/infrastructure\/saved-views'\)\)/);
  assert.match(mock, /if \(path\.endsWith\('\/infrastructure\/recents'\)\) return recentObjects;/);
  // 写分支覆盖：发布、回滚、链接增删改、视图删除、备注、最近使用、探针、凭据
  for (const anchor of [
    "'/infrastructure/config-center/publish'",
    "'/infrastructure/config-center/rollback'",
    'const linkById = path.match',
    'const viewById = path.match',
    '/saved-views/(\\d+)$/',
    '/resource-locator/note',
    '/recents/([^/]+)/([^/]+)$/',
    '/redis-key/probe',
    '/secret/(reveal|copy)$',
  ]) {
    assert.ok(mock.includes(anchor), `变更分支缺失：${anchor}`);
  }
});

test('资源详情不再把单段聚合端点当 resourceKey 吞掉', () => {
  const mock = source('scripts/flat-preview.mjs').replace(/\\\//g, '/');
  const matrixAt = mock.indexOf("'/resource-locator/instance-type-matrix'");
  const detailAt = mock.indexOf('const detail = path.match(');
  assert.ok(matrixAt > 0 && detailAt > 0, '矩阵分支或详情正则缺失');
  assert.ok(matrixAt < detailAt, 'instance-type-matrix 必须先于通用详情正则求值');
  for (const anchor of ["'/resource-locator/adoption-audit'", '/detail-panels$/', "'index-mapping'", "'topic-config'", "'consumer-group-detail'"]) {
    assert.ok(mock.includes(anchor), `能力端点缺失：${anchor}`);
  }
});
