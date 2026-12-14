/**
 * 2026-11-24 用户截图两条：配置抽屉工具行压住 Data ID（遮挡）+ 宿主深色下抽屉整块发白。
 * 同时把「演示站全部能力可点击」的三枚权限串与点击普查入口钉住，防回归。
 */
import { strict as assert } from 'node:assert';
import { existsSync, readFileSync } from 'node:fs';
import { test } from 'node:test';
import { mcpAccessImplementationSource } from './helpers/mcpAccessSource.ts';

const read = (path: string) => readFileSync(path, 'utf8');

test('配置原文抽屉：工具行换到标题下一行，且不溢出抽屉', () => {
  const drawer = read('src/features/config-center/ConfigContentDrawer.tsx');
  assert.match(drawer, /className="config-content-drawer"/);
  const css = read('src/styles/config-center.css');
  const header = /\.config-content-drawer \.ant-drawer-header \{([\s\S]*?)\}/.exec(css);
  assert.ok(header, '缺 .config-content-drawer .ant-drawer-header 规则');
  assert.match(header![1], /flex-wrap:\s*wrap/, '头部必须允许换行');
  const extra = /\.config-content-drawer \.ant-drawer-extra \{([\s\S]*?)\}/.exec(css);
  assert.ok(extra, '缺 .config-content-drawer .ant-drawer-extra 规则');
  assert.match(extra![1], /flex:\s*1 1 100%/, 'extra 必须独占一行');
  assert.match(css, /\.config-content-drawer \.ant-drawer-title \{[\s\S]*?text-overflow:\s*ellipsis/);
});

test('暗色令牌覆盖 portal 根：Drawer/Modal/Dropdown 不再落在浅色令牌里', () => {
  const app = read('src/ConsoleApp.tsx');
  const tokens = read('src/design/tokens.ts');
  assert.match(app, /cssVar: \{ key: 'infra' \}/);
  assert.match(app, /algorithm: theme === 'dark' \? antdTheme\.darkAlgorithm : antdTheme\.defaultAlgorithm/);
  assert.match(app, /<StyleProvider layer>/);
  assert.match(tokens, /'shell-bg': '#0b111c'/);
  assert.match(tokens, /'panel-bg': '#111827'/);
});

test('演示 session 覆盖「编辑内容 / 刷新来源 / 管理全部 key」三枚权限', () => {
  const mock = read('scripts/design-mock-data.mjs');
  for (const perm of ['infra:config:write', 'infra:resource-locator:refresh', 'infra:mcp:key:manage-all']) {
    assert.ok(mock.includes(`'${perm}'`), `SESSION_MOCK 缺 ${perm}——对应能力在预览站整块不渲染`);
  }
});

test('点击普查入口存在且覆盖六页与关键断言', () => {
  assert.ok(existsSync('scripts/verify-click-census.mjs'));
  const pkg = JSON.parse(read('package.json'));
  assert.equal(pkg.scripts['verify:clicks'], 'node scripts/verify-click-census.mjs');
  assert.equal(pkg.scripts['verify:link-edit'], 'node scripts/verify-link-edit.mjs');
  assert.ok(existsSync('scripts/verify-link-edit.mjs'), '缺平台链接编辑验证脚本');
  const linkEdit = read('scripts/verify-link-edit.mjs');
  for (const token of ['编辑保存后列表显示新名称', '已有普查/编辑验证在跑']) {
    assert.ok(linkEdit.includes(token), `平台链接编辑验证缺覆盖：${token}`);
  }
  const census = read('scripts/verify-click-census.mjs');
  for (const token of [
    '连接中心', '资源中心', '平台链接', '接入与规则', '服务配置', 'MCP 接入',
    '头部工具行不叠标题、不出界', '暗色抽屉表面是暗的（portal 令牌生效）', '刷新来源动作有反馈',
  ]) {
    assert.ok(census.includes(token), `点击普查缺覆盖：${token}`);
  }
});

test('宿主全局 code 装饰不得改造抽屉坐标（2026-11-24 生产截图）', () => {
  const css = read('src/styles/detail-drawer.css');
  const rule = /\.infrastructure-detail-list code,[\s\S]*?\{([\s\S]*?)\}/.exec(css);
  assert.ok(rule, '缺抽屉 code 重置规则');
  assert.match(rule![1], /background:\s*transparent\s*!important/);
  assert.match(rule![1], /border:\s*0\s*!important/);
  const census = read('scripts/verify-click-census.mjs');
  assert.ok(census.includes('坐标 code 不被宿主 code 样式改造'), '点击普查缺宿主 code 回归项');
});

test('台账刷新不得把「全部 key」静默收窄成第一把 key（2026-11-25 清空又弹回实测）', () => {
  const page = mcpAccessImplementationSource();
  // 旧写法：current 无效时回落到 keys[0]——任何一次 loadKeys 完成都会把
  // 「全部 key」拉成某把 key，清空筛选后 12ms 草稿就被改写。
  assert.ok(!/envelope\.keys\[0\]\?\.id \?\? null/.test(page),
    'loadKeys 又回落到 keys[0]：全部 key 状态会被台账刷新静默覆盖');
  assert.match(page,
    /current && envelope\.keys\.some\(\(k\) => k\.id === current\)\s*\? current\s*: null\)/,
    '选中 key 失效时应复位为全部 key（null），不得自动选别的 key');
});

