import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

const REPO = new URL('../../..', import.meta.url);
const read = (rel) => readFileSync(new URL(rel, REPO), 'utf8');

/**
 * 设计系统里的「守卫清单」不许把守卫说小。
 *
 * <p>2026-11-19 的实际事故：`docs/MCP.md` 的清单长期写着「可达性（三档 × 六页 × 四项）」，
 * 而现实早就是五项、150 条，后来还多了产物校验、api 参数映射、耦合数值、元守卫。
 * **文档说小了，读者会以为覆盖就这么点，于是新增断言时没人去补文档。**
 *
 * <p>所以这里盯两件事：
 * <ol>
 *   <li>清单里提到的每条守卫文件都必须真的存在（不许写不存在的守卫）；</li>
 *   <li>可达性断言的条数必须与脚本现状一致——
 *       条数 = 路由数 × 档位数 × 每条路由的断言数（5 条），由脚本源码算出来，不靠人记。</li>
 * </ol>
 */

const GUARD = read('infrastructure-spring-boot-starter/console/scripts/verify-host-height.mjs');
const DOC = read('docs/DESIGN-SYSTEM.md');

/** 从守卫脚本里数出 ROUTES 与 PROFILES 的条目数。 */
function counts() {
  const routesBlock = GUARD.match(/const ROUTES = \[([\s\S]*?)\n\];/);
  const profilesBlock = GUARD.match(/const PROFILES = \[([\s\S]*?)\n\];/);
  assert.ok(routesBlock, '守卫里找不到 ROUTES');
  assert.ok(profilesBlock, '守卫里找不到 PROFILES');
  const routes = [...routesBlock[1].matchAll(/^\s*\['/gm)].length;
  const profiles = [...profilesBlock[1].matchAll(/name:/g)].length;
  return { routes, profiles };
}

/** 每条路由的断言数：页面级不滚 / scrollY 归零 / 视口外内容可达 / 无内部横滚 / 无横向裁切。 */
const ASSERTIONS_PER_ROUTE = 5;

test('设计系统里写的断言条数与守卫脚本一致', () => {
  const { routes, profiles } = counts();
  assert.ok(routes >= 6, `只数出 ${routes} 条路由，解析可能失效`);
  assert.ok(profiles === 4, `只数出 ${profiles} 个视口档（应为 4），解析可能失效或档位被删`);
  const expected = routes * profiles * ASSERTIONS_PER_ROUTE;
  assert.ok(
    DOC.includes(`共 ${expected} 条`),
    `docs/DESIGN-SYSTEM.md 没有写明「共 ${expected} 条」——清单可能已落后于守卫（当前 ${routes} 路由 × ${profiles} 档 × ${ASSERTIONS_PER_ROUTE}）`,
  );
});

test('清单里点名的守卫文件必须真实存在', () => {
  // 从设计系统里抽出所有 `tests/xxx.test.ts` 引用，逐个验证文件在
  const referenced = [...DOC.matchAll(/tests\/([A-Za-z0-9]+\.test\.ts)/g)].map((m) => m[1]);
  assert.ok(referenced.length >= 4, `只解析到 ${referenced.length} 个守卫文件引用`);
  const missing = referenced.filter((file) => {
    try {
      read(`infrastructure-spring-boot-starter/console/tests/${file}`);
      return false;
    } catch {
      return true;
    }
  });
  assert.deepEqual(missing, [], `设计系统点名了不存在的守卫文件：${missing.join(', ')}`);
});

test('四条「同类事故」守卫必须都在清单里（漏一条就等于没告知来者）', () => {
  for (const name of ['apiParamMappingContracts', 'coupledNumericContracts', 'guardMetaContracts', 'mcpDocsDrift']) {
    assert.ok(DOC.includes(name), `设计系统守卫清单缺 ${name}——它是真实存在的守卫，不写就等于没告知`);
  }
});
