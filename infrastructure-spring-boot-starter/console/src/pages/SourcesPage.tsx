import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { usePanelSplitWidth } from '../features/usePanelSplitWidth';
import { Button, Result, Space, Tooltip, Typography } from 'antd';
import { ReloadOutlined } from '@ant-design/icons';
import { useNavigate } from 'react-router';
import {
  KEYWORD_MODES,
  KEYWORD_MODE_HINT,
  KNOWN_KEYWORD_FIELDS,
  SEARCHABLE_KEYWORD_FIELDS,
  setSourceMatchEnabled,
} from '../api/infrastructure';
import type { KeywordMode, ResourceSourceDescriptor } from '../api/infrastructure';
import { ConsoleTable, type ConsoleTableColumn } from '../components/table/ConsoleTable';
import { PageMasthead } from '../components/PageMasthead';
import { ReadoutBand } from '../components/ReadoutBand';
import { KeyValueList } from '../components/KeyValueList';
import { LoadFailureAlert } from '../components/LoadFailureAlert';
import EmptyState from '../components/EmptyState';
import { ResetFiltersButton } from '../components/console/ResetFiltersButton';
import { SearchInput } from '../components/SearchInput';
import { ApiError } from '../api/request';
import { useAuthStore } from '../store/auth';
import { useSourcesCatalog } from '../features/sources/sourcesQueries';
import { QuickCommandPalette, type QuickAction } from '../components/CommandPalette';
import { useScopedDraft } from '../hooks/useScopedDraft';
import { useChromeCollapse } from '../hooks/useChromeCollapse';
import { useMediaQuery } from '../hooks/useMediaQuery';
import { DraftBadge } from '../components/SemanticTag';
import { StatusDot } from '../components/StatusDot';
import ConsoleSessionGate from '../components/ConsoleSessionGate';
import { PermissionStateResult } from '../components/PermissionStateResult';
import { SplitterHandle } from '../components/SplitterHandle';
import { PanelSkeleton } from '../components/console/PanelSkeleton';
import { copyWithToast } from '../utils/manualCopy';
import { requestFailureReason } from '../utils/requestFailure';
// 2026-11-22 波14 W-F11 任务1：来源行消费扫描三字段。相对时间走全站 RelativeTime
// （相对主文案 + title 绝对）；耗时 formatDuration（ms→人话，与扫描态势区同源）；
// 失败退避重试文案复用 resourceLocatorView.scanNextAttemptText——退避时刻的人话
// 只有这一份实现（近端「退避中，预计 N 分钟后」/远端「下次预计 HH:mm」），本页
// 再拼一份就是两套词（SourcesPage import config-center 分词器同款跨域先例）。
import { RelativeTime } from '../utils/RelativeTime';
import { FoldSection } from '../components/FoldSection';
import { formatDuration, formatEpochMillis } from '../utils/datetime.ts';
import { scanNextAttemptText } from '../features/resource-locator/resourceLocatorView';
// 2026-11-20 契约/草稿 yml 着色：复用 config-center 的行分类纯函数 classifyConfigLine
// （其模块头注释已预留共享；跨 feature import 是刻意决策——为一个纯函数下沉共享层
// 是过度抽象，两页共用同一分词器即无第二真相源，由 sourcesPageContract 守卫钉住）。
import { CodeBlock } from '../components/console/CodeBlock';
// 2026-11-20 Sources→连接中心打通（用户令「板块信息打通」）：出口统一在 crossModuleNav。
// 2026-11-21 补→资源中心动线（来源行「检索此来源资源」，source=sourceId）：同一出口文件。
import { goConnectionsFromSources, goResourceLocatorFromSources } from './crossModuleNav';
// 2026-11-21 R161 B1 Sources 入线：/sources?source=<sourceId> 深链的解析纯函数与认领键集
// （crossModuleNav 单一真相源）。Sources 此前是全站唯一零入线板块——连接/资源/配置中心
// 都有 ?参数 深链，Sources 只能从壳导航进、进来永远落在第一个来源。
import { parseSourcesSourceParam, SOURCES_URL_KEYS } from './crossModuleNav';
// KeepAlive 二次进入的 URL 参数重读（挂载懒初始化只吃一次，hashchange 补吃二次进入），
// 接线范式与 ConfigCenterPage / ConnectionsPage / ResourceLocatorPage 三页一致。
import { usePageUrlParamSync } from '../hooks/usePageUrlParamSync';
// 2026-11-21 扫描态势区（斥候D TOP1：定时扫描零可视化）：逐源徽标/覆盖读数/
// 手动刷新本地快照回看。数据与逻辑全在组件内（sources 端点 scanStatus +
// options 端点 scanCoverage 失败细节），页面只接线——不动本页既有目录行内点。
import ScanTimeline from '../features/resource-locator/ScanTimeline';
// 2026-11-19 R49 终审 P2-1 补迁：本页 message.useMessage() 迁 notify 单源（ConsoleApp
// 全局挂载的 sonner Toaster 承载）——顶部 message 与左下角通知两条反馈链路并存就是
// 漂移源；文案逐字不变，tone 按语义（R23a 同口径）。
import { notify } from '../components/notice';
import { consolePrefsStorage } from '../store/consolePrefs.ts';
import { CopyButton } from '../components/CopyButton';
import { LiveTelemetryPill } from '../components/LiveTelemetryPill';
import PageFamilyTabs from '../components/PageFamilyTabs';
import { isCatalogRefreshSignal, useInfraStatusStream } from '../utils/infraStatusStream';

const VIEW_PERMISSION = 'infra:resource-locator:view';

/**
 * 白名单只在**一处**定义（`api/infrastructure.ts`），这里只做别名，不再复制一份。
 * 上一版在页面里又抄了一遍 SEARCHABLE_FIELDS，结果两份同时过期——
 * 字段口径这种东西，复制一次就多一个会漂的真相源。
 */
const SEARCHABLE_FIELDS = SEARCHABLE_KEYWORD_FIELDS;
const KNOWN_FIELDS = KNOWN_KEYWORD_FIELDS;

const KEYWORD_MODE_LABEL: Record<KeywordMode, string> = {
  contains: '包含匹配',
  glob: '通配匹配',
  regex: '正则匹配',
};

interface RuleDraft {
  fields: string[];
  mode: KeywordMode;
  enabled: boolean;
}

/**
 * 规则草稿的本地校验。返回**人能直接改**的句子，而不是「校验失败」。
 *
 * 三类错误各自有不同修法，所以必须分开说：
 * - 未知字段 → 可能是名字拼错，**也可能是后端读到了不认识的旧配置**（数据面按原样下发配置，
 *   页面不偷偷改写它）。所以文案要把两种可能都说出来，并给出方向：
 *   想改 → 照清单改；认为没问题 → 去查 yml。只说「不认识」会让人以为是页面的锅。
 * - 认识但不可检索 → 引擎限制，给能检索的子集；
 * - 一个字段都没选 → BM25 无从检索，等于关掉了这个来源的关键词命中。
 */
function validateDraft(draft: RuleDraft): string | null {
  if (!draft.fields.length) {
    return '至少选一个命中字段；一个都不选等于关掉关键词命中（要停用来源请用「参与检索」开关）。';
  }
  const unknown = draft.fields.filter(
    (field) => !(KNOWN_FIELDS as readonly string[]).includes(field),
  );
  if (unknown.length) {
    return `服务器返回了页面不认识的字段 ${unknown.join('、')}：可能是名字拼错，也可能是 yml 里的旧配置。`
      + `按清单改写：${KNOWN_FIELDS.join(' / ')}。`;
  }
  const unsearchable = draft.fields.filter(
    (field) => !(SEARCHABLE_FIELDS as readonly string[]).includes(field),
  );
  if (unsearchable.length) {
    return `${unsearchable.join('、')} 不在检索投影口径内（BM25 只检索 search_text），可检索的是：${SEARCHABLE_FIELDS.join(' / ')}`;
  }
  return null;
}

/** 把草稿渲染成 yml：与后端 `InfrastructureSourceMatchRuleYaml` 同形。 */
function draftToYaml(sourceId: string, draft: RuleDraft): string {
  return [
    'infrastructure:',
    '  resource-catalog:',
    '    source-match-rules:',
    `      ${sourceId}:`,
    `        fields: [${draft.fields.join(', ')}]`,
    `        keyword-mode: ${draft.mode}`,
    `        enabled: ${draft.enabled}`,
  ].join('\n');
}

/**
 * R39（2026-11-19）：规则 yml 复制体的来源标注头。
 * 裸 yml 贴到群聊/文档后没人知道它属于哪个来源、什么时候复制的、是不是草稿——
 * 排查错配时最贵的恰恰是这三个问题。标头只在**前端复制处**拼装：后端
 * matchRuleYaml 是公开接口契约（测试与接口共用同一渲染实现），动它会波及
 * 消费者。草稿复制体再补一行「含未保存草稿」——生效值与草稿只差几个字段，
 * 不标就分不清贴出去的是哪版。注释行以 # 开头，粘进 application.yml 仍可直接运行。
 */
