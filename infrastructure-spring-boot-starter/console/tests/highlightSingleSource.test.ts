import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import test from 'node:test';
import { fileURLToPath } from 'node:url';
import { stripComments } from './helpers/sourceText.ts';

/*
 * 命中高亮单源守卫（2026-12-03 收编）。
 *
 * 收编前四套切分/渲染各写一遍：HighlightText（分词）、HitSegments+splitMark
 * （表内查找）、contentSearch.splitPreviewHits（内容检索预览）、ConfigContentDrawer
 * 内联 highlightText（配置原文）。切分偏移（trim/大小写/多命中）四处重复，
 * 改一处漏三处；<mark> 渲染也散在四个组件里。
 *
 * 收编后契约：
 *   · 切分只在 src/utils/highlightText.ts（splitLiteralHits / highlightSegments）；
 *   · <mark> 只在 src/components/HighlightText.tsx 产出（全站唯一渲染点）；
 *   · 旧实现标识符（splitMark / splitPreviewHits / HitSegments）在 src 里绝迹。
 *
 * 守卫带牙：下方负控证明「代码里的 <mark> 会被抓、注释里的不会」。
 */

const HERE = path.dirname(fileURLToPath(import.meta.url));
const SRC = path.resolve(HERE, '../src');

function walk(dir: string, out: string[] = []): string[] {
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) {
      walk(full, out);
    } else if (/\.(ts|tsx)$/.test(entry.name)) {
      out.push(full);
    }
  }
  return out;
}

/** 纯函数：给定「文件 → 源码」，返回仍在代码里渲染 <mark> 的文件（注释先剥掉）。 */
export function findMarkRenderers(sources: Record<string, string>): string[] {
  return Object.keys(sources)
    .filter((file) => /<mark\b/.test(stripComments(sources[file])))
    .sort();
}

test('负控：代码里的 <mark> 必须被抓到，注释里的不算', () => {
  assert.deepEqual(
    findMarkRenderers({
      'Sample.tsx': 'export const A = () => <mark key={1}>hit</mark>;',
    }),
    ['Sample.tsx'],
    '负控失效：守卫抓不到新写的 <mark> 渲染',
  );
  assert.deepEqual(
    findMarkRenderers({
      'Doc.tsx': [
        '// 用 <mark> 包命中词',
        '/* 历史：<mark> 曾散在四个组件里 */',
        'export const A = 1;',
      ].join('\n'),
    }),
    [],
    '负控失效：注释里的 <mark> 被误判为渲染点（注释文化会制造假红）',
  );
});

test('全站唯一 <mark> 渲染点：src/components/HighlightText.tsx', () => {
  const files = walk(SRC);
  const sources: Record<string, string> = {};
  for (const full of files) {
    sources[path.relative(SRC, full).replace(/\\/g, '/')] = fs.readFileSync(full, 'utf8');
  }
  assert.ok(Object.keys(sources).length > 100, '源码扫描集异常小——walk 没扫到东西（防空跑假绿）');
  assert.deepEqual(
    findMarkRenderers(sources),
    ['components/HighlightText.tsx'],
    '命中高亮出现第二个渲染点——所有 <mark> 必须走 HighlightText（切分在 utils/highlightText.ts）',
  );
});

test('切分单一实现：utils/highlightText.ts 独占两个导出，旧实现标识符绝迹', () => {
  const files = walk(SRC);
  const splitOwners: string[] = [];
  const legacyOwners: string[] = [];
  for (const full of files) {
    const rel = path.relative(SRC, full).replace(/\\/g, '/');
    const code = stripComments(fs.readFileSync(full, 'utf8'));
    if (/export function (splitLiteralHits|highlightSegments)\b/.test(code)) {
      splitOwners.push(rel);
    }
    // 旧实现的名字不能再出现在代码里（注释里讲历史可以，上面已剥注释）
    if (/\b(splitMark|splitPreviewHits|HitSegments)\b/.test(code)) {
      legacyOwners.push(rel);
    }
  }
  assert.deepEqual(splitOwners, ['utils/highlightText.ts'], '字面/分词切分只能有一个实现文件');
  assert.deepEqual(legacyOwners, [], '旧高亮实现标识符回潮——重复实现必须删除，不是并存');
});

test('HighlightText 同时承载字面与分词两种切分，调用方不再自带渲染', () => {
  const component = fs.readFileSync(path.join(SRC, 'components/HighlightText.tsx'), 'utf8');
  assert.match(component, /splitLiteralHits\(text, keyword\)/, 'literal 模式必须走共享字面切分');
  assert.match(component, /highlightSegments\(text, keyword\)/, '默认模式必须走共享分词切分');
  assert.match(component, /literal = false/, 'literal 是显式开关（默认页面关键词分词）');
  assert.match(component, /active = true/, 'active=false 必须原样返回（表内查找未激活零开销）');
});
