import { readFileSync } from 'node:fs';
import test from 'node:test';
import assert from 'node:assert/strict';

const connectionsPage = readFileSync(
  new URL('../src/pages/ConnectionsPage.tsx', import.meta.url),
  'utf8',
);
const resourcePage = readFileSync(
  new URL('../src/pages/ResourceLocatorPage.tsx', import.meta.url),
  'utf8',
);
const locatorView = readFileSync(
  new URL('../src/features/resource-locator/resourceLocatorView.ts', import.meta.url),
  'utf8',
);
const configCenterPage = readFileSync(
  new URL('../src/pages/ConfigCenterPage.tsx', import.meta.url),
  'utf8',
);

/**
 * 页长档位与后端上限的对齐守卫。
 *
 * 事故形态（2026-11-13 配置中心）：前端按 A 的上限请求、后端按 B 的上限拒绝，
 * 结果列表永远加载不出来。这条测试把三条链路的「控制台档位」抄成常量，
 * 让「前端选得到、后端不认」这种缝在改档位时立刻暴露。
 */

const CONSOLE_TIERS = [100, 200, 500, 1000]; // 连接中心 / 资源中心共用档位
const BACKEND_MAX = {
  connections: 1000,   // InfrastructureConnectionQueryNormalizer.MAX_PAGE_SIZE
  resourceLocator: 1000, // InfrastructureResourceLocatorServiceImpl.MAX_PAGE_SIZE
  configCenterService: 200, // DefaultInfrastructureConfigCenterService.MAX_PAGE_SIZE
  configCenterChannel: 500, // DefaultNacosDataPlaneClient.BROWSER_MAX_PAGE_SIZE
};

test('every console tier is accepted by both backend ceilings it can reach', () => {
  for (const tier of CONSOLE_TIERS) {
    assert.ok(tier <= BACKEND_MAX.connections,
      `连接中心档位 ${tier} 超过后端上限 ${BACKEND_MAX.connections}`);
    assert.ok(tier <= BACKEND_MAX.resourceLocator,
      `资源中心档位 ${tier} 超过后端上限 ${BACKEND_MAX.resourceLocator}`);
  }
});

test('config center request stays under both of its ceilings', () => {
  // 配置中心不是档位选择，而是固定请求 200
  const match = configCenterPage.match(/pageSize:\s*(\d+)/);
  assert.ok(match, 'ConfigCenterPage 必须显式声明 pageSize');
  const requested = Number(match[1]);
  assert.ok(requested <= BACKEND_MAX.configCenterService,
    `配置中心请求 ${requested} 超过 service 上限 ${BACKEND_MAX.configCenterService}`);
  assert.ok(requested <= BACKEND_MAX.configCenterChannel,
    `配置中心请求 ${requested} 超过浏览通道上限 ${BACKEND_MAX.configCenterChannel}`);
});

test('the two page-size tiers in the console are the same list', () => {
  // 连接中心与资源中心共用档位：一边改了另一边不改，用户会在两个页面看到不同选项
  const connectionsTiers = connectionsPage.match(/CONNECTION_PAGE_SIZE_OPTIONS\s*=\s*\[([^\]]+)\]/);
  assert.ok(connectionsTiers, '找不到连接中心档位声明');
  const parsed = connectionsTiers[1]
    .split(',')
    .map((item) => Number(item.trim()))
    .filter((value) => Number.isFinite(value));
  assert.deepEqual(parsed, CONSOLE_TIERS,
    '连接中心档位与资源中心档位必须一致');

  assert.match(resourcePage, /pageSizeOptions=\{\[100, 200, 500, 1000\]\}/,
    '资源中心档位必须与连接中心一致');
});

test('resource locator only persists a whitelisted page size', () => {
  // localStorage 里被改坏的页长不能让后端收到越界值
  assert.match(locatorView, /PAGE_SIZE_VALUES\.includes\(value\)/);
});
