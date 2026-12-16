import { classifyConfigLine } from './configLineTokenize';
import { normalizeConfigFormat } from './configFormat.ts';
import React, { useState } from 'react';
import { PanelSkeleton } from '../../components/console/PanelSkeleton';
import { LoadFailureAlert } from '../../components/LoadFailureAlert';
import { Alert, Button, Select, Space, Typography } from 'antd';
import { DownloadOutlined } from '@ant-design/icons';
import { isRequestCancelled } from '../../api/apiError';
import { getConfigHistoryContent, fetchConfigHistoryDiff, type ConfigContent, type ConfigHistoryDiff, type ConfigHistoryEntry } from '../../api/configCenter';
// 2026-11-19 R23b：复制反馈迁 notify 单源——antd message 在无 App 上下文时静默不显示（既知坑）；
// 抽屉内的 failed/masked/truncated Alert 是常驻失败/告知态，由 Alert 承载、不走 toast，保持不动。
import { notify } from '../../components/notice';
import { consolePrefsStorage } from '../../store/consolePrefs.ts';
import { copyWithToast } from '../../utils/manualCopy';
import { configHitPath } from './hitPath';
import SemanticTag from '../../components/SemanticTag';
import { SearchInput } from '../../components/SearchInput';
import { ConsoleDrawer } from '../../components/ConsoleDrawer';
// 2026-11-20 W19：配置历史（抽屉内嵌面板 + 原文区切换历史版）与超大配置窗口化渲染。
// 2026-11-22 波14 W-F10 S3 P0：ConfigHistoryDiffPair 是双选对比的上抛契约类型。
import ConfigHistoryPanel, { type ConfigHistoryDiffPair } from './ConfigHistoryPanel';
// 2026-11-21 写侧闭环：发布记录（starter 内置审计表的面板消费端，与历史/监听者
// 同一内嵌范式——常驻钮 + 能力透明降级 + 防串台重置）。
import ConfigPublishAuditPanel from './ConfigPublishAuditPanel';
// 2026-11-20 C2：配置监听者（哪些实例订阅了这份配置、md5 是否已生效）——
// 与历史面板同一内嵌范式（常驻钮 + 409 能力探测透明 + 防串台重置）。
import ConfigListenersPanel from './ConfigListenersPanel';
// 2026-11-22 配置→资源反查：「这份配置被哪些资源位置引用」——与历史/监听者/发布记录
// 同一内嵌范式（常驻钮 + 权限/异常诚实降级 + 防串台重置），第四个互斥面板位。
import ConfigReferencingResourcesPanel from './ConfigReferencingResourcesPanel';
// 2026-11-20 C4：配置原文下载——文件名/扩展名拼装在纯函数里（有单测），
// 下载复用 tableExport.downloadText（与列表导出 CSV 同一通道，零新实现）。
import { contentDownloadFilename } from './contentExport';
// 2026-11-21 W-CFG：配置原文校验（标杆法则 ConfigValidator 移植）——行级体检，
// 只读不阻断。纯函数在独立文件（node:test 直测，contentExport.ts 同款裁决）。
import {
  persistValidatePref,
  readValidatePref,
  validateConfigContent,
} from './contentValidator';
import { downloadText } from '../table-align/tableExport';
import { formatHistoryTimestamp } from './history';
// 2026-11-22 JSON 树视图（parse 层纯函数，node:test 直测）+ 注释分节导航（同款裁决）。
import ConfigJsonTree from './ConfigJsonTree';
import { inspectJsonTree, type JsonTreeMatch } from './jsonTreeModel';
import { collectConfigSections } from './sectionNav';
import { resolveMaskedConfigBadge } from './configPublishFlow';

/*
 * 2026-11-22 固定 maxHeight 补「展开」出口：校验问题面板 maxHeight 220（≈7 行）此前
 * 只能内滚——问题多（几十条重复键/tab 缩进）时逐条跳行号要一直拖滚动条。收起 220 /
 * 展开拉满抽屉内可视区（70vh，抽屉自身不是滚动容器，上限防把工具行挤出视口）。
 * **偏好持久化**（'1'/'0' 载荷，对照 contentValidate 同款抽屉偏好语言，键已登记
 * prefsKeys）：抽屉是反复进出的工作台，展开偏好跨会话成立。
 */
const ISSUES_EXPANDED_PREF_KEY = 'infra.config.contentIssuesExpanded.v1';
const ISSUES_MAX_COLLAPSED = 220;
const ISSUES_MAX_EXPANDED = '70vh';
/*
 * 2026-11-22 JSON 树视图的默认折叠档：深度 ≥2 的容器（object/array）初始收起。
 * 5000 节点全展开一次铺开还是重（树节点比文本行 DOM 更重），顶层结构先给全景、
 * 深层按需展开——「全部展开/收起」钮一键换档，用户手动折叠记忆在 Set 里（会话态）。
 */

/**
 * 配置原文抽屉。
 *
 * 三个决定，都是有意为之：
 * 1. **不做语法高亮**——排障看的是字符级内容（缩进、换行、空白），高亮会让人误读；
 *    只做等宽字体与软换行开关。
 *    **2026-11-18 修正**：这条被用户诉求推翻了一半——原文整块同色，# datasync 这类
 *    注释与 key=value 完全分不开，满屏等宽文字没有任何层次。现在只做**键/等号/值三段
 *    分色 + 注释行当分组标签**，仍然不做「值内部」的语法高亮：排障要看的字符本身
 *    （缩进/空白/转义）一个未改，只是把「这是键、这是值」在视觉上分开。
 *    **2026-11-19 补边界**：format=json 的内容按 JSON 语法做键名/字符串/数字/keyword
 *    四态分色（复用 .infra-ddl-token-*）。这是**格式级**着色——整个文件声明为 JSON，
 *    按 JSON 自己的语法给 token 上色。
 *    **2026-11-19 口径变更**：用户明示「全部做完，全部升级」，上一条「properties/yaml
 *    的值内部不分色」被推翻——值按**类型**分三态色：布尔 → var(--infra-code-type)、
 *    数字 → var(--infra-code-string)、字符串 → 维持 .cc-val 现状色。仍只做类型级三态，
 *    不做引号内转义、字符串内部再拆词等深层语法。布尔/数字色经内联 var() 上色：
 *    cc-* 类的作用域锁在 .config-center-content 且 CSS 里没有值类型类可挂（W3 交接）。
 * 2. **截断必须明示**：`truncated` 为真时顶部红字说明，否则读者会以为看到的是全文。
 * 3. **public 徽标常驻**：让人一眼看清自己在看什么范围的内容。
 * 4. **脱敏必须明示**：生产命名空间下账号/密钥类键的值由服务端打码（`masked`）。
 *    这是与连接中心一致的凭据纪律——配置原文不能成为「凭据不外泄」的旁路。
 */
