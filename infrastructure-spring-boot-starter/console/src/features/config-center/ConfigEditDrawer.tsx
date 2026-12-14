import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { formatClock } from '../../utils/datetime.ts';
import { PanelSkeleton } from '../../components/console/PanelSkeleton';
import { LoadFailureAlert } from '../../components/LoadFailureAlert';
import { Alert, Button, Checkbox, Input, Select, Space, Typography } from 'antd';
import { ConsoleDrawer } from '../../components/ConsoleDrawer';
import { confirmAction } from '../../components/confirmAction';
import {
  fetchConfigReferencingResources,
  getConfigContent,
  isMaskedConfigWriteForbidden,
  isProductionPublishForbidden,
  isPublicWriteForbidden,
  isPublishConflict,
  publishConfig,
  type ConfigContent,
} from '../../api/configCenter';
import {
  BETA_IPS_MAX,
  betaGateBlocked,
  canEnterPublishConfirm,
  canPublish,
  contentChanged,
  createRemoteSnapshot,
  diffDraftAgainstRemote,
  publishBlockNotice,
  resolveMaskedConfigBadge,
  resolvePublishStep,
  summarizeDraftDiff,
  verdictBetaIps,
  writePrecheckNotice,
  type PublishBlockNotice,
  type RemoteSnapshot,
} from './configPublishFlow';
import { formatConfigContent, isFormatSupported } from './configFormat';
import { validateConfigContent, type ContentIssueLevel } from './contentValidator';
import EditorHighlightOverlay from './EditorHighlightOverlay';
import { EDITOR_LINE_HEIGHT, EDITOR_OVERLAY_MAX_LINES, editorSharedGeometry } from './editorOverlay';
import { clampDiffSplit, persistDiffSplit, readDiffSplitPref, DIFF_SPLIT_DEFAULT, DIFF_SPLIT_MAX, DIFF_SPLIT_MIN } from './diffSplit';
import { SearchInput } from '../../components/SearchInput';
import { notify } from '../../components/notice';
import { consolePrefsStorage } from '../../store/consolePrefs.ts';
import { SplitterHandle } from '../../components/SplitterHandle';

/**
 * 配置编辑抽屉（2026-11-21 K2F，写路径四步走：草稿 → diff 预览 → 校验门 → 受控发布）。
 *
 * <h3>与查看器（ConfigContentDrawer）的分界</h3>
 * 查看器是「读路径」——校验只读不阻断（其契约测试锁死「面板不得出现阻断动作」）。
 * 本抽屉是「写路径」——校验是门禁：error 级问题必须拦住发布按钮。两边复用同一个
 * 纯函数 validateConfigContent（判据单源），但**各立消费**：这里的结果喂给
 * canPublish/canEnterPublishConfirm（configPublishFlow，有单测），不动查看器与其测试。
 *
 * <h3>草稿的持有裁决：只存组件内存，不落盘</h3>
 * 页面在 KeepAlive 下保持挂载，切页签回来草稿仍在；但**不进 sessionStorage/localStorage**
 * ——配置原文可能含口令（连接串/密钥），落盘等于把凭据写进浏览器存储，被 XSS 或
 * 同机用户捞走。代价是「浏览器刷新即丢」，界面常驻 hint 说明这一取舍。
 *
 * <h3>乐观锁</h3>
 * 打开时拉原文 + ETag（= 内容 md5 hex）；发布带 baseMd5=ETag，服务端比对不一致回
 * 409 PUBLISH_CONFLICT——此时**草稿保留**，给「重新拉取远端」动作（重取原文+新 ETag
 * 并自动重开对比），绝不静默覆盖别人的发布。
 *
 * <h3>脱敏/截断禁发</h3>
 * 服务端脱敏（masked=true）或截断（truncated=true）的原文**禁止从这里发布**——
 * 否则会把 `******` 掩码或半截内容当新版本写回线上，这是写路径最危险的事故形态。
 * 历史回滚（seedDraft）喂进来的**历史版**如果本身被脱敏（seedMasked），同样禁发。
 *
 * <h3>2026-11-21 写侧闭环扩展</h3>
 * <ul>
 *   <li><b>新建模式</b>（mode=create）：dataId/group/format 表单 + 空远端快照
 *       （diff 语义=全部新增），发布 baseMd5='CREATE' 哨兵（服务端跳过 CAS 直发）；</li>
 *   <li><b>seedDraft 回滚</b>：历史原文作草稿初值喂入，天然复用 diff 预览+校验门+
 *       409 冲突+双红线四道闸（页面层 openEditConfig 的可选参）；</li>
 *   <li><b>草稿保护</b>：有未发布修改时关抽屉要过确认弹层（放弃/继续编辑）——
 *       防止误点关闭静默丢草稿；</li>
 *   <li><b>写侧预判</b>：打开时按命名空间属性（public 恒禁/生产默认禁）提前示警，
 *       不等 403 撞了才知道；</li>
 *   <li><b>编辑力</b>：Tab 插两空格（不逃焦点）、草稿检索（InlineSearch 命中跳转）、
 *       properties/json 格式化（yaml 如实标注不自动格式化）。</li>
 * </ul>
 *
 * <h3>2026-11-22 编辑器语法分色</h3>
 * overlay 垫底层（EditorHighlightOverlay）：textarea 文字透明、背后同构 pre 分色，
 * 分词器复用查看侧同一批纯函数（判据单源），行为仍是 textarea 原生；IME 合成期间
 * 收起防拼音重影。几何对齐/降级阈值/滚动同步策略详见该文件头注释。
 */
export interface ConfigEditTarget {
  namespaceId: string;
  group: string;
  dataId: string;
  format: string;
  /** 新建模式（2026-11-21 写侧闭环）：坐标三件由抽屉内表单给出；蓝本新建（波9）页面可预填。 */
  mode?: 'edit' | 'create';
  /**
   * 草稿初值（历史回滚场景）：不传 = 拉远端原文作草稿；传入 = 以它为草稿、
   * 远端原文仍照拉（diff 基准）。回滚草稿与远端必然不同 → changed 天然成立。
   */
  seedDraft?: string;
  /** seedDraft 来自被脱敏的历史版：true 时发布禁发（掩码写回线上判例）。 */
  seedMasked?: boolean;
  /** 命名空间是否 public（写侧预判：public 恒禁，文案为确定性禁令）。 */
  namespaceIsPublic?: boolean;
  /** 命名空间是否生产（写侧预判：默认禁，文案带「以实际发布结果为准」的诚实口径）。 */
  namespaceIsProduction?: boolean;
}

/*
 * 编辑器行高（px）已上移至 EditorHighlightOverlay.tsx 并导出：textarea/行号槽/overlay
 * 垫底层三层共用同一值钉死对齐（不读 computedStyle）。
 */

/** 新建模式的发布哨兵（与服务端 BASE_MD5_CREATE 同值；语义=跳过 CAS 直发新配置）。 */
const BASE_MD5_CREATE = 'CREATE';

/*
 * 2026-11-21 波10 W-F3·编辑器折行偏好键（prefsKeys 已登记）。载荷 '1'/'0'，默认 '0'
 * （不折——编辑器既有行为；查看器 wrapLines 默认开是读路径语义，写路径要看见行边界）。
 * 键不与查看器共用：读偏好开的人未必想编辑器也折（textarea 折行下行号槽收起，
 * 两边行为不同，偏好各记各的——infra.sources.wrapLines 同款独立键判例）。
 */
const EDIT_WRAP_PREF_KEY = 'infra.config.editWrap.v1';

/*
 * 2026-11-22 固定 maxHeight 补「展开」出口：对比预览 diff-body maxHeight 320（≈15 行）
 * 此前只能内滚——发版核对长配置时一屏看不了几处差异。收起 320 / 展开 960（×3，抽屉
 * 场景防溢出）。**偏好持久化**（与折行开关同款 '1'/'0' 载荷，键已登记 prefsKeys）：
 * 抽屉是反复进出的工作台（对照弹窗的会话态——Modal 即开即走，抽屉偏好跨会话成立）。
 */
