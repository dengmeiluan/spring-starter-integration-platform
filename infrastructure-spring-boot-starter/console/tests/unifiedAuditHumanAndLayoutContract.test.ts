import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { stripComments } from './helpers/sourceText.ts';
import { mcpAccessImplementationSource } from './helpers/mcpAccessSource.ts';

/**
 * MCP 顶部工作台栏 + 统一安全审计「人维度」与 9 列防截字重构契约守卫（2026-12-08）。
 *
 * <p>锁住用户实拍报告的三项根因级重构结果：
 * <ol>
 *   <li>MCP 接入页彻底拆除嵌套左侧 rail 与 150px 空白「展开工作台 ›」死列，升级为顶部单行水平导航栏；</li>
 *   <li>统一安全审计全面补齐「人 / AI 密钥归属人 / 后台系统」三主体视角（KPI 读数带 + 高频人员条 + 筛选联动 + 展开详情）；</li>
 *   <li>审计表格拆分为严格左对齐的 9 独立列（移除 fitToContainer 改用 scroll max-content），杜绝 `nfra_resources` 截字与 `_______` 历史脏动作裸露。</li>
 * </ol>
 */

const read = (rel: string) => stripComments(
  readFileSync(new URL(rel, import.meta.url), 'utf8'),
).replace(/\r\n/g, '\n');

const apiSrc = read('../src/api/securityAudit.ts');
const panelSrc = read('../src/features/audit/UnifiedSecurityAuditPanel.tsx');
const mcpPageSrc = mcpAccessImplementationSource();
const mcpCss = read('../src/styles/mcp-tools.css');
const controlPlaneCss = read('../src/styles/control-plane.css');

test('MCP 接入页顶部单行扁平导航栏：彻底消灭左侧 150px 空白死列与侧栏套侧栏', () => {
  assert.match(mcpPageSrc, /className="mcp-workbench-bar"/, '缺少顶部单行水平导航栏容器 .mcp-workbench-bar');
  assert.match(mcpPageSrc, /className="mcp-workbench-tabs"\s+role="tablist"\s+aria-label="MCP 工作台"/, '缺少语义化 tablist');
  assert.doesNotMatch(mcpPageSrc, /展开工作台 ›/, '禁止 150px 空白展开死列按钮回潮');
  assert.doesNotMatch(mcpPageSrc, /className="mcp-rail"/, '禁止嵌套垂直侧栏 .mcp-rail 回潮');
  assert.doesNotMatch(mcpPageSrc, /railCollapsed/, '禁止废弃的 railCollapsed 状态残留');
  assert.doesNotMatch(mcpCss, /\.mcp-rail\b/, 'mcp-tools.css 不应残留废弃 .mcp-rail 规则');
  assert.doesNotMatch(controlPlaneCss, /\.mcp-rail\b/, 'control-plane.css 不应残留废弃 .mcp-rail 覆盖');
  assert.match(
    mcpCss,
    /\.mcp-workbench \{[^}]*grid-template-columns: minmax\(0, 1fr\);[^}]*grid-template-rows: auto minmax\(0, 1fr\);/,
    '.mcp-workbench 必须为全宽单列两行网格，确保工作台与审计表获得 100% 水平视口',
  );
});

test('securityAudit API：支持人维度字段、actorType 筛选与旧后端安全回退', () => {
  assert.match(apiSrc, /actorOwner\?: string \| null;/, 'SecurityAuditRecord 缺少 actorOwner（密钥归属人）字段');
  assert.match(apiSrc, /export interface SecurityAuditTopActor/, '缺少 SecurityAuditTopActor 接口');
  for (const field of ['humanCount: number;', 'aiCount: number;', 'machineCount: number;', 'distinctHumanCount: number;', 'topActors: SecurityAuditTopActor[];']) {
    assert.ok(apiSrc.includes(field), `SecurityAuditSummary 缺少 ${field}`);
  }
  assert.match(apiSrc, /humanCount: asFiniteNumberOr\(body\.humanCount, uiCount \+ wsCount\)/, '缺少旧后端 humanCount 回退计算');
  assert.match(apiSrc, /aiCount: asFiniteNumberOr\(body\.aiCount, mcpCount\)/, '缺少旧后端 aiCount 回退计算');
  assert.match(apiSrc, /machineCount: asFiniteNumberOr\(body\.machineCount, systemCount\)/, '缺少旧后端 machineCount 回退计算');
  // events 与 export.csv 均须透传 actorType 与 actor
  const actorTypeParams = apiSrc.match(/params\.actorType && params\.actorType !== 'ALL' \? \{ actorType: params\.actorType \}/g) ?? [];
  assert.equal(actorTypeParams.length, 2, 'listSecurityAuditEvents 与 exportSecurityAuditCsv 均需透传 actorType 筛选参数');
  const actorParams = apiSrc.match(/params\.actor && params\.actor\.trim\(\) \? \{ actor: params\.actor\.trim\(\) \}/g) ?? [];
  assert.equal(actorParams.length, 2, 'listSecurityAuditEvents 与 exportSecurityAuditCsv 均需透传 actor 筛选参数');
});

