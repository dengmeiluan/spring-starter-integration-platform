// W16（2026-11-20）五件接线锁：xns 行点击退出 / 配置行右键菜单 / 组头行右键复用 /
// 坐标复制常驻 / 整组对比「只看差异」。与 configCenterGroupCluster.test.ts（主列表
// reveal 那件）互补，共同覆盖斥候锚定的六个缺口。
//
// 为什么读源码文本而不是渲染 DOM：同 configCenterDrawerContract.test.ts 的裁决——
// antd Dropdown/Drawer + React 组件树，node:test 无浏览器环境；这里锁「接线在不在、
// 接的是不是同一条链」。一律先 stripComments（本仓注释文化会把同样的字面量写进解释
// 文字，不去注释就是假绿），并统一 CRLF→LF（Windows 检出）。
import { readFileSync } from 'node:fs';
import test from 'node:test';
import assert from 'node:assert/strict';
import { stripComments } from './helpers/sourceText.ts';

const read = (rel: string) => stripComments(
  readFileSync(new URL(rel, import.meta.url), 'utf8'),
).replace(/\r\n/g, '\n');
const page = read('../src/pages/ConfigCenterPage.tsx');
const contentDrawer = read('../src/features/config-center/ConfigContentDrawer.tsx');
const groupDiffDrawer = read('../src/features/config-center/GroupDiffDrawer.tsx');

// ── ① xns 行点击退出模式 ───────────────────────────────────────────────────
test('W16-1：xns 行点击链补 setXnsMode(false)——病根是主列表 hidden={xnsMode}', () => {
  // 2026-12-02 收编引擎：xns 组行由自绘 button 迁到 ConsoleTableSurface 的 onRow（行点击）。
  // 锚在该表的 onRow 段（别处开关钮/深链/URL 重读的 setXnsMode 不算数，必须是「行点击」这条链）。
  const at = page.indexOf('data={xnsRows}');
  assert.ok(at > 0, '找不到 xns 面板表体数据源（xnsRows）');
  // onRow 定义在 data 之前——直接截 data 之前 3000 字符覆盖整条 onRow 行点击链
  const slice = page.slice(Math.max(0, at - 3000), at);
  assert.match(
    slice,
    /setActiveNamespaceId\(row\.row\.namespaceId\);\s*setActiveGroup\(row\.row\.group\);\s*setKeyword\(''\);\s*setXnsMode\(false\);/,
    'xns 行点击没有退出模式——ns/group/keyword 都设了，主列表却仍被 hidden={xnsMode} 藏着，「点了像没反应」',
  );
});