test('暗色面扫描门禁存在且覆盖页面/抽屉/弹层/检查器（2026-11-25 全面扫描）', () => {
  assert.ok(existsSync('scripts/verify-dark-surfaces.mjs'), '缺暗色面扫描脚本');
  const pkg = JSON.parse(read('package.json'));
  assert.equal(pkg.scripts['verify:dark-surfaces'], 'node scripts/verify-dark-surfaces.mjs');
  const gate = read('scripts/verify-dark-surfaces.mjs');
  for (const token of [
    '暗色面无白底/不可读字/荧光边', '连接详情抽屉（全部折叠区展开）', '资源详情抽屉',
    '平台链接-编辑抽屉', '服务配置-批量导入弹层', '资源-命令面板', 'MCP-审计行展开（排障包）',
    'MCP-检查器-', '^记录$', '平台链接-凭据揭示态', '失败态-${route} 暗色错误面可读且无白砖',
  ]) {
    assert.ok(gate.includes(token), `暗色面扫描缺覆盖：${token}`);
  }
});

test('全元素审计门禁存在且覆盖非文本/焦点/对齐（2026-11-25「所有元素都是范围内」）', () => {
  assert.ok(existsSync('scripts/verify-all-elements.mjs'), '缺全元素审计脚本');
  const pkg = JSON.parse(read('package.json'));
  assert.equal(pkg.scripts['verify:all-elements'], 'node scripts/verify-all-elements.mjs');
  const gate = read('scripts/verify-all-elements.mjs');
  for (const token of [
    '文本完整性（禁用≥3 / 占位与输入值≥4.5）', '控件边界与状态 ≥3:1', '图标与图表 ≥3:1',
    '焦点指示 ≥3:1 且 ≥2px（真实 Tab 路径，逐页）', '状态点均有文字冗余',
    '几何对齐（控件中心/chip 高/行尾簇/列左缘）', '同源资源/配置 标签列逐行对齐（≤2px）',
    '发丝线普查', 'sparkline 描边/填充 ≥3:1（元信息面板）', '资源-元信息面板 sparkline 已渲染',
  ]) {
    assert.ok(gate.includes(token), `全元素审计缺覆盖：${token}`);
  }
  // 探针自身的假红教训必须留在代码里（否则下一个人会重蹈）：
  // ① 程序化 focus 不触发 :focus-visible → 必须走真实 Tab；② 半透明边界色要先合成
  assert.ok(gate.includes('真实键盘路径'), '焦点审计没写明必须走真实键盘路径');
  assert.ok(gate.includes('要先与外侧背景合成'), '半透明边界色没写明要先合成再量');
  // ③ 390 窄档必须单独扫（宽档见不到的列折叠/横滑轨元素）；
  // ④ antd measure-row 与「部分行隐藏的列」不能参与列对齐比较；
  // ⑤ 图表只量真实图元（<svg> 容器的默认 fill:black 不画像素）。
  assert.ok(gate.includes("runTheme('dark', 390)") && gate.includes("runTheme('light', 390)"), '缺 390 窄档扫描');
  assert.ok(gate.includes('ant-table-measure-row'), '列对齐没排除 antd 隐藏测量行');
  assert.ok(gate.includes('所有行都可见'), '列对齐没排除「部分行隐藏」的列');
  assert.ok(gate.includes('svg polygon, svg polyline, svg path'), '图表判据没限定真实绘制图元');
  // ⑥ 焦点环有「外扩 outline / 内收 box-shadow」两套语言，必须都认（只认 outline 会把
  //    summary/chip 的内收环判成无环）；⑦ 背景参照要取**外侧**（元素自身底色会把
  //    白环 vs 白底算成 1:1）。
  assert.ok(gate.includes('inner-ring'), '焦点判据没认内收 box-shadow 环');
  assert.ok(gate.includes('元素**外侧**'), '焦点判据没取外侧背景作参照');
});