test('统一安全审计面板：人维度 KPI 读数带 + 操作人分组搜索下拉（彻底退役药丸墙） + 主体分段与通道筛选', () => {
  // 7 格人维度 KPI
  for (const key of ["key: 'total'", "key: 'distinct-humans'", "key: 'human'", "key: 'ai'", "key: 'machine'", "key: 'alert'", "key: 'hmac'"]) {
    assert.ok(panelSrc.includes(key), `人维度 ReadoutBand 缺少读数格 ${key}`);
  }
  assert.match(panelSrc, /value: loaded \? `\$\{distinctHumanCount\} 人` : '—'/, '缺少「活跃操作人 (N 人)」读数');
  assert.match(panelSrc, /label: '人工操作 \(UI\)'/, '缺少「人工操作 (UI)」读数');
  assert.match(panelSrc, /label: '后台系统'/, '缺少「后台系统」读数');
  assert.match(panelSrc, /toggleActorTypeQuick\('HUMAN'\)/, '人工操作 KPI 应支持点击快捷筛选');
  assert.match(panelSrc, /toggleActorTypeQuick\('AI_AGENT'\)/, 'AI/MCP KPI 应支持点击快捷筛选');
  assert.match(panelSrc, /toggleActorTypeQuick\('MACHINE'\)/, '后台系统 KPI 应支持点击快捷筛选');

  // 彻底退役铺天盖地的操作人药丸墙（零重叠、零回潮）
  assert.doesNotMatch(panelSrc, /className="mcp-audit-actors-strip"/, '禁止平铺药丸墙 .mcp-audit-actors-strip 回潮');
  assert.doesNotMatch(mcpCss, /\.mcp-audit-actors-strip\b|\.mcp-audit-actor-pill\b/, 'mcp-tools.css 不应残留废弃药丸墙样式');

  // 操作人筛选整合进统一筛选栏：分组排序可搜索 Select + 紧凑主体分段
  assert.match(panelSrc, /aria-label="按操作人筛选统一安全审计"/, '缺少按操作人筛选 Select');
  assert.match(panelSrc, /placeholder="按操作人筛选"/, '操作人下拉缺清晰占位符');
  assert.match(panelSrc, /showSearch[\s\S]{0,60}?allowClear[\s\S]{0,120}?aria-label="按操作人筛选统一安全审计"/, '操作人下拉应支持 showSearch + allowClear');
  assert.match(panelSrc, /label: `自然人 \(\$\{humans\.length\}\)`/, '操作人下拉缺自然人优先分组');
  assert.match(panelSrc, /label: `系统账户 \(\$\{machines\.length\}\)`/, '操作人下拉缺系统账户分组');
  assert.match(panelSrc, /label: `AI \/ MCP 密钥 \(\$\{agents\.length\}\)`/, '操作人下拉缺 AI/MCP 密钥分组');
  assert.match(panelSrc, /归属: \{item\.actorOwner\}/, '操作人下拉选项缺 AI 密钥归属人展示');
  assert.match(panelSrc, /<UserOutlined /, '人工操作应使用 Ant Design SVG 图标（遵循 /ui-ux-pro-max 禁 emoji 规范）');
  assert.match(panelSrc, /<RobotOutlined /, 'AI / MCP 应使用 Ant Design SVG 图标');
  assert.match(panelSrc, /<SettingOutlined /, '后台系统应使用 Ant Design SVG 图标');

  // 筛选栏包含紧凑主体 Segmented 与完整通道 Select（含 SYSTEM）
  assert.match(panelSrc, /aria-label="按主体类型筛选统一安全审计"/, '缺少主体类型快捷分段');
  for (const opt of ["{ value: 'ALL', label: '全部' }", "{ value: 'HUMAN', label: '自然人' }", "{ value: 'AI_AGENT', label: 'AI / MCP' }", "{ value: 'MACHINE', label: '系统' }"]) {
    assert.ok(panelSrc.includes(opt), `主体类型 Segmented 缺少档位 ${opt}`);
  }
  assert.match(panelSrc, /aria-label="按通道筛选统一安全审计"/, '缺少通道筛选 Select');
  assert.match(panelSrc, /\{ value: 'SYSTEM', label: '后台系统' \}/, '通道筛选缺少「后台系统」档位');

  // 展开详情行具备人维度全字段
  for (const label of ['<span>操作人</span>', '<span>归属人（密钥签发人）</span>', '<span>主体类型</span>', '<span>链路 ID</span>', '<span>来源 IP</span>', '<span>方法 / 路径</span>', '<span>脱敏摘要</span>', '<span>守卫 / 原因</span>', '<span>HMAC 封签</span>']) {
    assert.ok(panelSrc.includes(label), `展开详情行缺少字段 ${label}`);
  }
});

