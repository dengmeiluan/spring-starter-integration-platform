import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import test from 'node:test';
import { fileURLToPath } from 'node:url';
import { INFRA_TERMS } from '../src/pages/infraTerms.ts';

const here = path.dirname(fileURLToPath(import.meta.url));
const readSource = (name: string) => fs.readFileSync(
  path.resolve(here, `../src/pages/${name}`),
  'utf8',
);
// Plan2-E1 壳瘦身：连接域组件迁入 features/connections/，字阶断言一并覆盖
const readFeature = (name: string) => fs.readFileSync(
  path.resolve(here, `../src/features/connections/${name}`),
  'utf8',
);

test('infra terms are the single wording for source and readonly verify', () => {
  assert.equal(INFRA_TERMS.source, '来源');
  assert.equal(INFRA_TERMS.refreshSources, '刷新来源');
  assert.equal(INFRA_TERMS.verifyReadonly, '只读验证');
  assert.equal(INFRA_TERMS.verifiedReadonly, '已只读验证');
});

test('all infrastructure page sources avoid drifted wording', () => {
  const pagesDir = path.resolve(here, '../src/pages');
  const files = fs.readdirSync(pagesDir)
    // infraTerms.ts 自身注释合法引用旧词，排除
    .filter((name) => /\.tsx?$/.test(name) && name !== 'infraTerms.ts');
  assert.ok(files.length > 0, 'expected infrastructure page sources to scan');
  for (const name of files) {
    const source = readSource(name);
    assert.doesNotMatch(source, /资源源/, `${name} still uses 资源源`);
    assert.doesNotMatch(source, /实时确认/, `${name} still uses 实时确认`);
    assert.doesNotMatch(source, /验证此连接/, `${name} still uses 验证此连接`);
    assert.doesNotMatch(source, /立即验证/, `${name} still uses 立即验证`);
    assert.doesNotMatch(source, /重新扫描来源/, `${name} still uses 重新扫描来源`);
  }
});

test('worded actions reference the shared terms constants', () => {
  const locator = readSource('ResourceLocatorPage.tsx');
  assert.match(locator, /INFRA_TERMS\.refreshSources/);
  assert.match(locator, /INFRA_TERMS\.verifyReadonly/);
  const connections = readSource('ConnectionsPage.tsx') + readFeature('DetailDrawer.tsx');
  assert.match(connections, /INFRA_TERMS\.verifyReadonly/);
});