function stampRuleYaml(sourceId: string, body: string, isDraft: boolean): string {
  const header = [`# source: ${sourceId} · 复制于 ${formatEpochMillis(Date.now())}`];
  if (isDraft) {
    header.push('# 含未保存草稿');
  }
  return `${header.join('\n')}\n${body}`;
}

/** 扫描状态 → 点的语气（颜色只表达「要不要人管」，状态词在 title 里）。 */
function scanTone(status?: string | null) {
  if (status === 'SUCCESS') return 'ok';
  if (status === 'PARTIAL') return 'warn';
  if (status === 'FAILED') return 'error';
  return 'unknown';
}

function scanLabel(status?: string | null) {
  if (status === 'SUCCESS') return '扫描成功';
  if (status === 'PARTIAL') return '部分成功';
  if (status === 'FAILED') return '扫描失败';
  return '尚未扫描';
}

/**
 * 2026-11-19 R65 批接：扫描状态点从页内私有 .sources-row-dot（6px）并入通用件
 * .infra-dot（polish.css，7px，ok/warn/err/灰四色）——跨页状态点同径同色，红绿色盲
 * 的冗余色标（色块 + 文字双通道）不再逐页自造。scanTone 返回字面量被契约钉死
 * （'ok'/'warn'/'error'/'unknown'），与通用件修饰类（err、灰=基础类无修饰）的差异
 * 在这里吸收：unknown（尚未扫描）走基础类灰档，与语义判定同源。
 */
function scanDotTone(status?: string | null): string {
  const tone = scanTone(status);
  return tone === 'error' ? 'err' : tone === 'unknown' ? '' : tone;
}

/**
 * 2026-11-19 视觉审计（1440 实拍）P2a：状态点只配色不配义（语义藏在行内 title 里），
 * 首见者只能靠猜。图例必须与行内点**同一组语义函数**渲染（scanTone/scanLabel），
 * 另写一份文案迟早漂成「图例说在线、行内点说扫描成功」的双真相——
 * 点的真实语义是**扫描状态**，不是「在线/不可用」。
 */
const SCAN_LEGEND: Array<[string | null, string]> = [
  ['SUCCESS', 'ok'],
  ['PARTIAL', 'warn'],
  ['FAILED', 'error'],
  [null, 'unknown'],
];

/**
 * 2026-11-19 视觉审计 P2b：P10~P40 徽标此前同色，错失「数字小的先命中」的约定色阶。
 * 阶梯只动文字色（不加底/不加粗，不与行内扫描点抢注意力），方向与合并语义同向：
 * 越高优先越显——P10 主色（info 同源）→ P40 退中性灰；反过来画会读成「数字大更紧急」。
 * 分档按数值区间而非字面前缀，非整十的 priority 也有档可落。
 */
function priorityTone(priority: number) {
  if (priority <= 10) return 'p10';
  if (priority <= 20) return 'p20';
  if (priority <= 30) return 'p30';
  return 'p40';
}

/**
 * 2026-11-22 波14 W-F11 任务1：目录行「扫描概况」格——来源行消费 sources 端点
 * 新透出的扫描三字段。三段各自缺席即整段不渲染（null=未扫描/未记录，诚实降级，
 * 不留 '—' 占位误导），段间「·」分隔。
 * - 最近尝试 lastAttemptAt：行内相对时间（RelativeTime，title 绝对时间内建）——
 *   失败轮也有尝试时间，与行内已有的 lastSuccessAt（title 里）分工。
 * - 耗时 durationMillis：formatDuration（ms→人话，1.2 s 形态）。
 * - 失败重试 nextAttemptAt：scanNextAttemptText 人话（近端「退避中，预计 N 分钟后」/
 *   远端「下次预计 HH:mm」）。nextAttemptAt 非 null 本身即「失败进退避」（成功复位），
 *   数据驱动渲染，不再叠加 scanStatus 判断造第二份口径。
 * resourceCount 刻意不渲染：与「命中项」列（itemCount）当前同源（后端 VO 注释明示
 * 「与 itemCount 当前同源，但语义各自声明」），目录里再摆一个同数是噪音——按
 * 「与现有计数列重叠则只补缺的」裁决跳过。
 */
function SourceScanCell({ item }: { item: ResourceSourceDescriptor }) {
  const retryText = scanNextAttemptText(item.nextAttemptAt);
  const segments: Array<{ key: string; node: React.ReactNode }> = [];
  if (item.lastAttemptAt) {
    segments.push({ key: 'attempt', node: <RelativeTime value={item.lastAttemptAt} /> });
  }
  if (typeof item.durationMillis === 'number') {
    segments.push({ key: 'duration', node: formatDuration(item.durationMillis) });
  }
  if (retryText) {
    // 口径诚实性（2026-11-26 §6.19）：nextAttemptAt 只是退避输入，不等于「到点必重试」——
    // 测试域随周期陈旧刷新（约 5min 一拍）重扫，生产域受每日全量窗口与
    // production-observation 白名单约束。hover 说明真实节奏，避免被读成承诺。
    segments.push({
      key: 'retry',
      node: (
        <span
          className="sources-scan-retry"
          title="退避时刻仅供参考：到达后由扫描调度择机重试（测试域按周期陈旧刷新；生产域随每日全量窗口与观察白名单）"
        >
          {retryText}
        </span>
      ),
    });
  }
  return (
    <span className="sources-row-scan">
      {segments.map((segment, index) => (
        <React.Fragment key={segment.key}>
          {index > 0 ? <i className="sources-scan-sep" aria-hidden="true">·</i> : null}
          {segment.node}
        </React.Fragment>
      ))}
    </span>
  );
}

/**
 * 接入与规则（Sources & Rules）。
 *
 * 存在的理由：多源接入是本产品的核心卖点，但它在界面上此前只活在一个弹层的一行小字里
 * （「P10 · 11 项 · 2 条规则 · 包含匹配 resourceName/…」）。一个「约定优先」的 SPI 产品
 * 需要一张能自证的页：**注册了哪些来源、每个来源按什么规则命中、契约骨架长什么样、
 * 新增一个来源要走哪几步**。
 *
 * 数据面是后端公开契约 `GET /infrastructure/resource-locator/sources`（ResourceSourceDescriptor）：
 * 单源部署没有该端点时静默降级为「接入指引」——那是约定，不是故障，所以这里不弹错误。
 * 写操作一律不在这里：来源是 yml + SPI Bean 声明的，控制台只读——「约定优先」的含义
 * 就是「配置与代码是唯一事实源，界面不制造第二份真相」。
 */
/**
 * 接入四步 + SPI 清单。
 *
 * 抽成组件是为了能「折叠 / 展开」两处复用：**已有来源时**这四步是背景知识（只有在接新来源时
 * 才用得上），默认折叠——它此前一直占着页面下半屏，把真正要看的规则挤走；**没有来源时**
 * （单源部署降级态）它就是整页内容，必须展开。同一份内容，两种默认。
 */
function GuideBody() {
  return (
    <>
      <ol className="sources-guide-steps">
        <li>
          <b>实现 Provider</b>
          <span>把一处注册声明解析成来源：sourceKey、产品类型、环境与坐标。</span>
        </li>
        <li>
          <b>实现 Scanner</b>
          <span>按产品类型产出资源身份，并提供只读验证（能验证什么就声明什么）。</span>
        </li>
        <li>
          <b>声明规则</b>
          <span>匹配字段、关键字模式（包含/通配/正则）与命中条件；优先级数字小的先命中。</span>
        </li>
        <li>
          <b>登记来源</b>
          <span>yml 里登记来源与白名单，重启即生效——控制台不写入任何来源配置。</span>
        </li>
      </ol>
      <div className="sources-spi" aria-label="SPI 接口清单">
        <span className="sources-spi-head">SPI 接口</span>
        <ul>
          {/* 2026-11-21 R161 B1：code 被 .sources-spi code 的 ellipsis 截断（窄列下
              24~34 字符的接口名必截），悬停 title 给全名——与同页其余截断字段同款口径。 */}
          <li>
            <code title="InfrastructureSourceProvider">InfrastructureSourceProvider</code>
            <span>发现来源：一处注册声明 → 一个来源坐标</span>
          </li>
          <li>
            <code title="InfrastructureResourceScanner">InfrastructureResourceScanner</code>
            <span>扫描与验证：资源身份、结构快照、只读验证</span>
          </li>
          <li>
            <code title="ResourceDetailPanelProvider">ResourceDetailPanelProvider</code>
            <span>资源详情面板：为特定产品补齐专属只读信息</span>
          </li>
        </ul>
      </div>
    </>
  );
}