// ── ② 配置行右键菜单 ───────────────────────────────────────────────────────
// 2026-11-21 K2F 五→七项：+「编辑内容」（写路径入口，infra:config:write 权限门）
// +「用 MCP 查询」（连接中心右键 open-mcp 项同款跳转形态）。原五项锁原样保留。
// 同日写侧闭环 七→八项：+「全环境查此 Data ID」（单条多环境总览）；「编辑内容」
// 升级为 JSX label——public 命名空间红线置灰（disabled + tooltip「严格禁止写入」，
// 服务端 PUBLIC_WRITE_FORBIDDEN 无条件拒，入口先亮后拒只会让人白改一稿）。
// 同日 R168：public 之外补生产档置灰——与页头「新建配置」按钮同一判据（红线不容
// 两种入口强度），tooltip 走「默认禁止+联系管理员开启」诚实口径（开关真值前端
// 取不到，置灰是预判非终审）。
// 同日波10 W-F3：八→九项：+「删除配置」（danger 红档；受控删除 POST /delete 契约
// W-J1）——置灰判据与「编辑内容」同款两处互指，差异只在开关名（删除的独立开关
// allow-delete-production）与动作语义（不可逆）。
test('W16-2：配置行右键菜单九项（编辑内容[public/生产 置灰] / 删除配置[danger+同款置灰] / 复制 dataId / 三段坐标 / 深链 / 连接中心追查 / 资源中心检索 / 全环境查此 / 用 MCP 查询）', () => {
  // 七个纯文本 label 在行菜单里各出现一次（label: 前缀防被 toast 文案误满足；
  // 「编辑内容」「删除配置」是 JSX label 单独锁，不进这个循环）
  for (const label of ['复制 Data ID', '复制坐标（命名空间/分组/Data ID）', '复制该配置链接', '在连接中心查此 Data ID', '在资源中心检索此 Data ID', '全环境查此 Data ID', '用 MCP 查询']) {
    assert.equal(
      (page.match(new RegExp(`label: '${label}'`, 'g')) ?? []).length,
      1,
      `行菜单缺「${label}」或出现多次`,
    );
  }
  // 菜单锚：主列表行（copy-dataid 项），触发方式与处理链必须在同一菜单块里。
  // 2026-11-21 波9 W-F2b：菜单加「以此为蓝本 → 其它环境新建」子菜单（edit-content
  // 与 copy-dataid 之间，~1.3k 字符），copy-dataid 锚点相对 trigger 后移——窗口
  // 前移量 1400→2600 适配菜单变长，断言集与语义零变化（后窗 3000 仍覆盖 onClick 链尾）。
  // 同日波10 W-F3：「删除配置」再插在 edit-content 之后（~0.9k 字符）——前窗
  // 2600→3600 适配，断言集与语义零变化。
  // 菜单锚：2026-12-01 收编统一引擎后，行菜单构造收敛进 configRowMenu 工厂
  // （组头/配置行共用）；断言窗口以工厂声明为锚（旧 copy-dataid 锚点位置已迁移）。
  const at = page.indexOf("const configRowMenu = (entry: ConfigEntry): MenuProps => ({");
  assert.ok(at > 0, '找不到配置行右键菜单工厂');
  const slice = page.slice(at, at + 7000);
  // 2026-12-01：菜单体收敛进 configRowMenu 工厂，触发方式留在使用处的 Dropdown——
  // 断言两者都接上（工厂在 slice 内，Dropdown 用该工厂）。
  // 2026-12-07 收编 ConsoleTable 单源：行右键由 onRowContextMenu 接管，菜单内容仍是同一个 configRowMenu 工厂。
  assert.match(page, /onRowContextMenu=\{\(event, row\) =>/, '行没有接 onRowContextMenu 右键');
  assert.match(page, /<Menu \{\.\.\.configRowMenu\(rowMenu\.entry\)\} \/>/, '右键菜单没有用 configRowMenu 工厂渲染');
  // 三段坐标走 configHitPath（与内容抽屉「复制路径」同一语言，空 ns 兜底空串）
  assert.match(slice, /configHitPath\(\{\s*namespaceId: activeNamespaceId \?\? '',/, '坐标拼装没有走 configHitPath（同一语言）');
  // 深链 cc-kw=dataId（与连接中心「查看配置」跳入本页同一契约）
  assert.match(page, /const entryShareLink = useCallback\(\(entry: Pick<ConfigEntry, 'group' \| 'dataId'>\) => \{/, '缺 entryShareLink 深链工厂');
  assert.match(page, /keyword: entry\.dataId,/, '配置深链没有把 dataId 写进 cc-kw');
  // 跳连接中心（2026-11-21 裸路径规范化收口）：统一走 crossModuleNav.goConnectionsFromConfigCenter
  // ——CONNECTIONS_PATH 约定 + from 返回条 + postMessage 双轨；c-q 子串与编码由该出口
  // 的 URLSearchParams 内建，URL 契约由 crossModuleLinks.test.ts 钉住。
  assert.match(
    slice,
    /goConnectionsFromConfigCenter\(entry\.dataId, navigateConsoleRoute\)/,
    '「在连接中心查此 Data ID」没有走 goConnectionsFromConfigCenter 统一出口（勿私拼 URL）',
  );
  // 反向动线（2026-11-21 板块信息打通）：资源位置行→配置中心深链的对称刀
  assert.match(
    slice,
    /goResourceLocatorFromConfigCenter\(entry\.dataId, navigateConsoleRoute\)/,
    '「在资源中心检索此 Data ID」没有走 goResourceLocatorFromConfigCenter 统一出口',
  );
  // K2F+写侧闭环 新增三项的接线锁：
  // ①「编辑内容」必须被 infra:config:write 权限门包住（无权限不渲染该项——
  //    PermissionButton「无权限返回 null」同语义），public ns 置灰（用户红线：
  //    服务端无条件拒写，入口先亮后拒只会让人白改一稿），打开动线进 openEditConfig
  //    R168：生产 ns 同判置灰——与页头「新建配置」同一判据（不容两种入口强度），
  //    tooltip 诚实口径「默认禁止+联系管理员开启」（开关真值前端取不到）
  assert.match(
    slice,
    /\.\.\.\(canWriteConfig \? \[\{\s*key: 'edit-content',\s*label: <span title=\{activeNamespaceIsPublic\s*\?\s*'public 命名空间严格禁止写入/,
    '「编辑内容」没有挂在 canWriteConfig 权限门内（或丢了 public 红线 tooltip）',
  );
  assert.match(
    slice,
    /: activeNamespaceIsProduction\s*\?\s*'生产命名空间默认禁止写入，如需发布请联系管理员开启 allow-publish-production 开关/,
    '「编辑内容」生产档 tooltip 不是诚实口径（默认禁止+联系管理员开启，勿写死「禁止」）',
  );
  assert.match(slice, /disabled: activeNamespaceIsPublic \|\| activeNamespaceIsProduction \|\| isEntryMasked\(entry\),/, '「编辑内容」在 public/生产/全环境密钥脱敏配置没有置灰');
  assert.match(page, /state\.permissions\.includes\('infra:config:write'\)/, '写权限判据不是 permissions.includes(infra:config:write)');
  assert.match(slice, /openEditConfig\(entry\)/, '「编辑内容」没有接 openEditConfig 打开动线');
  // ①-b（2026-11-21 波10 W-F3）「删除配置」：权限门内 + danger 红档 + 红线置灰
  //    与「编辑内容」同判据互指（allow-delete-production 独立开关的诚实口径）+
  //    点击进确认弹窗（deleteTarget 快照），绝不是点了就删。
  assert.match(
    slice,
    /\.\.\.\(canWriteConfig \? \[\{\s*key: 'delete-config',\s*danger: true,\s*label: <span title=\{activeNamespaceIsPublic/,
    '「删除配置」没有挂在 canWriteConfig 权限门内（或丢了 danger 档/红线 tooltip）',
  );
  assert.match(
    slice,
    /: activeNamespaceIsProduction\s*\?\s*'生产命名空间默认禁止删除，如需删除请联系管理员开启 allow-delete-production 开关/,
    '「删除配置」生产档 tooltip 必须指向删除的独立开关 allow-delete-production（与发布开关分立）',
  );
  assert.match(
    slice,
    /key === 'delete-config'\) \{\s*confirmDeleteEntry\(entry\);/,
    '「删除配置」没有先过 confirmDeleteEntry（confirmAction 确认弹层）——不可逆动作不允许点了就删',
  );
  // ②「全环境查此 Data ID」（写侧闭环·单条多环境总览）：坐标进 envOverviewTarget
  assert.match(
    slice,
    /key === 'env-overview'\) \{\s*setEnvOverviewTarget\(\{ group: entry\.group, dataId: entry\.dataId \}\);\s*setEnvOverviewOpen\(true\);/,
    '「全环境查此 Data ID」没有接 setEnvOverviewTarget/setEnvOverviewOpen 打开动线',
  );
  assert.match(page, /<ConfigEnvOverviewDrawer/, '缺 ConfigEnvOverviewDrawer 挂载（菜单项是死接线）');
  // ③「用 MCP 查询」（2026-11-21 R161 收口·R164 移交件升级）：跳转 URL 由裸拼
  // '/mcp?mcp-tool=infra_config_center' 升级为 buildMcpQueryUrl('infra_config_center',
  // {dataId}) 预填深链（连接中心 open-mcp 项同款形态）；且必须走 postMessage 双轨
  // （postCrossModuleNavToHost）+ navigate 兜底——IAB 嵌入下 iframe shim 跳转 query
  // 会丢，只走 navigate 预填参数就白带。
  assert.match(
    slice,
    /const mcpUrl = buildMcpQueryUrl\('infra_config_center', \{ dataId: entry\.dataId \}\);/,
    '「用 MCP 查询」没有走 buildMcpQueryUrl 预填 dataId（勿私拼 URL）',
  );
  assert.match(
    slice,
    /postCrossModuleNavToHost\(mcpUrl\);\s*navigateConsoleRoute\(mcpUrl\);/,
    '「用 MCP 查询」缺 postMessage 双轨（IAB 嵌入下 query 会丢，预填白带）',
  );
  // 写路径抽屉挂载锁：编辑抽屉必须被挂载且发布成功回调刷新列表（否则菜单项是死接线）
  assert.match(page, /<ConfigEditDrawer/, '缺 ConfigEditDrawer 挂载');
  assert.match(page, /import ConfigEditDrawer, \{ type ConfigEditTarget \} from '\.\.\/features\/config-center\/ConfigEditDrawer';/, 'ConfigEditDrawer 导入形态');
});

// ── ③ 组头行右键复用共享分组菜单工厂 ────────────────────────────────────────
test('W16-3：组头行右键走 groupContextMenu 共享工厂（旧左栏拆除后保留唯一消费点，零复制）', () => {
  assert.match(page, /const groupContextMenu = useCallback\(\(group: string\): MenuProps => \(\{/, '分组菜单没有抽成共享工厂');
  // 2026-12-08：拆除旧 240px 左侧双侧栏后，主列表组头行是唯一消费点
  const uses = [...page.matchAll(/menu=\{groupContextMenu\(/g)];
  assert.equal(uses.length, 1, `groupContextMenu 应恰有一处消费（主列表组头），实际 ${uses.length}`);
  assert.match(page, /menu=\{groupContextMenu\(row\.group\)\}/, '组头右键没有接 groupContextMenu(row.group)');
  // 分组菜单的四个完整项只在工厂出现一次（复制第二份会翻倍——「共享」裁决的反向钉）。
  // 用 key+label 全形而不是裸 key：行菜单也有 copy-link 项（复制配置链接），裸 key 会误伤。
  for (const item of [
    `{ key: 'copy-name', label: '复制分组名' }`,
    `{ key: 'copy-link', label: '复制该分组链接' }`,
    `{ key: 'only', label: '只看该分组' }`,
    `{ key: 'group-diff', label: '整组对比…', disabled: namespaces.length < 2 }`,
  ]) {
    assert.equal(
      (page.match(new RegExp(item.replace(/[.*+?^${}()|[\]\\]/g, '\\$&'), 'g')) ?? []).length,
      1,
      `分组菜单项「${item}」没有收敛在共享工厂里（出现次数≠1）`,
    );
  }
});

// ── ④ 坐标复制常驻 ─────────────────────────────────────────────────────────
test('W16-4：内容抽屉「复制路径」常驻——禁用判据是内容未加载（!displayed）不是命中数，无检索也能复制', () => {
  // 常驻按钮：disabled 只看内容是否加载（没内容没法拼坐标）；无命中时 key 段留空。
  // 2026-11-20 W19：判据从 !content 迁到 !displayed——历史版优先展示后「所见内容」
  // 是 displayed（非历史态与 content 同引用），历史版加载中禁用同样成立。
  assert.match(
    contentDrawer,
    /disabled=\{!displayed\}\s*onClick=\{\(\) => void copyHitPath\(\)\}/,
    '复制路径仍被禁用在「无命中」上（或判据不对）——没检索恰恰是最常要复制坐标的时候',
  );
  // key 段空值兜底：marks 为空 → keyText='' → configHitPath 降级为三段坐标
  assert.match(contentDrawer, /querySelector\('\.cc-key'\)\?\.textContent \?\? ''/, 'key 段取值没有空值兜底');
  // 命中计数 / ‹ › 跳转仍是检索态专属（不该跟着常驻）
  assert.match(contentDrawer, /\{needle\.trim\(\) \? \(\s*<>/, '命中计数/跳转按钮丢了检索态门控');
});

// ── ⑤ 整组对比「只看差异」 ──────────────────────────────────────────────────
test('W16-5：整组对比只看差异开关——过滤走纯函数、默认全量、会话级记忆、空态如实', () => {
  assert.match(groupDiffDrawer, /const \[onlyDiff, setOnlyDiff\] = useState\(false\);/, '缺只看差异开关（或默认不是全量）');
  assert.match(groupDiffDrawer, /filterGroupDiffRows\(rows, onlyDiff\)/, '过滤没有走纯函数 filterGroupDiffRows');
  assert.match(groupDiffDrawer, /aria-pressed=\{onlyDiff\}/, '开关缺 aria-pressed（对齐单文件 onlyDiff 范式）');
  assert.match(groupDiffDrawer, /只看差异（\{diffRowCount\}）/, '缺「只看差异（N）」角标');
  assert.match(groupDiffDrawer, /<ConsoleTable<GroupRow>[\s\S]{0,200}?data=\{visibleRows\}/, '汇总表（ConsoleTable）渲染没有吃过滤后行集 visibleRows');
  assert.match(groupDiffDrawer, /已比出的行全部相同/, '过滤后全空时缺「全部相同」如实提示（空表格让人猜）');
  // 会话级裁决：不落库、不进 open 重置 effect（同一会话连续对比几组时偏好保留）
  assert.doesNotMatch(groupDiffDrawer, /localStorage/, '只看差异开关不得落库（会话级裁决）');
  const resetAt = groupDiffDrawer.indexOf('if (open) {');
  assert.ok(resetAt > 0, '找不到打开重置 effect');
  const resetSlice = groupDiffDrawer.slice(resetAt, resetAt + 420);
  assert.doesNotMatch(resetSlice, /setOnlyDiff/, '开关偏好被 open 重置——那是一次性而非会话级记忆');
});
