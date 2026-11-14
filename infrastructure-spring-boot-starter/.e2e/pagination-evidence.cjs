// .e2e/pagination-evidence.cjs —— 现网翻页失效取证（规格 D5 防回归基线，Task 10）
//
// 目标：对现网连接中心（1.0.22 console，宿主 quotehub）复现「点击页码无反应」，
// 采集 DOM / 事件 / 网络三路证据，根因结论写入 log 末尾——供 Task 13 重写后回归断言定制。
//
// 用法：node .e2e/pagination-evidence.cjs <base-url> <token>
//   base-url 形如 http://quotehub.innodealing.com/quotehub 或 http://localhost:7788/quotehub（无尾斜杠）
//   token   quotehub 自签 JWT（产线：infra-w3-audit/w8-prod-token.py 产出的 prod-token.txt 内容；
//           本地：dev deng_test JWT）。console 路由为 hash 路由（#/connections），
//           登录态注入沿用 w8-prod-conn-shot.cjs 同款：localStorage['quote-hub-admin-auth']。
//   playwright 引入：优先 require('playwright')（NODE_PATH 或本地 node_modules），
//           失败兜底本机全局 D:\nvm\node_global\node_modules\playwright（w2-audit.js 同款环境）。
//
// 产出（与脚本同目录）：
//   .e2e/pagination-evidence.png —— 点击第 2 页后的全页截图
//   .e2e/pagination-evidence.log —— console/pageerror 全程日志 + 初始/翻页网络请求 +
//                                    before/after 对照 + 根因结论判读段
//
// 判读维度（Step 3 结论框架）：
//   A. active 不变 + 无网络请求 + firstRow 不变 → 受控分页状态断裂（onChange 未生效或被 clamp 覆盖）
//   B. active 变了但 firstRow 不变 → 数据未变（本地切片失败）
//   C. 非 force 点击超时 / elementFromPoint 落点非分页器 → overlay 遮挡（pointer-events）
//   D. console/pageerror 有输出 → JS 异常根因直证
//   E. active/firstRow 均变 + 无网络请求 → 本地切片翻页「正常工作」（全量模式特征，
//      非 bug，但为 2.0.0 服务端分页改造前的行为基线——重写后此路径必发网络请求）

let chromium;
try {
  ({ chromium } = require('playwright'));
} catch {
  ({ chromium } = require('D:/nvm/node_global/node_modules/playwright'));
}
const fs = require('fs');
const path = require('path');

const OUT_DIR = __dirname;
const CONN_API_RE = /\/api\/infrastructure\/connections/;