const EDIT_DIFF_EXPANDED_PREF_KEY = 'infra.config.editDiffExpanded.v1';
const EDIT_DIFF_MAX_COLLAPSED = 320;
const EDIT_DIFF_MAX_EXPANDED = 960;

/*
 * 2026-11-22 固定 maxHeight 补「展开」出口（姊妹漏修）：校验门问题列表 maxHeight 180
 * （≈5 行）此前只能内滚——长配置一次校验出几十条问题（重复键/tab 缩进连环报）时逐条
 * 跳行号要一直拖滚动条。收起 180（既有密度不变）/ 展开 70vh（照 ConfigContentDrawer
 * ISSUES_MAX_EXPANDED 同裁决：抽屉自身不是滚动容器，70vh 上限防把发布按钮挤出视口）。
 * **偏好持久化**（'1'/'0' 载荷，键已登记 prefsKeys，与 EDIT_DIFF_EXPANDED 同款抽屉
 * 偏好语言）：抽屉是反复进出的工作台，展开偏好跨会话成立。
 */
const EDIT_ISSUES_EXPANDED_PREF_KEY = 'infra.config.editIssuesExpanded.v1';
const EDIT_ISSUES_MAX_COLLAPSED = 180;
const EDIT_ISSUES_MAX_EXPANDED = '70vh';