/** 规则值 → 单行展示文本。title 与行内渲染共用同一份文本（截断时悬停得全文）。 */
function ruleValueText(rule: ResourceSourceDescriptor['rules'][number]): string {
  return Array.isArray(rule.value) ? `[${rule.value.join(', ')}]` : String(rule.value ?? '—');
}

/**
 * 规则值 → 连接检索词（作 c-q 子串，取值规则详见 crossModuleNav.goConnectionsFromSources）。
 * 数组取首个非空项；无值（undefined/null/空串/全空数组）返回 null——没有可检索的
 * 词就不渲染「查连接」入口，比跳过去一片空结果诚实。
 */
function ruleLookupKeyword(rule: ResourceSourceDescriptor['rules'][number]): string | null {
  if (Array.isArray(rule.value)) {
    const first = rule.value.find((entry) => String(entry ?? '').trim() !== '');
    return first === undefined ? null : String(first);
  }
  const text = rule.value === undefined || rule.value === null ? '' : String(rule.value).trim();
  return text || null;
}

/**
 * 规则三元组列表（field · op · value）。value 行内 ellipsis、title 给全文；
 * 每项带「查连接」次级入口（规则值/来源标识 → 连接检索，2026-11-20 板块打通）。
 * 2026-11-21 R161 B10 规则行对称：来源行有「查资源」（→资源中心按 source 过滤）、
 * 规则行只有「查连接」——补「查资源」动作与来源行对称。带参方式与来源行同一现状：
 * goResourceLocatorFromSources(sourceId)（source=sourceId 深链，规则行的 sourceId
 * 取规则所属来源——「这条规则属于哪个来源」在契约栏语境里就是当前选中来源）。
 */
type SourceRuleRow = ResourceSourceDescriptor['rules'][number];

function SourcesRuleList({ rules, sourceId, onLookup, onLookupResources }: {
  rules: ResourceSourceDescriptor['rules'];
  /** 规则所属来源的 id（「查资源」按它过滤，与来源行同参）。 */
  sourceId: string;
  onLookup: (keyword: string) => void;
  onLookupResources: (sourceId: string) => void;
}) {
  const columns = useMemo<ConsoleTableColumn<SourceRuleRow>[]>(() => [
    {
      key: 'field',
      title: '字段',
      width: 108,
      searchText: (rule) => rule.field,
      render: (_: unknown, rule) => <span className="sources-rule-field">{rule.field}</span>,
    },
    {
      key: 'op',
      title: '操作符',
      width: 58,
      searchText: (rule) => rule.op,
      render: (_: unknown, rule) => <span className="sources-rule-op">{rule.op}</span>,
    },
    {
      key: 'value',
      title: '值',
      width: 'auto',
      sortKind: 'text',
      sortValue: (rule) => ruleValueText(rule),
      searchText: (rule) => ruleValueText(rule),
      render: (_: unknown, rule) => {
        const valueText = ruleValueText(rule);
        return <span className="sources-rule-value" title={valueText}>{valueText}</span>;
      },
    },
    {
      key: 'actions',
      title: '操作',
      width: 104,
      resizable: false,
      searchable: false,
      render: (_: unknown, rule) => {
        const lookupKeyword = ruleLookupKeyword(rule);
        return (
          <Space size={4}>
            {lookupKeyword !== null ? (
              <button
                type="button"
                className="sources-lookup"
                title={`在连接中心检索「${lookupKeyword}」`}
                onClick={() => onLookup(lookupKeyword)}
              >
                查连接
              </button>
            ) : null}
            <button
              type="button"
              className="sources-lookup"
              title={`在资源中心检索此来源的资源（按来源 ${sourceId} 过滤）`}
              onClick={() => onLookupResources(sourceId)}
            >
              查资源
            </button>
          </Space>
        );
      },
    },
  ], [sourceId, onLookup, onLookupResources]);

  return (
    <ConsoleTable<SourceRuleRow>
      tableId="sources|rules"
      density="compact"
      search="hotkey"
      tableLayout="fixed"
      fitToContainer
      scroll={{ x: 356 }}
      style={{ marginTop: 10 }}
      rowKey={(rule, index) => `${rule.field}-${rule.op}-${index ?? 0}`}
      data={rules}
      columns={columns}
      pagination={{ pageSize: 10, visibility: 'overflow' }}
    />
  );
}

