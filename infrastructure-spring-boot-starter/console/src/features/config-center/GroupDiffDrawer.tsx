import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { LoadFailureAlert } from '../../components/LoadFailureAlert';
import { Alert, Button, Progress, Select, Space, Typography } from 'antd';
import { diffConfig, listConfigEntries } from '../../api/configCenter';
import { ConsoleDrawer } from '../../components/ConsoleDrawer';
import { ConsoleTable, type ConsoleTableColumn } from '../../components/table/ConsoleTable';
import { EmptyState } from '../../components/EmptyState';
import SemanticTag, { type SemanticTagTone } from '../../components/SemanticTag';
import { notify } from '../../components/NoticeHost';
import { downloadText } from '../table-align/tableExport';
import { exportDateStamp } from '../../utils/datetime.ts';
import { SoftBreakText } from '../../components/SoftBreakText';
import {
  buildGroupDiffPlan,
  classifyGroupDiff,
  filterGroupDiffRows,
  resolveRightOnlyRows,
  suggestRightNamespace,
  summarizeGroupDiff,
  GROUP_DIFF_MAX_FILES,
  type GroupDiffOutcome,
  type GroupDiffRowState,
} from './groupDiff';

/**
 * 整组对比抽屉（2026-11-19）：选左右命名空间 → 逐文件调既有 diff API → 汇总表。
 *
 * <h3>为什么做成独立抽屉而不是页面态</h3>
 * 一次整组对比要持有 30 行 × 各自过程态，塞进 ConfigCenterPage（已 1800+ 行）会把
 * 页面状态区再撑大一截；抽屉自带生命周期（关闭即弃），状态天然归零。
 * 尺寸语言对齐 ConfigDiffDrawer：同一 useResizableDrawer 拖宽手柄 + 默认 1080
 * （对比类内容都吃宽度），偏好键独立（两个抽屉各记各的宽度）。
 *
 * <h3>请求量取舍</h3>
 * 开始时先各发 **1 次** configs 列表（左右 ns × group，pageSize 200 = 服务端单页上限；
 * 一个分组的文件数远够）拿到两侧文件清单，再对**左侧存在的文件**逐个调 diff API
 * （右侧 dataId 留空 = 后端自动配对，与单文件对比同一语义）；右侧独有文件**不调
 * diff**（diff 是左侧锚定的，右侧独有调了也只会回「未配对」白打一次数据面），
 * 由清单差集归并出来。总量 = 2 + 左侧文件数（≤30 截断）。
 *
 * <h3>失败隔离</h3>
 * 逐文件 catch：某一行数据面超时只落该行 error 态（带行内重试），不连坐——
 * 一个文件拉挂把整组结论废掉，等于一次网络抖动毁掉 30 次已成功的请求。
 *
 * <h3>权限与深链（首版取舍）</h3>
 * 权限对齐页面查看口径：本抽屉只复用 configs/diff 两个既有接口，权限就是
 * infra:config:view，无单独门（列表能看就能比）。对比态**不进 URL**：弹层动作是
 * 会话性的（选完即走），且一次对比 = 最多 32 个请求，做成深链会让分享链接一打开
 * 就触发请求风暴；URL 深链（cc-ns/cc-group/cc-sort）继续只承载「浏览位置」。
 */
interface GroupRow {
  dataId: string;
  origin: 'left' | 'right-candidate';
  state: GroupDiffRowState;
  outcome?: GroupDiffOutcome;
}

/** 配对方式列的展示文案（与 ConfigDiffDrawer extra 的口径一致）。 */
const PAIRING_LABEL: Record<string, string> = {
  EXACT: '同名配对',
  ENVIRONMENT_NORMALIZED: '环境归一化配对',
  MANUAL: '手动配对',
};