test('统一安全审计表：9 列独立清晰布局、禁用 fitToContainer 防止裂谷与截字、友好治理历史纯下划线脏动作', () => {
  // 禁用 fitToContainer，采用 scroll max-content 自然铺满与平滑横滚
  assert.doesNotMatch(panelSrc, /\bfitToContainer\b/, '审计表不得启用 fitToContainer（会拉伸裂谷并挤压截字）');
  assert.match(panelSrc, /scroll=\{\{ x: 'max-content' \}\}/, '审计表应配置 scroll={{ x: \'max-content\' }}');
  assert.doesNotMatch(panelSrc, /key: 'actorChannel'/, '旧合并列 actorChannel 不应回潮');
  assert.doesNotMatch(panelSrc, /key: 'domainAction'/, '旧合并列 domainAction 不应回潮（导致 nfra_resources 首字母截字）');

  // 严格 9 列与推荐列宽契约
  const expectedColumns: Array<[string, string, number]> = [
    ['occurredAt', '时间', 146],
    ['actor', '操作人 / 归属', 176],
    ['channel', '通道', 70],
    ['domain', '安全域', 90],
    ['action', '操作动作', 214],
    ['environment', '环境', 68],
    ['outcomeRisk', '结果 / 风险', 112],
    ['guardTriggered', '安全守卫', 108],
    ['clientIp', '来源 IP', 164],
  ];
  for (const [key, title, width] of expectedColumns) {
    assert.match(
      panelSrc,
      new RegExp(`key: '${key}',\\s*title: '${title.replace('/', '\\/')}',\\s*width: ${width},`),
      `审计表列 ${key}（${title}）宽度应为 ${width}px`,
    );
  }

  // 历史脏动作 /^_+$/ 友好治理
  assert.match(panelSrc, /const LEGACY_UNDERSCORE_ACTION = \/\^_\+\$\/;/, '缺少历史纯下划线脏动作正则守卫');
  assert.match(panelSrc, /连接凭据操作（历史脱敏记录）/, '缺少历史纯下划线脏动作友好文案');
  assert.match(panelSrc, /LEGACY_UNDERSCORE_ACTION\.test\(raw\)/, 'formatAuditAction 未拦截纯下划线历史脏动作');

  // 防截字 CSS 规则到位
  assert.match(mcpCss, /\.mcp-audit-actor-cell \{[^}]*min-width: 0;[^}]*overflow: hidden;/, '.mcp-audit-actor-cell 缺少防溢出约束');
  assert.match(mcpCss, /\.mcp-audit-actor-btn \{[^}]*min-width: 0;[^}]*overflow: hidden;[^}]*text-overflow: ellipsis;[^}]*white-space: nowrap;/, '.mcp-audit-actor-btn 缺少单行省略保护');
  assert.match(mcpCss, /\.mcp-audit-action-text \{[^}]*min-width: 0;[^}]*overflow: hidden;[^}]*text-overflow: ellipsis;[^}]*white-space: nowrap;/, '.mcp-audit-action-text 缺少单行防截字保护');
});
