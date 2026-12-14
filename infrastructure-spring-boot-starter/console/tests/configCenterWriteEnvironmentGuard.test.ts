import assert from 'node:assert/strict';
import test from 'node:test';
import { readFileSync } from 'node:fs';
import {
  isConfigWriteEnvironmentProtected,
} from '../src/features/config-center/configWriteEnvironment.ts';
import { stripComments } from './helpers/sourceText.ts';

const page = stripComments(
  readFileSync(new URL('../src/pages/ConfigCenterPage.tsx', import.meta.url), 'utf8'),
).replace(/\r\n/g, '\n');

test('configuration writes allow only explicit test environment tokens', () => {
  for (const environment of ['dev', 'qa', 'uat', 'test', 'testing', 'local', 'sit', 'perf']) {
    assert.equal(isConfigWriteEnvironmentProtected(environment), false, environment);
  }
  assert.equal(isConfigWriteEnvironmentProtected('intl-qa'), false);
  assert.equal(isConfigWriteEnvironmentProtected('cn_uat'), false);
});

test('production, staging, missing, and unknown config environments remain write-protected', () => {
  for (const environment of [
    'prod', 'prd', 'production', 'pro', 'intl-prd', 'production01',
    'staging', 'gray', 'unknown', '', '   ', null, undefined,
  ]) {
    assert.equal(isConfigWriteEnvironmentProtected(environment), true, String(environment));
  }
});

test('active, blueprint, and clone write gates share the fail-closed environment guard', () => {
  assert.match(page, /import \{ isConfigWriteEnvironmentProtected \} from '\.\.\/features\/config-center\/configWriteEnvironment';/);
  assert.match(page, /const activeNamespaceIsProduction = useMemo\(\s*\(\) => isConfigWriteEnvironmentProtected\(activeNamespace\?\.environment\),/);
  assert.match(page, /namespaceIsProduction: targetNamespace === null\s*\|\| isConfigWriteEnvironmentProtected\(targetNamespace\.environment\),/);
  assert.match(page, /disabled: isPublicNamespaceShape\(item\.namespaceId, item\.namespaceName\)\s*\|\| isConfigWriteEnvironmentProtected\(item\.environment\),/);
  assert.match(page, /const openBlueprintCreate = useCallback\(async \(entry: ConfigEntry, targetNamespaceId: string\) => \{[\s\S]{0,420}?isConfigWriteEnvironmentProtected\(targetNamespace\.environment\)/);
  assert.match(page, /const runCloneGroup = useCallback\(async \(\) => \{\s*const targetNamespace = namespaces\.find\([\s\S]{0,350}?isConfigWriteEnvironmentProtected\(targetNamespace\.environment\)/);
  assert.match(page, /cloneRunning \|\| isConfigWriteEnvironmentProtected\(\s*namespaces\.find\(\(item\) => item\.namespaceId === cloneTargetNs\)\?\.environment\)/);
  assert.doesNotMatch(page, /environment \?\? ''\)\.trim\(\)\.toLowerCase\(\) === 'prod'/);
});