export default function ConfigEditDrawer({
  open,
  onClose,
  target,
  onPublished,
}: {
  open: boolean;
  onClose: () => void;
  target: ConfigEditTarget | null;
  /** 发布成功后的回调（页面刷新列表）。 */
  onPublished: () => void;
}) {
  const [remote, setRemote] = useState<RemoteSnapshot | null>(null);
  /** 原文的元数据（format/masked/truncated）——发布禁发判据在它身上。 */
  const [remoteMeta, setRemoteMeta] = useState<ConfigContent | null>(null);
  const [remoteLoading, setRemoteLoading] = useState(false);
  const [remoteFailed, setRemoteFailed] = useState(false);
  const [draft, setDraft] = useState('');
  const [diffOpen, setDiffOpen] = useState(false);
  const [confirmOpen, setConfirmOpen] = useState(false);
  const [publishing, setPublishing] = useState(false);
  const [blockNotice, setBlockNotice] = useState<PublishBlockNotice | null>(null);
  const [focusLine, setFocusLine] = useState<number | null>(null);
  /** 防重复打开关闭确认框（confirmAction 在场期间跳过二次触发）。 */
  const closeGuardBusyRef = useRef(false);
  /** 草稿检索词与命中序号（SearchInput 范式，命中行可跳转）。 */
  const [needle, setNeedle] = useState('');
  const [hitIndex, setHitIndex] = useState(0);
  /** 新建模式的坐标三件（表单受控值）。 */
  const [createDataId, setCreateDataId] = useState('');
  const [createGroup, setCreateGroup] = useState('DEFAULT_GROUP');
  const [createFormat, setCreateFormat] = useState('properties');
  /**
   * 灰度（beta）发布区（2026-11-22 betaIps 全链）：勾选态 + IP tags。默认收起
   * （Checkbox 折叠——灰度是少数场景，别把它常驻在发布主视线里）；打开抽屉/换目标
   * 整体重置。红线（public/生产）由 betaGateBlocked 判定置灰（同一判据函数，与服务端
   * 守卫链一致——灰度也是写）。新建模式不支持灰度：beta 只落 beta 侧、正式侧仍不存在，
   * 「灰度一份不存在的配置」语义不明（先正式建出来再灰度）。
   */
  const [betaEnabled, setBetaEnabled] = useState(false);
  const [betaTags, setBetaTags] = useState<string[]>([]);
  const textareaRef = useRef<HTMLTextAreaElement | null>(null);
  const gutterRef = useRef<HTMLPreElement | null>(null);
  /**
   * 单文件导入的隐藏 file input（2026-11-21 波10 W-F3）：accept 收配置五类后缀，
   * 读文本入编辑器当草稿——不直接发布，后续仍走既有校验器+diff+CAS 全链（后端零改动）。
   */
  const importFileRef = useRef<HTMLInputElement | null>(null);
  /**
   * 编辑器折行偏好（2026-11-21 波10 W-F3）：默认不折（编辑器既有行为）；开时
   * textarea wrap="soft" + pre-wrap（行高不变），行号槽收起——textarea 折行下
   * 行号无法与视觉行逐行对齐，收起比错位诚实。开关持久化 localStorage（键已登记
   * prefsKeys），对照查看器 wrapLines 开关同款偏好语言。
   */
  const [wrapDraft, setWrapDraft] = useState(() => consolePrefsStorage.getItem(EDIT_WRAP_PREF_KEY) === '1');
  /**
   * IME 合成中（2026-11-22 overlay 语法高亮）：合成期间 textarea 文字恢复不透明
   * （cc-edit-area.is-composing）+ overlay 垫底层收起——中文是主用户，拼音草稿与
   * 底层分色旧文叠加的「ghost 重影」是红线。compositionend 后 overlay 以**同一帧的
   * 新草稿**重渲（React 同一次 commit 更新 draft 与 hidden），无中间态闪烁。
   */
  const [composing, setComposing] = useState(false);
  /** 对比预览展开态（2026-11-22，见 EDIT_DIFF_EXPANDED_PREF_KEY 注释；惰性读一次）。 */
  const [diffExpanded, setDiffExpanded] = useState(() => consolePrefsStorage.getItem(EDIT_DIFF_EXPANDED_PREF_KEY) === '1');
  const toggleDiffExpanded = useCallback(() => {
    setDiffExpanded((current) => {
      consolePrefsStorage.setItem(EDIT_DIFF_EXPANDED_PREF_KEY, !current ? '1' : '0');
      return !current;
    });
  }, []);
  /** 校验门问题列表展开态（2026-11-22，见 EDIT_ISSUES_EXPANDED_PREF_KEY 注释；惰性读一次）。 */
  const [editIssuesExpanded, setEditIssuesExpanded] = useState(() => consolePrefsStorage.getItem(EDIT_ISSUES_EXPANDED_PREF_KEY) === '1');
  const toggleEditIssuesExpanded = useCallback(() => {
    setEditIssuesExpanded((current) => {
      consolePrefsStorage.setItem(EDIT_ISSUES_EXPANDED_PREF_KEY, !current ? '1' : '0');
      return !current;
    });
  }, []);
  /*
   * 2026-11-22 diff 左右列宽拖拽：本抽屉的对比预览与 ConfigDiffDrawer 是同构视图
   * （同一 config-center-diff-row 四段），手柄/键盘/双击行为与那边逐字同款；
   * 偏好共用一键（infra.config.diffSplit.v1，见 diffSplit.ts 头注释）。
   */
  const [splitPct, setSplitPct] = useState(readDiffSplitPref);
  const diffBoxRef = useRef<HTMLDivElement | null>(null);
  const startSplitResize = (event: React.PointerEvent<HTMLDivElement>) => {
    const box = diffBoxRef.current;
    if (!box) {
      return;
    }
    event.preventDefault();
    const rect = box.getBoundingClientRect();
    const contentWidth = rect.width - 88;
    if (contentWidth <= 0) {
      return;
    }
    let latest = splitPct;
    let rafId: number | null = null;
    let pendingX: number | null = null;
    const applyVisual = (clientX: number) => {
      latest = clampDiffSplit(((clientX - rect.left - 44) / contentWidth) * 100);
      box.style.setProperty('--cc-diff-left', `${latest}fr`);
      box.style.setProperty('--cc-diff-right', `${100 - latest}fr`);
      box.style.setProperty('--diff-split-pct', String(latest));
    };
    const onMove = (move: PointerEvent) => {
      pendingX = move.clientX;
      if (rafId !== null) {
        return;
      }
      if (typeof requestAnimationFrame === 'function') {
        rafId = requestAnimationFrame(() => {
          rafId = null;
          if (pendingX !== null) {
            const x = pendingX;
            pendingX = null;
            applyVisual(x);
          }
        });
      } else {
        const x = pendingX;
        pendingX = null;
        applyVisual(x);
      }
    };
    const onUp = () => {
      if (rafId !== null && typeof cancelAnimationFrame === 'function') {
        cancelAnimationFrame(rafId);
        rafId = null;
      }
      if (pendingX !== null) {
        applyVisual(pendingX);
        pendingX = null;
      }
      document.removeEventListener('pointermove', onMove);
      document.removeEventListener('pointerup', onUp);
      document.body.style.cursor = '';
      document.body.style.userSelect = '';
      // 松手才提交 React state 与落盘（拖拽中仅按 rAF 更新 CSS 变量，千行 diff 零重渲）
      setSplitPct(latest);
      persistDiffSplit(latest);
    };
    document.addEventListener('pointermove', onMove);
    document.addEventListener('pointerup', onUp);
    document.body.style.cursor = 'col-resize';
    document.body.style.userSelect = 'none';
  };
  const resetSplit = () => {
    setSplitPct(DIFF_SPLIT_DEFAULT);
    persistDiffSplit(DIFF_SPLIT_DEFAULT);
  };
  const nudgeSplit = (deltaPct: number) => {
    setSplitPct((prev) => {
      const next = clampDiffSplit(prev + deltaPct);
      persistDiffSplit(next);
      return next;
    });
  };
  /** 防串台 epoch（ConfigDiffDrawer ignoreEpochRef 同范式）：换目标/重取时作废在途回包。 */
  const fetchEpochRef = useRef(0);

  const createMode = target?.mode === 'create';

  const loadRemote = useCallback(async (tgt: ConfigEditTarget, opts: { resetDraft: boolean }) => {
    const epoch = fetchEpochRef.current + 1;
    fetchEpochRef.current = epoch;
    setRemoteLoading(true);
    setRemoteFailed(false);
    try {
      const result = await getConfigContent({
        namespaceId: tgt.namespaceId,
        group: tgt.group,
        dataId: tgt.dataId,
      });
      if (fetchEpochRef.current !== epoch) {
        return;
      }
      setRemote(createRemoteSnapshot(result.content.content, result.etag));
      setRemoteMeta(result.content);
      if (opts.resetDraft) {
        setDraft(tgt.seedDraft ?? result.content.content);
      }
    } catch {
      if (fetchEpochRef.current !== epoch) {
        return;
      }
      setRemote(null);
      setRemoteMeta(null);
      setRemoteFailed(true);
    } finally {
      if (fetchEpochRef.current === epoch) {
        setRemoteLoading(false);
      }
    }
  }, []);

  /*
   * 打开/换目标：整体重置会话态并拉原文 + ETag（草稿随之重建——seedDraft 场景以
   * 历史原文为初值，diff 基准仍是远端现行版）。依赖 target 引用（页面层每次打开都
   * set 新对象）；关抽屉不重置——草稿留在组件内存里，KeepAlive 切页签回来还在。
   * 新建模式不拉远端（远端本来就没有）：快照 = 空内容 + CREATE 哨兵 etag。
   */
  useEffect(() => {
    if (!open || !target) {
      return;
    }
    setDraft('');
    setDiffOpen(false);
    setConfirmOpen(false);
    setPublishing(false);
    setBlockNotice(null);
    setFocusLine(null);
    setNeedle('');
    setHitIndex(0);
    setRemote(null);
    setRemoteMeta(null);
    // 蓝本新建（波9 W-F2b）：页面可用 target 坐标预填表单（普通新建=空白初值；
    // dataId 接口必填 string，空白新建页面传 ''，无 ?? 兜底必要）。
    setCreateDataId(target.dataId);
    setCreateGroup(target.group || 'DEFAULT_GROUP');
    setCreateFormat(target.format || 'properties');
    // 灰度区随会话重置（上一轮的 IP 列表不带进下一份配置——灰度目标 IP 是逐配置决策）
    setBetaEnabled(false);
    setBetaTags([]);
    if (target.mode === 'create') {
      // 新建：远端快照 = 空内容 + CREATE 哨兵（diff 语义 = 全部新增行）。
      // 蓝本场景 seedDraft = 页面从源环境 fetch 的原文（绝不用显示层可能 masked 的
      // 内容 seed——红线见 openBlueprintCreate）；seedMasked 语义复用：蓝本取回仍是
      // 掩码时走既有禁发兜底，掩码写回线上判例不分回滚/蓝本。
      setDraft(target.seedDraft ?? '');
      setRemote(createRemoteSnapshot('', BASE_MD5_CREATE));
      setRemoteMeta(null);
      return;
    }
    void loadRemote(target, { resetDraft: true });
    // eslint-disable-next-line react-hooks/exhaustive-deps -- 依赖打开动作（open 翻 true）+ 目标引用，loadRemote 是无依赖稳定引用
  }, [open, target, loadRemote]);

  /*
   * 写侧预判（2026-11-21 写侧闭环）：打开即按命名空间属性示警——public 恒禁/生产
   * 默认禁不再「撞 403 才知道」。预判与发布失败文案（publishBlockNotice）分层：
   * 这里是提前示警（Alert 常驻），发布被拒仍会有各自的 blockNotice。
   */
  const precheck = useMemo(() => (target ? writePrecheckNotice({
    namespaceIsPublic: target.namespaceIsPublic === true,
    namespaceIsProduction: target.namespaceIsProduction === true,
  }) : null), [target]);

  /* ── 派生态（全部 memo：textarea 每键重渲只算必须算的） ── */

  const effectiveDataId = createMode ? createDataId.trim() : (target?.dataId ?? '');
  const effectiveGroup = createMode ? createGroup.trim() : (target?.group ?? '');
  const format = createMode ? createFormat : (remoteMeta?.format ?? target?.format ?? '');
  const issues = useMemo(
    () => validateConfigContent(draft, format),
    [draft, format],
  );
  const errorCount = useMemo(() => issues.filter((issue) => issue.level === 'error').length, [issues]);
  const warnCount = useMemo(() => issues.filter((issue) => issue.level === 'warn').length, [issues]);
  /** 行号 → 最高问题级别（校验面板行号槽标色 + 编辑器行号槽标色同一张表）。 */
  const lineTopIssue = useMemo(() => {
    const rank: Record<ContentIssueLevel, number> = { error: 0, warn: 1, info: 2 };
    const map = new Map<number, ContentIssueLevel>();
    for (const issue of issues) {
      const prev = map.get(issue.line);
      if (!prev || rank[issue.level] < rank[prev]) {
        map.set(issue.line, issue.level);
      }
    }
    return map;
  }, [issues]);
  const draftLines = useMemo(() => draft.split('\n'), [draft]);
  /** 超大配置降级：行数超限时 overlay 关闭分色只留问题行背景（编辑手感优先，容器 title 说明）。 */
  const overlayDegraded = draftLines.length > EDITOR_OVERLAY_MAX_LINES;
  const changed = remote ? contentChanged(draft, remote.content) : false;
  const diffLines = useMemo(
    () => (remote ? diffDraftAgainstRemote(remote.content, draft) : []),
    [remote, draft],
  );
  const diffSummary = useMemo(() => summarizeDraftDiff(diffLines), [diffLines]);
  const step = resolvePublishStep({ diffOpen, confirmOpen });
  /** 草稿检索的命中行号表（大小写不敏感子串；空词无命中）。 */
  const hitLines = useMemo(() => {
    const lowered = needle.trim().toLowerCase();
    if (!lowered) {
      return [] as number[];
    }
    const hits: number[] = [];
    draftLines.forEach((line, index) => {
      if (line.toLowerCase().includes(lowered)) {
        hits.push(index + 1);
      }
    });
    return hits;
  }, [needle, draftLines]);

  /*
   * 发布禁发判据（disabled 的每一项都要能在界面上找到对应说明，不许静默灰）：
   * - masked/truncated：原文被脱敏/截断，发布会把掩码/半截内容写回线上
   *   （seedMasked：回滚草稿本身来自脱敏历史版，同判例）；
   * - !changed：内容未变；
   * - 校验门：有 error 级问题（canPublish，configPublishFlow 单测钉住）；
   * - 新建模式：坐标三件不全（dataId 空/扩展名无法自推 type 时不发）。
   */
  const publishLockedByMeta = remoteMeta?.masked === true || remoteMeta?.truncated === true
    || target?.seedMasked === true;
  const gateBlocked = !canPublish(issues);
  const createIncomplete = createMode && (!effectiveDataId || !effectiveGroup);
  // ── 灰度派生态（2026-11-22 betaIps 全链）────────────────────────────────
  // 红线置灰判据单源在 configPublishFlow.betaGateBlocked（与服务端守卫同判据）；
  // IP 列表裁决单源在 verdictBetaIps（trim/去重/IPv4/上限 20，有单测）。
  const betaBlockedReason = betaGateBlocked({
    namespaceIsPublic: target?.namespaceIsPublic === true,
    namespaceIsProduction: target?.namespaceIsProduction === true,
  }) ?? (createMode ? '新建模式不支持灰度——beta 只落灰度侧、正式侧仍不存在；先正式建出来再灰度' : null);
  const betaVerdict = useMemo(() => verdictBetaIps(betaTags), [betaTags]);
  /** 灰度生效态：勾选了且没被红线/形态拦住（发布按钮文案与 body 透传都看它）。 */
  const betaActive = betaEnabled && betaBlockedReason === null;
  const betaIncomplete = betaActive && !betaVerdict.ok;
  // 校验门 + 内容未变合并走 canEnterPublishConfirm（configPublishFlow 单测钉住的守卫，
  // 与确认弹层的语义同源——不会出现「按钮亮着、确认层又被拦」的两张皮）
  const gate = canEnterPublishConfirm({ contentChanged: changed, issues });
  const publishDisabled = publishing || remoteLoading || !remote || publishLockedByMeta
    || !gate || createIncomplete || betaIncomplete;

  /* ── 行跳转（校验面板点击 → textarea 定位选中该行） ── */

  const jumpToLine = useCallback((lineNo: number) => {
    const textarea = textareaRef.current;
    if (!textarea || lineNo < 1) {
      return;
    }
    const lines = draft.split('\n');
    if (lineNo > lines.length) {
      return;
    }
    let offset = 0;
    for (let i = 0; i < lineNo - 1; i += 1) {
      offset += lines[i].length + 1;
    }
    textarea.focus();
    textarea.setSelectionRange(offset, offset + (lines[lineNo - 1]?.length ?? 0));
    // 滚到目标行落在视口上 1/3 处（行高钉死 EDITOR_LINE_HEIGHT，不读 computedStyle）
    textarea.scrollTop = Math.max(0, (lineNo - 1) * EDITOR_LINE_HEIGHT - textarea.clientHeight / 3);
    setFocusLine(lineNo);
    window.setTimeout(() => setFocusLine(null), 1600);
  }, [draft]);

  /* ── Tab 键插两空格（不逃焦点）+ 草稿检索跳转 ── */

  const handleEditorKeyDown = useCallback((event: React.KeyboardEvent<HTMLTextAreaElement>) => {
    if (event.key !== 'Tab') {
      return;
    }
    // Tab 在 textarea 的默认行为是「焦点逃出编辑区」——写配置时按 Tab 是想缩进。
    // 拦下并插两个空格（配置缩进语言惯例 2 空格；不插 \t——校验器把 tab 缩进列为 warn）。
    event.preventDefault();
    const textarea = event.currentTarget;
    const { selectionStart, selectionEnd } = textarea;
    const next = `${draft.slice(0, selectionStart)}  ${draft.slice(selectionEnd)}`;
    setDraft(next);
    // 恢复光标到插入内容之后（异步等 setDraft 生效再设 selection）
    window.requestAnimationFrame(() => {
      textarea.setSelectionRange(selectionStart + 2, selectionStart + 2);
    });
  }, [draft]);

  const jumpHit = useCallback((step: number) => {
    if (!hitLines.length) {
      return;
    }
    const next = ((hitIndex + step) % hitLines.length + hitLines.length) % hitLines.length;
    setHitIndex(next);
    jumpToLine(hitLines[next]);
  }, [hitLines, hitIndex, jumpToLine]);

  /* ── 格式化（properties 排序 / json 美化；yaml 如实不支持） ── */

  const applyFormat = useCallback(() => {
    const outcome = formatConfigContent(draft, format);
    if (!outcome) {
      notify('该格式不自动格式化（yaml 的缩进语义机器重排易破坏内容）', { tone: 'info' });
      return;
    }
    setDraft(outcome.content);
    notify(outcome.label, { tone: 'success' });
  }, [draft, format]);

  /*
   * 单文件导入（2026-11-21 波10 W-F3）：读本地文件文本入草稿编辑器。刻意只入编辑器
   * 不直接发布——导入的内容同样要过「diff 预览 + 校验门 + baseMd5 CAS」全链（后端
   * 零改动，与手敲/粘贴完全同一待遇）。导入会替换当前草稿（有意动作，title 已说明；
   * 关闭时的草稿保护弹层仍兜底「未发布修改」场景）。读失败如实 notify，不静默。
   */
  const handleImportFile = useCallback(async (file: File | undefined) => {
    if (!file) {
      return;
    }
    try {
      const text = await file.text();
      setDraft(text);
      notify(`已导入 ${file.name}（${text.length} 字符）入草稿——发布仍需走对比与校验门`);
    } catch {
      notify('文件读取失败（可能已被移动或无权限），草稿未改动', { tone: 'warning' });
    }
  }, []);

  /** 折行开关：翻转即持久化（'1'/'0' 载荷，railCollapsed 同款）。 */
  const toggleWrapDraft = useCallback(() => {
    setWrapDraft((current) => {
      const next = !current;
      consolePrefsStorage.setItem(EDIT_WRAP_PREF_KEY, next ? '1' : '0');
      return next;
    });
  }, []);

  /* ── 发布（第四步：受控发布） ── */

  const doPublish = useCallback(async () => {
    if (!target || !remote || !effectiveDataId) {
      return;
    }
    // 灰度形态守卫的双保险：按钮已按 betaIncomplete 置灰，这里再拦一次（防确认弹层
    // 打开期间 tags 被改坏的竞态）——绝不带着非法 betaIps 发请求。
    if (betaActive && !betaVerdict.ok) {
      setConfirmOpen(false);
      return;
    }
    setPublishing(true);
    try {
      const receipt = await publishConfig({
        namespaceId: target.namespaceId,
        group: effectiveGroup,
        dataId: effectiveDataId,
        content: draft,
        // 新建模式发 CREATE 哨兵（服务端跳过 CAS 直发）；编辑模式发 ETag 乐观锁
        baseMd5: createMode ? BASE_MD5_CREATE : remote.etag,
        // 灰度（beta）发布：verdictBetaIps 裁决后的合法 IP 列表（trim+去重）；正式发布
        // 不携带该字段。服务端守卫链对灰度同样生效，审计 reason_code=PUBLISH_BETA。
        ...(betaActive ? { betaIps: betaVerdict.valid.join(',') } : {}),
      });
      notify(`已${createMode ? '新建' : betaActive ? '灰度发布' : '发布'} ${receipt.dataId}${receipt.md5 ? `（md5 ${receipt.md5}）` : ''}${betaActive ? `（灰度到 ${betaVerdict.valid.length} 个 IP，正式内容未动）` : ''}`);
      onPublished();
      onClose();
    } catch (error) {
      // 失败分类走 api 判别（isPublishConflict/isProductionPublishForbidden/
      // isPublicWriteForbidden），文案归一走纯函数 publishBlockNotice——409 给重取出口、
      // 403 分「public 红线（无开关）」与「生产默认拒（找宿主开配置）」两种人话，
      // 不让任何一种被伪装成「网络异常请重试」。
      if (isPublishConflict(error)) {
        setBlockNotice(publishBlockNotice('PUBLISH_CONFLICT'));
      } else if (isMaskedConfigWriteForbidden(error)) {
        setBlockNotice(publishBlockNotice('MASKED_CONFIG_WRITE_FORBIDDEN'));
      } else if (isPublicWriteForbidden(error)) {
        setBlockNotice(publishBlockNotice('PUBLIC_WRITE_FORBIDDEN'));
      } else if (isProductionPublishForbidden(error)) {
        setBlockNotice(publishBlockNotice('PRODUCTION_PUBLISH_FORBIDDEN'));
      } else {
        setBlockNotice(publishBlockNotice(null));
      }
      setConfirmOpen(false);
    } finally {
      setPublishing(false);
    }
  }, [target, remote, draft, createMode, effectiveDataId, effectiveGroup, betaActive, betaVerdict, onPublished, onClose]);

  /** 409 冲突后的「重新拉取远端」：重取原文 + 新 ETag；草稿保留，重开对比让人再看一眼再发。 */
  const refetchRemoteKeepDraft = useCallback(() => {
    if (!target) {
      return;
    }
    setBlockNotice(null);
    void loadRemote(target, { resetDraft: false }).then(() => {
      notify('已重新拉取远端最新内容；草稿已保留，请再对比一次差异后发布', { tone: 'info' });
      setDiffOpen(true);
    });
  }, [target, loadRemote]);

  /*
   * 草稿保护（2026-11-21 写侧闭环 → 2026-12-07 统一走 confirmAction）：关闭前判「有未发布修改」。
   * changed 含 seedDraft 回滚场景（回滚草稿 ≠ 远端现行版，天然算 changed）。发布中不允许关（请求在飞）。
   */
  const requestClose = useCallback(() => {
    if (publishing || closeGuardBusyRef.current) {
      return;
    }
    if (changed && !confirmOpen) {
      closeGuardBusyRef.current = true;
      void confirmAction({
        title: '有未发布修改',
        content: (
          <Typography.Text>
            草稿与远端（或新建初值）不一致——关闭后草稿将丢弃（草稿只在内存中，不落盘）。
            {target?.seedDraft !== undefined
              ? target.mode === 'create' ? ' 本次草稿来自其它环境蓝本。' : ' 本次草稿来自历史版本回滚。'
              : ''}
          </Typography.Text>
        ),
        okText: '放弃修改并关闭',
        cancelText: '继续编辑',
        danger: true,
        focusCancel: true,
      }).then((confirmed) => {
        if (confirmed) {
          onClose();
        }
      }).finally(() => {
        closeGuardBusyRef.current = false;
      });
      return;
    }
    onClose();
  }, [publishing, changed, confirmOpen, onClose, target]);

  /*
   * 发布确认（2026-12-07 统一走 confirmAction）：confirmOpen 布尔继续参与 resolvePublishStep，
   * 弹层内嵌 PublishRefHealthSummary 懒拉引用资源健康摘要，onConfirm 期间锁定取消/ESC/遮罩。
   */
  const openPublishConfirm = useCallback(() => {
    if (confirmOpen || publishDisabled) {
      return;
    }
    setConfirmOpen(true);
    void confirmAction({
      title: `${createMode ? '新建' : betaActive ? '灰度发布' : '发布'} ${effectiveDataId} 到 ${target?.namespaceId ?? ''}？`,
      okText: betaActive ? '确认灰度发布' : '确认发布',
      cancelText: '取消',
      focusCancel: true,
      content: (
        <Space direction="vertical" size={6}>
          <Typography.Text>
            分组 <Typography.Text code>{effectiveGroup || 'DEFAULT_GROUP'}</Typography.Text>
            ，变更 +{diffSummary.added} −{diffSummary.removed} ~{diffSummary.changed}。
          </Typography.Text>
          <PublishRefHealthSummary target={target} createMode={createMode} />
          <Typography.Text type="secondary" style={{ fontSize: 12 }}>
            {createMode
              ? '携带 CREATE 哨兵新建：若远端已存在同名配置，服务端会拒绝（409），不会覆盖。'
              : remote?.etag && remote.etag !== BASE_MD5_CREATE
                ? '携带乐观锁 baseMd5 发布：若远端在你看完对比之后又被人改过，服务端会拒绝（409），草稿保留。'
                : '当前网关未返回 ETag，发布不带乐观锁。'}
          </Typography.Text>
          <Typography.Text type="warning" style={{ fontSize: 12 }}>
            {betaActive
              ? `灰度只推送到 ${betaVerdict.valid.length} 个指定 IP（${betaVerdict.valid.join('、')}），正式内容不动——请再确认对比预览里的每一处变更都是有意的。`
              : '发布后立即对全部监听客户端生效——请再确认对比预览里的每一处变更都是有意的。'}
          </Typography.Text>
        </Space>
      ),
      onConfirm: () => doPublish(),
    }).finally(() => {
      setConfirmOpen(false);
    });
  }, [
    confirmOpen, publishDisabled, createMode, betaActive, effectiveDataId,
    target, effectiveGroup, diffSummary, remote, betaVerdict, doPublish,
  ]);

  const stepName = step === 'edit' ? '① 草稿' : step === 'preview' ? '② 对比预览' : '④ 受控发布';

  return (
    <ConsoleDrawer
      rootClassName="infra-console-layer"
      open={open}
      onClose={requestClose}
      storageKey="infra.config.editDrawer.width.v1"
      defaultWidth="min(960px, 100vw)"
      destroyOnHidden
      title={createMode
        ? `新建配置 · ${target?.namespaceId ?? ''}`
        : target ? `编辑 ${target.dataId}` : '编辑配置'}
      extra={(
        <Space size={8} wrap>
          <Typography.Text type="secondary" style={{ fontSize: 12 }}>{stepName}</Typography.Text>
          <Button
            size="small"
            type={diffOpen ? 'primary' : 'default'}
            onClick={() => setDiffOpen((prev) => !prev)}
            aria-pressed={diffOpen}
            disabled={!remote || remoteLoading}
            title="left=当前持有的远端原文快照，right=草稿；行级 +/- 分色"
          >
            与远端对比{changed ? `（+${diffSummary.added} −${diffSummary.removed} ~${diffSummary.changed}）` : ''}
          </Button>
          <Button
            size="small"
            disabled={!isFormatSupported(format)}
            onClick={applyFormat}
            title={isFormatSupported(format)
              ? 'properties 按 key 排序 / JSON 美化（2 空格缩进）；操作可由后续编辑或关闭放弃'
              : 'yaml 等格式不自动格式化——缩进语义机器重排易破坏内容'}
          >
            格式化
          </Button>
          <Button
            size="small"
            type="primary"
            disabled={publishDisabled}
            title={
              betaIncomplete ? `灰度发布不可用：${betaVerdict.reason ?? 'IP 列表未就绪'}`
                : createIncomplete ? '补全新建坐标（Data ID / 分组）后可发布'
                : gateBlocked ? '校验门：有 error 级问题，修完再发'
                  : publishLockedByMeta
                    ? (remoteMeta?.masked === true || target?.seedMasked === true
                      ? '含已脱敏密钥 · 控制台锁定只读（防 ****** 覆盖或误删真实凭据）'
                      : '原文被服务端截断，禁止从这里发布（会把半截内容写回线上）')
                    : !changed ? '内容未变化' : createMode ? '受控发布：CREATE 哨兵新建（远端已存在会 409 拒绝）'
                      : betaActive ? `受控灰度发布：仅推送到 ${betaVerdict.valid.length} 个指定 IP，正式内容不动（携带乐观锁 baseMd5）`
                        : '受控发布：确认后携带乐观锁 baseMd5 发布'
            }
            onClick={openPublishConfirm}
          >
            {betaActive ? '灰度发布（仅指定实例）…' : '正式发布…'}
          </Button>
        </Space>
      )}
    >

      {remoteLoading ? <PanelSkeleton rows={10} /> : null}

      {!remoteLoading && remoteFailed && !createMode ? (
        <LoadFailureAlert
          title="原文拉取失败"
          description={(
            <>
              <Typography.Text>没拿到远端原文就没有对比基准，编辑无从谈起。</Typography.Text>
              <div style={{ marginTop: 8 }}>
                <Button size="small" onClick={() => target && void loadRemote(target, { resetDraft: true })}>重试</Button>
              </div>
            </>
          )}
        />
      ) : null}

      {precheck ? (
        <Alert
          type={target?.namespaceIsPublic ? 'error' : 'warning'}
          showIcon
          style={{ marginBottom: 12 }}
          message={precheck.title}
          description={(
            <Typography.Text style={{ fontSize: 12 }}>{precheck.description}</Typography.Text>
          )}
        />
      ) : null}

      {blockNotice ? (
        <Alert
          type="warning"
          showIcon
          style={{ marginBottom: 12 }}
          message={blockNotice.title}
          description={(
            <>
              <Typography.Text style={{ fontSize: 12 }}>{blockNotice.description}</Typography.Text>
              {blockNotice.refetchable ? (
                <div style={{ marginTop: 8 }}>
                  <Button size="small" onClick={refetchRemoteKeepDraft}>重新拉取远端</Button>
                </div>
              ) : null}
            </>
          )}
        />
      ) : null}

      {publishLockedByMeta ? (() => {
        const maskedMeta = resolveMaskedConfigBadge({
          masked: remoteMeta?.masked === true || target?.seedMasked === true,
          isProduction: target?.namespaceIsProduction,
        });
        return (
          <Alert
            type="warning"
            showIcon
            style={{ marginBottom: 12 }}
            message={maskedMeta ? maskedMeta.alertTitle : '原文被服务端截断，本编辑器已禁发'}
            description={maskedMeta
              ? '含已脱敏密钥 · 控制台锁定只读（防 ****** 覆盖或误删真实凭据）。当前配置包含服务端打码的 ****** 密钥，禁止经由编辑器写回，请到数据面控制台或通过安全流水线变更此配置。'
              : '半截原文一旦发布，会把残文当作新版本写回线上。请到数据面控制台或 MCP 通道处理这份配置。'}
          />
        );
      })() : null}

      {!remoteLoading && (!remoteFailed || createMode) && remote ? (
        <>
          {/*
            草稿持有裁决的界面说明（常驻小字）：草稿只在内存（KeepAlive 切页签保留），
            刷新即丢——因为配置原文可能含口令，刻意不落任何浏览器存储。
          */}
          <Typography.Text type="secondary" style={{ fontSize: 12, display: 'block', marginBottom: 8 }}>
            草稿仅保存在内存中（切页签不丢，刷新页面即丢）——配置原文可能含口令，刻意不写入任何浏览器存储。
            {createMode
              ? ' 新建语义：发布携带 CREATE 哨兵（远端已存在同名配置会被拒绝）。'
              : remote.etag && remote.etag !== BASE_MD5_CREATE
                ? ` 乐观锁基准：拉取于 ${formatClock(remote.fetchedAtEpochMs)} 的版本。`
                : ' 当前网关未返回 ETag，发布不带乐观锁。'}
          </Typography.Text>

          {createMode ? (
            <div style={{ display: 'flex', gap: 8, flexWrap: 'wrap', marginBottom: 8 }} data-testid="cc-create-form">
              <Input
                allowClear
                placeholder="Data ID（如 order-service.properties）"
                aria-label="新建配置的 Data ID"
                value={createDataId}
                onChange={(event) => setCreateDataId(event.target.value)}
                style={{ width: 'min(320px, 60vw)' }}
              />
              <Input
                placeholder="分组（默认 DEFAULT_GROUP）"
                aria-label="新建配置的分组"
                value={createGroup}
                onChange={(event) => setCreateGroup(event.target.value)}
                style={{ width: 'min(200px, 40vw)' }}
              />
              <Select
                aria-label="新建配置的格式"
                value={createFormat}
                onChange={setCreateFormat}
                style={{ width: 128 }}
                options={[
                  { value: 'properties', label: 'properties' },
                  { value: 'yaml', label: 'yaml' },
                  { value: 'json', label: 'json' },
                  { value: 'text', label: 'text' },
                ]}
              />
            </div>
          ) : null}

          {diffOpen ? (
            <>
            <div
              className="config-center-diff"
              data-testid="cc-edit-diff"
              style={{ marginBottom: 12, '--cc-diff-left': `${splitPct}fr`, '--cc-diff-right': `${100 - splitPct}fr`, '--diff-split-pct': String(splitPct) } as React.CSSProperties}
              ref={diffBoxRef}
            >
              {/* 左右列宽拖拽手柄（2026-11-22）：与 ConfigDiffDrawer 同构同键，见上方 splitPct 注释 */}
                            <SplitterHandle
                className="cc-diff-split-handle"
                label="拖拽调整对比左右列宽，双击恢复各半"
                title="拖拽调整左右列宽；双击恢复 50/50；方向键微调"
                value={splitPct}
                min={DIFF_SPLIT_MIN}
                max={DIFF_SPLIT_MAX}
                style={{ left: 'calc(44px + (100% - 88px) * var(--diff-split-pct, 50) / 100 - 4px)' }}
                testId="cc-diff-split-handle"
                onPointerDown={startSplitResize}
                onDoubleClick={resetSplit}
                onKeyDown={(event) => {
                  const step = event.shiftKey ? 16 : 4;
                  if (event.key === 'ArrowLeft') {
                    event.preventDefault();
                    nudgeSplit(-step);
                  } else if (event.key === 'ArrowRight') {
                    event.preventDefault();
                    nudgeSplit(step);
                  } else if (event.key === 'Home') {
                    event.preventDefault();
                    resetSplit();
                  }
                }}
              />
              <div className="config-center-diff-head">
                <span>{createMode ? '远端（空 · 新建）' : `远端快照 · ${target?.namespaceId}`}</span>
                <span>草稿</span>
              </div>
              <div
                className="config-center-diff-body"
                style={{ maxHeight: diffExpanded ? EDIT_DIFF_MAX_EXPANDED : EDIT_DIFF_MAX_COLLAPSED }}
                data-testid="cc-edit-diff-body"
              >
                {diffSummary.identical ? (
                  <div className="config-center-diff-row is-equal">
                    <span className="config-center-diff-num" />
                    <span className="config-center-diff-cell">草稿与远端快照一致</span>
                    <span className="config-center-diff-num" />
                    <span className="config-center-diff-cell" />
                  </div>
                ) : diffLines.map((line, index) => (
                  <div
                    key={`${line.leftNumber}-${line.rightNumber}-${index}`}
                    className={`config-center-diff-row is-${line.kind.toLowerCase()}`}
                  >
                    <span className="config-center-diff-num">{line.leftNumber || ''}</span>
                    <span className="config-center-diff-cell">{line.left ?? ''}</span>
                    <span className="config-center-diff-num">{line.rightNumber || ''}</span>
                    <span className="config-center-diff-cell">{line.right ?? ''}</span>
                  </div>
                ))}
              </div>
            </div>
            {/*
              展开/收起出口（2026-11-22；2026-11-22 波15 W-B3 形态归一）：与同抽屉校验门
              cc-edit-issues-expand 统一为范式 A——差异摘要句 + 内联下划线小字钮（旧形态是
              块级 100% 宽 + borderTop 的另一套展开钮语言，同抽屉两套并存已归一）。
              出口在 maxHeight 内滚容器（diff-body）之外、常驻视野（McpAccessPage 同判例），
              「展开对比/收起对比」专有名词保留。
            */}
            {!diffSummary.identical ? (
              <Typography.Text type="secondary" style={{ fontSize: 12, display: 'block', marginBottom: 8 }}>
                差异 +{diffSummary.added} −{diffSummary.removed} ~{diffSummary.changed}
                {' '}
                <button
                  type="button"
                  data-testid="cc-edit-diff-expand"
                  aria-expanded={diffExpanded}
                  onClick={toggleDiffExpanded}
                  title={diffExpanded ? '收起对比预览，回到首屏高度' : '展开对比预览（约三倍高，抽屉内滚动）'}
                  style={{ border: 0, background: 'transparent', cursor: 'pointer', padding: '0 2px', fontSize: 12, color: 'var(--qh-text-secondary)', textDecoration: 'underline' }}
                >
                  {diffExpanded ? '收起对比 ‹' : '展开对比 ›'}
                </button>
              </Typography.Text>
            ) : null}
            </>
          ) : null}

          {/*
            草稿检索（2026-11-21 写侧闭环，复用 InlineSearch 组件——ConfigContentDrawer
            同一形态语言）：命中行号可跳转（textarea 选中该行），命中计数「第 n/m 处」。
          */}
          <SearchInput
            value={needle}
            onChange={(next) => {
              setNeedle(next);
              setHitIndex(0);
            }}
            ariaLabel="在草稿里检索"
            placeholder="在草稿里搜 key / 值"
            width={200}
            marginBottom={8}
            extra={needle.trim() ? (
              <Space size={2}>
                <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                  {hitLines.length ? `${hitIndex + 1}/${hitLines.length}` : '无命中'}
                </Typography.Text>
                <Button size="small" type="text" disabled={!hitLines.length} onClick={() => jumpHit(-1)} aria-label="上一个命中">‹</Button>
                <Button size="small" type="text" disabled={!hitLines.length} onClick={() => jumpHit(1)} aria-label="下一个命中">›</Button>
              </Space>
            ) : undefined}
          />

          {/*
            编辑区工具行（2026-11-21 波10 W-F3）：导入文件 + 折行开关。导入读本地文件
            文本**入草稿**（不直接发布——后续仍走 diff+校验门+CAS 全链，后端零改动）；
            折行开关对照查看器 wrapLines 的偏好语言（localStorage 持久化，键已登记
            prefsKeys）。两个都是小动作按钮，text 档不抢「发布…」的主行动视线。
          */}
          <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: 8 }} data-testid="cc-edit-toolbar">
            <input
              ref={importFileRef}
              type="file"
              accept=".properties,.yml,.yaml,.json,.txt"
              hidden
              aria-hidden="true"
              tabIndex={-1}
              onChange={(event) => {
                void handleImportFile(event.target.files?.[0]);
                // 清空值：同一文件可重复导入（onChange 按 value 变化触发）
                event.target.value = '';
              }}
            />
            <Button
              size="small"
              onClick={() => importFileRef.current?.click()}
              title="从本地文件读入草稿（.properties/.yml/.yaml/.json/.txt）——只入编辑器不直接发布，仍需走对比与校验门；导入会替换当前草稿"
            >
              导入文件…
            </Button>
            <Button
              size="small"
              type="text"
              aria-pressed={wrapDraft}
              onClick={toggleWrapDraft}
              title={wrapDraft
                ? '关闭软换行：长行恢复横向滚动，行号槽恢复显示'
                : '开启软换行：长行在窗口边界折行显示（行高不变；折行下行号槽收起——textarea 折行中行号无法与视觉行对齐）'}
            >
              {wrapDraft ? '关闭软换行' : '开启软换行'}
            </Button>
          </div>

          {/*
            编辑器主体（2026-11-22 起三层）：自绘「行号槽 + overlay 分色垫底层 + 等宽
            textarea」（不引重编辑器——写路径改的常是几行键值，编辑器能力只需要等宽/
            行号/语法分色/滚动同步）。行号槽复用查看器 renderLineNoSlot 的形态语言
            （问题行按最高级别标色）但独立实现：查看器的行号渲染在 pre 原文里，这里是
            textarea 旁的 gutter，滚动同步靠 onScroll。overlay 垫底层（EditorHighlightOverlay）
            与 textarea 几何同构（editorSharedGeometry 同源生成两侧样式 + 滚动/滚动条宽
            同步，详见该文件头注释）：textarea 文字透明、光标保留，行为仍是 textarea
            原生——草稿/Tab/校验门/diff/导入/格式化全不动。IME 合成中（composing）
            文字恢复不透明 + overlay 收起，拼音草稿不与分色旧文叠影。超大配置
            （>EDITOR_OVERLAY_MAX_LINES 行）overlay 自动降级不分色（容器 title 说明）。
            折行态（wrapDraft）：textarea wrap="soft" + pre-wrap（行高不变——
            EDITOR_LINE_HEIGHT 恒钉，overlay 同步切 pre-wrap），行号槽收起（textarea
            折行中行号无法与视觉行逐行对齐，错位比缺席更误导；校验面板的行号跳转仍
            可用，滚动定位按逻辑行估算，长行折叠处会有偏差——折行模式的已知取舍）。
          */}
          <div
            style={{ display: 'flex', border: '1px solid var(--qh-border-secondary)', borderRadius: 'var(--infra-radius-md)', background: 'var(--qh-bg-code)' }}
            title={overlayDegraded
              ? `配置超过 ${EDITOR_OVERLAY_MAX_LINES} 行，已关闭语法分色（校验问题行底色与全部发布闸门不受影响）`
              : undefined}
          >
            {wrapDraft ? null : (
              <pre
                ref={gutterRef}
                aria-hidden="true"
                style={{ margin: 0, padding: '8px 6px 8px 0', width: 52, textAlign: 'right', overflow: 'hidden', flexShrink: 0, borderRight: '1px solid var(--qh-border-secondary)', fontFamily: 'var(--qh-mono)', fontSize: 12, lineHeight: `${EDITOR_LINE_HEIGHT}px`, color: 'var(--qh-text-tertiary)', userSelect: 'none', fontVariantNumeric: 'tabular-nums' }}
              >
                {draftLines.map((_, index) => renderGutterSlot(index + 1, lineTopIssue.get(index + 1), focusLine === index + 1))}
              </pre>
            )}
            <div style={{ position: 'relative', flex: 1, minWidth: 0 }} data-testid="cc-edit-editor">
              <EditorHighlightOverlay
                draft={draft}
                format={format}
                lineIssues={lineTopIssue}
                wrap={wrapDraft}
                hidden={composing}
                textareaRef={textareaRef}
              />
              <textarea
                ref={textareaRef}
                value={draft}
                onChange={(event) => setDraft(event.target.value)}
                onKeyDown={handleEditorKeyDown}
                onCompositionStart={() => setComposing(true)}
                onCompositionEnd={() => setComposing(false)}
                onScroll={(event) => {
                  if (gutterRef.current) {
                    gutterRef.current.scrollTop = event.currentTarget.scrollTop;
                  }
                }}
                spellCheck={false}
                wrap={wrapDraft ? 'soft' : 'off'}
                aria-label={`${effectiveDataId || '新配置'} 草稿编辑区`}
                className={`cc-edit-area${composing ? ' is-composing' : ''}`}
                style={{ ...editorSharedGeometry(wrapDraft), position: 'relative', display: 'block', width: '100%', minHeight: 320, outline: 'none', resize: 'vertical', background: 'transparent', overflowX: wrapDraft ? 'hidden' : 'auto', caretColor: 'var(--qh-primary)' }}
              />
            </div>
          </div>

          {/*
            灰度（beta）发布区（2026-11-22 betaIps 全链）：Checkbox 折叠——勾选后展开
            IP tags 输入（逗号/回车成 tag，verdictBetaIps 实时裁决）。红线（public/
            生产，判据 betaGateBlocked 与服务端守卫同源）与新建模式直接置灰勾选框
            （title 说明原因，不许静默灰）；发布按钮文案/确认弹层按 betaActive 区分。
          */}
          <div style={{ marginTop: 12 }} data-testid="cc-beta-publish-section">
            <Checkbox
              checked={betaEnabled}
              disabled={betaBlockedReason !== null}
              onChange={(event) => setBetaEnabled(event.target.checked)}
            >
              <Typography.Text
                type={betaBlockedReason ? 'danger' : 'secondary'}
                style={{ fontSize: 12 }}
              >
                灰度发布（beta）
              </Typography.Text>
            </Checkbox>
            {betaEnabled && betaBlockedReason ? (
              <Typography.Text type="danger" style={{ fontSize: 12, display: 'block', marginTop: 4 }}>
                {betaBlockedReason}
              </Typography.Text>
            ) : null}
            {betaEnabled && betaBlockedReason === null ? (
              <div style={{ marginTop: 8 }}>
                <Select
                  mode="tags"
                  size="small"
                  style={{ width: 'min(480px, 100%)' }}
                  aria-label="灰度发布目标 IP 列表"
                  placeholder="输入实例 IP（IPv4 点分形态，逗号或回车添加），如 10.0.0.1"
                  value={betaTags}
                  tokenSeparators={[',', '，']}
                  onChange={(values: string[]) => setBetaTags(values)}
                  open={false}
                  suffixIcon={null}
                />
                <Typography.Text
                  type={betaVerdict.ok ? 'secondary' : 'warning'}
                  style={{ fontSize: 12, display: 'block', marginTop: 4 }}
                >
                  {betaVerdict.ok
                    ? `灰度到 ${betaVerdict.valid.length} 个 IP（上限 ${BETA_IPS_MAX}）——只有列表内实例收到本次内容，其余实例与正式内容保持不动`
                    : betaVerdict.reason}
                </Typography.Text>
              </div>
            ) : null}
          </div>

          {/*
            校验门面板（第三步）：全量问题 + 行号可点跳转。与查看器问题面板的差别
            在结论句：那边「只读不阻断」，这边明说「error 会拦住发布」——门禁语义。
          */}
          <div style={{ marginTop: 12, borderTop: '1px solid var(--infra-border)', paddingTop: 8 }}>
            <Typography.Text type="secondary" style={{ fontSize: 12 }}>
              校验门：{errorCount > 0 ? (
                <Typography.Text strong style={{ color: 'var(--qh-error)' }}>{errorCount} 个错误</Typography.Text>
              ) : '无错误'}
              {' · '}
              {warnCount} 个警告
              {' · '}
              {errorCount > 0 ? '有错误时发布被拦（warn 不拦）' : '错误清零后可发布（warn 不拦）'}
              {' · '}行号可点跳转
              {/* 全高/收起（2026-11-22）：问题多时拉满抽屉内可视区，形态照 ConfigContentDrawer 校验面板同款尾钮 */}
              {issues.length > 0 ? (
                <button
                  type="button"
                  data-testid="cc-edit-issues-expand"
                  aria-expanded={editIssuesExpanded}
                  onClick={toggleEditIssuesExpanded}
                  title={editIssuesExpanded ? '收起问题列表，回到首屏高度' : '展开问题列表至抽屉可视区高度'}
                  style={{ border: 0, background: 'transparent', cursor: 'pointer', padding: '0 2px', fontSize: 12, color: 'var(--qh-text-secondary)', textDecoration: 'underline' }}
                >
                  {editIssuesExpanded ? '收起' : '全高'}
                </button>
              ) : null}
            </Typography.Text>
            {issues.length > 0 ? (
              <div
                style={{ marginTop: 8, maxHeight: editIssuesExpanded ? EDIT_ISSUES_MAX_EXPANDED : EDIT_ISSUES_MAX_COLLAPSED, overflowY: 'auto' }}
                data-testid="cc-edit-issues-list"
              >
                {issues.map((issue, index) => (
                  <div key={`${issue.line}-${index}`} style={{ display: 'flex', gap: 8, alignItems: 'baseline', padding: '2px 0' }}>
                    <span style={{ fontSize: 12, color: issueSlotColor(issue.level) }}>
                      第 {issue.line} 行
                    </span>
                    <button
                      type="button"
                      className="cc-val-toggle"
                      onClick={() => jumpToLine(issue.line)}
                      title="跳转到该行"
                    >
                      跳转
                    </button>
                    <Typography.Text style={{ fontSize: 12 }}>{issue.message}</Typography.Text>
                    {issue.hint ? (
                      <Typography.Text type="secondary" style={{ fontSize: 12 }}>{issue.hint}</Typography.Text>
                    ) : null}
                  </div>
                ))}
              </div>
            ) : (
              <div style={{ marginTop: 8 }}>
                <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                  体检完毕，没发现问题（重复键 / 缺分隔符 / tab 缩进 / JSON 语法这类常见坑都查过一遍）
                </Typography.Text>
              </div>
            )}
          </div>
        </>
      ) : null}
    </ConsoleDrawer>
  );
}