/**
 * 导出清单 CSV（2026-11-20 W-P2#6）：把整组对比结果落成可圈选/转发的文件——
 * 30 行差异在聊天工具里逐条念不如甩一个 CSV。所见即所导（含「只看差异」过滤后的
 * 视图）；截断事实（黄条）也导出，以 `#` 注释行附在数据末尾，不冒充数据行。
 * 列口径：组=结论分组（与 KPI 桶同词）；方向=坐标归属侧（仅右的坐标在右侧命名
 * 空间，其余行——含两侧都有/失败/过程态——坐标锚定左侧文件）；坐标三列即 Nacos
 * 定位三元组 namespace/group/dataId。
 */
const GROUP_DIFF_EXPORT_HEAD = ['组', '方向', 'namespace', 'group', 'dataId'] as const;

/** 结论态 → 「组」列文案（与 KPI 行/结论格同词，Excel 里可按中文直接筛）。 */
const EXPORT_STATE_LABEL: Record<GroupDiffRowState, string> = {
  same: '相同',
  different: '差异',
  'left-only': '仅左侧有',
  'right-only': '仅右侧有',
  error: '对比失败',
  pending: '待对比',
  running: '对比中',
};

/** RFC 4180 最小转义：与 listExport.escapeCell 同口径（该函数模块私有不导出，无法
    复用；不用 tableExport.csvCell 是因为它全字段包引号——与本域「裸字段省列宽」
    口径相悖，理由见 listExport 头注释）。 */
