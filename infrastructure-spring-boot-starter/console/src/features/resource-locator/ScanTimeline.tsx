import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { Button, Popover, Typography } from 'antd';
import { ConfirmButton } from '../../components/confirmAction';
import { ReadoutBand } from '../../components/ReadoutBand';
import SemanticTag, { ScanStatusBadge } from '../../components/SemanticTag';
import { ConsoleTable, type ConsoleTableColumn } from '../../components/table/ConsoleTable';
import { useExpandedPreference } from '../../hooks/useExpandedPreference';
import { notify } from '../../components/NoticeHost';
import { RelativeTime } from '../../utils/RelativeTime';
import { formatClock, formatDateTime, formatDuration } from '../../utils/datetime.ts';
import { StatusDot } from '../../components/StatusDot';
import {
  getInfrastructureResourceOptions,
  refreshStaleSources,
} from '../../api/infrastructure';
import type {
  InfrastructureResourceScanCoverageVO,
  ResourceSourceDescriptor,
} from '../../api/infrastructure';
import { subscribeUserEvent } from '../../socket/infraSocket';
// 跨 feature import 是刻意决策（SourcesPage import config-center 分词器同款先例）：
// WS 进度事件的解析器是连接/资源两页共用的唯一真相（connectionProgress.ts），
// 为快照再抄一份字段校验就是第二真相源。只 import 纯函数，不碰连接页组件。
import { parseConnectionProgressEvent } from '../connections/connectionProgress';
import {
  resourceScanStageLabel,
  scanFailurePresentation,
  sourceOutcomeStatusText,
} from './resourceLocatorView';
import {
  hasScanSignal,
  isScanSnapshotTerminal,
  loadScanSnapshot,
  reduceScanSnapshotEvent,
  scanPostureRows,
  scanPostureRowsOrdered,
  scanPostureSummary,
  scanSnapshotCounts,
  scanSnapshotStatusPresentation,
  scanStatusPresentation,
  saveScanSnapshot,
} from './scanTimelineView';
import type { ScanPostureRow, ScanRefreshSnapshot } from './scanTimelineView';



/**
 * 扫描态势区（SourcesPage，2026-11-21 斥候D TOP1）：定时扫描（后端 Scheduler
 * 5min fixedDelay 可配）此前零可视化——进度事件只挂手动 refresh，轮扫静默无历史。
 * 本区三件事，全部只读：
 * 1) 逐源扫描状态徽标 + 上次成功相对时间（sources 端点 scanStatus/lastSuccessAt）；
 *    失败/部分成功时悬停后端 failureSources 的 errorCode/errorSummary/连续失败次数。
 * 2) 覆盖读数（本地聚合四档）——后端未下发「下次扫描/退避到期」时间，不造倒计时。
 * 3) 最近一次手动刷新回看：WS 进度抽屉即焚，此处把终态快照落 localStorage，
 *    重进页面可看，口径明标「本地快照 · {时间}」。
 *
 * 快照写入方是本组件对全局 WS 事件面的订阅（模块级 listeners，页面 KeepAlive
 * 常驻）——不改 ResourceLocatorPage/RefreshSourceDrawer 一行。局限如实交代：
 * 本会话从未打开过本页（懒加载分块未拉）时发生的刷新不会被记录，快照区显示
 * 诚实空态而非假装全知。
 */
