import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';
import test from 'node:test';

const API_DIR = new URL('../src/api/', import.meta.url);
const FILES = readdirSync(API_DIR).filter((name) => name.endsWith('.ts'));

/**
 * 「类型里有、映射里没有」的守卫。
 *
 * <p>这个仓里同一个 bug 出现过**三次**（都在同一族 API 上）：
 * <ol>
 *   <li>2026-11-18 早：`byKey` 加进类型但没加进 api 的逐字段映射 → 页面永远收不到；</li>
 *   <li>同日：`minMs` 前端传了、端点没这个参数（同类：两侧字段对不上）；</li>
 *   <li>同日：`limit` 加进类型但没加进映射 → 「导出带上已加载行数」静默失效。</li>
 * </ol>
 *
 * <p>tsc 不会报：类型层面完全合法——`limit` 是可选的，不传就不传。
 * 于是**只有人眼或真机**能发现，而这两者都靠不住。
 *
 * <p>判据：凡是形如 `function f(params: { a?: T; b?: T } = {})` 的函数，
 * 每个可选字段都必须在函数体里以 `params.<字段>` 的形式被读到。
 * 抓不到的四舍五入（例如把整个 params 直接透传）会以「找不到类型块」跳过，宁可漏报。
 */
function paramTypedFunctions(source) {
  const results = [];
  // 允许有/无默认值、允许返回类型标注；只吃**内联**对象类型（接口名无法静态展开，跳过）
  const pattern = /export\s+(?:async\s+)?function\s+(\w+)\s*\(\s*params:\s*\{([\s\S]*?)\}\s*(?:=[^)]{0,40})?\)\s*(?::[^{]+)?\{/g;
  let match;
  while ((match = pattern.exec(source)) !== null) {
    const name = match[1];
    const typeBody = match[2];
    const bodyStart = pattern.lastIndex;
    // 函数体到下一个顶层 `\n}` 为止（本仓 api 函数都是扁平 async 函数）
    const end = source.indexOf('\n}', bodyStart);
    const body = source.slice(bodyStart, end < 0 ? source.length : end);
    const optionalKeys = [...typeBody.matchAll(/(\w+)\?\s*:/g)].map((m) => m[1]);
    results.push({ name, optionalKeys, body });
  }
  return results;
}

const ALL = FILES.flatMap((file) => {
  const source = readFileSync(new URL(file, API_DIR), 'utf8');
  return paramTypedFunctions(source).map((entry) => ({ ...entry, file }));
});

test('解析器找到了带 params 的 API 函数（否则判据等于没跑）', () => {
  assert.ok(ALL.length >= 4, `只解析到 ${ALL.length} 个 params 型函数，解析可能失效`);
  const withKeys = ALL.filter((entry) => entry.optionalKeys.length > 0);
  assert.ok(withKeys.length >= 4, `只解析到 ${withKeys.length} 个带可选字段的函数`);
  // 这两处是历史事故现场，必须始终在覆盖范围内
  const names = withKeys.map((entry) => entry.name);
  for (const required of ['exportMcpCallsCsv', 'listMcpKeyCalls']) {
    assert.ok(names.includes(required), `${required} 没有被解析到——判据对它失效了`);
  }
});

test('params 里的每个可选字段都必须在函数体里被读到（逐字段映射容易漏）', () => {
  const offenders = [];
  for (const entry of ALL) {
    for (const key of entry.optionalKeys) {
      if (!entry.body.includes(`params.${key}`)) {
        offenders.push(
          `${entry.file} · ${entry.name}：类型里有 \`${key}?\`，但函数体里从没读 \`params.${key}\``
          + '——逐字段映射漏掉它时 tsc 不会报，调用方传了也静默丢失',
        );
      }
    }
  }
  assert.deepEqual(offenders, [], '这些字段在映射里被漏掉了：\n  ' + offenders.join('\n  '));
});
