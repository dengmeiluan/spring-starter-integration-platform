import assert from 'node:assert/strict';
import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { stripComments } from './helpers/sourceText.ts';
import test from 'node:test';

/**
 * 预设色 Tag 禁令（2026-11-27 补漏）。
 *
 * SemanticTag 的由来：antd `<Tag color="success|warning|error|processing">` 走 antd
 * 调色板（10% 透明底 + 浅色字），真实对比度 2.68–3.45:1，低于 WCAG AA 小字 4.5:1。
 * 2026-11-14 修过一轮，但**单行 grep 漏掉了多行写法**——2026-11-27 复扫又发现 3 处
 * 存活（KPI 概览域 processing、扫描阶段 processing、刷新结果 success/error/warning）。
 * 本守卫用跨行正则扫全部 tsx：`<Tag` 标签内不得出现 color 属性。
 */
const consoleRoot = fileURLToPath(new URL('../src', import.meta.url));

function* walk(dir: string): Generator<string> {
  for (const name of readdirSync(dir)) {
    const full = join(dir, name);
    if (statSync(full).isDirectory()) {
      yield* walk(full);
    } else if (/\.tsx$/.test(name)) {
      yield full;
    }
  }
}

test('全仓 <Tag> 不得再带 color 属性（多行写法也算）', () => {
  const offenders: string[] = [];
  for (const file of walk(consoleRoot)) {
    const source = stripComments(readFileSync(file, 'utf8')).replace(/\r\n/g, '\n');
    for (const m of source.matchAll(/<Tag\b[\s\S]{0,260}?>/g)) {
      if (/\bcolor=/.test(m[0])) {
        const line = source.slice(0, m.index).split('\n').length;
        offenders.push(`${file.replace(/\\/g, '/').split('/src/')[1]}:${line}`);
      }
    }
  }
  assert.deepEqual(offenders, [], `预设色 Tag 回潮（antd 调色板对比度不达标，改用 SemanticTag）：${offenders.join(', ')}`);
});

test('SemanticTag 支持 className 透传但语义色只能由 tone 决定', () => {
  const source = stripComments(readFileSync(new URL('../src/components/SemanticTag.tsx', import.meta.url), 'utf8'));
  assert.match(source, /className\?: string;/, '缺 className 透传（布局类需要）');
  assert.match(source, /infra-semantic-tag--\$\{tone\}/, '语义类必须由 tone 拼');
});
