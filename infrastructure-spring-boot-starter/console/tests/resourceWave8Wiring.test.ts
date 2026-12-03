// 2026-11-21 波8 B3 接线契约（node:test 无浏览器环境，按本仓惯例锁源码文本，
// configCenterDrawerContract 判例——一律 stripComments）。
//
// 覆盖：
// ① 任务1 keyset 分页：页面 loadResources 经 keysetCursorFor 判定 + 末条
//    resourceDisplayName 推进锚 + cursor 不进 URL（serializeLocatorQuery 不含）；
// ② 任务2 成员数列：dataIndex=physicalResourceCount + 服务端排序键 memberCount 受控；
// ③ 任务3 下次尝试列：scanNextAttemptText 消费 nextAttemptAt；
// ④ 任务4 对账：normalizeSourceReconcile 驱动渲染，不一致行存在时才出现；
// ⑤ 任务5 审计观测：未确认候选读数 + shardPatternBuckets 分布条；
// ⑥ 任务7 变体对比：diffStructureColumns 消费 + 对比开启时单变体字段表让位；
// ⑦ 任务8 类型色卡：预览与表格视图都走 typeTagProps 单源；
// ⑧ 任务9 MCP 预填：buildMcpQueryUrl('infra_resources', { keyword: 当前资源名 })；
// ⑨ 任务10 from 来源条：parseResourceLocatorFrom 挂载读一次 + labelOfFrom 标题 +
//    自有类 infra-resource-from-banner（不碰 connections.css）；
// ⑩ 任务11 健康带注入：ConnectionsPage 从失败记录聚合环境传入 failedEnvironments；
// ⑪ API 契约：cursor/nextAttemptAt/观测字段（可缺省 + null 双语义）。
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import test from 'node:test';
import { fileURLToPath } from 'node:url';
import { stripComments } from './helpers/sourceText.ts';

const here = path.dirname(fileURLToPath(import.meta.url));
const read = (rel: string) => stripComments(
  fs.readFileSync(path.resolve(here, rel), 'utf8'),
);
const locatorPage = read('../src/pages/ResourceLocatorPage.tsx');
const columnsTsx = read('../src/features/resource-locator/resourceColumns.tsx');
const connectionsPage = read('../src/pages/ConnectionsPage.tsx');
const apiSource = read('../src/api/infrastructure.ts');
const locatorCss = read('../src/styles/resource-locator.css');

test('任务1：keyset 分页接线——判定/推进/清空三态 + cursor 不进 URL', () => {
  assert.match(locatorPage, /const keysetCursor = keysetCursorFor\(keysetAnchorRef\.current, nextQuery\);/);
  assert.match(locatorPage, /\? \{ \.\.\.nextQuery, cursor: keysetCursor \}/, '连续向下翻页时把游标并入请求体');
  assert.match(
    locatorPage,
    /keysetAnchorRef\.current = advanceKeysetAnchor\(\s*effectivePage,\s*pageRecords\.length\s*\?\s*resourceDisplayName\(pageRecords\[pageRecords\.length - 1\]\)\s*: null\);/,
    '锚推进用 resourceDisplayName（与投影 display_name 同口径）',
  );
  assert.match(locatorPage, /keysetAnchorRef\.current = null;/, '失败/回退清空游标锚（防错位）');
  // cursor 是翻页内存态：URL 序列化产物不含 cursor（URL 不变语义）
  assert.doesNotMatch(locatorPage, /serializeLocatorQuery[\s\S]{0,120}cursor/);
});

