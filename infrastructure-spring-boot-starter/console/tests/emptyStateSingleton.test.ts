import { readFileSync, readdirSync, statSync } from 'node:fs';
import { join } from 'node:path';
import test from 'node:test';
import assert from 'node:assert/strict';

// 中文断言 + 读源码 → 必须剥注释（sourceTextConvention 元守卫）。
import { stripComments } from './helpers/sourceText.ts';

/**
 * 空态「单一实现」契约（2026-11-26「同类数据同一组件」）：
 * 空态三件套本身由 emptyStateContract.test.ts 钉死；本文件只钉**覆盖面**——
 * 连接表、资源表、平台链接此前直引 antd Empty（视觉两套），现在必须全部走
 * EmptyState；扫描 src 下全部 .tsx，禁止再出现 `<Empty` 直引。
 */
const SRC = new URL('../src/', import.meta.url);

function walk(dir: string): string[] {
  const out: string[] = [];
  for (const name of readdirSync(dir)) {
    const full = join(dir, name);
    if (statSync(full).isDirectory()) {
      out.push(...walk(full));
    } else if (name.endsWith('.tsx')) {
      out.push(full);
    }
  }
  return out;
}

test('全站空态只经 EmptyState（不再直引 antd Empty）', () => {
  const offenders: string[] = [];
  for (const file of walk(SRC.pathname.replace(/^\/([A-Za-z]:)/, '$1'))) {
    const src = stripComments(readFileSync(file, 'utf8'));
    // `<Empty ` 或 `<Empty>`（EmptyState / Empty.PRESENTED 不匹配）
    const hits = src.match(/<Empty(?=[\s>])/g) ?? [];
    if (hits.length) {
      offenders.push(`${file.split(/[\\/]/).pop()}: ${hits.length}`);
    }
  }
  assert.deepEqual(offenders, [], `仍有 antd Empty 直引：${offenders.join(', ')}`);
});

test('空态不许再用 Alert「暂无…」形态（第二套空态；2026-12-02 配置四面板收编后钉死）', () => {
  // 判据：Alert 的 message 以「暂无」开头（字面量或模板串）即为空态自绘，
  // 应改用 EmptyState（compact 档给抽屉/面板）。「不支持/未配置」等能力缺失
  // 是 info 提示不是空态，不在本规则内。
  const offenders: string[] = [];
  for (const file of walk(SRC.pathname.replace(/^\/([A-Za-z]:)/, '$1'))) {
    const src = stripComments(readFileSync(file, 'utf8'));
    if (/message=(?:"暂无|\{`暂无)/.test(src)) {
      offenders.push(file.split(/[\\/]/).pop() ?? file);
    }
  }
  assert.deepEqual(offenders, [], `Alert 式空态回潮（改用 EmptyState）：${offenders.join(', ')}`);
});
