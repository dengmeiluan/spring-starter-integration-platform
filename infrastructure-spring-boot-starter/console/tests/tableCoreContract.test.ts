import assert from 'node:assert/strict';
import test from 'node:test';
import { readFileSync, readdirSync } from 'node:fs';
import { join, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';

const __dirname = dirname(fileURLToPath(import.meta.url));

/* 二百三十七批 I1 验收门②：table-core/** 零 react/antd/vue import。
   table-core 是跨框架纯函数层（es console 同源平移），一旦引入框架依赖即破坏
   「逻辑与渲染分离」的接入架构。仿 cssStructure.test.ts 守卫风格。 */

const CORE_DIR = join(__dirname, '../src/utils/table-core');

test('table-core 文件清单非空（防空跑假绿）', () => {
  const files = readdirSync(CORE_DIR).filter(f => f.endsWith('.ts'));
  assert.ok(files.length >= 5, `table-core 应至少 5 个模块，实得 ${files.length}: ${files.join(',')}`);
});

test('table-core/** 零 react/antd/vue import（跨框架纯函数层契约）', () => {
  const files = readdirSync(CORE_DIR).filter(f => f.endsWith('.ts'));
  const offenders: string[] = [];
  for (const f of files) {
    const src = readFileSync(join(CORE_DIR, f), 'utf-8');
    /* import 与 from 子句中任何 react/antd/vue 系来源都算违例 */
    if (/\bfrom\s+['"](react|antd|vue|@ant-design[^'"]*|@mui[^'"]*)['"]/.test(src)
      || /require\(['"](react|antd|vue)['"]\)/.test(src)) {
      offenders.push(f);
    }
  }
  assert.deepEqual(offenders, []);
});

test('table-core 禁 window.localStorage（node --test 环境纪律，infra 纯函数禁令对齐）', () => {
  const files = readdirSync(CORE_DIR).filter(f => f.endsWith('.ts'));
  const offenders: string[] = [];
  for (const f of files) {
    if (/window\.localStorage|localStorage\.getItem|localStorage\.setItem/.test(readFileSync(join(CORE_DIR, f), 'utf-8'))) {
      offenders.push(f);
    }
  }
  assert.deepEqual(offenders, [], '纯函数层禁浏览器存储——持久化归调用方（es useTablePrefs 模式）');
});
