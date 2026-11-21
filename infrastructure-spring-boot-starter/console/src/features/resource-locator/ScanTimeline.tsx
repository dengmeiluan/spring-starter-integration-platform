import { useEffect, useMemo, useState } from 'react';
import { Typography } from 'antd';
import SemanticTag from '../../components/SemanticTag';
import { RelativeTime } from '../../utils/RelativeTime';
import { formatDateTime, formatDuration } from '../../utils/datetime';
import {
  getInfrastructureResourceOptions,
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
import ScanStatusBadge from './ScanStatusBadge';
import {
  hasScanSignal,
  isScanSnapshotTerminal,
  loadScanSnapshot,
  reduceScanSnapshotEvent,
  scanPostureRows,
  scanPostureSummary,
  scanSnapshotCounts,
  scanSnapshotStatusPresentation,
  saveScanSnapshot,
} from './scanTimelineView';
import type { ScanRefreshSnapshot } from './scanTimelineView';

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
export default function ScanTimeline({ sources }: { sources: ResourceSourceDescriptor[] }) {
  // 失败细节来自 options 端点的 scanCoverage（sources 端点无 errorCode——后端 VO 实读）。
  // 聚合查询失败/无可见来源/单源部署时后端下发 null：降级为「悬停细节缺失」，
  // 主读数不受影响（走 sources 本地聚合）。60s 服务端缓存，成本一次 GET。
  const [coverage, setCoverage] = useState<InfrastructureResourceScanCoverageVO | null>(null);
  const [snapshot, setSnapshot] = useState<ScanRefreshSnapshot | null>(() => loadScanSnapshot());

  useEffect(() => {
    let cancelled = false;
    getInfrastructureResourceOptions()
      .then((options) => {
        if (!cancelled) setCoverage(options.scanCoverage ?? null);
      })
      .catch(() => {
        if (!cancelled) setCoverage(null);
      });
    return () => {
      cancelled = true;
    };
  }, []);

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
  useEffect(() => {
    if (snapshot && isScanSnapshotTerminal(snapshot)) {
      saveScanSnapshot(snapshot);
    }
  }, [snapshot]);

  const rows = useMemo(() => scanPostureRows(sources, coverage), [sources, coverage]);
  const summary = useMemo(() => scanPostureSummary(rows), [rows]);
  const signal = hasScanSignal(sources, coverage);
  const snapshotCounts = snapshot ? scanSnapshotCounts(snapshot) : null;
  const snapshotTag = snapshot ? scanSnapshotStatusPresentation(snapshot.status) : null;

  return (
    <section className="sources-posture" aria-label="扫描态势" style={{ margin: '0 0 24px' }}>
      <p style={{ margin: '0 0 8px', fontSize: 'var(--infra-font-size-group)', color: 'var(--qh-text-secondary)' }}>
        <strong style={{ fontWeight: 600 }}>扫描态势</strong>
        <span style={{ marginLeft: 8 }}>
          定时扫描由后端调度（周期默认 5 分钟，宿主 yml 可配）；后端未下发下次扫描时间，故不展示倒计时
        </span>
      </p>

      {!signal ? (
        /* 诚实态：sources 未下发任何扫描字段且 coverage 缺失 = 后端未装配定时扫描
           （resource-catalog 未启用）或版本较旧。显示一句话，不摆空壳。 */
        <Typography.Text type="secondary">
          定时扫描状态未下发：该后端可能未启用资源目录定时扫描，或版本较旧——来源目录与检索不受影响。
        </Typography.Text>
      ) : (
        <>
          <div className="infra-readout-band" aria-label="扫描覆盖读数" style={{ margin: '0 0 8px' }}>
            <div className="infra-readout-cell">
              <span className="infra-readout-value">{summary.success.toLocaleString()}</span>
              <span className="infra-readout-label">扫描成功</span>
            </div>
            <div className={`infra-readout-cell${summary.partial > 0 ? ' is-warn' : ''}`}>
              <span className="infra-readout-value">{summary.partial.toLocaleString()}</span>
              <span className="infra-readout-label">部分成功</span>
            </div>
            <div className={`infra-readout-cell${summary.failed > 0 ? ' is-warn' : ''}`}>
              <span className="infra-readout-value">{summary.failed.toLocaleString()}</span>
              <span className="infra-readout-label">扫描失败</span>
            </div>
            <div className="infra-readout-cell">
              <span className="infra-readout-value">{summary.unscheduled.toLocaleString()}</span>
              <span className="infra-readout-label">尚未扫描</span>
            </div>
            <span className="infra-readout-note">
              共 {summary.total.toLocaleString()} 个来源
            </span>
          </div>

          <ul style={{ listStyle: 'none', margin: 0, padding: 0, display: 'grid', gap: 4 }}>
            {rows.map((row) => (
              <li
                key={row.sourceId}
                style={{
                  display: 'flex',
                  alignItems: 'center',
                  gap: 10,
                  fontSize: 'var(--infra-font-size-tag)',
                  minWidth: 0,
                }}
              >
                <ScanStatusBadge
                  status={row.status}
                  errorCode={row.errorCode}
                  errorSummary={row.errorSummary}
                  consecutiveFailures={row.consecutiveFailures}
                />
                <span
                  style={{ minWidth: 0, overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}
                  title={row.sourceId}
                >
                  {row.sourceLabel}
                </span>
                <span style={{ marginLeft: 'auto', color: 'var(--qh-text-tertiary)', whiteSpace: 'nowrap' }}>
                  {row.lastSuccessAt ? (
                    <>上次成功 <RelativeTime value={row.lastSuccessAt} /></>
                  ) : (
                    '未扫描'
                  )}
                </span>
              </li>
            ))}
          </ul>
        </>
      )}

      {/* 最近一次手动刷新：抽屉即焚的补救面。快照只在本浏览器、只存最近一次，
          口径必须带「本地快照 · 时间」——它不是服务端事实，是这台机器看到的最后一次。 */}
      <div style={{ borderTop: '1px solid var(--qh-border)', marginTop: 12, paddingTop: 10 }}>
        <span style={{ fontSize: 'var(--infra-font-size-group)', color: 'var(--qh-text-secondary)', marginRight: 8 }}>
          最近一次手动刷新
        </span>
        {snapshot && snapshotTag ? (
          <>
            <SemanticTag tone={snapshotTag.tone}>{snapshotTag.label}</SemanticTag>
            <span
              style={{ marginLeft: 8, fontSize: 'var(--infra-font-size-tag)', color: 'var(--qh-text-tertiary)' }}
              title={isFreshSnapshot ? undefined : formatDateTime(snapshot.capturedAt)}
            >
              {isFreshSnapshot ? '本会话进行中' : `本地快照 · ${formatDateTime(snapshot.capturedAt)}`}
            </span>
            <span style={{ marginLeft: 10, fontSize: 'var(--infra-font-size-tag)', color: 'var(--qh-text-secondary)' }}>
              成功 {(snapshotCounts?.success ?? 0).toLocaleString()} · 失败 {(snapshotCounts?.failed ?? 0).toLocaleString()}
              {' · '}耗时 {formatDuration(snapshot.elapsedMs)}
            </span>
            <div style={{ marginTop: 4, fontSize: 'var(--infra-font-size-tag)', color: 'var(--qh-text-tertiary)' }}>
              {isFreshSnapshot ? `当前阶段：${resourceScanStageLabel(snapshot.stage)}` : `终态阶段：${resourceScanStageLabel(snapshot.stage)}`}
            </div>
            {snapshot.sourceOutcomes.length ? (
              <div style={{ marginTop: 4, display: 'grid', gap: 2 }}>
                {snapshot.sourceOutcomes.map((outcome) => {
                  /* R160 P0 逐源状态色：此前「来源名·状态·原因」全灰，成功失败靠
                     逐字读词。与上方 ScanStatusBadge 同语言——infra-dot 圆点族
                     （polish.css）做冗余色标；COMPLETED=ok / FAILED=err，后端未来
                     新枚举（如跳过）落基础灰档不猜色（scanBadgeDotClass 同口径）。
                     失败原因的完整 hint 挂 title：行内只放短 label，排查细节悬停看。 */
                  const dotClass = outcome.status === 'COMPLETED'
                    ? 'infra-dot infra-dot-ok'
                    : outcome.status === 'FAILED' ? 'infra-dot infra-dot-err' : 'infra-dot';
                  const failure = outcome.status === 'FAILED' && outcome.reasonCode
                    ? scanFailurePresentation(outcome.reasonCode)
                    : null;
                  return (
                    <div
                      key={outcome.sourceKey}
                      style={{ fontSize: 'var(--infra-font-size-tag)', color: 'var(--qh-text-secondary)' }}
                      title={failure ? `${failure.label}——${failure.hint}` : undefined}
                    >
                      <i className={dotClass} aria-hidden="true" />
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
          <Typography.Text type="secondary" style={{ fontSize: 'var(--infra-font-size-tag)' }}>
            本浏览器尚无手动刷新快照——在资源中心发起「刷新来源」并完成后，此处可回看最近一次的阶段、逐源结果与耗时。
          </Typography.Text>
        )}
      </div>
    </section>
  );
}
