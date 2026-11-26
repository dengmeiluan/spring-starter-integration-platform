import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { Button, Result, Skeleton, Space, Tooltip, Typography } from 'antd';
import { CopyOutlined, ReloadOutlined } from '@ant-design/icons';
import { useNavigate } from 'react-router';
import {
  KEYWORD_MODES,
  KEYWORD_MODE_HINT,
  KNOWN_KEYWORD_FIELDS,
  SEARCHABLE_KEYWORD_FIELDS,
  getLocatorSources,
} from '../api/infrastructure';
import type { KeywordMode, ResourceSourceDescriptor } from '../api/infrastructure';
import { ApiError } from '../api/request';
import { useAuthStore } from '../store/auth';
import PageQuickPalette, { type QuickAction } from '../components/PageQuickPalette';
import { useScopedDraft } from '../hooks/useScopedDraft';
import { useChromeCollapse } from '../hooks/useChromeCollapse';
import DraftBadge from '../components/DraftBadge';
import { copyWithManualFallback } from '../utils/manualCopy';
// 2026-11-22 波14 W-F11 任务1：来源行消费扫描三字段。相对时间走全站 RelativeTime
// （相对主文案 + title 绝对）；耗时 formatDuration（ms→人话，与扫描态势区同源）；
// 失败退避重试文案复用 resourceLocatorView.scanNextAttemptText——退避时刻的人话
// 只有这一份实现（近端「退避中，预计 N 分钟后」/远端「下次预计 HH:mm」），本页
// 再拼一份就是两套词（SourcesPage import config-center 分词器同款跨域先例）。
import { RelativeTime } from '../utils/RelativeTime';
import { formatDuration } from '../utils/datetime';
import { scanNextAttemptText } from '../features/resource-locator/resourceLocatorView';
// 2026-11-20 契约/草稿 yml 着色：复用 config-center 的行分类纯函数 classifyConfigLine
// （其模块头注释已预留共享；跨 feature import 是刻意决策——为一个纯函数下沉共享层
// 是过度抽象，两页共用同一分词器即无第二真相源，由 sourcesPageContract 守卫钉住）。
import { classifyConfigLine } from '../features/config-center/configLineTokenize';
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
// 全局挂载的 NoticeHost 承载）——顶部 message 与左下角 notice 两条反馈链路并存就是
// 漂移源；文案逐字不变，tone 按语义（R23a 同口径）。
import { notify } from '../components/NoticeHost';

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
  const header = [`# source: ${sourceId} · 复制于 ${new Date().toISOString()}`];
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
function scanDotClass(status?: string | null) {
  const tone = scanTone(status);
  const modifier = tone === 'error' ? 'err' : tone === 'unknown' ? '' : tone;
  return `infra-dot${modifier ? ` infra-dot-${modifier}` : ''}`;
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

/**
 * 契约/草稿 yml 的逐行 token 化渲染（2026-11-20）：此前整块单色（--qh-text），
 * 键值无区分——契约栏是全页唯一的「约定原文」，键值不分色时读者要自己数冒号。
 * 行分类复用 config-center 的 classifyConfigLine（纯函数、8 条单测）：注释弱化、
 * 键中性、分隔符最弱、值主色——色值与 config-center.css 的 cc-key/cc-eq/cc-val
 * 同族 token（跨页同语言），类名是本页私有的 sources-code-*（见 sources.css）。
 * 行 span 是 display:block（换行职责），折行开关（infra.sources.wrapLines.v1）
 * 作用在 pre 的 white-space 上逐行继承——着色不改变折行/横滚行为。
 */
function ContractCodeLines({ code }: { code: string }) {
  return (
    <>
      {code.split('\n').map((line, index) => {
        const token = classifyConfigLine(line);
        if (token.kind === 'comment') {
          return <span key={index} className="sources-code-line is-comment">{line}</span>;
        }
        if (token.kind === 'kv') {
          return (
            <span key={index} className="sources-code-line">
              <span className="sources-code-key">{token.key}</span>
              <span className="sources-code-eq">{token.separator}</span>
              <span className="sources-code-val">{token.value}</span>
            </span>
          );
        }
        return <span key={index} className="sources-code-line">{line}</span>;
      })}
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
function SourcesRuleList({ rules, sourceId, onLookup, onLookupResources }: {
  rules: ResourceSourceDescriptor['rules'];
  /** 规则所属来源的 id（「查资源」按它过滤，与来源行同参）。 */
  sourceId: string;
  onLookup: (keyword: string) => void;
  onLookupResources: (sourceId: string) => void;
}) {
  return (
    <ul className="sources-rule-list">
      {rules.map((rule) => {
        const valueText = ruleValueText(rule);
        const lookupKeyword = ruleLookupKeyword(rule);
        return (
          <li key={`${rule.field}-${rule.op}`} className="sources-rule">
            <span className="sources-rule-field">{rule.field}</span>
            <span className="sources-rule-op">{rule.op}</span>
            <span className="sources-rule-value" title={valueText}>{valueText}</span>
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
          </li>
        );
      })}
    </ul>
  );
}

export default function SourcesPage() {
  const navigate = useNavigate();
  const canView = useAuthStore((state) => state.hasPermission(VIEW_PERMISSION));
  // 2026-11-25：扫描态势「刷新陈旧」是测试域重扫动作，只对持 refresh 权限的会话露出。
  const canRefresh = useAuthStore((state) => state.hasPermission('infra:resource-locator:refresh'));
  const sessionExpired = useAuthStore((state) => state.sessionExpired);
  // 权限三态（同平台链接页）：未加载不报「无权限」，加载失败报「状态不可用」
  const permissionsLoaded = useAuthStore((state) => state.permissionsLoaded);
  const permissionsFailed = useAuthStore((state) => state.permissionsFailed);
  // 没有 token = 根本没建立会话（直接开页面/门户未注入）：不能转骨架，也不能说无权限
  const token = useAuthStore((state) => state.token);
  const [loading, setLoading] = useState(true);
  const [loadFailed, setLoadFailed] = useState(false);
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

  // ── 2026-11-19：契约侧栏三件套——拖宽 / 折行开关 / 目录分批 ──────────────────
  // 契约栏此前死宽 380px，但「正确宽度」因接入方而异：等宽 yml 想少横滚就拖宽、
  // 想给来源目录让路就拖窄。参照 ConfigCenterPage 的 startRailResize 范式把决定权
  // 交还拖拽：钳制 260~560、双击复位 380、宽度记忆 localStorage（布局样式走内联
  // style——本轮样式行数配额为 0，见预算红色警报）。
  const CONTRACT_RAIL_DEFAULT_WIDTH = 380;
  const CONTRACT_RAIL_MIN_WIDTH = 260;
  const CONTRACT_RAIL_MAX_WIDTH = 560;
  const [contractWidth, setContractWidth] = useState<number>(() => {
    try {
      const raw = Number(window.localStorage.getItem('infra.sources.contractWidth.v1'));
      return Number.isFinite(raw) && raw >= CONTRACT_RAIL_MIN_WIDTH && raw <= CONTRACT_RAIL_MAX_WIDTH
        ? Math.round(raw)
        : CONTRACT_RAIL_DEFAULT_WIDTH;
    } catch {
      return CONTRACT_RAIL_DEFAULT_WIDTH;
    }
  });
  useEffect(() => {
    try {
      window.localStorage.setItem('infra.sources.contractWidth.v1', String(contractWidth));
    } catch { /* 隐私模式：只失去记忆，不影响本次会话 */ }
  }, [contractWidth]);
  // 手柄在契约栏**左缘**：鼠标向左拖 = 变宽（与 ConfigCenter 左栏的向右拖变宽方向相反）。
  const startContractResize = useCallback((event: React.MouseEvent<HTMLElement>) => {
    event.preventDefault();
    const startX = event.clientX;
    const startWidth = contractWidth;
    const onMove = (move: MouseEvent) => {
      const next = Math.min(
        CONTRACT_RAIL_MAX_WIDTH,
        Math.max(CONTRACT_RAIL_MIN_WIDTH, Math.round(startWidth + (startX - move.clientX))),
      );
      setContractWidth(next);
    };
    const onUp = () => {
      document.removeEventListener('mousemove', onMove);
      document.removeEventListener('mouseup', onUp);
    };
    document.addEventListener('mousemove', onMove);
    document.addEventListener('mouseup', onUp);
  }, [contractWidth]);
  // ≤1180 时两列收成单列（sources.css @media），手柄没有可调的第二列——不渲染，
  // 也免去它在 flex 列里留出一截幽灵间隔。
  const [wideLayout, setWideLayout] = useState(
    () => window.matchMedia('(min-width: 1181px)').matches,
  );
  useEffect(() => {
    const mql = window.matchMedia('(min-width: 1181px)');
    const onChange = (event: MediaQueryListEvent) => setWideLayout(event.matches);
    mql.addEventListener('change', onChange);
    return () => mql.removeEventListener('change', onChange);
  }, []);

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
  const DIR_COL_DEFAULT_WIDTHS = [140, 132];
  const DIR_COL_MIN_WIDTH = 96;
  const DIR_COL_MAX_WIDTH = 420;
  const [dirColWidths, setDirColWidths] = useState<number[]>(() => {
    try {
      const raw: unknown = JSON.parse(window.localStorage.getItem('infra.sources.dirColWidths.v1') ?? 'null');
      if (Array.isArray(raw) && raw.length === DIR_COL_DEFAULT_WIDTHS.length && raw.every((item) => Number.isFinite(item))) {
        return (raw as number[]).map((px) => Math.min(DIR_COL_MAX_WIDTH, Math.max(DIR_COL_MIN_WIDTH, Math.round(px))));
      }
    } catch { /* 脏载荷 / 隐私模式：回默认整组 */ }
    return [...DIR_COL_DEFAULT_WIDTHS];
  });
  useEffect(() => {
    try {
      window.localStorage.setItem('infra.sources.dirColWidths.v1', JSON.stringify(dirColWidths));
    } catch { /* 隐私模式：只失去记忆，不影响本次会话 */ }
  }, [dirColWidths]);
  const setDirColWidth = useCallback((index: number, width: number) => {
    // 函数式更新：拖拽 mousemove 闭包起始宽度，不能让 setState 依赖旧 state（MCP 审计列同裁决）。
    setDirColWidths((current) => current.map((value, i) => (
      i === index ? Math.min(DIR_COL_MAX_WIDTH, Math.max(DIR_COL_MIN_WIDTH, Math.round(width))) : value
    )));
  }, []);
  const startDirColResize = useCallback((event: React.MouseEvent<HTMLElement>, index: number) => {
    event.preventDefault();
    const startX = event.clientX;
    const startWidth = dirColWidths[index];
    const onMove = (move: MouseEvent) => setDirColWidth(index, startWidth + (move.clientX - startX));
    const onUp = () => {
      document.removeEventListener('mousemove', onMove);
      document.removeEventListener('mouseup', onUp);
    };
    document.addEventListener('mousemove', onMove);
    document.addEventListener('mouseup', onUp);
  }, [dirColWidths, setDirColWidth]);
  /** 表头右缘调宽柄（几何复用 .sources-dir-col-handle，与 MCP 密钥表 keyColHandle 同构的局部包装）。 */
  const dirColHandle = (index: number, label: string) => (
    <span
      className="sources-dir-col-handle"
      role="separator"
      aria-orientation="vertical"
      aria-label={`拖拽调整${label}列宽，双击恢复默认`}
      title={`拖拽或 ←/→ 调整宽度（Shift 加速）；双击恢复 ${DIR_COL_DEFAULT_WIDTHS[index]}px`}
      tabIndex={0}
      aria-valuemin={DIR_COL_MIN_WIDTH}
      aria-valuemax={DIR_COL_MAX_WIDTH}
      aria-valuenow={dirColWidths[index]}
      onMouseDown={(event) => startDirColResize(event, index)}
      onDoubleClick={() => setDirColWidth(index, DIR_COL_DEFAULT_WIDTHS[index])}
      onKeyDown={(event) => {
        const step = event.shiftKey ? 24 : 8;
        if (event.key === 'ArrowLeft' || event.key === 'ArrowRight') {
          event.preventDefault();
          setDirColWidth(index, dirColWidths[index] + (event.key === 'ArrowLeft' ? -step : step));
        } else if (event.key === 'Home') {
          event.preventDefault();
          setDirColWidth(index, DIR_COL_DEFAULT_WIDTHS[index]);
        }
      }}
    />
  );

  // 折行开关：默认**不折**——yml 的层级靠缩进表达，折行会把层级读散（sources.css 里
  // 同一条结论的注释早于本开关存在）；需要逐字读长行时再打开，状态记忆。
  const [contractWrapped, setContractWrapped] = useState<boolean>(() => {
    try {
      return window.localStorage.getItem('infra.sources.wrapLines.v1') === '1';
    } catch {
      return false;
    }
  });
  const toggleContractWrap = useCallback(() => {
    setContractWrapped((current) => {
      const next = !current;
      try {
        window.localStorage.setItem('infra.sources.wrapLines.v1', next ? '1' : '0');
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
      return window.localStorage.getItem('infra.sources.contractExpanded.v1') === '1';
    } catch {
      return false;
    }
  });
  const toggleContractExpand = useCallback(() => {
    setContractExpanded((current) => {
      const next = !current;
      try {
        window.localStorage.setItem('infra.sources.contractExpanded.v1', next ? '1' : '0');
      } catch { /* 隐私模式：只失去记忆 */ }
      return next;
    });
  }, []);

  // 来源目录分批：来源通常不多，但目录此前是全量平铺——真有 30+ 来源时一次渲染、
  // 一次滚到底。默认 12 条，「显示更多」按批展开（与平台链接页同一批次口径）。
  const DIRECTORY_BATCH_SIZE = 12;
  const [directoryLimit, setDirectoryLimit] = useState(DIRECTORY_BATCH_SIZE);

  // 规则折叠阈值（2026-11-20）：每条规则是一行三元组，≥5 条会把契约栏首屏占满——
  // 默认收起为「N 条规则」摘要行，可展开（details/summary，与接入指引折叠同范式）。
  // 展开态刻意不持久化：这是浏览便利，不是用户偏好（克制）。
  const RULE_COLLAPSE_THRESHOLD = 5;

  const load = useCallback(async () => {
    setLoading(true);
    setLoadFailed(false);
    try {
      const list = await getLocatorSources();
      setSources(list);
      setSelectedId((current) => (
        current && list.some((item) => item.sourceId === current)
          ? current
          : (list[0]?.sourceId ?? null)
      ));
    } catch (error) {
      // 404/405 = 该后端没有多源端点（单源部署），属于约定的降级路径，不算加载失败
      const apiError = error instanceof ApiError ? error : null;
      const status = apiError?.httpStatus;
      const missingEndpoint = status === 404 || status === 405;
      setSources([]);
      setLoadFailed(!missingEndpoint);
      setSelectedId(null);
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void load();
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

  const ordered = useMemo(
    () => [...sources].sort((a, b) => a.priority - b.priority || a.sourceId.localeCompare(b.sourceId)),
    [sources],
  );
  const selected = useMemo(
    () => ordered.find((item) => item.sourceId === selectedId) ?? ordered[0] ?? null,
    [ordered, selectedId],
  );

  const totals = useMemo(() => {
    const ruleCount = ordered.reduce((sum, item) => sum + item.rules.length, 0);
    const fieldCount = new Set(ordered.flatMap((item) => item.keywordFields)).size;
    const priorities = ordered.map((item) => item.priority);
    return {
      sources: ordered.length,
      rules: ruleCount,
      fields: fieldCount,
      priorityRange: priorities.length
        ? (Math.min(...priorities) === Math.max(...priorities)
          ? `P${Math.min(...priorities)}`
          : `P${Math.min(...priorities)}–P${Math.max(...priorities)}`)
        : '—',
    };
  }, [ordered]);

  /*
   * R52 尾款（2026-11-19）：包 useCallback——quickActions 的 useMemo 引用本函数,
   * 裸 async 每渲染新引用使 memo 形同虚设(与平台链接页 openCreate 同款修法)。
   * 依赖为空:copyWithManualFallback/notify 均为模块级稳定引用。
   */
  const copy = useCallback(async (value: string, label: string) => {
    const outcome = await copyWithManualFallback(value, label);
    if (outcome !== 'manual') {
      notify(`${label} 已复制`, { tone: 'success' });
    }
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
      {ordered.length ? (
        <details className="sources-guide-fold" open={false}>
          <summary className="sources-guide-title">
            新增一个来源，四步
            <em>（接入新来源时才需要展开）</em>
          </summary>
          <div className="sources-guide-body">
            <GuideBody />
          </div>
        </details>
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
        <Result
          status="warning"
          title="未建立控制台会话"
          subTitle="请从门户「基础设施控制台」入口进入；直接打开本页不带会话凭据。"
          extra={<Button icon={<ReloadOutlined />} onClick={() => window.location.reload()}>重新加载</Button>}
        />
      </div>
    );
  }

  if (!permissionsLoaded && !sessionExpired) {
    return (
      <div className="sources-page page-panel">
        <div className="infra-state-loading" aria-busy="true">
          <Skeleton active title={false} paragraph={{ rows: 6 }} />
        </div>
      </div>
    );
  }

  if (!canView) {
    return (
      <div className="sources-page page-panel">
        {permissionsFailed || sessionExpired ? (
          <Result
            status="warning"
            title="会话或权限状态不可用"
            subTitle={sessionExpired
              ? '门户会话已失效，请回到门户重新进入本控制台'
              : '权限集未成功加载（网络或服务异常）。这不代表缺少授权——刷新重试即可。'}
                        extra={sessionExpired ? (
              // 会话过期时重载没用：按钮只承诺「再检测一次」，并说明怎么真正恢复
              <Button
                icon={<ReloadOutlined />}
                onClick={() => window.location.reload()}
                title="重新检测不会恢复过期会话；若仍不可用，请回门户重新登录后再进入本控制台"
              >
                重新检测
              </Button>
            ) : (
              // 网络/服务异常时重载是真办法
              <Button icon={<ReloadOutlined />} onClick={() => window.location.reload()}>
                重新加载
              </Button>
            )}
          />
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
   * 并存；paletteScore 已吃 hint 语料，敲 'zh' 即命中折行动作。
   * R38（2026-11-19）：补「复制选中来源的契约」——复用契约栏「复制契约」按钮的
   * 同一 copy 处理器与同款参数；「收起/展开接入指引」核实为原生 <details> 折叠
   * （无受控处理器），按「只复用既有处理器」约定不造开关。复制动作挂在
   * selected 门内：单源降级态没有选中来源，注册了也是一条点了没反馈的死动作。
   * hint 沿 R28 口径：复制 fù zhì → fz。
   */

  return (
    <div className="sources-page page-panel">
      <header className="page-masthead">
        <div className="page-masthead-main">
          <div className="page-masthead-title-row">
            <Typography.Title level={1} className="page-masthead-title">接入与规则</Typography.Title>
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
            {/* 2026-11-23 密度收口：与资源中心同款，概览开合收进身份条，不再独占一行。 */}
            <Button
              type="text"
              size="small"
              className="infra-chrome-toggle"
              onClick={toggleOverview}
              aria-expanded={!overviewCollapsed}
              title={overviewCollapsed ? '展开概览（来源与规则读数带）' : '收起概览，给来源目录让出高度'}
            >
              {overviewCollapsed ? '展开概览' : '收起概览'}
            </Button>
          </div>
          <Typography.Text type="secondary" className="page-masthead-subtitle">
            来源声明匹配字段与命中条件，新增只写 Provider 与 Scanner
          </Typography.Text>
        </div>
        <div className="page-masthead-aside">
          {/* W20 主操作 primary 补位（斥候G 双证审计 TOP5-2）：本页唯一的页级
              动作位，对齐 links「+新增链接」/mcp「签发密钥」的每页一实心钮纪律。 */}
          <Button
            size="small"
            type="primary"
            icon={<ReloadOutlined />}
            loading={loading}
            onClick={() => void load()}
          >
            重新读取
          </Button>
        </div>
      </header>

      {overviewCollapsed ? null : (
      <section className="infra-readout-band" aria-label="来源与规则读数">
        <div className="infra-readout-cell">
          <span className="infra-readout-value">{totals.sources.toLocaleString()}</span>
          <span className="infra-readout-label">已登记来源</span>
        </div>
        <div className="infra-readout-cell">
          <span className="infra-readout-value">{totals.rules.toLocaleString()}</span>
          <span className="infra-readout-label">命中规则</span>
        </div>
        <div className="infra-readout-cell">
          <span className="infra-readout-value">{totals.fields.toLocaleString()}</span>
          <span className="infra-readout-label">匹配字段</span>
        </div>
        <div className="infra-readout-cell">
          <span className="infra-readout-value">{totals.priorityRange}</span>
          <span className="infra-readout-label">优先级跨度</span>
        </div>
        <span className="infra-readout-note">
          {sessionExpired ? '会话已失效，读数为只读缓存' : '声明式接入 · 只读'}
        </span>
      </section>
      )}

      {/* 2026-11-21 扫描态势区：定时轮扫从黑箱到可见（逐源徽标/覆盖读数/手动刷新
          本地快照回看）。单源降级态（无来源目录）不渲染——那里整页是接入指引，
          态势没有可依附的来源面。 */}
      {ordered.length ? (
        <ScanTimeline
          sources={ordered}
          canRefresh={canRefresh}
          onSourcesChanged={() => { void load(); }}
        />
      ) : null}

      {loading && !ordered.length ? (
        <div className="sources-skeleton">
          <Skeleton active title={false} paragraph={{ rows: 6 }} />
        </div>
      ) : null}

      {loadFailed ? (
        <Result
          status="warning"
          title="来源目录读取失败"
          subTitle="接口未返回可解析的来源声明；这不影响检索与连接中心的使用"
          extra={<Button icon={<ReloadOutlined />} onClick={() => void load()}>重试</Button>}
        />
      ) : null}

      {!loading && !loadFailed && ordered.length === 0 ? (
        <section className="sources-empty" aria-label="单源模式说明">
          <Typography.Text strong>当前部署未声明多源目录</Typography.Text>
          <Typography.Paragraph type="secondary">
            单源部署不提供来源声明端点，界面按约定降级为接入指引。要启用多源，
            实现一个 <code>InfrastructureSourceProvider</code> 与一个
            <code> InfrastructureResourceScanner</code>，在 yml 里登记来源即可——无需改控制台。
          </Typography.Paragraph>
        </section>
      ) : null}

      {ordered.length ? (
        <div
          className="sources-body"
          style={{ gridTemplateColumns: `minmax(0, 1fr) 6px ${contractWidth}px`, columnGap: 12 }}
        >
          <div className="sources-main">
          <section
            className="sources-directory"
            aria-label="来源目录"
            style={{ '--sources-dir-col-2': `${dirColWidths[0]}px`, '--sources-dir-col-3': `${dirColWidths[1]}px` } as React.CSSProperties}
          >
            {/* 2026-11-19 视觉审计 P2a：图例放在目录标题行上方——读者看到第一颗
                状态点之前先拿到对照表；「部分成功/尚未扫描」单看词面不知是哪回事，
                前缀「扫描」把语义钉回真实来源（scanStatus，见 SCAN_LEGEND 注释）。 */}
            <p className="sources-legend">
              <span>扫描状态:</span>
              {SCAN_LEGEND.map(([status, key]) => (
                <span key={key}>
                  <i className={scanDotClass(status)} aria-hidden="true" />
                  {scanLabel(status)}
                </span>
              ))}
            </p>
            {/* R185 刀3：表头容器卸下 aria-hidden——列宽柄可聚焦（键盘调宽），藏在
                aria-hidden 里的 focusable 是可达性禁区；纯文本格各自 aria-hidden 语义不变。 */}
            <div className="sources-directory-head">
              <span aria-hidden="true">优先级</span>
              {/* 终审 P1：柄移出 aria-hidden 格子——可聚焦元素做 hidden 容器的子节点
                  是可达性禁区（焦点能落、播报恒静默）；纯文本标签与柄分家成兄弟节点。 */}
              <span className="sources-head-cell"><span aria-hidden="true">来源</span>{dirColHandle(0, '来源')}</span>
              <span className="sources-head-cell"><span aria-hidden="true">匹配字段</span>{dirColHandle(1, '匹配字段')}</span>
              <span aria-hidden="true">关键字模式</span>
              <span className="is-num" aria-hidden="true">命中项</span>
              <span className="is-num" aria-hidden="true">规则</span>
              {/* 波14 W-F11 任务1：扫描概况（最近尝试/耗时/失败重试），行内容缺席即空格不占位 */}
              <span aria-hidden="true">扫描概况</span>
            </div>
            {ordered.slice(0, directoryLimit).map((item) => {
              const active = selected?.sourceId === item.sourceId;
              return (
                <button
                  key={item.sourceId}
                  type="button"
                  className={`sources-row${active ? ' is-active' : ''}`}
                  aria-pressed={active}
                  onClick={() => selectSource(item.sourceId)}
                >
                  <span className={`sources-row-priority is-${priorityTone(item.priority)}`}>P{item.priority}</span>
                  <span className="sources-row-ident">
                    {/* 2026-11-20 截断修复：b 行内被 ellipsis 的是**来源名**，title
                        此前却只写扫描状态——悬停看到的是另一字段的内容（错位）。
                        title 先给全名，再拼扫描状态与最近成功时间。 */}
                    <b title={`${item.sourceLabel} · ${scanLabel(item.scanStatus)}${item.lastSuccessAt ? ` · 最近成功 ${item.lastSuccessAt}` : ''}`}>
                      <i className={scanDotClass(item.scanStatus)} aria-hidden="true" />
                      {item.sourceLabel}
                    </b>
                    {/* 2026-11-18：sourceId 是 24 位 hex，行内被 ellipsis 截掉约 155px，
                        用户无法看到/核对完整 ID（相邻的 keywordFields 早有 title，这里漏了）。
                        悬停即得全文，与同页其余截断字段一致。
                        2026-11-20 板块打通：同一行补「查连接」次级入口——来源标识
                        （sourceLabel，人读标识；sourceId 是 hex 命不中连接名）→ 连接检索。
                        行本体是 <button>，HTML 不允许按钮嵌按钮：role=button 的 span +
                        阻断冒泡/键盘激活（Enter/Space）是行内次级动作的通行做法。
                        2026-11-21 补「查资源」：sourceId 恰是资源中心 source 筛选的
                        值域（hex 命不中连接名，但正是来源过滤要的 id）——两个次级入口
                        并排，em 的 flex gap 4px 自带间距，零新样式。 */}
                    {/* W20 code-chip 套用：hex 标识与匹配字段列挂 .infra-code-chip
                        （等宽坐标 chip 原语）；来源名 b 行是行卡标题，按克制原则不套。 */}
                    <em className="infra-code-chip" title={item.sourceId}>
                      <span className="sources-row-id">{item.sourceId}</span>
                      <span
                        role="button"
                        tabIndex={0}
                        className="sources-lookup"
                        title={`在连接中心检索「${item.sourceLabel}」`}
                        onClick={(event) => {
                          event.stopPropagation();
                          lookupConnections(item.sourceLabel);
                        }}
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
                        onClick={(event) => {
                          event.stopPropagation();
                          lookupResources(item.sourceId);
                        }}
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
                  <span className="sources-row-fields infra-code-chip" title={item.keywordFields.join(' · ')}>
                    {item.keywordFields.length
                      ? item.keywordFields.join(' · ')
                      : '未声明'}
                  </span>
                  <span className="sources-row-mode">{KEYWORD_MODE_LABEL[item.keywordMode]}</span>
                  <span className="sources-row-count is-num">{item.itemCount.toLocaleString()}</span>
                  <span className="sources-row-count is-num">{item.rules.length.toLocaleString()}</span>
                  <SourceScanCell item={item} />
                </button>
              );
            })}
            {/* 2026-11-19：目录分批出口——只报「还有几个」；间距走内联（样式配额 0），
                与行内边距同基线。
                2026-11-20 注记：本页旧裁决「不做（跨模块）跳转」已被用户新令
                「板块信息打通」推翻——跳转能力统一落在 crossModuleNav.
                goConnectionsFromSources（规则项与来源行两个次级入口）；
                「显示更多」本身仍只展开批次，不承担导航。 */}
            {ordered.length > directoryLimit ? (
              <Button
                size="small"
                type="text"
                style={{ margin: '6px 0 0 10px' }}
                onClick={() => setDirectoryLimit((limit) => limit + DIRECTORY_BATCH_SIZE)}
              >
                显示更多（还有 {(ordered.length - directoryLimit).toLocaleString()} 个）
              </Button>
            ) : null}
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
            <div
              className="sources-rail-handle"
              role="separator"
              aria-orientation="vertical"
              aria-label="拖拽或用左右方向键调整契约栏宽度，双击恢复默认"
              title="拖拽或 ←/→ 调整宽度（Shift 加速）；双击恢复 380px"
              tabIndex={0}
              aria-valuemin={CONTRACT_RAIL_MIN_WIDTH}
              aria-valuemax={CONTRACT_RAIL_MAX_WIDTH}
              aria-valuenow={contractWidth}
              onMouseDown={startContractResize}
              onDoubleClick={() => setContractWidth(CONTRACT_RAIL_DEFAULT_WIDTH)}
              onKeyDown={(event) => {
                const step = event.shiftKey ? 24 : 8;
                if (event.key === 'ArrowLeft' || event.key === 'ArrowRight') {
                  event.preventDefault();
                  const delta = event.key === 'ArrowLeft' ? step : -step;
                  setContractWidth(Math.min(
                    CONTRACT_RAIL_MAX_WIDTH,
                    Math.max(CONTRACT_RAIL_MIN_WIDTH, contractWidth + delta),
                  ));
                } else if (event.key === 'Home') {
                  event.preventDefault();
                  setContractWidth(CONTRACT_RAIL_DEFAULT_WIDTH);
                }
              }}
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
                    <Button
                      size="small"
                      type="text"
                      icon={<CopyOutlined />}
                      aria-label="复制契约骨架"
                      onClick={() => void copy(selected.contract, `${selected.sourceLabel}契约`)}
                    >
                      复制契约
                    </Button>
                  </Space>
                </div>
                <pre
                  className={`sources-contract-code${contractExpanded ? ' is-expanded' : ''}`}
                  style={{ whiteSpace: contractWrapped ? 'pre-wrap' : 'pre', wordBreak: contractWrapped ? 'break-word' : 'normal' }}
                >
                  <ContractCodeLines code={selected.contract} />
                </pre>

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
                        <Button
                          size="small"
                          type="text"
                          icon={<CopyOutlined />}
                          disabled={!!draftError}
                          onClick={() => void copy(
                            // R39：草稿复制体必须带「含未保存草稿」标注——与生效值只差几个字段，不标分不清哪版
                            stampRuleYaml(selected.sourceId, draftToYaml(selected.sourceId, draft as RuleDraft), true),
                            '规则 yml',
                          )}
                        >
                          复制改后的 yml
                        </Button>
                      </>
                    ) : (
                      <Button size="small" type="text" onClick={() => beginEdit(selected)}>
                        调整规则
                      </Button>
                    )}
                  </div>

                  {!editingCurrent ? (
                    <>
                      <dl className="sources-rule-kv">
                        <dt>命中字段</dt>
                        {/* 2026-11-20 截断修复：dd 有 ellipsis，字段串长时被截——
                            title 给 join 全值，悬停即得全文（与目录行同款口径）。 */}
                        <dd
                          className="is-mono"
                          title={selected.keywordFields.length ? selected.keywordFields.join(', ') : undefined}
                        >
                          {selected.keywordFields.length
                            ? selected.keywordFields.join(', ')
                            : '未声明'}
                        </dd>
                        <dt>关键字模式</dt>
                        <dd>
                          {KEYWORD_MODE_LABEL[(selected.keywordMode ?? 'contains') as KeywordMode]}
                          <i className="sources-rule-hint">
                            {KEYWORD_MODE_HINT[(selected.keywordMode ?? 'contains') as KeywordMode]}
                          </i>
                        </dd>
                      </dl>
                      <Button
                        size="small"
                        type="text"
                        icon={<CopyOutlined />}
                        disabled={!selected.matchRuleYaml}
                        onClick={() => void copy(
                          stampRuleYaml(selected.sourceId, selected.matchRuleYaml ?? '', false),
                          '规则 yml',
                        )}
                      >
                        复制生效的 yml
                      </Button>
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
                      <pre
                        className={`sources-contract-code${contractExpanded ? ' is-expanded' : ''}`}
                        style={{ whiteSpace: contractWrapped ? 'pre-wrap' : 'pre', wordBreak: contractWrapped ? 'break-word' : 'normal' }}
                      >
                        {/* 2026-11-20：草稿 yml 与上方契约同一套 token 化着色（错误态
                            仍给纯文案——那是提示语不是配置）。 */}
                        {draftError ? '（先修正上面的问题，再复制）' : <ContractCodeLines code={draftToYaml(selected.sourceId, draft as RuleDraft)} />}
                      </pre>
                    </div>
                  )}
                </section>
                {selected.rules.length ? (
                  selected.rules.length >= RULE_COLLAPSE_THRESHOLD ? (
                    /* 2026-11-20：规则 ≥5 条默认收起为「N 条规则」摘要行（details/summary，
                       与接入指引折叠同范式，无 JS 状态）；展开态不持久化——刷新回到收起默认。
                       2026-11-21 B1 例外：深链命中的来源初始展开（open 是恒定布尔——用户
                       手动收起后 React 属性 diff 无变化不回写 DOM，不会被弹回，安全）。 */
                    <details
                      className="sources-rule-fold"
                      open={deepLinkSourceId === selected.sourceId}
                    >
                      <summary className="sources-rule-fold-summary">
                        {selected.rules.length} 条规则
                        <em>（默认收起，展开查看全部）</em>
                      </summary>
                      <SourcesRuleList
                        rules={selected.rules}
                        sourceId={selected.sourceId}
                        onLookup={lookupConnections}
                        onLookupResources={lookupResources}
                      />
                    </details>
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
            {/* 「约定优先」的四条硬约定：写在这里，而不是只写在 README 里——
                界面是接入方第一次接触这套 SPI 的地方。 */}
            <div className="sources-conventions" aria-label="接入约定">
              <span className="sources-conventions-head">约定</span>
              <ul>
                <li>
                  <b>优先级合并</b>
                  <span>数字小的先命中；重复资源只保留高优先级来源。</span>
                </li>
                <li>
                  <b>单源降级</b>
                  <span>后端没有 sources 端点时，本页只显示接入指引，不报错。</span>
                </li>
                <li>
                  <b>规则可配</b>
                  <span>
                    yml <code>source-match-rules</code> 声明命中字段与模式；字段必须在检索口径内，
                    配错启动即失败。
                  </span>
                </li>
                <li>
                  <b>只读面</b>
                  <span>控制台不写入来源配置；yml 与 SPI Bean 是唯一事实源。</span>
                </li>
                <li>
                  <b>白名单先行</b>
                  <span>未登记的区域/实例/命名空间按 fail-closed 不参与检索。</span>
                </li>
              </ul>
            </div>
          </aside>
        </div>
      ) : guide}
    <PageQuickPalette actions={quickActions} />
    </div>
  );
}
