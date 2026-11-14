import assert from 'node:assert/strict';
import { existsSync, readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';

/**
 * **GitHub issue 模板有效性守卫**（2026-11-14）。
 *
 * <h3>为什么要测这个</h3>
 * issue 模板写坏了**不会有任何报错**：GitHub 会把 YAML 当成纯文本显示，
 * 或者干脆不显示「新建 issue」入口。维护者只会在某天发现「怎么没人按模板提」时才知道。
 * 这与本仓其它「静默失效」问题是同一类——所以用测试钉住。
 *
 * <h3>钉什么</h3>
 * <ol>
 *   <li>三份文件都在（bug / feature / config）；</li>
 *   <li>每个表单条目都有 `type` 与 `attributes.label`（缺了 GitHub 不渲染该条目）；</li>
 *   <li>`id` 唯一且只含小写字母数字下划线（GitHub 对 id 有格式要求）；</li>
 *   <li>禁止出现**真实凭据样式**的占位符（模板本身必须是安全示范）；</li>
 *   <li>`config.yml` 的 contact_links 指向的路径真实存在——否则用户点进去是 404。</li>
 * </ol>
 */
const HERE = dirname(fileURLToPath(import.meta.url));

function findRepoRoot(start) {
  let current = start;
  for (let depth = 0; depth < 8; depth += 1) {
    if (existsSync(join(current, 'CONTRIBUTING.md'))) return current;
    const parent = dirname(current);
    if (parent === current) break;
    current = parent;
  }
  throw new Error('找不到仓根');
}

const REPO_ROOT = findRepoRoot(HERE);
const TEMPLATE_DIR = join(REPO_ROOT, '.github', 'ISSUE_TEMPLATE');
const read = (name) => readFileSync(join(TEMPLATE_DIR, name), 'utf8').replace(/\r\n/g, '\n');

const FORMS = ['bug_report.yml', 'feature_request.yml'];

test('三份 issue 模板文件都在', () => {
  for (const name of [...FORMS, 'config.yml']) {
    assert.ok(existsSync(join(TEMPLATE_DIR, name)), `缺少 .github/ISSUE_TEMPLATE/${name}`);
  }
});

test('每个表单条目都有 type 与 label（缺了 GitHub 不渲染该条目）', () => {
  for (const name of FORMS) {
    const text = read(name);
    // 顶层结构：name / description / title / labels / body
    for (const key of ['name:', 'description:', 'body:']) {
      assert.ok(text.includes(`\n${key}`) || text.startsWith(key), `${name} 缺少 ${key}`);
    }
    // 每个 body 条目必须以 `- type:` 开头。
    // `markdown` 类型是特例：它只有 `value`，没有 `label`（GitHub 允许且常用作文首说明），
    // 守卫第一版把这个特例当成错误报了——**读取口径不区分类型，就会误报正确写法**。
    const entries = text.split('\n  - type:').slice(1);
    assert.ok(entries.length >= 3, `${name} 只有 ${entries.length} 个条目，疑似结构写坏`);
    for (const entry of entries) {
      const type = entry.split('\n')[0].trim();
      if (type === 'markdown') {
        assert.match(entry.slice(0, 400), /value:/, `${name} 的 markdown 条目缺少 value`);
        continue;
      }
      assert.match(
        entry.slice(0, 400),
        /label:/,
        `${name} 的 ${type} 条目缺少 label（GitHub 会不渲染或报错）`,
      );
    }
  }
});

test('条目 id 唯一且符合 GitHub 格式（小写字母/数字/下划线）', () => {
  for (const name of FORMS) {
    const text = read(name);
    const ids = [...text.matchAll(/^\s{4}id:\s*(\S+)$/gm)].map((m) => m[1]);
    assert.ok(ids.length > 0, `${name} 找不到任何 id`);
    const seen = new Set();
    for (const id of ids) {
      assert.match(id, /^[a-z0-9_]+$/, `${name} 的 id「${id}」不符合 GitHub 要求（只允许小写字母数字下划线）`);
      assert.ok(!seen.has(id), `${name} 的 id「${id}」重复`);
      seen.add(id);
    }
  }
});

test('模板里不得出现真实凭据样式的占位符', () => {
  // 模板是安全示范：不能诱导用户贴真实 key / password / token
  for (const name of FORMS) {
    const text = read(name);
    assert.doesNotMatch(
      text,
      /(password|secret|token)\s*[:=]\s*["']?[A-Za-z0-9+/_-]{16,}/i,
      `${name} 里出现了疑似真实凭据的示例值——模板必须示范打码`,
    );
  }
  // 至少要有「不含真实凭据」的确认项
  assert.match(
    read('bug_report.yml'),
    /不含真实凭据|不要贴真实凭据/,
    'bug 模板必须提醒不要贴真实凭据（本项目承诺凭据永不外泄，issue 里也一样）',
  );
});

test('config.yml 的 contact_links 指向真实存在的文件', () => {
  const text = read('config.yml');
  const urls = [...text.matchAll(/url:\s*(\S+)/g)].map((m) => m[1]);
  assert.ok(urls.length >= 2, 'contact_links 至少应指向接入指南与安全策略');
  const missing = [];
  for (const url of urls) {
    const match = /blob\/master\/(.+)$/.exec(url);
    if (!match) continue; // 非本仓链接不做文件校验
    const path = join(REPO_ROOT, match[1]);
    if (!existsSync(path)) missing.push(`${url} -> 本地不存在`);
  }
  assert.deepEqual(missing, [], `contact_links 指向了不存在的文件（用户点开是 404）：\n${missing.join('\n')}`);
});