(async () => {
  const [base, token] = process.argv.slice(2);
  if (!base || !token) {
    console.error('usage: node .e2e/pagination-evidence.cjs <base-url> <token>');
    process.exit(2);
  }
  const consoleUrl = `${base.replace(/\/$/, '')}/infrastructure-console/index.html`;
  const logs = [];
  const log = (line) => { logs.push(line); console.log(line); };

  const browser = await chromium.launch({ headless: true });
  const ctx = await browser.newContext({ viewport: { width: 1600, height: 900 } });
  const page = await ctx.newPage();

  // 全程采集：console / pageerror / connections 相关网络请求（带时间戳与查询参数）
  const requests = [];
  page.on('console', (m) => logs.push(`[console.${m.type()}] ${m.text()}`));
  page.on('pageerror', (e) => logs.push(`[pageerror] ${e.message}`));
  page.on('request', (r) => {
    if (CONN_API_RE.test(r.url()) && r.method() === 'GET') {
      requests.push({ at: new Date().toISOString().slice(11, 23), url: r.url() });
    }
  });

  // 登录态注入（w8-prod-conn-shot.cjs 同款：先落 localStorage 再 reload 进入路由）
  await page.goto(consoleUrl, { waitUntil: 'domcontentloaded', timeout: 45000 });
  await page.evaluate((t) => {
    localStorage.setItem('quote-hub-admin-auth', JSON.stringify({ state: { token: t }, version: 0 }));
  }, token);
  await page.reload({ waitUntil: 'domcontentloaded', timeout: 45000 });
  await page.goto(`${consoleUrl}#/connections`, { waitUntil: 'domcontentloaded', timeout: 45000 });
  log(`[nav] ${page.url()}`);

  // 等表格行渲染（现网首轮可能慢，w8 先例 120s）；分页器双选择器兜底
  await page.waitForSelector('tbody tr.ant-table-row', { timeout: 120000 });
  await page.locator('.ant-spin-spinning').first().waitFor({ state: 'detached', timeout: 30000 }).catch(() => {});
  const pager = page.locator('.connection-table-region .ant-pagination, .ant-pagination').last();
  await pager.waitFor({ state: 'visible', timeout: 15000 });
  await page.waitForTimeout(1500);

  const snapshot = async (label) => {
    const active = await pager.locator('.ant-pagination-item-active').first().textContent()
      .catch(() => '?');
    const totalText = await pager.locator('.ant-pagination-total-text').first().textContent()
      .catch(() => '(no total text)');
    const firstRow = await page.locator('.ant-table-tbody tr.ant-table-row').first().innerText()
      .catch(() => '?');
    const rows = await page.locator('.ant-table-tbody tr.ant-table-row').count();
    return {
      label,
      url: page.url(),
      active: String(active || '').trim(),
      totalText: String(totalText || '').trim(),
      firstRow: String(firstRow || '').replace(/\s+/g, ' ').trim().slice(0, 80),
      rows,
    };
  };

  const before = await snapshot('before');
  const requestsBefore = requests.length;
  log('[initial-requests]');
  requests.forEach((r) => log(`  ${r.at} GET ${r.url}`));

  // —— 深挖探针 1（MutationObserver）：点击前启动，记录分页器 DOM 的一切变化。
  //    若点击后零 mutation → onChange 根本未触发；若出现「高亮变 2 又回 1」→ 受控值被覆盖 ——
  await page.evaluate(() => {
    window.__mutationLog = [];
    const pager = document.querySelector('.ant-pagination');
    if (!pager) return;
    const stamp = () => new Date().toISOString().slice(11, 23);
    const describe = (n) => `${n.tagName.toLowerCase()}${typeof n.className === 'string' ? '.' + n.className.split(/\s+/).slice(0, 2).join('.') : ''}`;
    new MutationObserver((muts) => {
      for (const m of muts) {
        window.__mutationLog.push({
          t: stamp(),
          kind: m.type === 'attributes' ? `attr:${m.attributeName}` : m.type,
          target: describe(m.target),
          value: (m.target.className || m.target.textContent || '').toString().replace(/\s+/g, ' ').slice(0, 70),
        });
      }
    }).observe(pager, {
      subtree: true, attributes: true, attributeFilter: ['class', 'aria-current', 'title', 'tabindex'],
      childList: true, characterData: true,
    });
  }).catch((e) => log(`[mutation-observer] inject failed: ${String(e.message).slice(0, 100)}`));

  // 定位第 2 页（多形态兜底；不存在则记录单页证据形态）
  const page2 = pager.locator('.ant-pagination-item-2, li[title="2"], button[title="2"]').first();
  const page2Count = await pager.locator('.ant-pagination-item-2, li[title="2"], button[title="2"]').count();
  if (page2Count === 0) {
    log('[evidence-form] 第 2 页元素不存在（单页或分页器形态不同）——截图留档');
    await page.screenshot({ path: path.join(OUT_DIR, 'pagination-evidence.png'), fullPage: true });
    log(`[conclusion] NEEDS_ATTENTION: 分页器无第 2 页可点（total="${before.totalText}" rows=${before.rows}）——`
      + '若现场「点击页码无反应」来自其他页码/形态，需按本脚本骨架扩展定位器后复跑');
    fs.writeFileSync(path.join(OUT_DIR, 'pagination-evidence.log'), logs.join('\n'));
    await browser.close();
    return;
  }

  // —— 证据 C（overlay 遮挡）：先「非 force」点击。命中失败 = hit-test 被拦截，即遮挡直证 ——
  let plainClickOk = true;
  let hitTest = null;
  try {
    await page2.click({ timeout: 5000 });
  } catch (e) {
    plainClickOk = false;
    log(`[click-without-force] FAILED: ${String(e.message).split('\n').slice(0, 4).join(' | ')}`);
    // 落点检测：第 2 页元素中心 elementFromPoint 命中的是什么（遮挡层直证）
    hitTest = await page2.evaluate((el) => {
      const r = el.getBoundingClientRect();
      const x = r.x + r.width / 2;
      const y = r.y + r.height / 2;
      const hit = document.elementFromPoint(x, y);
      const desc = (n) => (n ? `${n.tagName.toLowerCase()}${n.className && typeof n.className === 'string' ? '.' + n.className.split(/\s+/).slice(0, 3).join('.') : ''}` : 'null');
      return { point: { x: Math.round(x), y: Math.round(y) }, hit: desc(hit), insidePager: Boolean(hit && (hit === el || el.contains(hit))) };
    }).catch((e2) => ({ evaluateError: String(e2.message).slice(0, 120) }));
    log(`[hit-test] ${JSON.stringify(hitTest)}`);
    // force 兜底点击，保证后续 before/after 对照仍可采集
    await page2.click({ force: true, timeout: 5000 });
    log('[click-with-force] forced click issued (fallback)');
  }
  if (plainClickOk) log('[click-without-force] OK（无遮挡迹象，点击直接命中）');

  // —— 证据（网络）：点击后 8s 窗口内是否有新的 connections 请求 ——
  const respPromise = page.waitForResponse((r) => CONN_API_RE.test(r.url()), { timeout: 8000 }).catch(() => null);
  const resp = await respPromise;
  await page.waitForTimeout(2000);

  // —— 对照实验：点击「下一页」按钮是否同样无反应（排除 item-2 特异性/disabled 嫌疑） ——
  let nextClickActive = null;
  try {
    await pager.locator('.ant-pagination-next').first().click({ timeout: 5000 });
    await page.waitForTimeout(1200);
    nextClickActive = String(await pager.locator('.ant-pagination-item-active').first()
      .textContent().catch(() => '?')).trim();
    log(`[click-next] issued; active after next-click: ${nextClickActive}`);
  } catch (e) {
    nextClickActive = 'click-failed';
    log(`[click-next] FAILED: ${String(e.message).split('\n')[0]}`);
  }

  const after = await snapshot('after');
  await page.waitForTimeout(600);

  // —— 深挖探针 2（mutation 回放）：点击后分页器 DOM 是否发生过任何变化 ——
  const mutationLog = await page.evaluate(() => (window.__mutationLog || []).slice(0, 60)).catch(() => []);
  log('[mutations-on-pager]');
  if (mutationLog.length === 0) {
    log('  （零 mutation——点击后分页器 DOM 未发生任何变化：active 高亮从未变过，onChange 未触发）');
  } else {
    mutationLog.forEach((m) => log(`  ${m.t} ${m.kind} ${m.target} => ${m.value}`));
  }

  // —— 深挖探针 3（React fiber 探查）：沿分页器 DOM 的 fiber 链向上，读 rc-pagination/Table
  //    的实际 props（current 受控值 / onChange 是否 function）——绑定缺失直证 ——
  const fiberChain = await page.evaluate(() => {
    const el = document.querySelector('.ant-pagination');
    if (!el) return { error: 'no .ant-pagination' };
    const fiberKey = Object.keys(el).find((k) => k.startsWith('__reactFiber$'));
    if (!fiberKey) return { error: 'no __reactFiber$ key（非 React 渲染？）' };
    let fiber = el[fiberKey];
    const chain = [];
    let hops = 0;
    while (fiber && hops < 50) {
      const type = fiber.type;
      const name = typeof type === 'string' ? type
        : (type && (type.displayName || type.name)) || 'anon';
      const props = fiber.memoizedProps || {};
      const interesting = typeof props.onChange === 'function'
        || props.current !== undefined || props.total !== undefined
        || /pagination|table/i.test(String(name));
      if (interesting) {
        chain.push({
          component: String(name).slice(0, 40),
          current: props.current,
          total: props.total,
          pageSize: props.pageSize,
          onChangeType: typeof props.onChange,
          hasShowTotal: typeof props.showTotal,
        });
      }
      fiber = fiber.return;
      hops += 1;
    }
    return { chain: chain.slice(0, 12) };
  }).catch((e) => ({ error: String(e.message).slice(0, 120) }));
  log('[fiber-props-on-pager-chain]');
  log(JSON.stringify(fiberChain, null, 2));

  const requestsAfter = requests.slice(requestsBefore);
  log('[requests-after-click]');
  requestsAfter.forEach((r) => log(`  ${r.at} GET ${r.url}`));

  const hadNetworkCall = requestsAfter.length > 0;
  const facts = {
    before, after,
    hadNetworkCall,
    responseStatus: resp ? resp.status() : null,
    plainClickOk,
    hitTest,
    nextClickActive,
  };
  log('[facts]');
  log(JSON.stringify(facts, null, 2));

  // —— 结论判读（自动 + 人工复核段） ——
  const activeUnchanged = before.active === after.active;
  const firstRowUnchanged = before.firstRow === after.firstRow;
  const conclusions = [];
  // 深挖判读：mutation 零变化 → onChange 未触发（事件→状态链路断裂）；有变化但回弹 → 被覆盖
  const sawActiveFlip = mutationLog.some((m) => /ant-pagination-item-active/.test(m.value || '')
    && !/item-1\b/.test(m.value || ''));
  if (mutationLog.length === 0 && activeUnchanged) {
    conclusions.push('根因定位-事件链断裂: MutationObserver 在点击后零记录——分页器 DOM 从未变化，'
      + 'antd Pagination 的 onChange 回调未被触发（React 合成事件→handler 链路断在绑定层），'
      + '而非「状态更新后被覆盖」（覆盖形态会有 active 变 2 又回 1 的 mutation 轨迹）');
  }
  if (sawActiveFlip && activeUnchanged) {
    conclusions.push('根因定位-受控值被覆盖: mutation 轨迹出现高亮变化又回弹——setTablePage 生效后'
      + '受控 current 被旧值/重算值覆盖（受控状态机被外部刷新打断）');
  }
  if (fiberChain && fiberChain.chain && fiberChain.chain.length) {
    const pagerNode = fiberChain.chain.find((c) => c.current !== undefined || c.onChangeType === 'function');
    if (pagerNode) {
      conclusions.push(`fiber 直证: 分页器受控链上 current=${JSON.stringify(pagerNode.current)}、`
        + `onChange=${pagerNode.onChangeType}、total=${pagerNode.total}`
        + (pagerNode.onChangeType === 'function' ? '——onChange 已绑定（断裂在触发/更新层）'
          : '——onChange 缺失（绑定层断裂直证）'));
    }
  }
  if (nextClickActive !== null && nextClickActive === before.active) {
    conclusions.push('对照实验: 「下一页」按钮同样无反应（active 仍 ' + nextClickActive + '）——'
      + '非 item-2 元素特异性（非 disabled/定位问题），整个分页器交互链断裂');
  }
  if (nextClickActive !== null && nextClickActive !== before.active && nextClickActive !== 'click-failed') {
    conclusions.push('对照实验: 「下一页」按钮可翻页（active → ' + nextClickActive + '）而页码 item 不可——'
      + '断裂面在页码 item 的事件绑定/处理层（特异性问题），重写后需重点回归页码直点路径');
  }
  if (!plainClickOk) {
    conclusions.push('证据C-遮挡: 非 force 点击超时未命中，elementFromPoint 落点='
      + (hitTest && hitTest.hit ? hitTest.hit : '未知') + '——分页器被覆盖层拦截（pointer-events/层级问题），'
      + '真实用户点击不可达，仅 force（绕过 hit-test）可点');
  }
  if (activeUnchanged && !hadNetworkCall && firstRowUnchanged) {
    conclusions.push('证据A-受控状态断裂: active 不变(' + before.active + '→' + after.active + ')、无网络请求、'
      + '首行不变——onChange 未生效或受控 current 被覆盖/clamp 回原值（React 受控分页状态机断裂）');
  }
  if (!activeUnchanged && firstRowUnchanged) {
    conclusions.push('证据B-本地切片失败: active 已变(' + before.active + '→' + after.active + ')但首行数据不变——'
      + '页码高亮与数据切片脱节（paginateConnections 切片未随 tablePage 更新生效）');
  }
  if (!activeUnchanged && !firstRowUnchanged && !hadNetworkCall) {
    conclusions.push('证据E-行为基线: active 与首行均变化且无网络请求——本地全量切片翻页在该现场「可工作」，'
      + '属 1.0.22 全量模式特征（非本次 bug 形态），作为 2.0.0 服务端分页改造前的行为基线留存');
  }
  if (hadNetworkCall) {
    conclusions.push('证据-网络: 点击页码后发出了 GET ' + (requestsAfter[0] ? requestsAfter[0].url.slice(0, 160) : '')
      + '（响应 ' + (resp ? resp.status() : 'n/a') + '）——该现场翻页走网络请求，非纯本地切片');
  }
  const jsErrors = logs.filter((l) => l.startsWith('[pageerror]') || l.startsWith('[console.error]'));
  if (jsErrors.length) {
    conclusions.push('证据D-JS异常: 捕获 ' + jsErrors.length + ' 条 pageerror/console.error——'
      + '翻页失效可能由运行时异常导致，首条: ' + jsErrors[0].slice(0, 200));
  }
  log('[conclusion]');
  (conclusions.length ? conclusions : ['无异常形态命中：active/firstRow/网络均发生变化——现场翻页行为与预期 bug 形态不符，需人工复核截图与 facts'])
    .forEach((c) => log('  - ' + c));
  log('[for-task-13] 重写后回归断言定制依据：上述结论中命中的证据形态（A=断言受控值流转 active+首行+URL；'
    + 'B=断言数据切片随页码变化；C=断言分页器可被普通点击命中、无需 force；D=断言零 pageerror）。'
    + '2.0.0 服务端分页下另需断言：每次翻页必发带 pageNum 参数的网络请求（对照本次 hadNetworkCall=' + hadNetworkCall + '）');

  await page.screenshot({ path: path.join(OUT_DIR, 'pagination-evidence.png'), fullPage: true });
  fs.writeFileSync(path.join(OUT_DIR, 'pagination-evidence.log'), logs.join('\n'));
  await browser.close();

  console.log(`\nevidence captured. active: ${before.active} -> ${after.active}, `
    + `firstRow changed: ${!firstRowUnchanged}, network: ${hadNetworkCall}, plainClickOk: ${plainClickOk}`);
})().catch((e) => {
  console.error('EVIDENCE FATAL:', e);
  process.exit(1);
});