/**
 * 发布确认框内嵌的「引用资源健康摘要」：打开确认框时才懒拉（不预取、新建模式不拉），
 * 仅提示不阻断；无引用/无权/查询失败统一降级为一行「无引用资源数据」。
 */
function PublishRefHealthSummary({
  target,
  createMode,
}: {
  target: ConfigEditTarget | null;
  createMode: boolean;
}) {
  const [refHealth, setRefHealth] = useState<{
    state: 'loading' | 'none' | 'ok';
    total: number;
    unhealthy: number;
  } | null>(null);

  useEffect(() => {
    if (!target || createMode) {
      setRefHealth({ state: 'none', total: 0, unhealthy: 0 });
      return undefined;
    }
    let cancelled = false;
    setRefHealth({ state: 'loading', total: 0, unhealthy: 0 });
    fetchConfigReferencingResources({
      namespaceId: target.namespaceId,
      group: target.group,
      dataId: target.dataId,
    }).then((result) => {
      if (cancelled) {
        return;
      }
      if (!result.accessible || result.errorCode || !result.resources.length) {
        setRefHealth({ state: 'none', total: 0, unhealthy: 0 });
        return;
      }
      const unhealthy = result.resources.filter((row) => row.locationHealth === 'BLOCKED'
        || row.locationHealth === 'DEGRADED').length;
      setRefHealth({ state: 'ok', total: result.resources.length, unhealthy });
    }).catch(() => {
      if (!cancelled) {
        setRefHealth({ state: 'none', total: 0, unhealthy: 0 });
      }
    });
    return () => {
      cancelled = true;
    };
  }, [target, createMode]);

  return (
    <Typography.Text
      type={refHealth?.state === 'ok' && refHealth.unhealthy > 0 ? 'warning' : 'secondary'}
      style={{ fontSize: 12 }}
      data-testid="cc-publish-ref-health"
    >
      {refHealth?.state === 'loading' ? '引用资源健康摘要加载中…'
        : refHealth?.state === 'ok' && refHealth.unhealthy > 0
          ? `引用资源 ${refHealth.total} 处，其中 ${refHealth.unhealthy} 处连接异常（BLOCKED/DEGRADED）——发布前请确认这些实例能拿到新配置；此处仅提示不阻断，红线仍由服务端守卫`
          : refHealth?.state === 'ok'
            ? `引用资源 ${refHealth.total} 处，连接健康无异常——此处仅提示，发布红线仍由服务端守卫`
            : '无引用资源数据（无引用/无资源读权限）——不影响发布判据，红线仍由服务端守卫'}
    </Typography.Text>
  );
}