export default function ScanTimeline({ sources, canRefresh, onSourcesChanged }: {
  sources: ResourceSourceDescriptor[];
  /** 只在 key 持 `infra:resource-locator:refresh` 时露出「刷新陈旧」入口。 */
  canRefresh?: boolean;
  /** 刷新成功后通知宿主页重读来源目录（徽标/概况随之更新）。 */
  onSourcesChanged?: () => void;
}) {
  // 失败细节来自 options 端点的 scanCoverage（sources 端点无 errorCode——后端 VO 实读）。
  // 聚合查询失败/无可见来源/单源部署时后端下发 null：降级为「悬停细节缺失」，
  // 主读数不受影响（走 sources 本地聚合）。60s 服务端缓存，成本一次 GET。
  const [coverage, setCoverage] = useState<InfrastructureResourceScanCoverageVO | null>(null);
  const [snapshot, setSnapshot] = useState<ScanRefreshSnapshot | null>(() => loadScanSnapshot());
  // 波14 W-A7 任务1：页面 KeepAlive 常驻，挂载只拉一次 = 徽标/读数陈旧数小时还像实时。
  // 双通道重拉：60s 定时（与后端 options 服务端缓存同节拍，拉了就有新值）+ 事件触发
  // （资源刷新任务的锚定/终态时刻，见下方 snapshot effect）。拉取时刻如实展示在
  // 头部「最后更新 HH:mm:ss」——数据时刻与墙上时钟可对账，不冒充实时。
  const [coverageUpdatedAt, setCoverageUpdatedAt] = useState<number | null>(null);
  const aliveRef = useRef(true);
  useEffect(() => {
    aliveRef.current = true;
    return () => { aliveRef.current = false; };
  }, []);
  const fetchCoverage = useCallback(() => {
    getInfrastructureResourceOptions()
      .then((options) => {
        if (!aliveRef.current) return;
        setCoverage(options.scanCoverage ?? null);
        setCoverageUpdatedAt(Date.now());
      })
      .catch(() => {
        if (!aliveRef.current) return;
        setCoverage(null);
      });
  }, []);
  useEffect(() => {
    fetchCoverage();
    const timer = window.setInterval(fetchCoverage, 60_000);
    return () => { window.clearInterval(timer); };
  }, [fetchCoverage]);

  /*
   * 2026-11-25（2.0.161）「刷新陈旧」：定时轮扫关闭或节奏拉长时，元数据会整体变旧
   * （生产实测 oldest ≈92 天）。全量重扫是无差别压力，逐条盲刷答不了「哪条旧」——
   * 让用户在这里按「超过 30 分钟未成功 / 从未成功」选最旧的一小批重扫。
   * 生产来源永不被触发（服务端 MCP/REST 两层只接受 dev/qa/uat）；单飞，重叠 409。
   * 进行中必须可见（按钮 loading），完成后重读来源目录与覆盖读数，不留下「点没点动」的疑问。
   */
  const [refreshing, setRefreshing] = useState(false);
  const refreshStale = useCallback(async () => {
    setRefreshing(true);
    try {
      const result = await refreshStaleSources();
      const parts = [
        result.selected === 0
          ? '没有超过 30 分钟未成功的测试域来源'
          : `已重扫 ${result.selected} 个来源：成功 ${result.refreshed} · 部分 ${result.partial} · 失败 ${result.failed}`,
      ];
      if (result.skippedBackoff > 0) {
        parts.push(`退避中跳过 ${result.skippedBackoff} 个`);
      }
      if (result.truncated) {
        parts.push('还有更多陈旧来源，可再次刷新');
      }
      notify(parts.join('；'), { tone: result.failed > 0 ? 'warning' : 'success' });
      if (result.selected > 0) {
        onSourcesChanged?.();
        fetchCoverage();
      }
    } catch (error) {
      notify(`刷新陈旧来源失败：${error instanceof Error ? error.message : '请稍后重试'}`,
        { tone: 'warning' });
    } finally {
      setRefreshing(false);
    }
  }, [fetchCoverage, onSourcesChanged]);

  // 失败优先（任务2）：偏好键 infra.scan.failedFirst.v1（'1'/'0'，未设置=目录序）。
  const { expanded: failedFirst, toggle: toggleFailedFirst } = useExpandedPreference('infra.scan.failedFirst.v1');

  // 快照归约：只认资源刷新任务（reduceScanSnapshotEvent 以 SCAN_SOURCE 逐源事件
  // 为锚，连接刷新/验证事件自然落空）。落盘放 effect——setState updater 里做
  // 副作用在 StrictMode 双调下会写两次（幂等但纪律上不干净）。
  useEffect(() => subscribeUserEvent((event) => {
    if (event.type !== 'INFRA_CONNECTION_PROGRESS') {
      return;
    }
    const parsed = parseConnectionProgressEvent(event.data);
    if (!parsed) {
      return;
    }
    setSnapshot((current) => reduceScanSnapshotEvent(current, parsed));
  }), []);

  const isFreshSnapshot = snapshot !== null && !isScanSnapshotTerminal(snapshot);
  // 落盘 + 事件触发重拉（任务1 第二通道）：资源刷新任务的「新锚定」（jobId 变化）
  // 与「落终态」是 coverage 唯一会变化的时刻——这两拍各重拉一次，逐源事件不拉
  // （308 源任务=308 次 GET 无意义）。首拍（挂载读盘）跳过：挂载拉取已覆盖。
  const jobMarkRef = useRef<{ jobId: string | null; terminal: boolean } | null>(null);
  useEffect(() => {
    if (snapshot && isScanSnapshotTerminal(snapshot)) {
      saveScanSnapshot(snapshot);
    }
    const terminal = snapshot !== null && isScanSnapshotTerminal(snapshot);
    const mark = jobMarkRef.current;
    jobMarkRef.current = snapshot ? { jobId: snapshot.jobId, terminal } : mark;
    if (!mark || !snapshot) return;
    if (snapshot.jobId !== mark.jobId || (terminal && !mark.terminal)) {
      fetchCoverage();
    }
  }, [snapshot, fetchCoverage]);

  const rows = useMemo(() => scanPostureRowsOrdered(scanPostureRows(sources, coverage), failedFirst),
    [sources, coverage, failedFirst]);
  // 陈旧计数随覆盖读数一起刷新（60s 一拍）：只把「有成功时刻但已过 30min」的算旧，
  // 从未成功/从未扫描留在失败/未扫档——两处说同一件事会互相打脸。
  const summary = useMemo(
    () => scanPostureSummary(rows, coverageUpdatedAt ?? Date.now()),
    [rows, coverageUpdatedAt],
  );
  const signal = hasScanSignal(sources, coverage);
  const snapshotCounts = snapshot ? scanSnapshotCounts(snapshot) : null;
  const snapshotTag = snapshot ? scanSnapshotStatusPresentation(snapshot.status) : null;

  const sourceColumns = useMemo<ConsoleTableColumn<ScanPostureRow>[]>(() => [
    {
      key: 'status',
      dataIndex: 'status',
      title: '状态',
      width: 100,
      sortKind: 'status',
      sortValue: (row) => scanStatusPresentation(row.status).label,
      searchText: (row) => scanStatusPresentation(row.status).label,
      render: (_value: unknown, row) => (
        <ScanStatusBadge
          status={row.status}
          errorCode={row.errorCode}
          errorSummary={row.errorSummary}
          consecutiveFailures={row.consecutiveFailures}
          nextAttemptAt={row.nextAttemptAt}
        />
      ),
    },
    {
      key: 'sourceLabel',
      dataIndex: 'sourceLabel',
      title: '来源',
      width: 220,
      ellipsis: true,
      sortKind: 'text',
      sortValue: (row) => row.sourceLabel,
      searchText: (row) => `${row.sourceLabel} ${row.sourceId}`,
      render: (_value: unknown, row) => (
        <span className="sources-posture-source-name" title={row.sourceId}>
          {row.sourceLabel}
        </span>
      ),
    },
    {
      key: 'lastSuccessAt',
      dataIndex: 'lastSuccessAt',
      title: '最近成功时间',
      width: 136,
      sortKind: 'time',
      sortValue: (row) => row.lastSuccessAt ?? '',
      render: (_value: unknown, row) => (
        row.lastSuccessAt ? <RelativeTime value={row.lastSuccessAt} /> : '未扫描'
      ),
    },
  ], []);

  const detail = (
    <div className="sources-posture-detail">
      <p className="sources-posture-detail-note">
        定时扫描由后端调度（周期默认 5 分钟，宿主 yml 可配）；正常轮扫的时刻后端未下发，
        不展示轮扫倒计时——失败源退避重试的时刻是记录事实，悬停徽标可见。
      </p>
      {!signal ? (
        /* 诚实态：sources 未下发任何扫描字段且 coverage 缺失 = 后端未装配定时扫描
           （resource-catalog 未启用）或版本较旧。显示一句话，不摆空壳。 */
        <Typography.Text type="secondary">
          定时扫描状态未下发：该后端可能未启用资源目录定时扫描，或版本较旧——来源目录与检索不受影响。
        </Typography.Text>
      ) : (
        <>
          <ReadoutBand
            compact
            className="scan-coverage-band"
            ariaLabel="扫描覆盖读数"
            scope={`共 ${summary.total.toLocaleString()} 个来源`}
            items={[
              { key: 'success', value: summary.success.toLocaleString(), label: '扫描成功' },
              { key: 'partial', value: summary.partial.toLocaleString(), label: '部分成功', tone: summary.partial > 0 ? 'warn' : 'default' },
              { key: 'failed', value: summary.failed.toLocaleString(), label: '扫描失败', tone: summary.failed > 0 ? 'warn' : 'default' },
              { key: 'unscheduled', value: summary.unscheduled.toLocaleString(), label: '尚未扫描' },
            ]}
          />
          {summary.stale > 0 ? (
            <Typography.Text type="warning" className="sources-posture-stale-note">
              其中 {summary.stale.toLocaleString()} 个来源最近一次成功（或部分/失败的最后尝试）已超过 30 分钟；
              「刷新陈旧」只重扫这些（最旧优先、单次最多 5 个，退避中的失败源跳过）。
            </Typography.Text>
          ) : null}

          <ConsoleTable<ScanPostureRow>
            tableId="sources|scan-timeline"
            density="compact"
            rowKey="sourceId"
            data={rows}
            columns={sourceColumns}
            search="auto"
            pagination={{ pageSize: 15 }}
            toolbar={summary.failed > 0 ? <SemanticTag tone="error">{summary.failed.toLocaleString()} 失败</SemanticTag> : undefined}
            toolbarExtra={(
              <Button
                type="text"
                size="small"
                aria-pressed={failedFirst}
                title={failedFirst
                  ? '恢复来源目录序（当前失败源置顶）'
                  : '失败与部分成功来源置顶，其余保持目录序（同档相对顺序不变）'}
                onClick={toggleFailedFirst}
              >
                {failedFirst ? '恢复目录序' : '失败优先'}
              </Button>
            )}
            emptyDescription="暂无扫描来源"
          />
        </>
      )}

      {/* 最近一次手动刷新：抽屉即焚的补救面。快照只在本浏览器、只存最近一次，
          口径必须带「本地快照 · 时间」——它不是服务端事实，是这台机器看到的最后一次。 */}
      <div className="sources-posture-snapshot">
        <span className="sources-posture-snapshot-label">最近一次手动刷新</span>
        {snapshot && snapshotTag ? (
          <>
            <SemanticTag tone={snapshotTag.tone}>{snapshotTag.label}</SemanticTag>
            <span
              className="sources-posture-snapshot-meta"
              title={isFreshSnapshot ? undefined : formatDateTime(snapshot.capturedAt)}
            >
              {isFreshSnapshot ? '本会话进行中' : `本地快照 · ${formatDateTime(snapshot.capturedAt)}`}
            </span>
            <span className="sources-posture-snapshot-meta">
              成功 {(snapshotCounts?.success ?? 0).toLocaleString()} · 失败 {(snapshotCounts?.failed ?? 0).toLocaleString()}
              {' · '}耗时 {formatDuration(snapshot.elapsedMs)}
            </span>
            <div className="sources-posture-snapshot-stage">
              {isFreshSnapshot ? `当前阶段：${resourceScanStageLabel(snapshot.stage)}` : `终态阶段：${resourceScanStageLabel(snapshot.stage)}`}
            </div>
            {snapshot.sourceOutcomes.length ? (
              <div className="sources-posture-outcomes">
                {snapshot.sourceOutcomes.map((outcome) => {
                  /* R160 P0 逐源状态色：此前「来源名·状态·原因」全灰，成功失败靠
                     逐字读词。与上方 ScanStatusBadge 同语言——infra-dot 圆点族
                     （polish.css）做冗余色标；COMPLETED=ok / FAILED=err，后端未来
                     新枚举（如跳过）落基础灰档不猜色（scanBadgeDotTone / components/StatusDot 同口径）。
                     失败原因的完整 hint 挂 title：行内只放短 label，排查细节悬停看。 */
                  const dotTone = outcome.status === 'COMPLETED'
                    ? 'ok'
                    : outcome.status === 'FAILED' ? 'err' : undefined;
                  const failure = outcome.status === 'FAILED' && outcome.reasonCode
                    ? scanFailurePresentation(outcome.reasonCode)
                    : null;
                  return (
                    <div
                      key={outcome.sourceKey}
                      className="sources-posture-outcome"
                      title={failure ? `${failure.label}——${failure.hint}` : undefined}
                    >
                      <StatusDot tone={dotTone} />
                      {outcome.sourceDisplayName || outcome.sourceKey}
                      {' · '}{sourceOutcomeStatusText(outcome.status)}
                      {failure ? ` · ${failure.label}` : ''}
                    </div>
                  );
                })}
              </div>
            ) : null}
          </>
        ) : (
          <Typography.Text type="secondary" className="sources-posture-empty-snapshot">
            本浏览器尚无手动刷新快照——在资源中心发起「刷新来源」并完成后，此处可回看最近一次的阶段、逐源结果与耗时。
          </Typography.Text>
        )}
      </div>
    </div>
  );

  return (
    <section className="sources-posture" aria-label="扫描态势">
      <div className="sources-posture-bar">
        <strong className="sources-posture-title">扫描态势</strong>
        {!signal ? (
          <span className="sources-posture-note">
            定时扫描状态未下发：该后端可能未启用资源目录定时扫描，或版本较旧——来源目录与检索不受影响。
          </span>
        ) : (
          <>
            <ReadoutBand
              compact
              className="sources-posture-counts"
              ariaLabel="扫描态势计数"
              scope={`共 ${summary.total.toLocaleString()} 个来源`}
              items={[
                { key: 'success', value: summary.success.toLocaleString(), label: '成功' },
                { key: 'partial', value: summary.partial.toLocaleString(), label: '部分', tone: summary.partial > 0 ? 'warn' : 'default' },
                { key: 'failed', value: summary.failed.toLocaleString(), label: '失败', tone: summary.failed > 0 ? 'warn' : 'default' },
                { key: 'unscheduled', value: summary.unscheduled.toLocaleString(), label: '未扫' },
                ...(summary.stale > 0 ? [{
                  key: 'stale',
                  value: summary.stale.toLocaleString(),
                  label: '陈旧',
                  tone: 'warn' as const,
                  title: '最近一次成功（或部分/失败的最后尝试）已超过 30 分钟；「刷新陈旧」只刷这些（最旧优先、限量）',
                }] : []),
              ]}
            />
            {summary.failed > 0 ? (
              <SemanticTag tone="error">{summary.failed.toLocaleString()} 失败</SemanticTag>
            ) : null}
            {snapshot && snapshotTag ? (
              <SemanticTag tone={snapshotTag.tone}>{snapshotTag.label}</SemanticTag>
            ) : null}
          </>
        )}
        {coverageUpdatedAt !== null ? (
          <span className="sources-posture-updated">
            <span
              className="infra-relative-time"
              title="本机最近一次向资源目录拉取扫描覆盖读数的时刻（每 60 秒自动刷新；刷新任务开始/完成时即时重拉）"
            >
              最后更新 {formatClock(coverageUpdatedAt)}
            </span>
          </span>
        ) : null}
        {canRefresh ? (
          <ConfirmButton
            type="text"
            size="small"
            loading={refreshing}
            confirmTitle="刷新陈旧来源"
            confirmDescription="只重扫元数据超过 30 分钟未成功的测试域来源（最旧优先，最多 5 个）；生产来源不会被触发。"
            okText="开始刷新"
            cancelText="取消"
            onConfirm={() => refreshStale()}
          >
            刷新陈旧
          </ConfirmButton>
        ) : null}
        <Popover
          trigger="click"
          placement="bottomRight"
          title="扫描明细"
          content={detail}
          overlayClassName="sources-posture-popover"
        >
          <Button type="text" size="small" className="sources-posture-more">明细</Button>
        </Popover>
      </div>
    </section>
  );
}