function escapeCsvCell(value: string): string {
  if (/[",\r\n]/.test(value)) {
    return '"' + value.replace(/"/g, '""') + '"';
  }
  return value;
}

/** 行集 → CSV 文本（纯函数）。行集由调用方决定（当前视图），本函数不过滤不排序。 */
function groupDiffRowsToCsv(
  rows: readonly GroupRow[],
  opts: {
    group: string;
    leftNamespaceId: string;
    rightNamespaceId: string;
    truncated: boolean;
    totalFiles: number;
    /** 已入表对比的文件数（R150）：截断标注从「前 30」演进为「已对比 X/N」。 */
    comparedCount: number;
  },
): string {
  const lines = [
    GROUP_DIFF_EXPORT_HEAD.map(escapeCsvCell).join(','),
    ...rows.map((row) => {
      const rightOnly = row.state === 'right-only';
      return [
        escapeCsvCell(EXPORT_STATE_LABEL[row.state]),
        rightOnly ? '右' : row.state === 'left-only' ? '左' : '两侧',
        escapeCsvCell(rightOnly ? opts.rightNamespaceId : opts.leftNamespaceId),
        escapeCsvCell(opts.group),
        escapeCsvCell(row.dataId),
      ].join(',');
    }),
  ];
  if (opts.truncated) {
    // 截断诚实（与黄条同词）：导出件单独流转时没有黄条陪伴，这行就是截断的自白
    lines.push(`# 注：该组共 ${opts.totalFiles} 个文件（两侧去重），超出 ${GROUP_DIFF_MAX_FILES} 截断——已对比 ${opts.comparedCount} 个（按 Data ID 序），其余可在界面「继续对比」`);
  }
  return lines.join('\n');
}

export default function GroupDiffDrawer({
  open,
  onClose,
  group,
  leftNamespaceId,
  namespaces,
  onOpenDetail,
}: {
  open: boolean;
  onClose: () => void;
  /** 要整组对比的分组名（两侧同名——这正是整组对比的前提）。 */
  group: string | null;
  leftNamespaceId: string | null;
  namespaces: Array<{ namespaceId: string; namespaceName?: string | null }>;
  /** 点行内「详情」：复用页面既有单文件 ConfigDiffDrawer 看并排明细。 */
  onOpenDetail: (dataId: string, rightNamespaceId: string) => void;
}) {
  const [rightNamespaceId, setRightNamespaceId] = useState<string | null>(null);
  /** 列表清单加载失败态（与运行态分开：清单都没有就没法开始，必须能重试）。 */
  const [listFailed, setListFailed] = useState(false);
  const [rows, setRows] = useState<GroupRow[]>([]);
  const [running, setRunning] = useState(false);
  /** 截断事实：{ totalFiles } = 两侧并集总数（黄条里「该组 N 文件」用真数，不用 30）。 */
  const [truncation, setTruncation] = useState<{ truncated: boolean; totalFiles: number } | null>(null);
  /**
   * 两侧文件清单（R150 续页用）：首窗拉一次，之后「继续对比剩余 N 份」在**同一份
   * 清单**上滑动 offset 窗口——不重拉清单，保证窗口序与首窗同一字典序（序变了
   * 窗口就会错位/重叠）。取消/换组随 open 重置置空。
   */
  const [lists, setLists] = useState<{ left: string[]; right: string[] } | null>(null);
  /** 已入表对比的窗口右缘（= rows.length，追加不重复保证两者同步）。续页 offset 用它。 */
  const [comparedCount, setComparedCount] = useState(0);
  /**
   * 取消与防串台：epoch 计数器。每次开始/取消 +1，运行中的协程发现自己拿的
   * epoch 过期就停手且回调不再落地——比单一 boolean 强在「取消后立刻重新开始」
   * 也不会被上一轮慢回包把新结果覆盖掉。
   */
  const epochRef = useRef(0);

  /** 右侧默认值：相邻环境推断（规则见 groupDiff.suggestRightNamespace 注释）。 */
  const suggestedRight = useMemo(
    () => suggestRightNamespace(namespaces, leftNamespaceId),
    [namespaces, leftNamespaceId],
  );

  // 打开时重置会话态（上一组的结果不该带进这一组），右侧回落到推断默认。
  useEffect(() => {
    if (open) {
      epochRef.current += 1;
      setRightNamespaceId(null);
      setRows([]);
      setTruncation(null);
      setLists(null);
      setComparedCount(0);
      setListFailed(false);
      setRunning(false);
    }
  }, [open, group, leftNamespaceId]);

  const patchRow = useCallback((epoch: number, dataId: string, patch: Partial<GroupRow>) => {
    if (epochRef.current !== epoch) {
      return;
    }
    setRows((prev) => prev.map((row) => (row.dataId === dataId ? { ...row, ...patch } : row)));
  }, []);

  const runOne = useCallback(async (epoch: number, leftNs: string, rightNs: string, groupName: string, dataId: string) => {
    patchRow(epoch, dataId, { state: 'running' });
    try {
      const diff = await diffConfig({
        leftNamespaceId: leftNs,
        leftGroup: groupName,
        leftDataId: dataId,
        rightNamespaceId: rightNs,
      });
      const outcome = classifyGroupDiff(diff);
      patchRow(epoch, dataId, { state: outcome.conclusion, outcome });
    } catch {
      // 失败只落本行 error 态：数据面超时 ≠ 两边相同，也 ≠ 仅左（不连坐）
      patchRow(epoch, dataId, { state: 'error', outcome: undefined });
    }
  }, [patchRow]);

  /** 实际生效的右侧：用户没动过下拉时就用推断默认（下拉的显示值同源）。 */
  const effectiveRight = rightNamespaceId ?? suggestedRight;

  /** 单行重试（失败隔离的另一半：能重试的就不用整组重来）。 */
  const retryRow = useCallback((dataId: string) => {
    if (!leftNamespaceId || !effectiveRight || !group) {
      return;
    }
    void runOne(epochRef.current, leftNamespaceId, effectiveRight, group, dataId);
  }, [leftNamespaceId, effectiveRight, group, runOne]);

  /**
   * 跑一个 offset 窗口（R150 续页的核心）：在既有清单上取 [offset, offset+30) 追加
   * 入表并对比。首窗（start）与续窗（continueRun）共用——并发池、逐行失败隔离、
   * 右候选归并的纪律在两个入口下完全一致。
   */
  const runWindow = useCallback(async (
    epoch: number,
    left: readonly string[],
    right: readonly string[],
    offset: number,
    leftNs: string,
    rightNs: string,
    groupName: string,
  ) => {
    const plan = buildGroupDiffPlan(left, right, GROUP_DIFF_MAX_FILES, offset);
    setTruncation({ truncated: plan.truncated, totalFiles: plan.totalFiles });
    setComparedCount(offset + plan.items.length);
    // 追加不重复：窗口在同一字典序上滑动天然不重叠，这里再按 dataId 防御性滤一次
    // 已入表行（清单若在两次请求间变了内容，也不许同一文件两行结论）。
    setRows((prev) => {
      const seen = new Set(prev.map((row) => row.dataId));
      return prev.concat(
        plan.items
          .filter((item) => !seen.has(item.dataId))
          .map((item) => ({ ...item, state: 'pending' as const })),
      );
    });
    // 并发 ≤3 的小池子：串行 30 个 ≈ 30 次往返太慢，全并发又会对数据面瞬时限流
    //（仓库里已有模糊通配 504 的前科，数据面对突发是敏感的）；3 路并发 ≈ 10 轮往返，
    // 速度与礼貌的折中。游标取号，完成即补位。取消后残留的 pending/running 左侧行
    // 也并入本轮重跑——「继续对比」承担恢复语义，不留永远待对比的僵尸行。
    const windowLeftIds = plan.items.filter((item) => item.origin === 'left').map((item) => item.dataId);
    const leftoverIds = rows
      .filter((row) => row.origin === 'left' && (row.state === 'pending' || row.state === 'running'))
      .map((row) => row.dataId);
    const leftIds = Array.from(new Set([...leftoverIds, ...windowLeftIds]));
    let cursor = 0;
    const worker = async () => {
      while (epochRef.current === epoch) {
        const index = cursor;
        cursor += 1;
        const dataId = leftIds[index];
        if (dataId === undefined) {
          return;
        }
        await runOne(epoch, leftNs, rightNs, groupName, dataId);
      }
    };
    await Promise.all(Array.from({ length: Math.min(3, leftIds.length) }, worker));
    if (epochRef.current !== epoch) {
      return; // 被取消：右侧候选保持 pending，不基于半截 matched 集合下「仅右」结论
    }
    // 左侧全部回来后归并右侧候选：被配上对的（回传 rightDataId）不是仅右，
    // 没配上对的才落 right-only（归并规则在纯函数里，有单测）。对**全量 rows**跑——
    // matched 集合跨窗口累计（每窗左侧行都在表里，outcome 不会被续窗清掉）。
    setRows((prev) => {
      const matched = new Set(
        prev.filter((row) => row.outcome?.rightDataId).map((row) => row.outcome?.rightDataId as string),
      );
      const candidates = prev.filter((row) => row.origin === 'right-candidate').map((row) => row.dataId);
      const rightOnly = new Set(resolveRightOnlyRows(candidates, matched));
      // 被左侧配上对的右侧候选不单独立行——它的结论已经在那行左侧结果里
      return prev
        .filter((row) => !(row.origin === 'right-candidate' && matched.has(row.dataId)))
        .map((row) => (rightOnly.has(row.dataId) ? { ...row, state: 'right-only' as const } : row));
    });
  }, [rows, runOne]);

  const start = useCallback(async () => {
    if (!leftNamespaceId || !effectiveRight || !group) {
      return;
    }
    const epoch = epochRef.current + 1;
    epochRef.current = epoch;
    setRunning(true);
    setListFailed(false);
    setRows([]);
    setTruncation(null);
    setLists(null);
    setComparedCount(0);
    try {
      // 两侧清单并行各一页（pageSize 200 = 服务端单页上限；分组文件数远低于它）。
      const [leftPage, rightPage] = await Promise.all([
        listConfigEntries({ namespaceId: leftNamespaceId, group, pageNum: 1, pageSize: 200 }),
        listConfigEntries({ namespaceId: effectiveRight, group, pageNum: 1, pageSize: 200 }),
      ]);
      if (epochRef.current !== epoch) {
        return;
      }
      const left = leftPage.records.map((entry) => entry.dataId);
      const right = rightPage.records.map((entry) => entry.dataId);
      // 清单存进会话态：续窗在这同一份清单上滑 offset，不重拉（序才不会错位）
      setLists({ left, right });
      await runWindow(epoch, left, right, 0, leftNamespaceId, effectiveRight, group);
    } catch {
      // 清单都没拿到：没有可对比的对象，与运行中单行失败分开呈现
      if (epochRef.current === epoch) {
        setListFailed(true);
      }
    } finally {
      if (epochRef.current === epoch) {
        setRunning(false);
      }
    }
  }, [leftNamespaceId, effectiveRight, group, runWindow]);

  /**
   * 继续对比剩余文件（R150）：对未对比的尾部再开一个窗口追加结果。取消纪律与
   * 首窗一致（新 epoch 作废在途协程，防「点继续后旧窗口慢回包串台」）。
   */
  const continueRun = useCallback(async () => {
    if (!lists || !leftNamespaceId || !effectiveRight || !group || !comparedCount) {
      return;
    }
    const epoch = epochRef.current + 1;
    epochRef.current = epoch;
    setRunning(true);
    try {
      await runWindow(epoch, lists.left, lists.right, comparedCount, leftNamespaceId, effectiveRight, group);
    } finally {
      if (epochRef.current === epoch) {
        setRunning(false);
      }
    }
  }, [lists, comparedCount, leftNamespaceId, effectiveRight, group, runWindow]);

  const cancel = useCallback(() => {
    epochRef.current += 1;
    setRunning(false);
  }, []);

  const summary = useMemo(() => summarizeGroupDiff(rows), [rows]);
  /** 剩余未对比文件数（R150）：总数 − 已入表对比数。为 0 时按钮消失、计数为真值。 */
  const remainingFiles = truncation ? Math.max(0, truncation.totalFiles - comparedCount) : 0;
  /*
   * 只看差异（2026-11-20 W16，对齐单文件 ConfigDiffDrawer 的 onlyDiff 开关范式）：
   * 整组对比常见「30 行里 25 行相同」，发版核对只关心 差异/仅一侧/失败——开关隐藏
   * 「相同」行（过滤规则在纯函数 filterGroupDiffRows，有单测；过程态保留）。
   * 记忆**会话级**：useState 不落库、也不进 open 重置 effect——同一会话连续对比几组
   * 时偏好保留，关页即弃（对齐单文件抽屉 onlyDiff 的取舍）。
   */
  const [onlyDiff, setOnlyDiff] = useState(false);
  const visibleRows = useMemo(() => [...filterGroupDiffRows(rows, onlyDiff)], [rows, onlyDiff]);
  /** 差异行数（按钮角标）：四类非 same 终态之和，与顶部 KPI 同源。 */
  const diffRowCount = summary.different + summary.leftOnly + summary.rightOnly + summary.error;
  /** 进度按左侧项计（右侧候选不调 API，不该占进度分母）。 */
  const leftRows = useMemo(() => rows.filter((row) => row.origin === 'left'), [rows]);
  const settled = leftRows.filter((row) => row.state !== 'pending' && row.state !== 'running').length;
  const percent = leftRows.length ? Math.round((settled / leftRows.length) * 100) : 0;

  /** 导出清单 CSV（W-P2#6）：所见即所导——「只看差异」开着就导差异视图（toast 说清）；
      running 中导出也如实（组列写「对比中」），与列表页「空集不禁用、文件自己说话」
      同口径。下载与 BOM 复用 tableExport.downloadText，对齐列表导出先例。 */
  const exportGroupDiffCsv = useCallback(() => {
    if (!group || !leftNamespaceId || !effectiveRight) {
      return;
    }
    const stamp = exportDateStamp();
    downloadText(
      `config-groupdiff-${group}-${stamp}.csv`,
      groupDiffRowsToCsv(visibleRows, {
        group,
        leftNamespaceId,
        rightNamespaceId: effectiveRight,
        truncated: truncation?.truncated ?? false,
        totalFiles: truncation?.totalFiles ?? visibleRows.length,
        comparedCount,
      }),
      'text/csv',
      { bom: true },
    );
    notify(`已导出 ${visibleRows.length} 条${onlyDiff ? '（只看差异视图）' : ''}`);
  }, [group, leftNamespaceId, effectiveRight, visibleRows, truncation, onlyDiff, comparedCount]);

  const namespaceOptions = namespaces
    .filter((item) => item.namespaceId !== leftNamespaceId)
    // R159-G1：option 挂 title——命名空间 ID 是等宽长串，弹层截断后悬停可看全名
    .map((item) => ({ label: item.namespaceId, value: item.namespaceId, title: item.namespaceId }));

  const canOpenDetail = useCallback(
    (row: GroupRow) => row.state === 'same' || row.state === 'different' || row.state === 'left-only',
    [],
  );

  const columns = useMemo<ConsoleTableColumn<GroupRow>[]>(() => [
    {
      key: 'dataId',
      title: 'Data ID',
      width: 280,
      sortKind: 'text',
      sortValue: (row) => row.dataId,
      render: (_value, row) => (
        <span className="cc-groupdiff-dataid" title={row.dataId}>
          <SoftBreakText text={row.dataId} />
        </span>
      ),
    },
    {
      key: 'pairing',
      title: '配对方式',
      width: 150,
      sortKind: 'text',
      sortValue: (row) => (row.outcome ? (PAIRING_LABEL[row.outcome.pairingRule] ?? row.outcome.pairingRule) : ''),
      render: (_value, row) => (
        <span className="cc-groupdiff-pairing">
          {row.outcome ? (PAIRING_LABEL[row.outcome.pairingRule] ?? row.outcome.pairingRule) : '—'}
        </span>
      ),
    },
    {
      key: 'verdict',
      title: '结论',
      width: 220,
      sortKind: 'status',
      sortValue: (row) => EXPORT_STATE_LABEL[row.state],
      render: (_value, row) => <VerdictCell row={row} onRetry={retryRow} />,
    },
    {
      key: 'detail',
      title: '详情',
      width: 100,
      searchable: false,
      resizable: false,
      render: (_value, row) => (
        canOpenDetail(row) ? (
          <Typography.Link onClick={() => onOpenDetail(row.dataId, effectiveRight ?? '')}>
            查看
          </Typography.Link>
        ) : (
          <Typography.Text type="secondary" style={{ fontSize: 12 }}>
            {row.state === 'right-only' ? '无左侧文件' : '—'}
          </Typography.Text>
        )
      ),
    },
  ], [canOpenDetail, effectiveRight, onOpenDetail, retryRow]);

  return (
    <ConsoleDrawer
      rootClassName="infra-console-layer"
      open={open}
      onClose={onClose}
      storageKey="infra.config.diffDrawer.width.v1"
      defaultWidth="min(1080px, 100vw)"
      destroyOnHidden
      title={group ? `整组对比 · ${group}` : '整组对比'}
      extra={rows.length ? (
        <Space size={8}>
          <Typography.Text style={{ fontSize: 12, fontVariantNumeric: 'tabular-nums' }}>
            相同 {summary.same} · 差异 {summary.different} · 仅左 {summary.leftOnly} · 仅右 {summary.rightOnly}
            {summary.error ? ` · 失败 ${summary.error}` : ''}
          </Typography.Text>
          {/* 只看差异（W16）：对齐单文件对比的 onlyDiff 开关形态（type/aria-pressed 同款） */}
          <Button
            size="small"
            type={onlyDiff ? 'primary' : 'default'}
            onClick={() => setOnlyDiff((prev) => !prev)}
            aria-pressed={onlyDiff}
            title="隐藏「相同」行，只看 差异 / 仅一侧 / 失败 的行（过程态保留）"
          >
            只看差异（{diffRowCount}）
          </Button>
          {/* 继续对比剩余（R150）：截断不再是终点——30 之后还有文件时给续页入口；
              loading 态防重复点击（antd loading 期间不可点）。全部比完 remaining=0，
              按钮消失，KPI 计数即全量真值。 */}
          {truncation?.truncated && remainingFiles > 0 ? (
            <Button
              size="small"
              type="primary"
              loading={running}
              onClick={() => void continueRun()}
              title={`对剩余 ${remainingFiles} 个文件继续逐个对比并追加到下表（同一清单按 Data ID 序续窗）`}
            >
              继续对比剩余 {remainingFiles} 份
            </Button>
          ) : null}
          {/* 导出清单（W-P2#6）：圈选/转发放文件本身，toast 说清导的是当前视图 */}
          <Button
            size="small"
            onClick={exportGroupDiffCsv}
            title="把当前视图的对比清单导出为 CSV（组/方向 + namespace,group,dataId 坐标，可直接筛）"
          >
            导出清单 CSV
          </Button>
        </Space>
      ) : null}
    >
      <Space size={8} style={{ marginBottom: 12 }} wrap data-testid="cc-groupdiff-config">
        <Typography.Text type="secondary">左侧（当前）</Typography.Text>
        <SemanticTag tone="neutral">{leftNamespaceId ?? '—'}</SemanticTag>
        <Typography.Text type="secondary">对比到</Typography.Text>
        <Select
          size="small"
          style={{ minWidth: 200 }}
          aria-label="整组对比的目标命名空间"
          placeholder="选择要对比的命名空间"
          value={rightNamespaceId ?? suggestedRight ?? undefined}
          onChange={(value) => setRightNamespaceId(value)}
          options={namespaceOptions}
          disabled={running}
          // 2026-11-20：目标命名空间下拉补 showSearch——与 ConfigDiffDrawer 的目标环境
          // 下拉同款（真实环境命名空间不止两三个，输入比滚动找快）。
          showSearch
          optionFilterProp="label"
          // R159-G1：弹层放宽到选项实际宽（K2F 范式，同 ConfigDiffDrawer 手动指定
          // Data ID 下拉）——minWidth 200 的输入框装不下 qa-shared-xxx 这类长 ID。
          popupMatchSelectWidth={false}
        />
        {running ? (
          <>
            {/* 清单阶段分母还是 0，只给「取消」不显示 0/0 的空进度 */}
            <Button size="small" danger onClick={cancel}>
              取消{leftRows.length ? `（${settled}/${leftRows.length}）` : ''}
            </Button>
            {leftRows.length ? (
              <Progress
                percent={percent}
                size="small"
                style={{ width: 160, margin: 0 }}
                aria-label={`整组对比进度 ${percent}%`}
              />
            ) : null}
          </>
        ) : (
          <Button
            size="small"
            type="primary"
            disabled={!rightNamespaceId && !suggestedRight}
            onClick={() => void start()}
          >
            {rows.length || listFailed ? '重新对比' : '开始对比'}
          </Button>
        )}
      </Space>
      <Typography.Paragraph type="secondary" style={{ fontSize: 12, marginBottom: 8 }}>
        逐文件调用对比接口（3 路并发，可取消）；目标侧 Data ID 由后端按「同名 → 去环境前后缀」自动配对。
        单个文件失败只影响该行，可行内重试。
      </Typography.Paragraph>

      {listFailed ? (
        <LoadFailureAlert
          title="分组文件清单读取失败"
          description="两侧清单没拿到就没法开始对比（这不代表该分组没有文件）。可重试。"
          onRetry={() => void start()}
          style={{ marginBottom: 8 }}
        />
      ) : null}

      {truncation?.truncated ? (
        /* 截断诚实（R150 随续页演进）：黄条给真总数 + 已对比进度，不默默砍 30；
           全部续完后 truncated 翻 false，黄条随之消失（此时 KPI 已是全量真值）。 */
        <Alert
          type="warning"
          showIcon
          style={{ marginBottom: 8 }}
          message={`该组共 ${truncation.totalFiles} 个文件（两侧去重），单轮上限 ${GROUP_DIFF_MAX_FILES}——已对比 ${comparedCount}/${truncation.totalFiles}，剩余 ${remainingFiles} 份可点「继续对比」`}
        />
      ) : null}

      {rows.length ? (
        <ConsoleTable<GroupRow>
          tableId="config|group-diff"
          density="compact"
          rowKey={(row) => row.dataId}
          data={visibleRows}
          columns={columns}
          pagination={{ pageSize: 20, pageSizeOptions: [10, 20, 50], showSizeChanger: true, visibility: 'overflow' }}
          fitToContainer
          search="auto"
          findTextOf={(row) => `${row.dataId} ${row.outcome ? (PAIRING_LABEL[row.outcome.pairingRule] ?? row.outcome.pairingRule) : ''} ${EXPORT_STATE_LABEL[row.state]}`}
          onRowActivate={(row) => {
            if (canOpenDetail(row)) {
              onOpenDetail(row.dataId, effectiveRight ?? '');
            }
          }}
          rowProps={(row) => ({ 'data-state': row.state })}
          emptyDescription={onlyDiff ? '已比出的行全部相同，没有差异行' : '暂无对比数据'}
          emptyHint={onlyDiff ? '关闭「只看差异」查看全表。' : undefined}
          emptyActions={onlyDiff ? (
            <Button size="small" onClick={() => setOnlyDiff(false)}>
              关闭「只看差异」
            </Button>
          ) : undefined}
        />
      ) : truncation && !listFailed ? (
        /* 清单拿到了但两侧都空：这是真空不是失败，如实说（三态不冒充） */
        <EmptyState compact description="该分组在两侧都没有配置文件" hint="无内容可对比。" />
      ) : running ? (
        <Typography.Text type="secondary">正在读取两侧分组文件清单…</Typography.Text>
      ) : !listFailed && open ? (
        <EmptyState
          compact
          description="选择目标命名空间后开始对比"
          hint={`将逐文件比对「${group ?? ''}」在两侧的配置差异。`}
        />
      ) : null}
    </ConsoleDrawer>
  );
}

/** 结论单元格：终态四分类 + 过程态 + 失败行内重试（语义色与单文件对比摘要同源）。 */
function VerdictCell({ row, onRetry }: { row: GroupRow; onRetry: (dataId: string) => void }) {
  const [label, tone]: [string, SemanticTagTone | null] = row.state === 'same'
    ? ['相同', 'success']
    : row.state === 'left-only'
      ? ['仅左侧有', 'warning']
      : row.state === 'right-only'
        ? ['仅右侧有', 'info']
        : row.state === 'error'
          ? ['对比失败', 'error']
          : [row.state === 'running' ? '对比中…' : '待对比', null];
  return (
    <span className="cc-groupdiff-verdict">
      {label && tone ? <SemanticTag tone={tone}>{label}</SemanticTag> : (
        <Typography.Text type="secondary" style={{ fontSize: 12 }}>{label}</Typography.Text>
      )}
      {row.state === 'different' && row.outcome ? (
        <Typography.Text style={{ fontSize: 12, fontVariantNumeric: 'tabular-nums', marginLeft: 6 }}>
          <span style={{ color: 'var(--qh-success)' }}>+{row.outcome.added}</span>
          {' '}
          <span style={{ color: 'var(--qh-error)' }}>−{row.outcome.removed}</span>
          {' '}
          <span style={{ color: 'var(--qh-warning)' }}>~{row.outcome.changed}</span>
        </Typography.Text>
      ) : null}
      {row.state === 'error' ? (
        <Button size="small" type="link" style={{ marginLeft: 6 }} onClick={() => onRetry(row.dataId)}>
          重试
        </Button>
      ) : null}
    </span>
  );
}
