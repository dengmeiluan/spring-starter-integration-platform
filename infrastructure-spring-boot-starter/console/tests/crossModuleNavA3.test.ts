// 2026-11-21 R161 板块打通（波8·工蚁A3）三件纯函数面的守卫：
// - B3 from 往返环消费端：labelOfFrom 映射完整性（已注册 from 值全覆盖）+
//   parseResourceLocatorFrom 安全校验；
// - B5 mcp-args 预填统一构造器：buildMcpQueryUrl 的编码口径（与 McpAccessPage
//   consumeMcpDeepLink 的 mcp-tool/mcp-args/mcp-args-trunc 三键同构）；
// - B6 健康态势出线：失败环境集合 → buildConnectionToResourceUrl 的 URL 形态。
import assert from 'node:assert/strict';
import test from 'node:test';
import {
  buildConnectionToResourceUrl,
  buildMcpQueryUrl,
  FROM_TARGET_PATHS,
  labelOfFrom,
  MCP_ACCESS_PATH,
  parseResourceLocatorFrom,
  RESOURCE_LOCATOR_PATH,
  type ConnectionNavFrom,
} from '../src/pages/crossModuleNav.ts';
import {
  DEFAULT_PAGE_SIZE,
  parseLocatorQuery,
} from '../src/features/resource-locator/resourceLocatorView.ts';

/* ===== B3：labelOfFrom 映射完整性 ===== */

test('labelOfFrom：已注册 from 值全覆盖——FROM_TARGET_PATHS 每个值都有非兜底标题', () => {
  // FROM_PATH_TITLES 的键集是「已注册 from 值」的单一真相源：新增 goXxxFromYyy 出口
  // 登记了新 from.path 而漏补标题映射时，这里第一个拦下（标题会退化成兜底拼装）。
  assert.ok(FROM_TARGET_PATHS.length >= 5, '已注册 from 值应覆盖五板块路径，少了说明映射被误删');
  for (const path of FROM_TARGET_PATHS) {
    const title = labelOfFrom({ path, label: '占位' });
    assert.notEqual(title, '来自占位', `path=${path} 落进兜底拼装——FROM_PATH_TITLES 漏登记`);
    assert.ok(title.startsWith('来自'), `path=${path} 标题形态不对：${title}`);
  }
});

test('labelOfFrom：未注册 path 诚实回退「来自${label}」，标题仍可读不冒领', () => {
  assert.equal(labelOfFrom({ path: '/future-module', label: '未来板块' }), '来自未来板块');
});

test('labelOfFrom：已注册值标题钉字（消费方来源条文案的契约面，改文案需过这里）', () => {
  const cases: Array<[string, string]> = [
    ['/infrastructure/resource-locator', '来自资源中心'],
    ['/infrastructure/connections', '来自连接中心'],
    ['/sources', '来自接入与规则'],
    ['/platform-links', '来自平台链接'],
    ['/config-center', '来自服务配置中心'],
  ];
  for (const [path, expected] of cases) {
    assert.equal(labelOfFrom({ path, label: '任意' }), expected, `path=${path}`);
    assert.ok(FROM_TARGET_PATHS.includes(path), `path=${path} 不在 FROM_TARGET_PATHS——钉字与键集漂移`);
  }
});

/* ===== B3：parseResourceLocatorFrom（资源中心 from 消费端入口） ===== */

test('parseResourceLocatorFrom：资源中心 URL 的 from 读回（B3 往返环消费端）', () => {
  const from: ConnectionNavFrom = { path: '/sources', label: '接入与规则' };
  const search = `?q=inst_user&from=${encodeURIComponent(JSON.stringify(from))}`;
  assert.deepEqual(parseResourceLocatorFrom(search), from);
  assert.equal(parseResourceLocatorFrom(''), undefined, '无参数返回 undefined');
  assert.equal(parseResourceLocatorFrom('?q=inst_user'), undefined, '无 from 键返回 undefined');
});

test('parseResourceLocatorFrom：坏 JSON / 非安全 path 一律丢弃（与 parseFromParam 同一套校验）', () => {
  // 坏 JSON 不拖垮解析（返回 undefined 而非抛错）
  assert.equal(parseResourceLocatorFrom('?from=%7Bnot-json'), undefined);
  // 外站 / 协议相对 / javascript: 伪装（from.path 最终喂给 navigate()）
  for (const path of ['https://evil.example/x', '//evil.example', 'javascript:alert(1)', '']) {
    const search = `?from=${encodeURIComponent(JSON.stringify({ path, label: 'x' }))}`;
    assert.equal(parseResourceLocatorFrom(search), undefined, `path 必须被拒绝：${path}`);
  }
  // 含 # 的 path 会与 shim navigate 的 hash 拼装互咬（双 hash 坏 URL），同样丢弃
  const hashy = `?from=${encodeURIComponent(JSON.stringify({ path: '/sources#frag', label: 'x' }))}`;
  assert.equal(parseResourceLocatorFrom(hashy), undefined);
});

/* ===== B5：buildMcpQueryUrl 编码正确性 ===== */

test('buildMcpQueryUrl：mcp-tool/mcp-args 编码与接收端 consumeMcpDeepLink 同构', () => {
  const url = buildMcpQueryUrl('infra_connections', { connectionId: '65f0a1b2c3d4e5f60718293a' });
  assert.ok(url.startsWith(`${MCP_ACCESS_PATH}?`), '目标不是 MCP 接入页路径');
  const params = new URLSearchParams(url.split('?')[1] || '');
  assert.equal(params.get('mcp-tool'), 'infra_connections');
  // mcp-args 是 JSON.stringify 后整体 encodeURIComponent：URLSearchParams 解码 +
  // JSON.parse 应还原原对象（接收端 setReplayArgs 吃的就是这个字符串）
  assert.deepEqual(
    JSON.parse(params.get('mcp-args') || ''),
    { connectionId: '65f0a1b2c3d4e5f60718293a' },
  );
  assert.equal(params.get('mcp-args-trunc'), null, '未超长不该带截断标记');
});