export default function SourcesPage({ active = true }: { active?: boolean } = {}) {
  const navigate = useNavigate();
  const canView = useAuthStore((state) => state.hasPermission(VIEW_PERMISSION));
  // 2026-11-25：扫描态势「刷新陈旧」是测试域重扫动作，只对持 refresh 权限的会话露出。
  const canRefresh = useAuthStore((state) => state.hasPermission('infra:resource-locator:refresh'));
  // 2026-11-28：「下线打标」是配置类写动作（后端同样要求 config 权限），无权限不露出按钮。
  const canConfig = useAuthStore((state) => state.hasPermission('infra:resource-locator:config'));
  const sessionExpired = useAuthStore((state) => state.sessionExpired);
  // 权限三态（同平台链接页）：未加载不报「无权限」，加载失败报「状态不可用」
  const permissionsLoaded = useAuthStore((state) => state.permissionsLoaded);
  const permissionsFailed = useAuthStore((state) => state.permissionsFailed);
  // 没有 token = 根本没建立会话（直接开页面/门户未注入）：不能转骨架，也不能说无权限
  const token = useAuthStore((state) => state.token);
  const [sources, setSources] = useState<ResourceSourceDescriptor[]>([]);
  const [selectedId, setSelectedId] = useState<string | null>(null);
  /*
   * 2026-11-21 R161 B1 深链消费（挂载懒初始化半圈）：/sources?source=<sourceId> 进页
   * 预选该来源。来源目录是异步接口——初值只把参数**记下**，等列表回来再应用（下方
   * effect，ref 守卫只消费一次：用户随后手动切来源不被深链拉回）。id 不在目录
   * （错链/来源已下线）不误选：selected 的 useMemo 自然兜底首行，与「不报错」约定一致。
   * 二次进入（KeepAlive 常驻页 hashchange 重读）由下方 usePageUrlParamSync 补吃。
   */
  const [deepLinkSourceId, setDeepLinkSourceId] = useState<string | null>(
    () => parseSourcesSourceParam(window.location.search),
  );
  const deepLinkAppliedRef = useRef(false);
  /* 2026-11-21 波7 K5：读数带收起（六页读数带收起补齐的最后一块——此前本页是
     唯一漏网）。沿 ResourceLocatorPage 同款按钮形态与文案（useChromeCollapse +
     infra-readout-collapse 容器类），独立偏好键互不影响。 */
  const { collapsed: overviewCollapsed, toggle: toggleOverview } =
    useChromeCollapse('infra.sources.overviewCollapsed.v1');
  /*
   * 规则草稿：null = 未编辑（展示后端生效值）。一旦编辑就以草稿为准，直到「重置」或切换来源。
   * R30（2026-11-19，ES 法则 12 对位）：draft+sourceId 成对进 useScopedDraft
   * （sessionStorage infra.draft.v1:sources.ruleDraft）——门户续期/误触 F5 后
   * 编辑到一半的规则不再丢；显式切换来源仍清草稿（草稿是「这个来源」的规则，
   * 带过去会互相污染——原语义保留）。恢复出的 sourceId 已不在来源列表时视为
   * 陈旧草稿静默丢弃（来源被下线后不该出现幽灵编辑态）。
   */
  const ruleDraftStore = useScopedDraft<{ draft: RuleDraft | null; sourceId: string | null }>(
    'sources.ruleDraft',
    { draft: null, sourceId: null },
  );
  const draft = sources.length && ruleDraftStore.value.sourceId
    && !sources.some((item) => item.sourceId === ruleDraftStore.value.sourceId)
    ? null /* 陈旧草稿：来源已不在目录 */
    : ruleDraftStore.value.draft;
  const draftSourceId = draft === null ? null : ruleDraftStore.value.sourceId;
  const setDraft = useCallback((next: RuleDraft | null) => {
    ruleDraftStore.setValue({ draft: next, sourceId: next === null ? null : ruleDraftStore.value.sourceId });
  }, [ruleDraftStore]);

  // ── 2026-11-19：契约侧栏拖宽 / 折行开关（2026-12-07 默认宽 380→440，规则子表四列宽裕不挤截）──
  const CONTRACT_RAIL_DEFAULT_WIDTH = 440;
  const CONTRACT_RAIL_MIN_WIDTH = 260;
  const CONTRACT_RAIL_MAX_WIDTH = 560;
  // 手柄在契约栏**左缘**：鼠标向左拖 = 变宽（与 ConfigCenter 左栏的向右拖变宽方向相反）。
  /* 2026-12-02 合并重复实现：契约栏宽度机关并入 usePanelSplitWidth（与配置中心/接入治理同源）。 */
  const { width: contractWidth, setWidth: setContractWidth, startResize: startContractResize, onHandleKeyDown: onContractHandleKeyDown } = usePanelSplitWidth({
    storageKey: 'infra.sources.contractWidth.v1', defaultWidth: CONTRACT_RAIL_DEFAULT_WIDTH, minWidth: CONTRACT_RAIL_MIN_WIDTH, maxWidth: CONTRACT_RAIL_MAX_WIDTH, direction: -1, step: 8, shiftStep: 24, leftDelta: 1,
  });
  // ≤1180 时两列收成单列（sources.css @media），手柄没有可调的第二列——不渲染，
  // 也免去它在 flex 列里留出一截幽灵间隔。断点订阅走共享 useMediaQuery。
  const wideLayout = useMediaQuery('(min-width: 1181px)');

  /*
   * 2026-11-21 R185 W-F1 刀3：目录六列死轨道变量化——「来源」（列2：来源名+hex ID+
   * 两个次级入口）与「匹配字段」（列3：a · b · c 长串）是最长文本列，死轨道
   * minmax(140,1.1fr)/minmax(170,1.5fr) 在窄容器下名字必截（用户直诉「名字看不全」）。
   * 照 McpAccessPage keyColWidths（W8）范式：JSON 数组整组读写、逐项钳制 96~420
   * （MCP 审计列同界）、键盘 ←/→ ±8、Shift ±24、Home/双击复位（契约栏手柄同款步长，
   * 本页键盘语言的既有档）；变量挂 .sources-directory 容器，行/表头模板继承取值。
   * 数组序 = 拖轨序：[来源, 匹配字段]，默认 [140, 170] 即原 minmax 下限（零漂移）。
   */
  /* 2026-11-23 v3.3：匹配字段列默认 170→132。实测 1440 下目录列只有 759px，
     七列按 56+140+170+88+68+56+150 加 6×12 间距 = 850 → 常驻横向滚动条（截图
     底部灰条）。132 使轨道 786→ 与容器 759 仍差 27，故同时把 gap 收到 8px
     （-24）与表头/行内衬压到 6px（-8），三者合计落到容器内。用户拖宽列宽后
     仍由 .sources-directory 的 overflow-x:auto 兜底，拖拽契约不变。 */
  /* 列宽注册表（引擎按列 key 取默认宽；storageKey 仍是 infra.sources.dirColWidths.v2）。 */
  /* 2026-12-01：760px 容器下原 width 总 759 已被压到「resourceN…/包含匹配」不可读；
     改为表内横向滚动——列宽保住可读性（260+180+160+120+64+56+180=1020），
     溢出交给 .ant-table-content 自己横向滚，页面级不溢出。 */
  /* 2026-12-08：实拍 1280 档「优先级 56 / 命中项 56 / 规则 48」三列头裁切；扩至 74/76/64（合计 934）
     并改 scroll.x='max-content'，确保表头零裁切、窄容器表内平滑横滚。 */
  const SOURCE_TABLE_SCROLL = { x: 'max-content' as const };
  /* 2026-12-01 收编：来源目录迁到统一表格引擎（列宽记忆/让位/键盘/表内查找由引擎托管），
     页面不再自持 dirColWidths / dirColHandle / DIR_COL_* 这一套 plumbing。 */
  // 折行开关：默认**不折**——yml 的层级靠缩进表达，折行会把层级读散（sources.css 里
  // 同一条结论的注释早于本开关存在）；需要逐字读长行时再打开，状态记忆。
  const [contractWrapped, setContractWrapped] = useState<boolean>(() => {
    try {
      return consolePrefsStorage.getItem('infra.sources.wrapLines.v1') === '1';
    } catch {
      return false;
    }
  });
  const toggleContractWrap = useCallback(() => {
    setContractWrapped((current) => {
      const next = !current;
      try {
        consolePrefsStorage.setItem('infra.sources.wrapLines.v1', next ? '1' : '0');
      } catch { /* 隐私模式：只失去记忆 */ }
      return next;
    });
  }, []);

  // 2026-11-22 波14 W-A4：契约代码块高度出口——sources.css 的 max-height 300 是「扫读档」，
  // 契约 yml 常数百行，通读时只能 300px 内滚逐段拖；展开档走 is-expanded 类（CSS 侧
  // min(70vh) 视口相对上限，CommandPalette 同式）。'1'/'0' 记忆与 wrapLines 同款语言：
  // 默认收起，不破坏既有首屏视觉。
  const [contractExpanded, setContractExpanded] = useState<boolean>(() => {
    try {
      return consolePrefsStorage.getItem('infra.sources.contractExpanded.v1') === '1';
    } catch {
      return false;
    }
  });
  const toggleContractExpand = useCallback(() => {
    setContractExpanded((current) => {
      const next = !current;
      try {
        consolePrefsStorage.setItem('infra.sources.contractExpanded.v1', next ? '1' : '0');
      } catch { /* 隐私模式：只失去记忆 */ }
      return next;
    });
  }, []);

  /* 2026-12-02 产品体验：目录补可见快速筛选（此前只有 Ctrl+F 这个不可发现入口）。
     口径与表内 findTextOf 一致（名称/ID/匹配字段/模式/扫描状态/优先级），
     只缩目录，不改读数带——读数永远是全量登记口径。 */
  const [sourceQuery, setSourceQuery] = useState('');

  // 规则折叠阈值（2026-11-20）：每条规则是一行三元组，≥5 条会把契约栏首屏占满——
  // 默认收起为「N 条规则」摘要行，可展开（details/summary，与接入指引折叠同范式）。
  // 展开态刻意不持久化：这是浏览便利，不是用户偏好（克制）。
  const RULE_COLLAPSE_THRESHOLD = 5;

  const sourcesQuery = useSourcesCatalog(active && canView);
  const loading = sourcesQuery.isPending;
  const sourceQueryStatus = sourcesQuery.error instanceof ApiError ? sourcesQuery.error.httpStatus : undefined;
  const loadFailed = sourcesQuery.isError && sourceQueryStatus !== 404 && sourceQueryStatus !== 405;
  const { refetch: refetchSources } = sourcesQuery;
  const load = useCallback(async () => {
    const result = await refetchSources();
    const list = result.data?.sources;
    if (!list) return;
    setSources(list);
    setSelectedId((current) => current && list.some((item) => item.sourceId === current)
      ? current : list[0]?.sourceId ?? null);
  }, [refetchSources]);

  useEffect(() => {
    const list = sourcesQuery.data?.sources;
    if (!list) return;
    setSources(list);
    setSelectedId((current) => current && list.some((item) => item.sourceId === current)
      ? current : list[0]?.sourceId ?? null);
  }, [sourcesQuery.data]);

  const sseRefreshTimerRef = useRef<number | null>(null);
  useEffect(() => () => {
    if (sseRefreshTimerRef.current !== null) {
      window.clearTimeout(sseRefreshTimerRef.current);
      sseRefreshTimerRef.current = null;
    }
  }, []);
  const sseStream = useInfraStatusStream({
    enabled: active && Boolean(token) && !sessionExpired && canView,
    onEvent: (event) => {
      if (!isCatalogRefreshSignal(event)) {
        return;
      }
      if (sseRefreshTimerRef.current !== null) {
        window.clearTimeout(sseRefreshTimerRef.current);
      }
      sseRefreshTimerRef.current = window.setTimeout(() => {
        sseRefreshTimerRef.current = null;
        void load();
      }, 600);
    },
  });

  /**
   * 下线打标 / 恢复（2026-11-28）：调后端运行期开关，成功后重载来源列表
   * （{@code matchEnabled} 由服务端下发，不在这里本地翻转——避免两套真相）。
   */
  const [togglingMatch, setTogglingMatch] = useState<string | null>(null);
  const toggleMatch = useCallback(async (sourceId: string, enabled: boolean) => {
    setTogglingMatch(sourceId);
    try {
      const result = await setSourceMatchEnabled(sourceId, enabled);
      if (result && result.supported === false) {
        notify(result.hint || '该部署不支持运行期打标', { tone: 'warning' });
      } else {
        notify(enabled ? '已恢复参与检索' : '已打标下线：该来源不再参与检索', { tone: 'success' });
        if (result?.hint) notify(result.hint, { tone: 'info', durationMs: 8000 });
      }
      await load();
    } catch (error) {
      notify(requestFailureReason(error), { tone: 'warning' });
    } finally {
      setTogglingMatch(null);
    }
  }, [load]);

  // B1 挂载深链应用：目录回来后选中深链来源（只消费一次；id 不在目录则静默放弃）。
  useEffect(() => {
    if (deepLinkAppliedRef.current || !deepLinkSourceId || !sources.length) {
      return;
    }
    deepLinkAppliedRef.current = true;
    if (sources.some((item) => item.sourceId === deepLinkSourceId)) {
      setSelectedId(deepLinkSourceId);
    }
  }, [deepLinkSourceId, sources]);

  /*
   * B1 二次进入半圈（usePageUrlParamSync）：壳是 hash 路由 + KeepAlive，本页常驻后
   * 他页跳 `#/sources?source=x` 时本页不重挂载，挂载懒初始化不再执行——这里在
   * hashchange 里重读认领键（SOURCES_URL_KEYS=['source']）补吃。本页无 URL 回写
   * （选中状态不进 URL），refreshConsumed 返回值无调用点，不接。
   */
  usePageUrlParamSync({
    keys: SOURCES_URL_KEYS,
    routeHash: '#/sources',
    apply: (params) => {
      const sourceId = parseSourcesSourceParam(params.toString());
      if (!sourceId) {
        return;
      }
      setDeepLinkSourceId(sourceId);
      setSelectedId(sourceId);
    },
  });

  const allOrdered = useMemo(
    () => [...sources].sort((a, b) => a.priority - b.priority || a.sourceId.localeCompare(b.sourceId)),
    [sources],
  );
  const normalizedSourceQuery = sourceQuery.trim().toLowerCase();
  const ordered = useMemo(() => {
    if (!normalizedSourceQuery) {
      return allOrdered;
    }
    return allOrdered.filter((item) => [
      item.sourceLabel,
      item.sourceId,
      ...item.keywordFields,
      KEYWORD_MODE_LABEL[item.keywordMode],
      scanLabel(item.scanStatus),
      `P${item.priority}`,
    ].join(' ').toLowerCase().includes(normalizedSourceQuery));
  }, [allOrdered, normalizedSourceQuery]);
  const selected = useMemo(
    () => allOrdered.find((item) => item.sourceId === selectedId) ?? allOrdered[0] ?? null,
    [allOrdered, selectedId],
  );

  const totals = useMemo(() => {
    const ruleCount = allOrdered.reduce((sum, item) => sum + item.rules.length, 0);
    const fieldCount = new Set(allOrdered.flatMap((item) => item.keywordFields)).size;
    const priorities = allOrdered.map((item) => item.priority);
    return {
      sources: allOrdered.length,
      rules: ruleCount,
      fields: fieldCount,
      priorityRange: priorities.length
        ? (Math.min(...priorities) === Math.max(...priorities)
          ? `P${Math.min(...priorities)}`
          : `P${Math.min(...priorities)}–P${Math.max(...priorities)}`)
        : '—',
    };
  }, [allOrdered]);

  /*
   * R52 尾款（2026-11-19）：包 useCallback——quickActions 的 useMemo 引用本函数,
   * 裸 async 每渲染新引用使 memo 形同虚设(与平台链接页 openCreate 同款修法)。
   * 依赖为空:copyWithManualFallback/notify 均为模块级稳定引用。
   */
  // 2026-12-02 收敛：复制反馈统一走 copyWithToast（空值守卫 + 内容摘要 + unverified 自救），
  // 与连接/资源/MCP/平台链接同一回执；此前只弹「xx 已复制」无摘要。
  const copy = useCallback(async (value: string, label: string) => {
    await copyWithToast(value, label);
  }, []);

  /*
   * 2026-11-20 板块打通：Sources 的「查连接」两个入口（规则项/来源行次级入口）
   * 统一走 crossModuleNav.goConnectionsFromSources——内部 postMessage（门户切 tab
   * 并透传 c-q）+ shim navigate 双轨。keyword 由调用点给出：规则值（glob/组名）
   * 或 sourceLabel，取值规则见该函数头注释。
   */
  const lookupConnections = useCallback((keyword: string) => {
    goConnectionsFromSources(keyword, navigate);
  }, [navigate]);

  /*
   * 2026-11-21 板块信息打通：来源行→资源中心。与 lookupConnections 同一条双轨
   * （postMessage 请门户切 tab 透传 source 筛选 + shim navigate 兜底）——接入方
   * 调试 SPI 时「这个来源扫描出了哪些资源」此前只能去资源中心手点来源筛选。
   * R185 W-F1 刀10（重扫轻接线裁决）：资源页虽有 startResourceRefresh(source?)
   * 单源四元组能力，但 URL 深链白名单（q/env/product/type/source/from）没有
   * 「触发重扫」参数——自动重扫意味着跨页替用户发 RESOURCE_REFRESH WS 任务
   * （longJob/会话/连接态三重 guard 都在资源页组件内，深链参数绕过它们＝绕过
   * 裁决），故刻意只做「跳过去并预填 source 筛选」，不自动触发重扫；落地后
   * 用户用工具栏「刷新来源」或详情抽屉「重扫此源」自决（次级入口 title 已指路）。
   */
  const lookupResources = useCallback((sourceId: string) => {
    goResourceLocatorFromSources(sourceId, navigate);
  }, [navigate]);

  // 切换来源时丢掉上一份草稿：草稿是**这个来源**的规则，带过去会让两边的值互相污染。
  const selectSource = (sourceId: string) => {
    setSelectedId(sourceId);
    // 切换来源=显式丢弃上一份草稿（store 连 sourceId 一起清，防跨源污染）
    ruleDraftStore.setValue({ draft: null, sourceId: null });
  };

  const beginEdit = (item: ResourceSourceDescriptor) => {
    ruleDraftStore.setValue({
      draft: {
        fields: [...item.keywordFields],
        mode: (item.keywordMode ?? 'contains') as KeywordMode,
        enabled: item.matchEnabled !== false,
      },
      sourceId: item.sourceId,
    });
  };

  const draftError = draft ? validateDraft(draft) : null;
  const editingCurrent = draft !== null && draftSourceId === selected?.sourceId;

  const guide = (
    <section className="sources-guide" aria-label="接入指引">
      {allOrdered.length ? (
        <FoldSection
          className="sources-guide-fold"
          summaryClassName="sources-guide-title"
          bodyClassName="sources-guide-body"
          open={false}
          summary={(
            <>
              新增一个来源，四步
              <em>（接入新来源时才需要展开）</em>
            </>
          )}
        >
          <GuideBody />
        </FoldSection>
      ) : (
        <>
          <h2 className="sources-guide-title">新增一个来源，四步</h2>
          <GuideBody />
        </>
      )}
    </section>
  );

  // 会话失效时 permissionsLoaded 被置回 false——那种情况要立刻说「会话已失效」，
  // 而不是继续转骨架（骨架无限循环是比报错更糟的一种沉默）。
  const quickActions: QuickAction[] = useMemo(() => [
    { id: 'src/toggle-wrap', label: '切换契约代码折行', hint: 'wrap zh', run: toggleContractWrap },
    { id: 'src/reload', label: '重新读取来源目录', hint: 'reload cd', run: () => { void load(); } },
    ...(selected ? [{
      id: 'src/copy-contract',
      label: '复制选中来源的契约',
      hint: 'copy fz',
      run: () => { void copy(selected.contract, `${selected.sourceLabel}契约`); },
    }] : []),
  ], [toggleContractWrap, load, selected, copy]);

  /* R49 终审 P1-1:useMemo 原在四态早退之后=条件调用,前移(纯数据数组,语义不变) */

  if (!token) {
    return (
      <div className="sources-page page-panel">
        <ConsoleSessionGate />
      </div>
    );
  }

  if (!permissionsLoaded && !sessionExpired) {
    return (
      <div className="sources-page page-panel">
        <PanelSkeleton rows={6} ariaLabel="正在加载接入与规则" />
      </div>
    );
  }

  if (!canView) {
    return (
      <div className="sources-page page-panel">
        {permissionsFailed || sessionExpired ? (
          <PermissionStateResult sessionExpired={sessionExpired} />
        ) : (
          <Result
            status="403"
            title="无来源目录查看权限"
            subTitle="来源与规则属于资源目录配置面，需要 infra:resource-locator:view 权限"
          />
        )}
      </div>
    );
  }

  /*
   * CMP R15（2026-11-19，对标 ES 法则 1）：本页动作 + 六页导航进 ⌘K。
   * 动作直接引用既有处理器（折行开关/重新读取），不造第二套状态。
   * R28（2026-11-19，对标 ES 法则 3）：中文 label 补拼音首字母别名——按核心词
   * 各字首字母取（折行 zhé háng→zh、重读 chóng dú→cd），与既有英文 hint 同串
   * 并存；fuzzysort 已吃 hint 语料，敲 'zh' 即命中折行动作。
   * R38（2026-11-19）：补「复制选中来源的契约」——复用契约栏「复制契约」按钮的
   * 同一 copy 处理器与同款参数；「收起/展开接入指引」核实为原生 <details> 折叠
   * （无受控处理器），按「只复用既有处理器」约定不造开关。复制动作挂在
   * selected 门内：单源降级态没有选中来源，注册了也是一条点了没反馈的死动作。
   * hint 沿 R28 口径：复制 fù zhì → fz。
   */

  return (
    <div className="sources-page page-panel">
      <PageMasthead
        title="接入与规则"
        subtitle="来源声明匹配字段与命中条件，新增只写 Provider 与 Scanner"
        titleExtras={(
          <>
            <Tooltip
              trigger={['hover', 'focus']}
              title={(
                <div className="infra-policy-tooltip">
                  <div>来源由 yml 与 SPI Bean 声明，控制台只读——配置与代码是唯一事实源</div>
                  <div>跨源按优先级合并：数字小的先命中，重复资源只保留高优先级来源</div>
                </div>
              )}
            >
              <Typography.Text type="secondary" className="infra-heading-info" tabIndex={0}>
                约定优先
              </Typography.Text>
            </Tooltip>
            <LiveTelemetryPill stream={sseStream} />
            {/* 2026-11-23 密度收口：与资源中心同款，概览开合收进身份条，不再独占一行。 */}
            <Button
              type="text"
              size="small"
              className="infra-chrome-toggle"
              onClick={toggleOverview}
              aria-expanded={!overviewCollapsed}
              title={overviewCollapsed ? '展开概览（来源与规则读数带与扫描态势）' : '收起概览，给来源目录让出高度'}
            >
              {overviewCollapsed ? '展开概览' : '收起概览'}
            </Button>
          </>
        )}
        aside={(
          /* W20 主操作 primary 补位（斥候G 双证审计 TOP5-2）：本页唯一的页级
             动作位，对齐 links「+新增链接」/mcp「签发密钥」的每页一实心钮纪律。 */
          <Button
            size="small"
            type="primary"
            icon={<ReloadOutlined />}
            loading={loading}
            onClick={() => void load()}
          >
            重新读取
          </Button>
        )}
      />
      <PageFamilyTabs active="sources" />

      {overviewCollapsed ? null : (
        <>
          <ReadoutBand
            ariaLabel="来源与规则读数"
            items={[
              { key: 'sources', value: totals.sources.toLocaleString(), label: '已登记来源' },
              { key: 'rules', value: totals.rules.toLocaleString(), label: '命中规则' },
              { key: 'fields', value: totals.fields.toLocaleString(), label: '匹配字段' },
              { key: 'priority', value: totals.priorityRange, label: '优先级跨度' },
            ]}
            scope={sessionExpired ? '会话已失效，读数为只读缓存' : '声明式接入 · 只读'}
          />

          {/* 2026-11-21 扫描态势区：定时轮扫从黑箱到可见（逐源徽标/覆盖读数/手动刷新
              本地快照回看）。单源降级态（无来源目录）不渲染——那里整页是接入指引，
              态势没有可依附的来源面。2026-12-07 随概览一并收起，避免多条副带常驻压屏。 */}
          {allOrdered.length ? (
            <ScanTimeline
              sources={allOrdered}
              canRefresh={canRefresh}
              active={active}
              onSourcesChanged={() => { void load(); }}
            />
          ) : null}
        </>
      )}

      {loading && !allOrdered.length ? (
        <PanelSkeleton rows={6} className="sources-skeleton" ariaLabel="正在加载来源目录" />
      ) : null}

      {loadFailed ? (
        sessionExpired ? (
          <PermissionStateResult sessionExpired />
        ) : (
          <LoadFailureAlert
            title="来源目录读取失败"
            description="接口未返回可解析的来源声明；这不影响检索与连接中心的使用"
            onRetry={() => { void load(); }}
          />
        )
      ) : null}

      {!loading && !loadFailed && allOrdered.length === 0 ? (
        <EmptyState
          description="当前部署未声明多源目录"
          hint={(
            <>
              单源部署不提供来源声明端点，界面按约定降级为接入指引。要启用多源，
              实现一个 <code>InfrastructureSourceProvider</code> 与一个
              <code> InfrastructureResourceScanner</code>，在 yml 里登记来源即可——无需改控制台。
            </>
          )}
        />
      ) : null}

      {allOrdered.length ? (
        <div
          className="sources-body"
          style={{ gridTemplateColumns: `minmax(0, 1fr) 6px ${contractWidth}px`, columnGap: 12 }}
        >
          <div className="sources-main">
          <section
            className="sources-directory"
            aria-label="来源目录"
          >
            {/* 2026-11-19 视觉审计 P2a：图例放在目录标题行上方——读者看到第一颗
                状态点之前先拿到对照表；「部分成功/尚未扫描」单看词面不知是哪回事，
                前缀「扫描」把语义钉回真实来源（scanStatus，见 SCAN_LEGEND 注释）。
                2026-12-02：目录补可见快速筛选（右侧），与图例同一行，不另占高度带。 */}
            <div className="sources-dir-toolbar">
              <p className="sources-legend">
                <span>扫描状态:</span>
                {SCAN_LEGEND.map(([status, key]) => (
                  <span key={key}>
                    <StatusDot tone={scanDotTone(status)} />
                    {scanLabel(status)}
                  </span>
                ))}
              </p>
              <div className="sources-dir-find">
                <SearchInput
                  width={220}
                  marginBottom={0}
                  value={sourceQuery}
                  onChange={setSourceQuery}
                  placeholder="筛选来源 / 字段 / 状态"
                  ariaLabel="筛选来源目录"
                />
                {normalizedSourceQuery ? (
                  <>
                    <span className="sources-dir-find-count" role="status">
                      {ordered.length} / {allOrdered.length} 命中
                    </span>
                    {/* 筛选态常驻恢复路径：此前只有清空输入框的 × 和「空态」里的清除钮，
                        有命中时没有显式出口（UX：恢复路径不能只在失败态出现）。 */}
                    <ResetFiltersButton variant="quiet" onClick={() => setSourceQuery('')} />
                  </>
                ) : null}
              </div>
            </div>
            {/* R185 刀3：表头容器卸下 aria-hidden——列宽柄可聚焦（键盘调宽），藏在
                aria-hidden 里的 focusable 是可达性禁区；纯文本格各自 aria-hidden 语义不变。 */}
            {/* 2026-12-01 收编：来源目录迁到统一表格引擎（表头手势/列宽记忆/右侧让位/键盘/
                表内 Ctrl+F 查找与连接、资源、抽屉子表同一套）。行整行可点选中、行内
                「查连接 / 查资源」次级入口保留（stopPropagation 不触发选中）。 */}
            <ConsoleTable<ResourceSourceDescriptor>
              tableId="sources|directory"
              density="compact"
              search="hotkey"
              rowKey="sourceId"
              storageKey="infra.sources.dirColWidths.v2"
              tableLayout="fixed"
              scroll={SOURCE_TABLE_SCROLL}
              findTextOf={(item) => [
                item.sourceLabel, item.sourceId, item.keywordFields.join(' '),
                KEYWORD_MODE_LABEL[item.keywordMode], scanLabel(item.scanStatus),
                String(item.itemCount), String(item.rules.length),
              ].join(' ')}
              activeRowKey={selected?.sourceId ?? null}
              rowClassName={(item) => `sources-row${selected?.sourceId === item.sourceId ? ' is-active' : ''}`}
              emptyText={(
                <EmptyState compact description="没有匹配的来源">
                  <ResetFiltersButton size="small" onClick={() => setSourceQuery('')} />
                </EmptyState>
              )}
              onRowActivate={(item) => selectSource(item.sourceId)}
              rowProps={(item) => ({
                'aria-selected': selected?.sourceId === item.sourceId,
              })}
              data={ordered}
              pagination={{ pageSize: 20, pageSizeOptions: [20, 50, 100], showSizeChanger: true, visibility: 'always' }}
              columns={[
                {
                  key: 'priority',
                  widthKey: 'sources|priority',
                  title: '优先级',
                  width: 74,
                  sortKind: 'number',
                  sortValue: (item) => item.priority,
                  render: (_: unknown, item: ResourceSourceDescriptor) => (
                    <span className={`sources-row-priority is-${priorityTone(item.priority)}`}>P{item.priority}</span>
                  ),
                },
                {
                  // 不用列级 ellipsis：它把内层块压到内容宽、再被自身省略二次截断；
                  // 省略交给 .sources-row-ident b（单行省略 + title 全文）。
                  key: 'source',
                  widthKey: 'sources|source',
                  title: '来源',
                  width: 260,
                  sortKind: 'text',
                  sortValue: (item) => item.sourceLabel,
                  render: (_: unknown, item: ResourceSourceDescriptor) => (
                    <span className="sources-row-ident">
                      <b title={`${item.sourceLabel} · ${scanLabel(item.scanStatus)}${item.lastSuccessAt ? ` · 最近成功 ${item.lastSuccessAt}` : ''}`}>
                        <StatusDot tone={scanDotTone(item.scanStatus)} />
                        {item.sourceLabel}
                      </b>
                      <em className="infra-code-chip" title={item.sourceId}>
                        <span className="sources-row-id">{item.sourceId}</span>
                        <span
                          role="button"
                          tabIndex={0}
                          className="sources-lookup"
                          title={`在连接中心检索「${item.sourceLabel}」`}
                          onClick={(event) => { event.stopPropagation(); lookupConnections(item.sourceLabel); }}
                          onKeyDown={(event) => {
                            if (event.key === 'Enter' || event.key === ' ') {
                              event.preventDefault();
                              event.stopPropagation();
                              lookupConnections(item.sourceLabel);
                            }
                          }}
                        >
                          查连接
                        </span>
                        <span
                          role="button"
                          tabIndex={0}
                          className="sources-lookup"
                          title={`在资源中心检索此来源的资源（按来源 ${item.sourceId} 过滤；要重扫该来源，落地后用工具栏「刷新来源」）`}
                          onClick={(event) => { event.stopPropagation(); lookupResources(item.sourceId); }}
                          onKeyDown={(event) => {
                            if (event.key === 'Enter' || event.key === ' ') {
                              event.preventDefault();
                              event.stopPropagation();
                              lookupResources(item.sourceId);
                            }
                          }}
                        >
                          查资源
                        </span>
                      </em>
                    </span>
                  ),
                },
                {
                  key: 'fields',
                  widthKey: 'sources|fields',
                  title: '匹配字段',
                  width: 180,
                  sortKind: 'text',
                  sortValue: (item) => item.keywordFields.join(' · '),
                  render: (_: unknown, item: ResourceSourceDescriptor) => (
                    <span className="sources-row-fields infra-code-chip" title={item.keywordFields.join(' · ')}>
                      {item.keywordFields.length ? item.keywordFields.join(' · ') : '未声明'}
                    </span>
                  ),
                },
                {
                  key: 'mode',
                  widthKey: 'sources|mode',
                  title: '关键字模式',
                  width: 108,
                  ellipsis: true,
                  sortKind: 'text',
                  sortValue: (item) => KEYWORD_MODE_LABEL[item.keywordMode],
                  render: (_: unknown, item: ResourceSourceDescriptor) => (
                    <span className="sources-row-mode">{KEYWORD_MODE_LABEL[item.keywordMode]}</span>
                  ),
                },
                {
                  key: 'items',
                  widthKey: 'sources|items',
                  title: '命中项',
                  width: 76,
                  align: 'right',
                  sortKind: 'number',
                  sortValue: (item) => item.itemCount,
                  render: (_: unknown, item: ResourceSourceDescriptor) => (
                    <span className="sources-row-count is-num">{item.itemCount.toLocaleString()}</span>
                  ),
                },
                {
                  key: 'rules',
                  widthKey: 'sources|rules',
                  title: '规则',
                  width: 64,
                  align: 'right',
                  sortKind: 'number',
                  sortValue: (item) => item.rules.length,
                  render: (_: unknown, item: ResourceSourceDescriptor) => (
                    <span className="sources-row-count is-num">{item.rules.length.toLocaleString()}</span>
                  ),
                },
                {
                  key: 'scan',
                  widthKey: 'sources|scan',
                  title: '扫描概况',
                  width: 172,
                  sortKind: 'time',
                  sortValue: (item) => (item.lastAttemptAt ? (Date.parse(item.lastAttemptAt) || 0) : 0),
                  render: (_: unknown, item: ResourceSourceDescriptor) => <SourceScanCell item={item} />,
                },
              ]}
            />
            <p className="sources-directory-note">
              跨源按优先级合并：数字小的先命中，重复资源只保留高优先级来源。
            </p>
          </section>
          {guide}
          </div>

          {/*
            2026-11-19：拖宽手柄做成 grid 独立一列（6px），不用 absolute——页面根是
            滚动容器，贴边绝对定位会被裁掉（ConfigCenter 同款教训，见其 L1049 注释）。
            视觉（光标 / hover 高亮 / 焦点环）在 sources.css；键盘调宽与鼠标同界钳制，
            方向语义也与拖拽一致：手柄在契约栏左缘，← = 更宽、→ = 更窄。
          */}
          {wideLayout ? (
            <SplitterHandle
              className="sources-rail-handle"
              label="拖拽或用左右方向键调整契约栏宽度，双击恢复默认"
              title="拖拽或 ←/→ 调整宽度（Shift 加速）；双击恢复 440px"
              value={contractWidth}
              min={CONTRACT_RAIL_MIN_WIDTH}
              max={CONTRACT_RAIL_MAX_WIDTH}
              onMouseDown={startContractResize}
              onDoubleClick={() => setContractWidth(CONTRACT_RAIL_DEFAULT_WIDTH)}
              onKeyDown={onContractHandleKeyDown}
            />
          ) : null}

          <aside className="sources-contract" aria-label="来源契约">
            {selected ? (
              <>
                <div className="sources-contract-head">
                  {/* 2026-11-20 截断修复：栏头 ellipsis（侧栏可拖窄到 260，长名必截），
                      补 title 全名——悬停即得完整来源名。 */}
                  <span className="sources-contract-title" title={selected.sourceLabel}>{selected.sourceLabel}</span>
                  <Space size={2}>
                    {/* 2026-11-22 波14 W-A4：高度展开出口（契约 yml 常数百行，300px 内滚
                        之外给整屏通读档）；展开上限走 CSS is-expanded（视口相对，不写死第二
                        个像素值）。
                        2026-11-22 波15 W-B1：disclosure 语义归 B 族——aria-expanded + 「展开
                        全部/收起」对齐 ResourceDistributionDrawers 矩阵展开钮（aria-pressed 是
                        开关语义，隔壁折行开关那种二态偏好才用它）。 */}
                    <Button
                      size="small"
                      type="text"
                      aria-expanded={contractExpanded}
                      title={contractExpanded
                        ? '收起代码块，回到 300px 内滚'
                        : '展开代码块至视口高度（长契约通读用）'}
                      onClick={toggleContractExpand}
                    >
                      {contractExpanded ? '收起' : '展开全部'}
                    </Button>
                    {/* 2026-11-19：折行开关（默认不折，状态记忆）。折行表现走内联 style
                        切换 pre / pre-wrap（CSS 基线已改为 pre）——样式配额 0。 */}
                    <Button
                      size="small"
                      type="text"
                      aria-pressed={contractWrapped}
                      title={contractWrapped
                        ? '长行正在折行显示；点击改回横向滚动（yml 层级靠缩进表达，不折更可读）'
                        : '长行横向滚动；点击改为折行显示（逐字读长行时用）'}
                      onClick={toggleContractWrap}
                    >
                      {contractWrapped ? '关闭折行' : '开启折行'}
                    </Button>
                    <CopyButton
                      label="复制契约骨架"
                      bare
                      text="复制契约"
                      onCopy={() => void copy(selected.contract, `${selected.sourceLabel}契约`)}
                    />
                  </Space>
                </div>
                <CodeBlock
                  lang="properties"
                  text={selected.contract}
                  wrap={contractWrapped}
                  className={`sources-contract-code${contractExpanded ? ' is-expanded' : ''}`}
                />

                {/* 匹配规则：生效值 + 可编辑草稿 + 可复制的 yml。
                    这里不是「展示一张表」——规则是这份配置里唯一需要人反复调的东西，
                    所以它是本页唯一可编辑的区块，其余（优先级、条件、契约）保持只读。 */}
                <section className="sources-rule-editor" aria-label="匹配规则">
                  <div className="sources-rule-editor-head">
                    <span className="sources-rule-editor-title">匹配规则</span>
                    {/* R30：草稿恢复徽标——刷新/续期后接续编辑的入口提示，✕ 即弃稿回生效值 */}
                    {ruleDraftStore.restored && draft !== null ? (
                      <DraftBadge restored={ruleDraftStore.restored} onClear={() => ruleDraftStore.setValue({ draft: null, sourceId: null })} />
                    ) : null}
                    <span
                      className={`sources-rule-origin${selected.ruleDeclared ? ' is-declared' : ''}`}
                      title={selected.ruleDeclared
                        ? '该来源在 yml source-match-rules 里声明了规则'
                        : '该来源未声明规则：下面展示的是内置默认值'}
                    >
                      {selected.ruleDeclared ? '已声明' : '内置默认'}
                    </span>
                    {selected.matchEnabled === false ? (
                      <span className="sources-rule-origin is-off">不参与检索</span>
                    ) : null}
                    {canConfig ? (
                      <Button
                        size="small"
                        type="text"
                        danger={selected.matchEnabled !== false}
                        loading={togglingMatch === selected.sourceId}
                        onClick={() => void toggleMatch(selected.sourceId, selected.matchEnabled === false)}
                        title={selected.matchEnabled === false
                          ? '恢复参与检索（运行期生效，重启回 yml）'
                          : '识别到该连接已下线？打标后立即不再参与检索（运行期生效，重启回 yml）'}
                      >
                        {selected.matchEnabled === false ? '恢复参与' : '打标下线'}
                      </Button>
                    ) : null}
                    <span className="sources-rule-editor-spacer" />
                    {editingCurrent ? (
                      <>
                        <Button
                          size="small"
                          type="text"
                          onClick={() => { ruleDraftStore.setValue({ draft: null, sourceId: null }); }}
                        >
                          重置
                        </Button>
                        <CopyButton
                          label="复制改后的规则 yml"
                          bare
                          text="复制改后的 yml"
                          disabled={!!draftError}
                          onCopy={() => void copy(
                            // R39：草稿复制体必须带「含未保存草稿」标注——与生效值只差几个字段，不标分不清哪版
                            stampRuleYaml(selected.sourceId, draftToYaml(selected.sourceId, draft as RuleDraft), true),
                            '规则 yml',
                          )}
                        />
                      </>
                    ) : (
                      <Button size="small" type="text" onClick={() => beginEdit(selected)}>
                        调整规则
                      </Button>
                    )}
                  </div>

                  {!editingCurrent ? (
                    <>
                      <KeyValueList
                        columns={1}
                        density="compact"
                        ariaLabel="生效的匹配规则"
                        items={[
                          {
                            key: 'fields',
                            label: '命中字段',
                            mono: true,
                            value: (
                              <span
                                title={selected.keywordFields.length ? selected.keywordFields.join(', ') : undefined}
                              >
                                {selected.keywordFields.length
                                  ? selected.keywordFields.join(', ')
                                  : '未声明'}
                              </span>
                            ),
                          },
                          {
                            key: 'mode',
                            label: '关键字模式',
                            value: KEYWORD_MODE_LABEL[(selected.keywordMode ?? 'contains') as KeywordMode],
                            hint: KEYWORD_MODE_HINT[(selected.keywordMode ?? 'contains') as KeywordMode],
                          },
                        ]}
                      />
                      <CopyButton
                        label="复制生效的规则 yml"
                        bare
                        text="复制生效的 yml"
                        disabled={!selected.matchRuleYaml}
                        onCopy={() => void copy(
                          stampRuleYaml(selected.sourceId, selected.matchRuleYaml ?? '', false),
                          '规则 yml',
                        )}
                      />
                    </>
                  ) : (
                    <div className="sources-rule-form">
                      <div className="sources-rule-form-row" role="group" aria-label="命中字段">
                        <span className="sources-rule-form-label">命中字段</span>
                        <div className="sources-rule-chips">
                          {KNOWN_FIELDS.map((field) => {
                            const searchable = (SEARCHABLE_FIELDS as readonly string[])
                              .includes(field);
                            const picked = (draft as RuleDraft).fields.includes(field);
                            return (
                              <button
                                key={field}
                                type="button"
                                className={`sources-rule-chip${picked ? ' is-on' : ''}${
                                  searchable ? '' : ' is-inert'
                                }`}
                                aria-pressed={picked}
                                title={searchable
                                  ? `在检索投影口径内：${field}`
                                  : `${field} 认识但不在检索投影口径内，选它会让启动失败`}
                                onClick={() => {
                                  const current = draft as RuleDraft;
                                  setDraft({
                                    ...current,
                                    fields: picked
                                      ? current.fields.filter((each) => each !== field)
                                      : [...current.fields, field],
                                  });
                                }}
                              >
                                {field}
                              </button>
                            );
                          })}
                        </div>
                      </div>
                      <div className="sources-rule-form-row" role="group" aria-label="关键字模式">
                        <span className="sources-rule-form-label">关键字模式</span>
                        <div className="sources-rule-chips">
                          {KEYWORD_MODES.map((mode) => (
                            <button
                              key={mode}
                              type="button"
                              className={`sources-rule-chip${
                                (draft as RuleDraft).mode === mode ? ' is-on' : ''
                              }`}
                              aria-pressed={(draft as RuleDraft).mode === mode}
                              title={KEYWORD_MODE_HINT[mode]}
                              onClick={() => setDraft({ ...(draft as RuleDraft), mode })}
                            >
                              {KEYWORD_MODE_LABEL[mode]}
                            </button>
                          ))}
                        </div>
                      </div>
                      <div className="sources-rule-form-row">
                        <span className="sources-rule-form-label">参与检索</span>
                        <button
                          type="button"
                          className={`sources-rule-chip${
                            (draft as RuleDraft).enabled ? ' is-on' : ''
                          }`}
                          aria-pressed={(draft as RuleDraft).enabled}
                          onClick={() => setDraft({
                            ...(draft as RuleDraft),
                            enabled: !(draft as RuleDraft).enabled,
                          })}
                        >
                          {(draft as RuleDraft).enabled ? '是' : '否，仅保留目录可见'}
                        </button>
                      </div>
                      {draftError ? (
                        <p className="sources-rule-error" role="alert">{draftError}</p>
                      ) : null}
                      <p className="sources-rule-hint">
                        规则保存到 yml 的
                        <code>{selected.matchRuleKey}</code>
                        ；控制台不写入配置——复制下面的片段到宿主
                        <code>application.yml</code>，重启后生效。
                      </p>
                      <CodeBlock
                        lang="properties"
                        /* 草稿 yml 与上方契约同一套 token 化着色；错误态给纯文案
                           （那是提示语不是配置），容器仍共用。 */
                        plain={!!draftError}
                        text={draftError ? '（先修正上面的问题，再复制）' : draftToYaml(selected.sourceId, draft as RuleDraft)}
                        wrap={contractWrapped}
                        className={`sources-contract-code${contractExpanded ? ' is-expanded' : ''}`}
                      />
                    </div>
                  )}
                </section>
                {selected.rules.length ? (
                  selected.rules.length >= RULE_COLLAPSE_THRESHOLD ? (
                    /* 2026-11-20：规则 ≥5 条默认收起为「N 条规则」摘要行（details/summary，
                       与接入指引折叠同范式，无 JS 状态）；展开态不持久化——刷新回到收起默认。
                       2026-11-21 B1 例外：深链命中的来源初始展开（open 是恒定布尔——用户
                       手动收起后 React 属性 diff 无变化不回写 DOM，不会被弹回，安全）。 */
                    <FoldSection
                      className="sources-rule-fold"
                      summaryClassName="sources-rule-fold-summary"
                      open={deepLinkSourceId === selected.sourceId}
                      summary={(
                        <>
                          {selected.rules.length} 条规则
                          <em>（默认收起，展开查看全部）</em>
                        </>
                      )}
                    >
                      <SourcesRuleList
                        rules={selected.rules}
                        sourceId={selected.sourceId}
                        onLookup={lookupConnections}
                        onLookupResources={lookupResources}
                      />
                    </FoldSection>
                  ) : (
                    <SourcesRuleList
                      rules={selected.rules}
                      sourceId={selected.sourceId}
                      onLookup={lookupConnections}
                      onLookupResources={lookupResources}
                    />
                  )
                ) : (
                  <p className="sources-contract-note">该来源未声明额外命中条件：按匹配字段直接命中。</p>
                )}
                <p className="sources-contract-note">
                  契约是去掉数据的声明原文：接入方复制后填入自己的字段映射即可起步。
                </p>
              </>
            ) : null}
            {/* 「约定优先」的五条硬约定：横向列头表格呈现（列头在上、说明在下，彻底告别左侧 K-V 列表）。 */}
            <div className="sources-conventions" aria-label="接入约定">
              <span className="sources-conventions-head">约定</span>
              <KeyValueList
                columns={2}
                density="compact"
                bordered
                ariaLabel="接入约定"
                items={[
                  { key: 'priority', label: '优先级合并', value: '数字小的先命中；重复资源只保留高优先级来源。' },
                  { key: 'degrade', label: '单源降级', value: '后端没有 sources 端点时，本页只显示接入指引，不报错。' },
                  {
                    key: 'rules',
                    label: '规则可配',
                    value: (
                      <span>
                        yml <code>source-match-rules</code> 声明命中字段与模式；字段必须在检索口径内，配错启动即失败。
                      </span>
                    ),
                  },
                  { key: 'readonly', label: '只读面', value: '控制台不写入来源配置；yml 与 SPI Bean 是唯一事实源。' },
                  { key: 'allowlist', label: '白名单先行', value: '未登记的区域/实例/命名空间按 fail-closed 不参与检索。' },
                ]}
              />
            </div>
          </aside>
        </div>
      ) : guide}
    <QuickCommandPalette actions={quickActions} />
    </div>
  );
}