type DrawerPanelKey = 'history' | 'listeners' | 'audit' | 'referencing';

/** 抽屉内四面板的常驻开合钮（label/aria-expanded 一处生成，2026-12-03 收编）。 */
function DrawerPanelToggle({ label, open, disabled, onClick }: {
  label: string;
  open: boolean;
  disabled: boolean;
  onClick: () => void;
}) {
  return (
    <Button size="small" onClick={onClick} disabled={disabled} aria-expanded={open}>
      {open ? `收起${label}` : label}
    </Button>
  );
}

const CodeMirrorEditor = React.lazy(() => import('../../components/code/CodeMirrorEditor'));
const CodeMirrorMergeView = React.lazy(() => import('../../components/code/CodeMirrorMergeView'));

export default function ConfigContentDrawer({
  open,
  onClose,
  content,
  loading,
  failed,
  wrapLines,
  onToggleWrap,
  onRetry,
  onCompare,
  onNavigateAdjacent,
  adjacentHint,
  onRollbackDraft,
  canRollback,
  activatePanel,
  isProduction,
}: {
  open: boolean;
  onClose: () => void;
  content: ConfigContent | null;
  loading: boolean;
  failed: boolean;
  wrapLines: boolean;
  onToggleWrap: () => void;
  onRetry: () => void;
  /** 跨环境对比（可选）：不传则不渲染入口。 */
  onCompare?: () => void;
  /**
   * 抽屉内上一条/下一条（2026-11-19）：连续翻看同一批配置时，
   * 此前必须关抽屉→在列表里找下一条→再打开，动线长得离谱。
   */
  onNavigateAdjacent?: (step: number) => void;
  /** 位置提示（`第 n/m 条`）与两端可用性；为空则不渲染导航。 */
  adjacentHint?: { hasPrev: boolean; hasNext: boolean; position: string } | null;
  /**
   * 历史版本回滚（2026-11-21 写侧闭环）：抽屉内拉取该版本原文后交给页面层——
   * 页面以 seedDraft 喂编辑抽屉，天然复用 diff 预览+校验门+409+双红线四道闸。
   * 不传则历史面板不渲染回滚钮。
   */
  /** 2026-11-22 一键回滚：直调页面层 POST /rollback（单端点，不再经手历史原文）。 */
  onRollbackDraft?: (history: ConfigHistoryEntry) => void | Promise<void>;
  /** 回滚权限门（infra:config:write，页面层判定）。 */
  canRollback?: boolean;
  /**
   * 打开时激活的面板（2026-11-22 配置→资源反查）：'referencing-resources' 时本次
   * 打开直接切到「引用资源」面板（行右键「查引用资源」的直达动线）；缺省/null 时
   * 行为零变化（默认原文态）。只在本 effect 消费一次，用户此后可自由切换面板。
   */
  activatePanel?: 'referencing-resources' | null;
  /** 当前展示的配置是否位于生产命名空间（用于区分「生产密钥脱敏」与显式开启时的「含脱敏密钥·只读」）。 */
  isProduction?: boolean;
}) {
  const [copying, setCopying] = useState(false);
  // 2026-11-18：配置原文内检索（key / 值都能搜），只显示命中行并高亮。
  const [needle, setNeedle] = useState('');
  /*
   * 命中导航（2026-11-18 补完整）：上一版只有「过滤 + 标记」，用户不知道命中几处、
   * 也没法在命中之间跳。这里维护命中总数与当前序号，用 ‹ › 逐个滚动定位——
   * 对几千行的生产配置，「第 3/8 处」比"高亮一片"有用得多。
   */
  const [hitTotal, setHitTotal] = useState(0);
  const [hitIndex, setHitIndex] = useState(0);
  /*
   * 2026-11-19：超长值的展开/收起。
   * 实测生产里有单行 1861 字符的配置（onshore-bond-quote-parse-service-refresh.properties）：
   * 软换行后**一个键**就要占 20+ 行，一条配置把整个抽屉撑满，其它键全被挤到看不见。
   * 折叠阈值 200 字符（覆盖实测 1069/1861 这类长值，又不打扰普通键）。
   * 用行数钳制（maxHeight + overflow hidden）而非字符串截断——复制全文仍是原串，内容一个字不改。
   */
  const [historyListOpen, setHistoryListOpen] = useState(false);
  /*
   * 2026-11-20 C2：监听者面板开关（与历史列表同占原文渲染位——两面板互斥，
   * 开一个关另一个，切换见两个按钮的 onClick）。
   * 2026-11-21 写侧闭环：发布记录面板（ConfigPublishAuditPanel）接进同一渲染位
   * （三面板互斥）。2026-11-22 配置→资源反查：引用资源面板接进同一渲染位
   * （四面板互斥）。
   */
  const [listenersOpen, setListenersOpen] = useState(false);
  const [auditOpen, setAuditOpen] = useState(false);
  const [referencingOpen, setReferencingOpen] = useState(false);
  /*
   * 2026-12-03 收编：四个面板互斥此前在每个按钮的 onClick 里手写「关另外三个」
   * （4×3 处写死，加第五个面板要改五处）。现统一由 setPanel/togglePanel 维护；
   * 开合按钮共用 DrawerPanelToggle（label/aria-expanded 由同一处生成）。
   */
  const openPanelKey: DrawerPanelKey | null = historyListOpen
    ? 'history'
    : listenersOpen ? 'listeners' : auditOpen ? 'audit' : referencingOpen ? 'referencing' : null;
  const setPanel = (key: DrawerPanelKey | null) => {
    setHistoryListOpen(key === 'history');
    setListenersOpen(key === 'listeners');
    setAuditOpen(key === 'audit');
    setReferencingOpen(key === 'referencing');
  };
  const togglePanel = (key: DrawerPanelKey) => setPanel(openPanelKey === key ? null : key);
  /** 回滚请求的取原文态（拉历史原文喂编辑抽屉的过渡态）。 */
  const [rollbackLoadingNid, setRollbackLoadingNid] = useState<string | null>(null);
  const [activeHistory, setActiveHistory] = useState<ConfigHistoryEntry | null>(null);
  const [historyContent, setHistoryContent] = useState<ConfigContent | null>(null);
  const [historyContentLoading, setHistoryContentLoading] = useState(false);
  const [historyContentFailed, setHistoryContentFailed] = useState(false);
  /*
   * 2026-11-22 波14 W-F10 S3 P0：历史双选 diff 的接收侧。面板凑齐 A/B 对（onDiffPair）
   * 后这里调 /diff-history（current 哨兵合法），结果渲染进历史列表下方的既有 diff
   * 行形态（config-center-diff-*，与跨环境对比/编辑预览同构）。historyDiffRetry 是
   * 失败重试的触发 nonce（同 pair 重发）。selection 态在面板里——面板常驻挂载
   * （diff 渲染在其下方而非替换），换勾选即时换结果，不用来回翻。
   */
  const [historyDiffPair, setHistoryDiffPair] = useState<ConfigHistoryDiffPair | null>(null);
  const [historyDiff, setHistoryDiff] = useState<ConfigHistoryDiff | null>(null);
  const [historyDiffLoading, setHistoryDiffLoading] = useState(false);
  const [historyDiffFailed, setHistoryDiffFailed] = useState(false);
  const [historyDiffRetry, setHistoryDiffRetry] = useState(0);
  /*
   * 2026-11-21 W-CFG：校验开关（配置原文体检）。与 wrapLines 不同，这是抽屉自己的
   * 偏好（换行开关归页面管），直接读写 localStorage（infra.config.contentValidate.v1，
   * 与 railCollapsed 同款 '1'/'0' 载荷，已登记 prefsKeys）。惰性读一次——
   * useState 初值函数而不是每次渲染都读存储。
   */
  const [validateOpen, setValidateOpen] = useState(readValidatePref);
  const toggleValidate = React.useCallback(() => {
    setValidateOpen((current) => {
      persistValidatePref(!current);
      return !current;
    });
  }, []);
  /** 校验面板展开态（2026-11-22，见 ISSUES_EXPANDED_PREF_KEY 注释；惰性读一次）。 */
  const [issuesExpanded, setIssuesExpanded] = useState(
    () => consolePrefsStorage.getItem(ISSUES_EXPANDED_PREF_KEY) === '1',
  );
  const toggleIssuesExpanded = React.useCallback(() => {
    setIssuesExpanded((current) => {
      consolePrefsStorage.setItem(ISSUES_EXPANDED_PREF_KEY, !current ? '1' : '0');
      return !current;
    });
  }, []);
  // 窗口化模式的检索跳转请求（seq 自增：同一行连按两次也要触发滚动）
  /*
   * 2026-11-22 JSON 树视图三态：视图模式（会话态，不落盘——树/文本是同一份数据的
   * 两种呈现，不像软换行/校验那样有「工作偏好」可言）、折叠记忆（null=默认档，
   * 即深度 ≥2 容器收起；用户一旦手动折叠/展开或点全部展开/收起，就固化成显式 Set）、
   * 树态检索的当前命中序号（与文本态 hitIndex 分开维护：两态命中集口径不同——
   * 文本态数 <mark>，树态数命中节点——共用会互相清零）。
   */
  const [viewMode, setViewMode] = useState<'text' | 'tree'>('text');
  const [treeHitIndex, setTreeHitIndex] = useState(0);
  /** 已在树态、内容却变成非法 JSON（切历史版/相邻配置）时降级回文本态的一次性提示。 */
  const [treeFallbackNotice, setTreeFallbackNotice] = useState(false);
  /** 历史版优先展示；非历史态与原 content 完全同引用，既有行为零变化。 */
  const displayed: ConfigContent | null = activeHistory ? historyContent : content;
  const displayedLoading = activeHistory ? historyContentLoading : loading;
  const displayedFailed = activeHistory ? historyContentFailed : failed;
  /*
   * 2026-11-20 W19：超大配置窗口化的分流依据。contentLines 只为算行数与命中行号，
   * structured() 内部仍自行 split（≤4000 行路径零改动）；512K 文本 split 两次是毫秒级，
   * 为此改 structured 签名去动 ≤4000 路径不值。
   */
  const contentLines = React.useMemo(
    () => (displayed?.content ? displayed.content.split('\n') : []),
    [displayed?.content],
  );
  /*
   * 2026-11-21 W-CFG：校验结果三件套（只在开关开启才算——512K 配置的逐行扫描
   * 不该为「没开体检」的用户白跑）。issues 全量（问题面板不随虚拟化窗口截断）；
   * lineIssueLevel 是「行号 → 该行最高级别」索引（0-based，与渲染行号同一口径），
   * 行号槽标色只在可见行渲染时查表，窗口内零额外扫描。
   */
  const issues = React.useMemo(
    () => (validateOpen && displayed?.content ? validateConfigContent(displayed.content, displayed.format) : []),
    [validateOpen, displayed?.content, displayed?.format],
  );
  const issueCounts = React.useMemo(() => {
    let errors = 0;
    let warns = 0;
    for (const issue of issues) {
      if (issue.level === 'error') {
        errors += 1;
      } else if (issue.level === 'warn') {
        warns += 1;
      }
    }
    return { errors, warns };
  }, [issues]);
  const hitLineNumbers = React.useMemo(() => {
    const query = needle.trim().toLowerCase();
    return query ? contentLines.flatMap((line, index) => line.toLowerCase().includes(query) ? [index + 1] : []) : [];
  }, [contentLines, needle]);
  const isJsonFormat = normalizeConfigFormat(displayed?.format) === 'json';
  const jsonTree = React.useMemo(
    () => (isJsonFormat && displayed?.content ? inspectJsonTree(displayed.content, needle) : null),
    [isJsonFormat, displayed?.content, needle],
  );
  const treeAvailable = Boolean(jsonTree?.value);
  const treeHits = React.useMemo<JsonTreeMatch[]>(() => jsonTree?.hits ?? [], [jsonTree]);
  const treeHitPaths = React.useMemo(() => new Set(treeHits.map((hit) => hit.path)), [treeHits]);
  const [expandedTreePaths, setExpandedTreePaths] = useState<Set<string>>(new Set());
  const [editorTargetLine, setEditorTargetLine] = useState<number>();
  const sections = React.useMemo(
    () => (displayed?.content ? collectConfigSections(displayed.content) : []),
    [displayed?.content],
  );
  const sectionNavVisible = sections.length >= 2
    && openPanelKey === null;
  /** 命中导航的显示口径：树态数命中节点、文本态数 <mark>/行号索引（两套计数见 treeHitIndex 注释）。 */
  const treeMode = viewMode === 'tree' && treeAvailable;
  const hitNavTotal = treeMode ? treeHits.length : hitTotal;
  const hitNavIndex = treeMode ? treeHitIndex : hitIndex;
  /** 窗口化路径的单行渲染上下文（与 structured() 内部同参，两路径共用 renderConfigLine）。 */
  React.useEffect(() => {
    setHitTotal(hitLineNumbers.length);
    setHitIndex(0);
    setTreeHitIndex(0);
  }, [needle, displayed, hitLineNumbers]);
  const goHit = (step: number) => {
    if (viewMode === 'tree' && treeAvailable) {
      if (!treeHits.length) return;
      const next = ((treeHitIndex + step) % treeHits.length + treeHits.length) % treeHits.length;
      setTreeHitIndex(next);
      const hit = treeHits[next];
      setExpandedTreePaths(new Set([...hit.ancestors, hit.path]));
      window.requestAnimationFrame(() => {
        document.querySelector(`[data-cc-tree-path="${hit.path}"]`)?.scrollIntoView({ block: 'center' });
      });
      return;
    }
    if (!hitLineNumbers.length) return;
    const next = ((hitIndex + step) % hitLineNumbers.length + hitLineNumbers.length) % hitLineNumbers.length;
    setHitIndex(next);
    setEditorTargetLine(hitLineNumbers[next]);
  };
  const jumpToIssueLine = (lineNo: number) => {
    if (needle.trim()) setNeedle('');
    setEditorTargetLine(lineNo);
  };
  const copyHitPath = async () => {
    if (!displayed) {
      return;
    }
    const matchingLine = hitLineNumbers[hitIndex];
    const token = matchingLine ? classifyConfigLine(contentLines[matchingLine - 1] ?? '') : null;
    const keyText = token?.kind === 'kv' ? token.key ?? '' : '';
    const path = configHitPath({
      namespaceId: displayed.namespaceId,
      group: displayed.group,
      dataId: displayed.dataId,
      key: keyText,
    });
    await copyWithToast(path, '定位路径');
  };
  /*
   * 2026-11-20 W19：历史版原文按需加载（点选历史条目才拉，打开抽屉不预取）。
   * 409 理论上不会出现在 history-content（列表能列出说明数据面支持历史），
   * 真失败按 failed 态呈现 + 重新加载，与当前版失败态同范式。
   */
  const loadHistoryContent = React.useCallback(async (entry: ConfigHistoryEntry | null) => {
    if (!entry || !content) {
      return;
    }
    setHistoryContentLoading(true);
    setHistoryContentFailed(false);
    try {
      const result = await getConfigHistoryContent({
        nid: entry.nid,
        namespaceId: content.namespaceId,
        group: content.group,
        dataId: content.dataId,
      });
      setHistoryContent(result);
    } catch {
      setHistoryContentFailed(true);
    } finally {
      setHistoryContentLoading(false);
    }
  }, [content]);
  React.useEffect(() => {
    if (!activeHistory) {
      setHistoryContent(null);
      setHistoryContentFailed(false);
      return;
    }
    void loadHistoryContent(activeHistory);
  }, [activeHistory, loadHistoryContent]);
  /*
   * 双选 diff 的取数（2026-11-22 波14 W-F10）：pair 由面板上抛（useCallback 稳定 +
   * nid 对去重——「显示更多」追加 entries 时标签重算会重抛同 pair，不重复发请求）。
   * 坐标取当前配置 content（面板 coords 与之同值）；cancelled 旗防换 pair/换配置时
   * 在途回包落盘到新一轮。
   */
  const handleHistoryDiffPair = React.useCallback((pair: ConfigHistoryDiffPair | null) => {
    setHistoryDiffPair((prev) => {
      if (prev && pair && prev.fromNid === pair.fromNid && prev.toNid === pair.toNid) {
        return prev;
      }
      if (!prev && !pair) {
        return prev;
      }
      return pair;
    });
  }, []);
  React.useEffect(() => {
    if (!content || !historyDiffPair) {
      setHistoryDiff(null);
      setHistoryDiffFailed(false);
      return;
    }
    let cancelled = false;
    // 2026-11-25：不只丢响应，真断连——换版本/关抽屉时 abort 在飞请求，
    // 否则长 diff 会在后台空耗连接（用户要求「页面请求都能取消」）。
    const controller = new AbortController();
    setHistoryDiffLoading(true);
    setHistoryDiffFailed(false);
    fetchConfigHistoryDiff({
      namespaceId: content.namespaceId,
      group: content.group,
      dataId: content.dataId,
      fromNid: historyDiffPair.fromNid,
      toNid: historyDiffPair.toNid,
      signal: controller.signal,
    }).then((result) => {
      if (!cancelled) {
        setHistoryDiff(result);
      }
    }).catch((error) => {
      // 取消不算失败：不落失败态，也不弹错误（换版本后新请求会接管面板）
      if (!cancelled && !isRequestCancelled(error)) {
        setHistoryDiffFailed(true);
      }
    }).finally(() => {
      if (!cancelled) {
        setHistoryDiffLoading(false);
      }
    });
    return () => {
      cancelled = true;
      controller.abort();
    };
  }, [content, historyDiffPair, historyDiffRetry]);
  /*
   * 回滚到此版（2026-11-22 一键回滚改接线）：直通页面层 POST /rollback 单端点——
   * 不再拉 history-content（历史原文在服务端内部直达数据面，浏览器经手一次 512K
   * 原文往返纯属浪费，还引入「脱敏原文经草稿写回」的风险面）。loading 态
   * rollbackLoadingNid 覆盖请求全程（await 回调）；失败横幅由页面 rollbackToHistory
   * 的 catch 分类呈现（notify 单源），抽屉不再重复报错。
   */
  const rollbackToHistory = React.useCallback(async (entry: ConfigHistoryEntry) => {
    if (!content || !onRollbackDraft) {
      return;
    }
    setRollbackLoadingNid(entry.nid);
    try {
      await onRollbackDraft(entry);
    } finally {
      setRollbackLoadingNid(null);
    }
  }, [content, onRollbackDraft]);
  /*
   * 历史态重置（关抽屉重开 / 相邻导航换配置）：Drawer 的 destroyOnHidden 只销毁
   * children DOM，组件 state 会残留——不重置的话，上一条配置的历史版会「串台」
   * 到下一条配置的抽屉里。依赖含 open：open=true 且配置未变时依赖不变，不会误重置。
   */
  React.useEffect(() => {
    setPanel(null);
    setActiveHistory(null);
    setHistoryContent(null);
    setHistoryContentFailed(false);
    setRollbackLoadingNid(null);
  }, [open, content?.namespaceId, content?.group, content?.dataId]);
  /*
   * 2026-11-22：树视图三态同口径重置（判据同上：关抽屉/换配置不重置，上一条配置的
   * 树视图/折叠/命中会串台到下一条）。**独立 effect 而不并进上面那个**——监听者
   * 契约（configCenterListeners 契约⑥）对上面 effect 体有 400 字符窗口断言，混入
   * 会把依赖行挤出窗口假红；两个 effect 状态不相交，拆开零行为差。
   * 依赖多 activeHistory?.nid（终审 P2）：同一条配置内**切历史版**时 displayed 内容
   * 换了而坐标四段不变——折叠记忆（索引链 path 指向旧内容的节点）与树态降级提示
   * 不重置就是旧版串台到新版；viewMode 一并回 text（树态是按内容 parse 的会话态）。
   */
  React.useEffect(() => {
    setViewMode('text');
    setTreeHitIndex(0);
    setTreeFallbackNotice(false);
  }, [open, content?.namespaceId, content?.group, content?.dataId, activeHistory?.nid]);
  /*
   * 2026-11-22 波14 W-F10：双选 diff 态的防串台重置（判据同上批：关抽屉/换配置不重置，
   * 上一条配置的对比结果会串台到下一条）。**独立 effect 不并进首个重置 effect**——
   * 监听者契约⑥对那个 effect 体有 400 字符窗口断言（文件头注释判例），混入会把依赖行
   * 挤出窗口假红；两 effect 状态不相交，拆开零行为差。
   */
  React.useEffect(() => {
    setHistoryDiffPair(null);
    setHistoryDiff(null);
    setHistoryDiffFailed(false);
  }, [open, content?.namespaceId, content?.group, content?.dataId]);
  /*
   * 2026-11-22 行右键「查引用资源」的直达动线：activatePanel='referencing-resources'
   * 时本次打开直接切到引用资源面板。声明在重置 effect 之后——同一轮渲染两个 effect
   * 都跑（声明序执行），重置先收全部面板，这里再点亮相位；缺省 null 时本 effect
   * 不动作，普通打开（行点击/上下条）行为零变化。
   */
  React.useEffect(() => {
    if (open && activatePanel === 'referencing-resources') {
      setPanel('referencing');
    }
  }, [open, activatePanel]);
  /*
   * 2026-11-22 非法 JSON 降级：已在树态、内容却变非法（切历史版/相邻配置是唯一路径
   * ——进入树态本身要求 parse 成功），强制回文本态并留一条提示。没有这条 effect，
   * 树态渲染位会拿到 ok=false 的 parse 结果，整个原文区静默空白。
   */
  React.useEffect(() => {
    if (viewMode === 'tree' && !jsonTree?.value) {
      setViewMode('text');
      setTreeFallbackNotice(true);
    }
  }, [viewMode, jsonTree]);
  return (
    <ConsoleDrawer
      rootClassName="infra-console-layer"
      className="config-content-drawer"
      open={open}
      onClose={onClose}
      storageKey="infra.config.drawerWidth.v1"
      defaultWidth="min(860px, 100vw)"
      title={displayed ? displayed.dataId : '配置原文'}
      destroyOnHidden
      extra={(
        // 2026-11-22 加 wrap：工具行原有 10+ 件控件在默认 860px 抽屉里已贴满，本批再进
        // 「树视图切换 + 分节导航」两件——不换行会把先到的钮挤出视口（读数带 W-F1 同判例）。
        <Space size={8} wrap>
          <SearchInput
            value={needle}
            onChange={setNeedle}
            ariaLabel="在配置原文里检索"
            placeholder="在配置里搜 key / 值"
            width={200}
            marginBottom={0}
            extra={(
              <Space size={2}>
                {/* 命中计数 + 上/下一个：高亮一片不如「第 n/m 处」可跳（仅检索态）。 */}
                {/* 2026-11-22 树态口径：数命中节点（文本态数 mark/行号索引），计数随视图切换。 */}
                {needle.trim() ? (
                  <>
                    <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                      {hitNavTotal ? `${hitNavIndex + 1}/${hitNavTotal}` : '无命中'}
                    </Typography.Text>
                    <Button size="small" type="text" disabled={!hitNavTotal} onClick={() => goHit(-1)} aria-label="上一个命中">
                      ‹
                    </Button>
                    <Button size="small" type="text" disabled={!hitNavTotal} onClick={() => goHit(1)} aria-label="下一个命中">
                      ›
                    </Button>
                  </>
                ) : null}
                {/*
                  2026-11-20 W16：复制路径**常驻**（此前包在 needle.trim() 条件里——没检索
                  就复制不了坐标，而「把这条配置的坐标发给同事」恰恰多数发生在没检索时）。
                  无命中/没检索时 key 段留空：copyHitPath 里 marks 为空 → keyText='' →
                  configHitPath 对空 key 自然降级为三段坐标（ns/group/dataId），不报错不编造。
                */}
                <Button
                  size="small"
                  type="text"
                  disabled={!displayed}
                  onClick={() => void copyHitPath()}
                  aria-label={needle.trim() ? '复制当前命中的定位路径' : '复制该配置的定位路径'}
                >
                  复制路径
                </Button>
              </Space>
            )}
          />
          {/*
            2026-11-22 注释分节导航（properties/yaml）：头部下拉选节即跳（jumpToIssueLine
            同款机制——窗口化走 scrollRequest、全量路径清词后查行号锚）。选侵入最小的
            头部形态而非内容区左侧窄列：原文区宽度是长值可读性的本钱，不再切走。
            value 恒 null（跳转器语义，非选择器）：跳完回 placeholder，同一节连选两次
            都触发 onChange（antd Select 同值不重发）。
          */}
          {sectionNavVisible ? (
            <Select
              size="small"
              value={null}
              style={{ width: 200 }}
              placeholder={`跳到注释节 · ${sections.length} 节`}
              showSearch
              optionFilterProp="label"
              aria-label="按注释分节跳转"
              data-testid="cc-section-nav"
              options={sections.map((section) => ({
                value: section.line,
                label: `${section.title}（第 ${section.line} 行）`,
              }))}
              onChange={(line) => jumpToIssueLine(Number(line))}
            />
          ) : null}
          <Button size="small" onClick={onToggleWrap}>
            {wrapLines ? '关闭软换行' : '开启软换行'}
          </Button>
          {/*
            2026-11-22 JSON 树视图切换（对标 ES SettingsGrid 的层级可折叠观感）：
            仅 format=json 渲染。禁用档两态——非法 JSON（开「校验」看语法错误行）/
            节点数超 JSON_TREE_NODE_LIMIT（防一次铺开卡死），title 把原因说清。
            切树态同时收起四个互斥面板（树与面板同占原文渲染位）。
          */}
          {isJsonFormat ? (
            <Button
              size="small"
              data-testid="cc-json-view-toggle"
              aria-pressed={viewMode === 'tree'}
              disabled={viewMode !== 'tree' && !treeAvailable}
              title={!jsonTree?.value
                ? '原文不是对象或数组格式的 JSON，树视图不可用'
                : (jsonTree.nodeCount > 5000 ? '大型 JSON 将分页显示顶层项目，深层分支默认折叠' : 'JSON 结构树：层级可折叠，检索命中按路径展开定位')}
              onClick={() => {
                if (viewMode === 'tree') {
                  setViewMode('text');
                  return;
                }
                if (!treeAvailable) {
                  return;
                }
                setPanel(null);
                setViewMode('tree');
              }}
            >
              {viewMode === 'tree' ? '文本视图' : '树视图'}
            </Button>
          ) : null}
          {/*
            2026-11-21 W-CFG：配置原文校验开关（与换行开关同位置同档）。开启后：
            行首出问题行标色的行号槽 + 底部全量问题面板 + 顶部「N 错误 · M 警告」徽标。
            体检不阻断（这是查看器不是编辑器）；开关状态记 localStorage（prefsKeys 已登记）。
          */}
          <Button size="small" onClick={toggleValidate} disabled={!displayed} aria-pressed={validateOpen}>
            {validateOpen ? '收起校验' : '校验'}
          </Button>
          {/*
            2026-11-18：对比能力一直在（`openDiff` + ConfigDiffDrawer + /config/diff 自动配对同名），
            但**没有任何界面入口**——`setDiffOpen(true)` 只被内部重跑调用，用户根本触达不到。
            这里补一个入口：拿当前这条，与另一个命名空间的同名配置对比（后端做去环境前后缀配对）。
          */}
          {onCompare ? (
            <Button size="small" onClick={onCompare} disabled={!content}>
              跨环境对比
            </Button>
          ) : null}
          {/*
            2026-11-20 W19：配置历史入口。按钮**常驻**（能力探测透明）：数据面支不支持
            历史，点开才知道——409 时面板内嵌「该数据面不支持历史查询」诚实降级，
            不藏按钮（藏了会被误读成「功能丢了/权限没了」，两种误读都比看到降级文案贵）。
            2026-11-20 C2：开历史关监听者（两个内嵌面板同占原文渲染位，互斥）。
          */}
          <DrawerPanelToggle label="历史" open={historyListOpen} disabled={!content} onClick={() => togglePanel('history')} />
          {/*
            2026-11-20 C2：配置监听者入口（与「历史」并列，同一能力透明口径）：
            409 时面板内嵌「该数据面不支持监听者查询」降级，不藏钮；
            开监听者关历史（互斥）。disabled 判据同历史钮——没内容就没坐标可查。
            2026-11-21 写侧闭环：三面板互斥扩展到「发布记录」。
          */}
          <DrawerPanelToggle label="监听者" open={listenersOpen} disabled={!content} onClick={() => togglePanel('listeners')} />
          {/*
            发布记录入口（2026-11-21 写侧闭环）：读 starter 内置审计表（时间/操作人/
            结果/md5 摘要）。能力透明口径同历史/监听者——available=false（宿主无
            DataSource）时面板内嵌诚实降级，不藏按钮。
          */}
          <DrawerPanelToggle label="发布记录" open={auditOpen} disabled={!content} onClick={() => togglePanel('audit')} />
          {/*
            引用资源入口（2026-11-22 配置→资源反查）：「这份配置被哪些资源位置引用」。
            能力透明口径同历史/监听者——accessible=false（无资源读权限）时面板内嵌
            诚实降级，不藏按钮；四面板互斥。
          */}
          <DrawerPanelToggle label="引用资源" open={referencingOpen} disabled={!content} onClick={() => togglePanel('referencing')} />
          {onNavigateAdjacent && adjacentHint ? (
            <Space size={2}>
              <Button
                size="small"
                type="text"
                disabled={!adjacentHint.hasPrev}
                onClick={() => onNavigateAdjacent(-1)}
                title="上一条配置（同当前列表顺序）"
                aria-label="上一条配置"
              >
                ‹
              </Button>
              <Typography.Text type="secondary" style={{ fontSize: 12, fontVariantNumeric: 'tabular-nums' }}>
                {adjacentHint.position}
              </Typography.Text>
              <Button
                size="small"
                type="text"
                disabled={!adjacentHint.hasNext}
                onClick={() => onNavigateAdjacent(1)}
                title="下一条配置（同当前列表顺序）"
                aria-label="下一条配置"
              >
                ›
              </Button>
            </Space>
          ) : null}
          {/*
            2026-11-20 C4：原文下载（「复制全文」的带走兄弟——复制走剪贴板，几个 KB 的
            properties 还行，几十 K 的 yaml 粘到聊天工具就废了）。所见即所导：导的是
            displayed（历史态=当前查看的历史版原文），文件名带 nid 区分（连续下几个
            历史版不会互相覆盖）；扩展名按 format 定（contentDownloadFilename 纯函数）。
            不加 bom：CSV 的 BOM 是给 Excel 认 UTF-8 的，配置文件原文前置 BOM 会破坏
            properties/yaml 解析。
          */}
          <Button
            size="small"
            icon={<DownloadOutlined />}
            disabled={!displayed}
            title={activeHistory ? '下载当前查看的历史版原文（文件名带 nid 区分）' : '下载配置原文'}
            onClick={() => {
              if (!displayed) {
                return;
              }
              downloadText(
                contentDownloadFilename(displayed.dataId, displayed.format, activeHistory?.nid ?? null),
                displayed.content,
                normalizeConfigFormat(displayed.format) === 'json' ? 'application/json' : 'text/plain',
              );
            }}
          >
            下载
          </Button>
          <Button
            size="small"
            loading={copying}
            onClick={async () => {
              if (!displayed) {
                return;
              }
              // 产线是 HTTP 嵌 iframe，navigator.clipboard 可能不存在——走仓内既有兜底通道，
              // 而不是裸 `?.`（那样是静默无操作，用户以为复制成功了）
              setCopying(true);
              try {
                await copyWithToast(displayed.content, displayed.dataId);
              } catch {
                notify('复制失败，请重试', { tone: 'warning' });
              } finally {
                setCopying(false);
              }
            }}
            disabled={!displayed}
          >
            复制全文
          </Button>
        </Space>
      )}
    >
      {displayedLoading ? <PanelSkeleton rows={12} /> : null}
      {!displayedLoading && displayedFailed ? (
        activeHistory ? (
          <LoadFailureAlert
            title="历史版原文未加载"
            description="请求失败或数据面超时——这不代表该历史版本不存在，请重试。"
            onRetry={() => void loadHistoryContent(activeHistory)}
          />
        ) : (
          <LoadFailureAlert
            title="配置原文未加载"
            description="请求失败或数据面超时——这不代表该配置不存在，请重试。"
            onRetry={onRetry}
          />
        )
      ) : null}
      {!displayedLoading && !displayedFailed && displayed ? (
        <>
          {/*
            2026-11-20 W19：历史版头部标注（任务口径「历史版 · nid/时间」+ 返回当前版）。
            用警示琥珀 tone 与「旧快照」语义对齐（SemanticTag 判例）；返回动作是文字钮，
            与检索导航 ‹ › 同一视觉档。
          */}
          {activeHistory ? (
            <div className="config-center-drawer-meta">
              <Space size={8} wrap>
                <SemanticTag tone="warning" title={`nid ${activeHistory.nid} · md5 ${activeHistory.md5}`}>
                  历史版 · {formatHistoryTimestamp(activeHistory.lastModifiedAt)}
                </SemanticTag>
                <Button size="small" type="text" onClick={() => setActiveHistory(null)} aria-label="返回当前版原文">
                  ← 返回当前版
                </Button>
              </Space>
            </div>
          ) : null}
          <div className="config-center-drawer-meta">
            {/*
              2026-11-18 可阅读性：此前是五个裸值并列（`qa` / `分组名` / `PROPERTIES` /
              `# public` / `1308 字符`），不熟悉这套界面的人看不出哪段是什么——尤其中间的分组名
              形似 Data ID。现在给每个值加**行内标签**（`命名空间 · X`、`格式 · Y`），
              不增高、不加边框，仍是同一行 chips；大小用等宽数字便于与列表里的量级对齐。
            */}
            <Space size={8} wrap>
              <SemanticTag tone="neutral" title={displayed.namespaceId}>命名空间 · {displayed.namespaceId}</SemanticTag>
              <SemanticTag tone="neutral" title={displayed.group}>分组 · {displayed.group}</SemanticTag>
              <SemanticTag tone="neutral">格式 · {displayed.format}</SemanticTag>
              {displayed.publicGroup ? <SemanticTag tone="neutral">public</SemanticTag> : <SemanticTag tone="info">非 public</SemanticTag>}
              {(() => {
                const maskedMeta = resolveMaskedConfigBadge({ masked: displayed.masked, isProduction });
                return maskedMeta ? (
                  <SemanticTag tone="warning" title="含已脱敏密钥 · 控制台锁定只读（防 ****** 覆盖或误删真实凭据）">
                    {maskedMeta.badge}
                  </SemanticTag>
                ) : null;
              })()}
              {/*
                2026-11-21 W-CFG：校验摘要徽标（校验开启时常驻）：有错红 / 无错有警黄 / 全清灰。
                只报错误/警告两级（提示级不进徽标，详情在底部面板）——徽标是结论不是清单。
              */}
              {validateOpen ? (
                <SemanticTag tone={issueCounts.errors > 0 ? 'error' : issueCounts.warns > 0 ? 'warning' : 'neutral'}>
                  {issueCounts.errors} 错误 · {issueCounts.warns} 警告
                </SemanticTag>
              ) : null}
              <Typography.Text type="secondary" style={{ fontVariantNumeric: 'tabular-nums' }}>{displayed.sizeBytes} 字符</Typography.Text>
            </Space>
          </div>
          {(() => {
            const maskedMeta = resolveMaskedConfigBadge({ masked: displayed.masked, isProduction });
            return maskedMeta ? (
              <Alert
                type="warning"
                showIcon
                className="config-center-drawer-masked"
                message={maskedMeta.alertTitle}
                description={maskedMeta.alertDescription}
              />
            ) : null;
          })()}
          {displayed.truncated ? (
            <Alert
              type="warning"
              showIcon
              className="config-center-drawer-truncated"
              message="已截断"
              description={`配置超过展示阈值，下面是开头的一段：原文共 ${displayed.sizeBytes} 字符。`
                + '阈值由宿主配置（默认 512K），所以这里不写死具体数字；完整内容请通过 MCP get-config 或数据面直接获取。'}
            />
          ) : null}
          {/* 2026-11-22 树态降级提示：内容变成非法 JSON（切历史版/相邻配置）时强制回文本态的明示。 */}
          {treeFallbackNotice ? (
            <Alert
              type="info"
              showIcon
              className="config-center-drawer-truncated"
              message="已切回文本视图"
              description="这份内容不是合法 JSON，无法渲染结构树——可开启「校验」查看 JSON 语法错误所在行。"
            />
          ) : null}
          {/*
            2026-11-18：配置原文此前整块丢进 <pre>，注释行（`# datasync`）与
            `key=value` 视觉完全同质——「扁平」被做成了「没有区分」。这里按行结构化：
              · `#` 开头 → 分组标签（次级色 + 上留白，起分节作用）
              · `key=value` → 键/等号/值 三段分色（键正常色、值强调色）
              · 其它 → 原样一行
            超过 STRUCTURED_LINE_LIMIT 行的超大配置回退纯文本：逐行建节点会把
            512K 的配置渲染成上万个 DOM，滚动直接卡死；回退时给一行说明，不假装结构化。
          */}
          {/*
            2026-11-20 W19：历史列表态与原文态在同一渲染位切换（内嵌，不叠抽屉）——
            点选条目后回到原文态且 displayed 换成历史版。
            2026-11-20 C2：监听者面板接进同一渲染位（与历史互斥，坐标取 displayed——
            监听者问的是「这个 ns/group/dataId 有谁订阅」，与历史版 nid 无关，
            displayed 三段坐标与当前配置一致）。
          */}
          {historyListOpen ? (
            <>
              <ConfigHistoryPanel
                namespaceId={displayed.namespaceId}
                group={displayed.group}
                dataId={displayed.dataId}
                activeNid={activeHistory?.nid ?? null}
                onPick={(entry) => {
                  setActiveHistory(entry);
                  setPanel(null);
                }}
                onRollback={onRollbackDraft ? (entry) => void rollbackToHistory(entry) : undefined}
                canRollback={canRollback === true && rollbackLoadingNid === null}
                masked={content?.masked === true || displayed.masked === true}
                onDiffPair={handleHistoryDiffPair}
              />
              {/*
                双选 diff 渲染位（2026-11-22 波14 W-F10 S3 P0）：渲染在历史列表下方而非
                替换——面板常驻挂载，勾选态/翻页不丢，换一对即时换结果。行渲染复用
                config-center-diff-* 既有形态（跨环境对比/编辑预览同构，零新 CSS）；
                masked=true 时 honestNote 黄条**必须**展示（契约：密钥行两侧都可能是
                ******，真实差异可能被掩盖——不伪造「没有差异」）。
              */}
              {historyDiffPair ? (
                <div style={{ marginTop: 12 }} data-testid="cc-history-diff">
                  {historyDiffLoading ? <PanelSkeleton rows={6} /> : null}
                  {!historyDiffLoading && historyDiffFailed ? (
                    <LoadFailureAlert
                      title="版本对比未加载"
                      description="请求失败或数据面超时——这不代表两版没有差异，请重试。"
                      onRetry={() => setHistoryDiffRetry((nonce) => nonce + 1)}
                    />
                  ) : null}
                  {!historyDiffLoading && !historyDiffFailed && historyDiff ? (
                    <>
                      {historyDiff.masked ? (
                        <Alert
                          type="warning"
                          showIcon
                          style={{ marginBottom: 8 }}
                          message="对比内容含脱敏，密钥行差异可能被掩盖"
                          description={historyDiff.honestNote ?? '两侧取数走同一条脱敏读链：密钥类值两侧都可能是 ******，被判定一致不代表原文一致；identical/md5 仅对打码后内容成立。'}
                        />
                      ) : null}
                      {historyDiff.truncated ? (
                        <Alert
                          type="warning"
                          showIcon
                          style={{ marginBottom: 8 }}
                          message="任一侧原文被截断，下面的对比只覆盖已取到的部分"
                        />
                      ) : null}
                      {historyDiff.identical ? (
                        <Alert
                          type="success"
                          showIcon
                          message="两版内容一致"
                          description={`已逐行比对（A ${historyDiffPair.fromLabel} ↔ B ${historyDiffPair.toLabel}${historyDiff.masked ? '；比对口径为脱敏后内容' : ''}）。`}
                        />
                      ) : (
                        <div className="config-center-diff">
                          <div className="config-center-diff-head">
                            <span title={`A 侧 nid ${historyDiffPair.fromNid} · md5 ${historyDiff.fromMd5 ?? '未知'}`}>
                              A · {historyDiffPair.fromLabel}
                            </span>
                            <span className="config-center-diff-head-right" title={`B 侧 nid ${historyDiffPair.toNid} · md5 ${historyDiff.toMd5 ?? '未知'}`}>
                              <span>B · {historyDiffPair.toLabel}</span>
                              <span>{`+${historyDiff.addedLines} / −${historyDiff.removedLines} / ~${historyDiff.changedLines}`}</span>
                            </span>
                          </div>
                          <div className="config-center-diff-body">
                            <React.Suspense fallback={<PanelSkeleton rows={6} />}>
                              <CodeMirrorMergeView
                                original={historyDiff.lines.filter((line) => line.leftNumber > 0).map((line) => line.left ?? '').join('\n')}
                                modified={historyDiff.lines.filter((line) => line.rightNumber > 0).map((line) => line.right ?? '').join('\n')}
                                format={displayed.format}
                                mode="split"
                                collapseUnchanged
                                height={420}
                                ariaLabel="??????"
                              />
                            </React.Suspense>
                          </div>
                        </div>
                      )}
                    </>
                  ) : null}
                </div>
              ) : null}
            </>
          ) : listenersOpen ? (
            <ConfigListenersPanel
              namespaceId={displayed.namespaceId}
              group={displayed.group}
              dataId={displayed.dataId}
            />
          ) : auditOpen ? (
            <ConfigPublishAuditPanel
              namespaceId={displayed.namespaceId}
              group={displayed.group}
              dataId={displayed.dataId}
            />
          ) : referencingOpen ? (
            <ConfigReferencingResourcesPanel
              namespaceId={displayed.namespaceId}
              group={displayed.group}
              dataId={displayed.dataId}
            />
          ) : treeMode && jsonTree?.value ? (
            <div className="cc-json-tree" data-testid="cc-json-tree">
              <Typography.Text type="secondary" style={{ display: 'block', marginBottom: 8, fontVariantNumeric: 'tabular-nums' }}>
                {jsonTree.nodeCount} 个节点 · 大型文档分页显示顶层项目，深层分支默认折叠
              </Typography.Text>
              <ConfigJsonTree value={jsonTree.value} nodeCount={jsonTree.nodeCount} currentPath={treeHits[treeHitIndex]?.path} hitPaths={treeHitPaths} expandedPaths={expandedTreePaths} />
            </div>
          ) : (
            <div className="config-center-content" data-testid="cc-content-editor">
              <React.Suspense fallback={<PanelSkeleton rows={8} />}>
                <CodeMirrorEditor value={displayed.content} format={displayed.format} readOnly lineWrapping={wrapLines} issues={issues} searchQuery={needle} activeLine={editorTargetLine ?? (needle.trim() ? hitLineNumbers[hitIndex] : undefined)} ariaLabel={`${displayed.dataId} configuration content`} height="min(58vh, 720px)" />
              </React.Suspense>
            </div>
          )}
          {/*
            2026-11-21 W-CFG：校验问题面板（底部）。**全量列出**——虚拟化窗口只约束
            原文区渲染，面板是独立列表（自身 maxHeight 内滚），不随窗口截断；行号可点
            跳转（jumpToIssueLine：窗口化走 scrollRequest，全量路径查行号槽定位）。
            面板常驻于原文/历史/监听者三态之下（校验结果属于 displayed，与渲染位无关）。
          */}
          {validateOpen ? (
            <div style={{ marginTop: 12, borderTop: '1px solid var(--infra-border)', paddingTop: 8 }}>
              {issues.length === 0 ? (
                <Typography.Text type="secondary">
                  体检完毕，没发现问题（重复键 / 缺分隔符 / tab 缩进 / JSON 语法这类常见坑都查过一遍）
                </Typography.Text>
              ) : (
                <>
                  <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                    共 {issues.length} 条，行号可点跳转——体检结论只读不阻断，改不改、怎么改由你定
                    {' '}
                    {/* 全高/收起（2026-11-22）：问题多时拉满抽屉内可视区，形态对照 xns 前缀族收起钮 */}
                    <button
                      type="button"
                      data-testid="cc-issues-expand"
                      aria-expanded={issuesExpanded}
                      onClick={toggleIssuesExpanded}
                      title={issuesExpanded ? '收起问题面板，回到首屏高度' : '展开问题面板至抽屉可视区高度'}
                      style={{ border: 0, background: 'transparent', cursor: 'pointer', padding: '0 2px', fontSize: 12, color: 'var(--qh-text-secondary)', textDecoration: 'underline' }}
                    >
                      {issuesExpanded ? '收起' : '全高'}
                    </button>
                  </Typography.Text>
                  <div
                    style={{ marginTop: 8, maxHeight: issuesExpanded ? ISSUES_MAX_EXPANDED : ISSUES_MAX_COLLAPSED, overflowY: 'auto' }}
                    data-testid="cc-issues-list"
                  >
                    {issues.map((issue, index) => (
                      <div key={`${issue.line}-${index}`} style={{ display: 'flex', gap: 8, alignItems: 'baseline', padding: '2px 0' }}>
                        <SemanticTag tone={issue.level === 'error' ? 'error' : issue.level === 'warn' ? 'warning' : 'info'}>
                          {issue.level === 'error' ? '错误' : issue.level === 'warn' ? '警告' : '提示'}
                        </SemanticTag>
                        <button type="button" className="cc-val-toggle" onClick={() => jumpToIssueLine(issue.line)} title="跳转到该行">
                          第 {issue.line} 行
                        </button>
                        <Typography.Text style={{ fontSize: 12 }}>{issue.message}</Typography.Text>
                        {issue.hint ? (
                          <Typography.Text type="secondary" style={{ fontSize: 12 }}>{issue.hint}</Typography.Text>
                        ) : null}
                      </div>
                    ))}
                  </div>
                </>
              )}
            </div>
          ) : null}
        </>
      ) : null}
    </ConsoleDrawer>
  );
}

/**
 * 全量结构化渲染的行数上限：超过则改走窗口化渲染（视口 ±200 行，分色/检索照常，
 * 见 VirtualizedCodeLines）——上限本身仍是防「上万个 DOM 节点卡死滚动」的闸。
 */