test('任务2：成员数列——physicalResourceCount 列头 + memberCount 服务端排序受控 + 排序键映射', () => {
  assert.match(columnsTsx, /dataIndex: 'physicalResourceCount'/);
  // 2026-12-01 合并：受控回读经统一工厂的 current 入参（asc/desc 语义不变）。
  assert.match(columnsTsx, /current: query\.sortBy === 'memberCount' \? \(query\.sortOrder === 'desc' \? 'desc' : 'asc'\) : null/);
  // 2026-12-01 合并：方向序列不再手写，改验列仍委托统一工厂（首点按列类型）。
  // 2026-12-01 合并：sorter 标记由统一工厂产出（宿主不再手写 sorter: true）。
  assert.match(columnsTsx, /consoleSortColumnProps\(\{[\s\S]{0,200}?label: '成员数'/);
  assert.match(locatorPage, /field === 'physicalResourceCount' \? 'memberCount' : null/, '列键→服务端排序键映射（VO 字段名≠投影列名）');
});

test('任务3：扫描状态 tab 下次尝试并入失败原因列——nextAttemptAt 消费 + 无值不造倒计时', () => {
  // 抽屉 720 宽下固定列预算顶格（2.0.53 判例），独立列会挤压「最近成功」——
  // 退避本就是失败后的动作，与失败原因同格呈现（双行 + tooltip 合并全文）。
  assert.match(locatorPage, /title: '失败原因 \/ 下次尝试'/);
  assert.match(locatorPage, /const backoffText = scanNextAttemptText\(state\.nextAttemptAt\);/);
  assert.match(locatorPage, /if \(!failure && !backoffText\) \{\s*return <span>-<\/span>;/, '无值如实占位不造倒计时');
});

test('任务4：扫描计数对账——归一驱动 + 不一致行条件渲染（全一致不出现）', () => {
  assert.match(locatorPage, /const sourceReconcileRows = useMemo\(\s*\(\) => normalizeSourceReconcile\(catalogStats\?\.sourceReconcile\),/);
  assert.match(locatorPage, /sourceReconcileRows\.some\(\(row\) => row\.inconsistent\)/, '不一致行存在才渲染对账条');
  assert.match(locatorPage, /row\.inconsistent\.length|inconsistent\.length/, '不一致计数进摘要');
  assert.match(apiSource, /sourceReconcile\?: Array<\{\s*sourceKey: string;/, 'API 契约：对账三元组可缺省');
});

test('任务5：审计观测——未确认候选读数 + 分片模式分布条（数据面归一）', () => {
  assert.match(locatorPage, /const candidatesUnconfirmed = adoptionAudit\?\.candidatesUnconfirmed \?\? null;/);
  assert.match(locatorPage, /normalizeShardPatternCounts\(adoptionAudit\?\.shardPatternCounts\)/);
  assert.match(locatorPage, /未确认候选/, '候选读数有可读词面');
  assert.match(apiSource, /candidatesUnconfirmed\?: number \| null;/);
  assert.match(apiSource, /shardPatternCounts\?: Array<\{ shardPattern: string; groupCount: number \}> \| null;/);
});

test('任务6：stats 扩维——多源组全量/provider 分布读数条（独立缺席降级）', () => {
  assert.match(locatorPage, /providerCountViews\(catalogStats\?\.providerCounts\)/);
  assert.match(locatorPage, /const adoptedGroupTotal = catalogStats\?\.adoptedGroupTotal \?\? null;/);
  assert.match(apiSource, /adoptedGroupTotal\?: number \| null;/);
  assert.match(apiSource, /providerCounts\?: Array<\{ providerType: string; count: number \}> \| null;/);
  assert.match(apiSource, /typeCounts: Array<\{ resourceType: string; logicalCount: number; physicalCount\?: number \}>/, 'typeCounts 物理数补集（可缺省兼容旧后端）');
});

test('任务7：变体对比——diffStructureColumns 消费 + 对比开启时单变体字段表让位', () => {
  assert.match(locatorPage, /const diffRows = diffStructureColumns\(\s*tableMetadata\?\.columns, compareMetadata\?\.columns\);/);
  assert.match(locatorPage, /structureDiffSummary\(diffRows\)/, '标题行差异摘要');
  assert.match(locatorPage, /\{!structureDiffOpen && columns\.length \? \(/, '对比模式隐藏单变体字段表（同屏两套字段表是信息过载）');
  assert.match(locatorPage, /对比变体/, '双选入口有可读词面');
});

test('任务8：类型色卡——预览与表格视图都走 typeTagProps 单源（跨页恒同色）', () => {
  assert.match(locatorPage, /<span \{\.\.\.typeTagProps\(item\.typeText\)\}>\{item\.typeText \|\| '-'\}<\/span>/, '结构预览类型本体');
  assert.match(locatorPage, /<span \{\.\.\.typeTagProps\(value\)\}>\{value \|\| '-'\}<\/span>/, '表格视图类型本体（含对比视图 A/B 列）');
  assert.match(locatorPage, /import \{ typeTagProps \} from '\.\.\/features\/shared\/typeTone';/, '单源 import（不自建映射表）');
});

test('任务9：MCP 预填——buildMcpQueryUrl 统一构造器 + 当前资源名 keyword', () => {
  assert.match(
    locatorPage,
    /navigate\(buildMcpQueryUrl\('infra_resources', \{\s*keyword: detail\.resource\.logicalResourceName \|\| detail\.resource\.resourceName \|\| '',\s*\}\)\)/,
  );
  assert.doesNotMatch(locatorPage, /navigate\('\/mcp\?mcp-tool=infra_resources'\)/, '裸深链退役（统一构造器收口）');
});

test('任务10：from 来源条——挂载读一次 + labelOfFrom 标题 + 自有类（不碰 connections.css）', () => {
  assert.match(locatorPage, /useState\(\(\) => parseResourceLocatorFrom\(window\.location\.search\)\)/);
  assert.match(locatorPage, /labelOfFrom\(navFrom\)/);
  assert.match(locatorPage, /className="infra-resource-from-banner infra-slim-alert"/);
  assert.match(locatorCss, /\.infra-resource-from-banner \{/, 'resource-locator.css 自有类（形态参考连接页但不同文件）');
  assert.match(locatorPage, /返回来源页/);
});

test('任务11：健康带注入——ConnectionsPage 从失败记录聚合环境并传入', () => {
  assert.match(connectionsPage, /const failedEnvironments = useMemo\(\(\) => \{/);
  assert.match(connectionsPage, /VERIFICATION_FAILED_CONNECTIVITY_STATUSES\.includes\(record\.connectivityStatus\)/, '失败口径与验证 tally 同源');
  assert.match(connectionsPage, /failedEnvironments=\{failedEnvironments\}/, 'prop 注入点亮「同环境资源检索」出线');
});

test('API 契约：keyset cursor 与 nextAttemptAt 可缺省（旧后端兼容）', () => {
  assert.match(apiSource, /cursor\?: string;/);
  assert.match(apiSource, /nextAttemptAt\?: string \| null;/);
});