test('MCP 工具 mock 必须带 inputSchema（否则「参数定义」表整块不渲染）', () => {
  const mock = read('scripts/design-mock-data.mjs');
  const toolsBlock = /tools:\s*\[([\s\S]*?)\]\s*,\s*\n\s*\/\/ 资源面/.exec(mock);
  assert.ok(toolsBlock, '找不到 MCP tools mock 段');
  const toolCount = (toolsBlock![1].match(/name:\s*'[^']+'/g) || []).length;
  const schemaCount = (toolsBlock![1].match(/inputSchema:\s*\{/g) || []).length;
  assert.ok(toolCount >= 5, `工具数异常：${toolCount}`);
  assert.equal(schemaCount, toolCount, `inputSchema 数量 ${schemaCount} ≠ 工具数 ${toolCount}`);
  const census = read('scripts/verify-click-census.mjs');
  for (const token of ['参数表跨行列对齐', '暗色扫面', '展开收起按钮两态不偏移',
    '编辑→正式发布→回读生效全链', '签发→明文→台账→撤销全链', '新增→保存→出现→删除→消失全链',
    '列设置显隐真作用于表头', '≤2s 就绪',
    '打开控制台落到安全链接', '只读验证有结论回执', '历史→回滚→回读生效全链',
    '批量预检并生成有出口', '导出 CSV 真产出文件', '客户端矩阵可展开可切换且片段随选',
    '审计状态筛选可筛可清', '审计 key/时间窗/耗时筛选可切换（清空复位 key/时间/耗时）', '审计导出 CSV 真产出文件', '常用视图存→列出→删除确认→消失全链',
    '凭据揭示出演示值并可立即隐藏', '受控复制有可见出口',
    '暗色抽屉内无白底面板（组件级变量）', 'reduce-motion 下弹层仍在视口内',
    '新建配置→发布→列表出现→可删除全链', '生产命名空间发布/回滚均 403 拒绝', '窄档 390',
    '下载客户端配置真产出文件', '审计复制摘要有可见出口', '批量导入→新建→成功→列表与原文可见→可清理',
    '监听者/引用资源/发布记录三面板可用', '蓝本新建→跨环境发布→uat 列表与原文可见→可清理',
    '常用视图保存并恢复筛选（关键词往返）', '导出 JSON/Markdown/XLSX 均真产出文件',
    '概览开合按钮两态不偏移', '批量栏主按钮选中数变化不漂移', '全环境查此 Data ID 有跨环境结论',
    '已有普查在跑']) {
    assert.ok(census.includes(token), `点击普查缺覆盖：${token}`);
  }
});
