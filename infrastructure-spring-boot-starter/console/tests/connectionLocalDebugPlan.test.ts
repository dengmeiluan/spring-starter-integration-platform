import assert from 'node:assert/strict';
import test from 'node:test';

import {
  localDebugProviderBreakdown,
  localDebugProviderExclusionGuidance,
  localDebugProviderStrategyDescription,
} from '../src/features/connections/connectionLocalDebugPlan.ts';

test('groups unique connections and their original source references by provider', () => {
  const result = localDebugProviderBreakdown([
    { providerType: 'TENCENT_MSE', sourceReferenceCount: 3 },
    { providerType: 'ALIYUN_MSE', sourceReferenceCount: 2 },
    { providerType: 'TENCENT_MSE', sourceReferenceCount: 1 },
  ]);

  assert.deepEqual(result, [
    { providerType: 'TENCENT_MSE', uniqueConnections: 2, sourceReferences: 4 },
    { providerType: 'ALIYUN_MSE', uniqueConnections: 1, sourceReferences: 2 },
  ]);
});

test('explains fallback and strict provider modes without claiming cross-cloud equivalence', () => {
  assert.match(
    localDebugProviderStrategyDescription('PREFER_WITH_FALLBACK', 'TENCENT_MSE'),
    /优先.*缺失.*保留/,
  );
  assert.match(
    localDebugProviderStrategyDescription('ONLY_PREFERRED', 'TENCENT_MSE'),
    /只保留.*不会猜测.*等价/,
  );
});

test('turns strict provider exclusions into an actionable recovery instruction', () => {
  assert.equal(
    localDebugProviderExclusionGuidance('ONLY_PREFERRED', '腾讯云 MSE', 0),
    null,
  );
  assert.match(
    localDebugProviderExclusionGuidance('ONLY_PREFERRED', '腾讯云 MSE', 20) || '',
    /20.*腾讯云 MSE.*优先目标，缺失时回退/,
  );
});
