import { connectionsImplementationSource } from './helpers/connectionsSource.ts';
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
import { resourceLocatorImplementationSource } from './helpers/resourceLocatorSource.ts';

const here = path.dirname(fileURLToPath(import.meta.url));
const read = (rel: string) => stripComments(
  fs.readFileSync(path.resolve(here, rel), 'utf8'),
);
const locatorPage = resourceLocatorImplementationSource();
const columnsTsx = read('../src/features/resource-locator/resourceColumns.tsx');
const connectionsPage = connectionsImplementationSource();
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
  // 2026-12-07：受控排序收编进 ConsoleTable（列声明 sortKind: 'number'，页面传入 resourceSortState/handleResourceSortChange）。
  assert.match(
    columnsTsx,
    /key: 'physicalResourceCount',\s*title: <ColumnTitle title="成员数"[\s\S]{0,160}?dataIndex: 'physicalResourceCount',[\s\S]{0,120}?sortKind: 'number',/,
    '成员数列应声明 physicalResourceCount 与 number 排序类型',
  );
  assert.match(locatorPage, /query\.sortBy === 'memberCount' \? 'physicalResourceCount'/, '服务端排序回读应映射 memberCount → physicalResourceCount');
  assert.match(locatorPage, /next\.key === 'physicalResourceCount' \? 'memberCount'/, '列键→服务端排序键映射（VO 字段名≠投影列名）');
  assert.match(locatorPage, /sort=\{\{ value: resourceSortState, onChange: handleResourceSortChange \}\}/, 'ConsoleTable 应绑定受控排序状态');
});

test('任务3：扫描状态 tab 下次尝试并入失败原因列——nextAttemptAt 消费 + 无值不造倒计时', () => {
  // 抽屉 720 宽下固定列预算顶格（2.0.53 判例），独立列会挤压「最近成功」——
  // 退避本就是失败后的动作，与失败原因同格呈现（双行 + tooltip 合并全文）。
  assert.match(locatorPage, /title: '失败原因 \/ 下次尝试'/);
  assert.match(locatorPage, /const backoffText = scanNextAttemptText\(state\.nextAttemptAt\);/);
  assert.match(locatorPage, /if \(!failure && !backoffText\) \{\s*return <span>-<\/span>;/, '无值如实占位不造倒计时');
});

test('任务4：扫描计数对账——四态归因摘要 + 紧凑 Tooltip + 横向表格抽屉（消灭 97 行黑色 Tooltip）', () => {
  assert.match(locatorPage, /const sourceReconcileRows = useMemo\(\s*\(\) => normalizeSourceReconcile\(catalogStats\?\.sourceReconcile\),/);
  assert.match(locatorPage, /const sourceReconcileSummary = useMemo\(\s*\(\) => summarizeSourceReconcile\(sourceReconcileRows\),/);
  assert.match(locatorPage, /<SourceReconcileDrawer[\s\S]{0,160}open=\{reconcileDrawerOpen\}/, '点击扫描对账必须打开横向表格抽屉');
  assert.match(locatorPage, /点击打开横向对账明细表/, 'Tooltip 只给简洁 2 行摘要，不塞明细清单');
  assert.doesNotMatch(locatorPage, /inconsistent\.map\([\s\S]{0,200}\.join\('\\n'\)/, '严禁把全量明细塞进 Tooltip');
  assert.match(locatorPage, /对账正常（/, '仅限流保留/宽限观察时走中性 info 态，绝不假报红');
  assert.match(apiSource, /sourceReconcile\?: Array<\{\s*sourceKey: string;/, 'API 契约：对账行可缺省');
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

test('任务8：类型色卡——字段表与结构对比表都走 typeTagProps 单源（跨页恒同色）', () => {
  // 2026-12-07：字段结构重复预览视图已退役，收编为单一 ConsoleTable（resources|columns）+ 变体对比表（resources|structure-diff），两处均走 typeTagProps 单源。
  assert.match(locatorPage, /<span \{\.\.\.typeTagProps\(value\)\}>\{value\}<\/span>/, '对比视图 A/B 列类型本体');
  assert.match(locatorPage, /<span \{\.\.\.typeTagProps\(value\)\}>\{value \|\| '-'\}<\/span>/, '字段表类型本体');
  assert.match(locatorPage, /import \{ typeTagProps \} from '\.\.\/shared\/typeTone';/, '单源 import（不自建映射表）');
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