/*
 * 编辑器行号槽（独立实现，形态语言对齐查看器 renderLineNoSlot：问题行按最高级别
 * 标色——error 红 / warn 黄 / info 青点 / 干净行灰）。全内联（查看器同款裁决：
 * 不为本刀另开 CSS 改动，样式预算零增量）；focusLine 是「跳转到达」的短暂高亮。
 */
function renderGutterSlot(
  lineNumber: number,
  level: ContentIssueLevel | undefined,
  focused: boolean,
): React.ReactNode {
  const base: React.CSSProperties = {
    display: 'block',
    paddingRight: 6,
    fontVariantNumeric: 'tabular-nums',
    ...(focused ? { background: 'var(--qh-primary-bg)', color: 'var(--qh-primary)' } : null),
  };
  if (level === 'error') {
    return <span style={{ ...base, color: 'var(--qh-error)', fontWeight: 600 }}>{lineNumber}</span>;
  }
  if (level === 'warn') {
    return <span style={{ ...base, color: 'var(--infra-warning)', fontWeight: 600 }}>{lineNumber}</span>;
  }
  if (level === 'info') {
    return <span style={base}>{lineNumber}</span>;
  }
  return <span style={base}>{lineNumber}</span>;
}

/** 校验面板行号槽的档色（与 gutter 同口径：error 红 / warn 黄 / info 中性）。 */
function issueSlotColor(level: ContentIssueLevel): string {
  if (level === 'error') {
    return 'var(--qh-error)';
  }
  if (level === 'warn') {
    return 'var(--infra-warning)';
  }
  return 'var(--qh-text-tertiary)';
}