test('buildMcpQueryUrl：中文与特殊字符参数整体百分号编码（URL 里无裸非 ASCII / 裸引号）', () => {
  const url = buildMcpQueryUrl('infra_resources', { q: '订单表*order' });
  const encoded = url.split('mcp-args=')[1] || '';
  assert.ok(encoded, '缺 mcp-args 段');
  assert.ok(!/[^\x21-\x7e]/.test(encoded), 'URL 里出现裸非 ASCII 字符（未整体编码）');
  assert.ok(!encoded.includes('"'), '裸引号会截断 URL 解析');
  const params = new URLSearchParams(url.split('?')[1] || '');
  assert.deepEqual(JSON.parse(params.get('mcp-args') || ''), { q: '订单表*order' });
});

test('buildMcpQueryUrl：空工具名降级裸 /mcp（无落点的预填会被接收端整段忽略，不如不带）', () => {
  assert.equal(buildMcpQueryUrl('   ', { connectionId: 'x' }), MCP_ACCESS_PATH);
  assert.equal(buildMcpQueryUrl('', {}), MCP_ACCESS_PATH);
});

test('buildMcpQueryUrl：空 args 仍携带 {}（02 重放框可编辑补真值——「带着结构来」）', () => {
  const url = buildMcpQueryUrl('infra_connections', {});
  assert.equal(new URLSearchParams(url.split('?')[1] || '').get('mcp-args'), '{}');
});

test('buildMcpQueryUrl：超长 args 截断到合法百分号边界并附 mcp-args-trunc=1', () => {
  // 「序」的 encodeURIComponent 是 %E5%BA%8F（9 字符/字），800 字足够越过 2000 上限
  const url = buildMcpQueryUrl('infra_resources', { q: '序'.repeat(800) });
  const params = new URLSearchParams(url.split('?')[1] || '');
  assert.equal(params.get('mcp-args-trunc'), '1', '超长必须带截断标记（接收端黄条如实说明「被截过」）');
  const encoded = url.split('mcp-args=')[1]?.split('&')[0] || '';
  assert.ok(encoded.length > 0 && encoded.length <= 2000, `截断后长度应在 (0, 2000]，实际 ${encoded.length}`);
  // 结尾不能是半个转义序列（% 或 %X）——解码会吃进字面 %
  assert.ok(!/%[0-9A-Fa-f]?$/.test(encoded), '截断落在半个百分号转义序列上');
  // 接收端通道（URLSearchParams）解码不抛错：截断可能落在 UTF-8 多字节字符中间
  // （%E5%BA 后缺 %8F），decodeURIComponent 会抛 malformed，但接收端 consumeMcpDeepLink
  // 走 URLSearchParams——坏字节替换为 U+FFFD 而非中断，与「黄条如实说明被截过」语义自洽
  const decodedByReceiver = new URLSearchParams(`mcp-args=${encoded}`).get('mcp-args');
  assert.ok(decodedByReceiver !== null && decodedByReceiver.length > 0, '接收端解码通道应得到部分内容');
});

test('buildMcpQueryUrl：接收端消费闭环——产物与 McpAccessPage 手拼形态逐段一致', () => {
  // replayCallFromAudit（McpAccessPage 05 审计「带参重试」）的手拼形态是：
  // `/mcp?mcp-tool=${enc(tool)}&mcp-args=${enc(json)}[&mcp-args-trunc=1]`——
  // 统一构造器的产物必须与该已验证通道逐段同形，否则两处口径漂移。
  const args = { connectionId: 'abc', keyword: '订单' };
  const expected = `${MCP_ACCESS_PATH}?mcp-tool=infra_connections&mcp-args=`
    + `${encodeURIComponent(JSON.stringify(args))}`;
  assert.equal(buildMcpQueryUrl('infra_connections', args), expected);
});

/* ===== B6：健康态势出线 URL 形态 ===== */

test('B6 健康出线：失败环境集合 → buildConnectionToResourceUrl 的 env 形态（prd→prod 归一）', () => {
  const url = buildConnectionToResourceUrl({ environments: ['prd', 'qa'] });
  assert.ok(url.startsWith(`${RESOURCE_LOCATOR_PATH}?`), '目标不是资源中心路径');
  const params = new URLSearchParams(url.split('?')[1] || '');
  // 连接侧环境保留原始值（prd/prod 并存），资源目录只认 prod/dev/qa/uat——
  // 不归一的 env=prd 过滤必然空结果且无解释（resourceQueryFromConnection 内归一）
  assert.equal(params.get('env'), 'prod,qa');
});

test('B6 健康出线：URL 能被资源页挂载解析器完整读回（闭环不死路）', () => {
  const url = buildConnectionToResourceUrl({ environments: ['prd', 'uat'] });
  const parsed = parseLocatorQuery(new URLSearchParams(url.split('?')[1] || ''));
  // 无 keyword 时 parseLocatorQuery 不设 matchMode 键（该键只在有词时落）——
  // 环境过滤被完整读回即闭环
  assert.deepEqual(parsed, {
    pageNum: 1,
    pageSize: DEFAULT_PAGE_SIZE,
    environments: ['prod', 'uat'],
  });
});

test('B6 健康出线：空环境集合降级裸资源中心路径（跳全量而不是带空筛）', () => {
  assert.equal(buildConnectionToResourceUrl({ environments: [] }), RESOURCE_LOCATOR_PATH);
});
