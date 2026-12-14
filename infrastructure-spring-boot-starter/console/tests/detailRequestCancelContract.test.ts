import test from 'node:test';
import { resourceLocatorImplementationSource } from './helpers/resourceLocatorSource.ts';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { join } from 'node:path';

/**
 * 「所有页面请求可取消」在详情链路的守卫（2026-11-27）。
 *
 * <p>背景：table-metadata / detail-panels 每次都真实读中间件（Kafka describe / ES mapping），
 * 关抽屉或换资源时若不 abort，请求会继续在后台跑完——序号守卫只防「响应串号」，
 * 不省对源的压力。本文件钉住三层：
 * <ol>
 *   <li>API 层两个函数必须挂 signal（默认 currentNavigationSignal —— 换页即断）；</li>
 *   <li>ResourceDetailPanels 卸载与换资源/换环境时必须 abortRef.abort()；</li>
 *   <li>ResourceLocatorPage 的换资源/关抽屉路径必须 abort table-metadata。</li>
 * </ol>
 * 真实交互证据：关抽屉 → 两个请求均 net::ERR_ABORTED 且无失败提示；
 * 负控（禁用 unmount abort）→ 不再中止。
 */

const REPO = join(import.meta.dirname, '..');
const read = (...parts) => readFileSync(join(REPO, ...parts), 'utf8');

function stripComments(source) {
  return source.replace(/\/\*[\s\S]*?\*\//g, '').replace(/^\s*\/\/.*$/gm, '');
}

test('详情 API 必须挂 signal（默认当前导航信号）', () => {
  const api = stripComments(read('src', 'api', 'infrastructure.ts'));
  assert.match(api, /getInfrastructureTableMetadata\([\s\S]{0,600}?signal:\s*options\?\.signal\s*\?\?\s*currentNavigationSignal\(\)/,
    'table-metadata 缺 signal（关抽屉/换页都不会中止）');
  assert.match(api, /getInfrastructureResourcePanels\([\s\S]{0,600}?signal:\s*options\?\.signal\s*\?\?\s*currentNavigationSignal\(\)/,
    'detail-panels 缺 signal（关抽屉/换页都不会中止）');
});

test('ResourceDetailPanels：卸载与换资源/换环境都要 abort', () => {
  const panels = stripComments(read('src', 'components', 'ResourceDetailPanels.tsx'));
  assert.match(panels, /useEffect\(\(\)\s*=>\s*\(\)\s*=>\s*\{\s*abortRef\.current\?\.abort\(\);/,
    '缺卸载中止（关抽屉后请求仍在后台跑）');
  assert.match(panels, /abortRef\.current\?\.abort\(\);\s*const controller = new AbortController\(\);/,
    'load 未中止上一请求（换环境时两个环境的面板请求会并行）');
  assert.match(panels, /\[\s*resourceKey,\s*environment\s*\]\)/,
    '换资源/换环境清态 effect 必须包含 environment 依赖');
});

test('连接详情子面板：关联资源/配置请求也挂 signal 且关抽屉即断', () => {
  const api = stripComments(read('src', 'api', 'infrastructure.ts'));
  assert.match(api, /fetchConnectionRelatedResources\([\s\S]{0,600}?signal:\s*options\?\.signal\s*\?\?\s*currentNavigationSignal\(\)/,
    'related-resources 缺 signal');
  assert.match(api, /fetchConnectionRelatedConfigs\([\s\S]{0,600}?signal:\s*options\?\.signal\s*\?\?\s*currentNavigationSignal\(\)/,
    'related-configs 缺 signal');
  const drawer = stripComments(read('src', 'features', 'connections', 'DetailDrawer.tsx'));
  assert.match(drawer, /return \(\)\s*=>\s*abortRef\.current\?\.abort\(\);/,
    '子面板卸载未中止（关抽屉后请求仍在跑）');
  assert.match(drawer, /isRequestCancelled\(error\)/,
    '取消必须与失败区分（关抽屉不得把面板打成「加载失败」）');
});

test('资源「配置原文」定义区：topic-config / index-mapping / consumer-group-detail 也要可中止', () => {
  const api = stripComments(read('src', 'api', 'infrastructure.ts'));
  for (const fn of ['getInfrastructureTopicConfig', 'getInfrastructureIndexMapping', 'getInfrastructureConsumerGroupDetail']) {
    const idx = api.indexOf(`export function ${fn}(`);
    assert.ok(idx >= 0, `${fn} 找不到`);
    const slice = api.slice(idx, idx + 500);
    assert.match(slice, /signal:\s*options\?\.signal\s*\?\?\s*currentNavigationSignal\(\)/,
      `${fn} 缺 signal（读中间件的定义端点，关抽屉后仍在跑）`);
  }
  const page = resourceLocatorImplementationSource();
  assert.match(page, /definitionAbortRef\.current\?\.abort\(\)/,
    'loadDefinition/关闭路径缺 abort');
  const close = page.slice(page.indexOf('const closeDetail = useCallback'), page.indexOf('const closeDetail = useCallback') + 700);
  assert.match(close, /definitionAbortRef\.current\?\.abort\(\);/,
    'closeDetail 未中止在飞定义请求');
});

test('配置「监听者」面板：读 Nacos 的请求也要可中止', () => {
  const api = stripComments(readFileSync(join(REPO, 'src', 'api', 'configCenter.ts'), 'utf8'));
  const idx = api.indexOf('export async function fetchConfigListeners(');
  assert.ok(idx >= 0, 'fetchConfigListeners 找不到');
  const slice = api.slice(idx, idx + 600);
  assert.match(slice, /signal\?:\s*AbortSignal/,
    'params 里缺可选 signal（apiParamMappingContracts 要求可选字段必须被读到）');
  assert.match(slice, /signal:\s*params\.signal\s*\?\?\s*currentNavigationSignal\(\)/,
    'signal 未被真正映射到 request（传了也会静默丢）');
  const panel = stripComments(readFileSync(join(REPO, 'src', 'features', 'config-center', 'ConfigListenersPanel.tsx'), 'utf8'));
  assert.match(panel, /return \(\)\s*=>\s*abortRef\.current\?\.abort\(\);/,
    '面板卸载未中止（关抽屉后仍在读 Nacos）');
  assert.match(panel, /isRequestCancelled\(error\)/,
    '取消必须与失败区分');
});

test('ResourceLocatorPage：换资源与关抽屉都要 abort table-metadata', () => {
  const page = resourceLocatorImplementationSource();
  assert.match(page, /tableMetadataAbortRef\.current\?\.abort\(\)/,
    '缺 tableMetadataAbortRef abort');
  const close = page.slice(page.indexOf('const closeDetail = useCallback'), page.indexOf('const closeDetail = useCallback') + 600);
  assert.match(close, /tableMetadataAbortRef\.current\?\.abort\(\);/,
    'closeDetail 没中止在飞 table-metadata（关抽屉后仍在读中间件）');
  assert.match(page, /isRequestCancelled\(error\)/,
    '取消必须与失败区分（取消不得落失败态）');
});
