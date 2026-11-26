import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { Alert, Button, Drawer, Popconfirm, Progress, Space, Typography } from 'antd';
import { ApiError } from '../../api/apiError';
import { getConfigContent, listConfigEntries, type ConfigEntry } from '../../api/configCenter';
import { useResizableDrawer } from '../../hooks/useResizableDrawer';
import SemanticTag, { type SemanticTagTone } from '../../components/SemanticTag';
import { notify } from '../../components/NoticeHost';
import { downloadText } from '../table-align/tableExport';
import { softBreakPoints } from './softBreak';
import { shortMd5 } from './history';
import { buildGroupDiffPlan, GROUP_DIFF_MAX_FILES } from './groupDiff';
import {
  buildGroupExportPlan,
  countMatrixRowVerdicts,
  groupExportFileBody,
  groupExportMime,
  initMatrixRowCells,
  matrixRowVerdict,
  normalizeMatrixMd5,
  runConcurrencyPool,
  serializeDownloads,
  GROUP_EXPORT_DOWNLOAD_INTERVAL_MS,
  GROUP_EXPORT_POOL_CONCURRENCY,
  type MatrixCell,
  type MatrixRowVerdict,
} from './groupExport';

/*
 * 组×环境矩阵抽屉（2026-11-21 波9 W-F2a）：一份文件 × N 环境的「有无 / md5 一致性」
 * 矩阵——ConfigEnvOverviewDrawer 回答「这一份在各环境有没有、一不一致」，本抽屉把
 * 同一问题批量化到整组（行=组内文件，列=全部命名空间）。
 *
 * <h3>数据面（不拉原文，只要指纹）</h3>
 * 行清单 = 基准环境 listConfigs（该组坐标清单，pageSize 200 = 服务端单页上限）；
 * 格子 = 逐环境 getConfigContent 的 **ETag**（= 内容 md5，响应头通道）——原文随响应
 * 回来但本视图不渲染它，比对只吃指纹。基准列的指纹直接用列表通道的 entry.md5
 * （缺省=「md5 未知」，不为省一次请求去编造锚——锚错比缺锚危险）。
 *
 * <h3>截断与并发（GROUP_DIFF_MAX_FILES 纪律）</h3>
 * 文件数复用 groupDiff.GROUP_DIFF_MAX_FILES=30 截断（字典序稳定截断，截断事实黄条
 * 如实标）；探测请求 = 文件 × 环境 走 runConcurrencyPool（≤3 并发，GroupDiffDrawer
 * 内嵌 worker 同款纪律）；可取消（epoch 作废在途回包）。
 *
 * <h3>整组导出接入点（降级方案：仓内无 zip 库）</h3>
 * package.json 无 jszip/fflate——不引新依赖，逐文件串行下载（downloadText 的
 * Blob+a[download] 判例），间隔 300ms；masked 内容由文件头注释如实标注
 * （groupExportFileBody，纯函数有单测）。导出前 Popconfirm 预览清单（份数+大小估计）。
 *
 * <h3>宽度记忆（零新键裁决）</h3>
 * 复用 infra.config.diffDrawer.width.v1（默认宽同为 1080，矩阵=跨环境比较视图——
 * GroupDiffDrawer 复用同键同理由；prefsKeys 注册表不动，本波零新键）。
 */

/** 矩阵的一行（一份文件）。 */
interface MatrixRow {
  dataId: string;
  /** 基准列指纹（列表通道 entry.md5；null=列表没给，行结论 unknown 不编造）。 */
  baseMd5: string | null;
  /** namespaceId → 格。基准格初始化即 present，其余 running 等探测。 */
  cells: Record<string, MatrixCell>;
}

/** 行尾汇总的展示文案与语义色。 */
const VERDICT_LABEL: Record<MatrixRowVerdict, { text: string; tone: SemanticTagTone | null }> = {
  consistent: { text: '一致', tone: 'success' },
  diverged: { text: '偏离', tone: 'warning' },
  'base-only': { text: '仅基准环境', tone: 'info' },
  unknown: { text: '指纹未知', tone: null },
  empty: { text: '全环境缺失', tone: null },
};

export default function GroupEnvMatrixDrawer({
  open,
  onClose,
  group,
  baseNamespaceId,
  namespaces,
  onCompare,
}: {
  open: boolean;
  onClose: () => void;
  /** 要矩阵化的分组名。 */
  group: string | null;
  /** 基准环境（打开时的 activeNamespaceId 或调用方显式指定）：行清单来源 + md5 比对锚。 */
  baseNamespaceId: string | null;
  /** 全部命名空间（列序：基准最前，其余按传入顺序）。 */
  namespaces: Array<{ namespaceId: string; namespaceName: string | null }>;
  /**
   * 点偏离格回调（本组件只 emit，不内嵌对比视图）：参数为目标命名空间——
   * 调用方接 ConfigDiffDrawer（基准↔该环境）。
   */
  onCompare?: (dataId: string, namespaceId: string) => void;
}): React.JSX.Element {
  const [rows, setRows] = useState<MatrixRow[]>([]);
  /** 行清单原始条目（导出计划的 format/sizeBytes 来源；矩阵渲染只用 dataId/baseMd5）。 */
  const [entries, setEntries] = useState<ConfigEntry[]>([]);
  const [listFailed, setListFailed] = useState(false);
  const [running, setRunning] = useState(false);
  const [truncation, setTruncation] = useState<{ truncated: boolean; totalFiles: number } | null>(null);
  const [exporting, setExporting] = useState(false);
  /** 防串台 epoch：关闭/换组作废在途回包（GroupDiffDrawer 同范式）。 */
  const epochRef = useRef(0);

  const { drawerWidth, startDrawerResize, resetDrawerWidth } =
    useResizableDrawer('infra.config.diffDrawer.width.v1');

  /** 列序：基准最前（◆ 标），其余按 namespaces 顺序。 */
  const columnNamespaceIds = useMemo(() => [
    ...namespaces.filter((item) => item.namespaceId === baseNamespaceId),
    ...namespaces.filter((item) => item.namespaceId !== baseNamespaceId),
  ].map((item) => item.namespaceId), [namespaces, baseNamespaceId]);

  const patchCell = useCallback((epoch: number, dataId: string, namespaceId: string, patch: Partial<MatrixCell>) => {
    if (epochRef.current !== epoch) {
      return;
    }
    setRows((prev) => prev.map((row) => (
      row.dataId === dataId
        ? { ...row, cells: { ...row.cells, [namespaceId]: { ...row.cells[namespaceId], ...patch } } }
        : row
    )));
  }, []);

  const start = useCallback(async () => {
    if (!group || !baseNamespaceId) {
      return;
    }
    const epoch = epochRef.current + 1;
    epochRef.current = epoch;
    setRunning(true);
    setListFailed(false);
    setRows([]);
    setEntries([]);
    setTruncation(null);
    try {
      const page = await listConfigEntries({
        namespaceId: baseNamespaceId,
        group,
        pageNum: 1,
        pageSize: 200,
      });
      if (epochRef.current !== epoch) {
        return;
      }
      // 截断/排序复用 buildGroupDiffPlan（单侧清单=左侧）：字典序稳定截断，
      // 与整组对比同一纪律——本模块不另造第二套窗口规则。
      const plan = buildGroupDiffPlan(page.records.map((entry) => entry.dataId), [], GROUP_DIFF_MAX_FILES);
      setTruncation({ truncated: plan.truncated, totalFiles: plan.totalFiles });
      setEntries(page.records);
      setRows(plan.items.map((item) => {
        const entry = page.records.find((record) => record.dataId === item.dataId);
        return {
          dataId: item.dataId,
          baseMd5: entry?.md5 ?? null,
          cells: initMatrixRowCells(columnNamespaceIds, baseNamespaceId, entry?.md5 ?? null),
        };
      }));
      // 探测任务 = 文件 × 非基准环境，平铺进 ≤3 并发池（任务只吃 etag；
      // 原文随响应到达但本视图不渲染——见头注释数据面取舍）。
      const targets = plan.items.flatMap((item) => (
        columnNamespaceIds
          .filter((namespaceId) => namespaceId !== baseNamespaceId)
          .map((namespaceId) => ({ dataId: item.dataId, namespaceId }))
      ));
      await runConcurrencyPool(targets, async (target) => {
        patchCell(epoch, target.dataId, target.namespaceId, { state: 'running', md5: null });
        try {
          const result = await getConfigContent({
            namespaceId: target.namespaceId,
            group,
            dataId: target.dataId,
          });
          // etag 缺失（旧网关无响应头）→ md5 保持 null：格显「md5 未知」，
          // 行结论只基于返回了 md5 的格——不编造指纹（ConfigEnvOverviewDrawer 同判例）。
          patchCell(epoch, target.dataId, target.namespaceId, { state: 'present', md5: result.etag ?? null });
        } catch (error: unknown) {
          // CONFIG_NOT_FOUND → absent（「有没有」恰是矩阵要回答的问题）；
          // 其余（超时/网关 5xx）→ error 如实标「不可达」——绝不把「查不到」画成「没有」。
          const absent = error instanceof ApiError && error.domainCode === 'CONFIG_NOT_FOUND';
          const errorText = error instanceof ApiError
            ? `查询失败（${error.domainCode ?? `HTTP ${error.httpStatus ?? '网络'}` }）`
            : '查询失败（网络或未知错误）';
          patchCell(epoch, target.dataId, target.namespaceId, absent
            ? { state: 'absent', md5: null }
            : { state: 'error', md5: null, errorText });
        }
      }, { concurrency: GROUP_EXPORT_POOL_CONCURRENCY, shouldStop: () => epochRef.current !== epoch });
    } catch {
      // 行清单都没拿到：没有可矩阵化的对象（≠该组没有文件），可重试
      if (epochRef.current === epoch) {
        setListFailed(true);
      }
    } finally {
      if (epochRef.current === epoch) {
        setRunning(false);
      }
    }
  }, [group, baseNamespaceId, columnNamespaceIds, patchCell]);

  useEffect(() => {
    if (open) {
      epochRef.current += 1;
      setRows([]);
      setEntries([]);
      setTruncation(null);
      setListFailed(false);
      setRunning(false);
      setExporting(false);
      void start();
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps -- 打开动作驱动；start 闭包已含 group/base/namespaces 派生
  }, [open, group, baseNamespaceId]);

  const cancel = useCallback(() => {
    epochRef.current += 1;
    setRunning(false);
  }, []);

  /** 每行 verdict（纯函数，基准列下标=0——列序基准最前是构造保证）。 */
  const verdicts = useMemo(
    () => rows.map((row) => matrixRowVerdict(columnNamespaceIds.map((id) => row.cells[id]), 0)),
    [rows, columnNamespaceIds],
  );
  const summary = useMemo(() => countMatrixRowVerdicts(verdicts), [verdicts]);
  /** 探测进度：格子终态数 / 总格数（含基准格——初始化即终态，天然计入分母）。 */
  const totalCells = rows.length * columnNamespaceIds.length;
  const settledCells = rows.reduce((sum, row) => sum + columnNamespaceIds
    .filter((id) => row.cells[id]?.state !== 'running').length, 0);
  const percent = totalCells ? Math.round((settledCells / totalCells) * 100) : 0;

  /** 导出计划（预览+执行共用；entries 全量传入，截断由纯函数统一裁决）。 */
  const exportPlan = useMemo(() => buildGroupExportPlan(entries), [entries]);

  /**
   * 整组导出（降级方案执行段）：3 并发拉原文 → 串行 300ms 逐个触发下载。
   * 失败文件跳过并计数（不连坐）；masked 内容文件头注释标注（纯函数）。
   */
  const runExport = useCallback(async () => {
    if (!group || !baseNamespaceId || !exportPlan.items.length) {
      return;
    }
    setExporting(true);
    // 导出启动时的探测代（重开/重新探测会 bump epochRef——在途拉取据此作废）
    const exportEpoch = epochRef.current;
    const bodies = new Map<string, { content: string; format: string; masked: boolean }>();
    const failedDataIds: string[] = [];
    await runConcurrencyPool(exportPlan.items, async (item) => {
      try {
        const { content } = await getConfigContent({
          namespaceId: baseNamespaceId,
          group,
          dataId: item.dataId,
        });
        bodies.set(item.dataId, {
          content: content.content,
          format: content.format,
          masked: content.masked === true,
        });
      } catch {
        failedDataIds.push(item.dataId);
      }
    // shouldStop 与探测段同款（波9 兵蚁 P3-4）：导出进行中重新探测/换组，在途拉取作废，
    // 不把旧组文件下进新一轮（取消纪律对称；下载段是 300ms 串行队列，天然短促不中断）。
    }, { concurrency: GROUP_EXPORT_POOL_CONCURRENCY, shouldStop: () => epochRef.current !== exportEpoch });
    const okItems = exportPlan.items.filter((item) => bodies.has(item.dataId));
    await serializeDownloads(okItems, (item) => {
      const body = bodies.get(item.dataId);
      if (!body) {
        return;
      }
      downloadText(
        item.filename,
        groupExportFileBody(body.content, {
          masked: body.masked,
          format: body.format,
          namespaceId: baseNamespaceId,
          group,
          dataId: item.dataId,
          exportedAt: new Date(),
        }),
        groupExportMime(body.format),
      );
    }, GROUP_EXPORT_DOWNLOAD_INTERVAL_MS);
    setExporting(false);
    notify(`整组导出完成：${okItems.length}/${exportPlan.items.length} 份`
      + (failedDataIds.length ? `，${failedDataIds.length} 份读取失败已跳过` : '')
      + (exportPlan.truncated ? `（该组共 ${exportPlan.totalFiles} 份，单轮上限 ${GROUP_DIFF_MAX_FILES}）` : ''));
  }, [group, baseNamespaceId, exportPlan]);

  const baseNamespaceName = namespaces.find((item) => item.namespaceId === baseNamespaceId)?.namespaceName;

  return (
    <Drawer
      rootClassName="infra-console-layer"
      open={open}
      onClose={onClose}
      width={drawerWidth ?? 'min(1080px, 100vw)'}
      destroyOnHidden
      title={group ? `组 × 环境矩阵 · ${group}` : '组 × 环境矩阵'}
      extra={rows.length ? (
        <Space size={8}>
          <Typography.Text style={{ fontSize: 12, fontVariantNumeric: 'tabular-nums' }}>
            一致 {summary.consistent} · 偏离 {summary.diverged} · 仅基准 {summary.baseOnly}
            {summary.unknown ? ` · 未知 ${summary.unknown}` : ''}{summary.empty ? ` · 缺失 ${summary.empty}` : ''}
          </Typography.Text>
          {/* 整组导出接入点：预览（份数+大小估计）确认后串行逐文件下载（无 zip 库降级方案） */}
          <Popconfirm
            title={`导出整组（${exportPlan.items.length} 份）`}
            description={`浏览器将每 300ms 依次触发 ${exportPlan.items.length} 次下载`
              + (exportPlan.estimatedBytes !== null
                ? `，合计约 ${(exportPlan.estimatedBytes / 1024).toFixed(1)} KB`
                : '（文件大小未知）')
              + (exportPlan.truncated ? `；该组共 ${exportPlan.totalFiles} 份，单轮上限 ${GROUP_DIFF_MAX_FILES}` : '')
              + '。'}
            okText="开始下载"
            cancelText="取消"
            disabled={exporting || !exportPlan.items.length}
            onConfirm={() => void runExport()}
          >
            <Button
              size="small"
              loading={exporting}
              disabled={!exportPlan.items.length}
              title={`逐文件下载（串行间隔 300ms，并发 ${GROUP_EXPORT_POOL_CONCURRENCY} 拉取原文）；脱敏内容会在文件头注释标注 MASKED`}
            >
              导出整组（{exportPlan.items.length} 份）
            </Button>
          </Popconfirm>
          {running ? (
            <>
              <Button size="small" danger onClick={cancel}>取消（{settledCells}/{totalCells}）</Button>
              <Progress percent={percent} size="small" style={{ width: 140, margin: 0 }} aria-label={`矩阵探测进度 ${percent}%`} />
            </>
          ) : (
            <Button size="small" onClick={() => void start()} title="重新拉取清单并重新探测全部环境">重新探测</Button>
          )}
        </Space>
      ) : null}
    >
      <div
        className="infra-drawer-resize-handle"
        role="separator"
        aria-orientation="vertical"
        aria-label="拖拽调整抽屉宽度，双击恢复默认"
        title="拖拽调整宽度；双击恢复默认宽度"
        onMouseDown={startDrawerResize}
        onDoubleClick={resetDrawerWidth}
      />
      <Typography.Paragraph type="secondary" style={{ fontSize: 12, marginBottom: 8 }}>
        基准环境 <Typography.Text strong>{baseNamespaceName || baseNamespaceId || '—'}</Typography.Text>（◆ 列，
        md5 比对锚）· 每格 = 该环境 getConfig 的 ETag 指纹（不拉原文渲染）；偏离格可点击发起与基准的对比。
      </Typography.Paragraph>

      {listFailed ? (
        <Alert
          type="error"
          showIcon
          message="分组文件清单读取失败"
          description="基准环境的组内清单没拿到就没法构建矩阵（这不代表该分组没有文件）。可重试。"
          action={<Button size="small" onClick={() => void start()}>重试</Button>}
        />
      ) : null}

      {truncation?.truncated ? (
        <Alert
          type="warning"
          showIcon
          style={{ marginBottom: 8 }}
          message={`该组共 ${truncation.totalFiles} 个文件，单轮上限 ${GROUP_DIFF_MAX_FILES}——矩阵只取前 ${rows.length} 个（按 Data ID 序）`}
        />
      ) : null}

      {rows.length ? (
        <div aria-label="组环境矩阵" data-testid="cc-group-env-matrix">
          <div
            style={{
              display: 'grid',
              gridTemplateColumns: `minmax(200px, 1.6fr) repeat(${columnNamespaceIds.length}, minmax(110px, 1fr)) 110px`,
              gap: 10,
              padding: '6px 6px',
              borderTop: '1px solid var(--qh-border-secondary)',
              borderBottom: '1px solid var(--qh-border-secondary)',
              fontSize: 12,
            }}
          >
            <Typography.Text type="secondary" strong>Data ID</Typography.Text>
            {columnNamespaceIds.map((namespaceId, index) => (
              // R186 扁平高亮：namespaceId 是机器坐标（dev/qa/uat…），列头补 mono
              // 与 .mcp-cell-mono 锚点同语义（.cc-groupdiff-dataid 同值判例）。
              <Typography.Text
                key={namespaceId}
                type="secondary"
                strong
                style={{ overflowWrap: 'break-word', fontFamily: 'var(--qh-mono)' }}
                title={namespaceId}
              >
                {index === 0 ? '◆ ' : ''}{namespaceId}
              </Typography.Text>
            ))}
            <Typography.Text type="secondary" strong>结论</Typography.Text>
          </div>
          {rows.map((row, rowIndex) => {
            const verdict = verdicts[rowIndex];
            const verdictLabel = VERDICT_LABEL[verdict];
            return (
              <div
                key={row.dataId}
                style={{
                  display: 'grid',
                  gridTemplateColumns: `minmax(200px, 1.6fr) repeat(${columnNamespaceIds.length}, minmax(110px, 1fr)) 110px`,
                  gap: 10,
                  padding: '6px 6px',
                  borderTop: '1px solid var(--qh-border-secondary)',
                  fontSize: 12,
                  alignItems: 'baseline',
                }}
              >
                {/* R186 扁平高亮：dataId 是机器坐标——复用 .cc-groupdiff-dataid
                    （GroupDiffDrawer.tsx:548 同款，mono 定义在 config-center.css，此处零新 CSS） */}
                <Typography.Text className="cc-groupdiff-dataid" title={row.dataId}>
                  {softBreakPoints(row.dataId).map((part, partIndex) => (
                    <React.Fragment key={`${part}-${partIndex}`}>{part}<wbr /></React.Fragment>
                  ))}
                </Typography.Text>
                {columnNamespaceIds.map((namespaceId, columnIndex) => {
                  // cell 兜底（波9 兵蚁 P2）：矩阵打开期间 namespaces 数组变化（新增 ns）时
                  // columnNamespaceIds 增列而 cells 未初始化——按 running 占位，探测段补齐。
                  const cell = row.cells[namespaceId] ?? { state: 'running' as const, md5: null };
                  return (
                  <MatrixCellView
                    key={namespaceId}
                    cell={cell}
                    isBase={columnIndex === 0}
                    // 跨通道比对走归一（裸 entry.md5 vs ETag 带引号形态，
                    // 与 matrixRowVerdict 同纪律——见 normalizeMatrixMd5 javadoc）
                    diverged={cell.state === 'present'
                      && !!row.baseMd5
                      && !!cell.md5
                      && normalizeMatrixMd5(cell.md5) !== normalizeMatrixMd5(row.baseMd5)}
                    canCompare={Boolean(onCompare)}
                    onCompare={() => onCompare?.(row.dataId, namespaceId)}
                  />
                  );
                })}
                <span>
                  {verdictLabel.tone ? (
                    <SemanticTag tone={verdictLabel.tone}>{verdictLabel.text}</SemanticTag>
                  ) : (
                    <Typography.Text type="secondary" style={{ fontSize: 12 }}>{verdictLabel.text}</Typography.Text>
                  )}
                </span>
              </div>
            );
          })}
        </div>
      ) : running ? (
        <Typography.Text type="secondary">正在读取基准环境的分组文件清单…</Typography.Text>
      ) : !listFailed && open ? (
        <Alert
          type="info"
          showIcon
          message="该分组在基准环境没有配置文件"
          description="行清单来自基准环境的组内配置列表——基准侧为空就没有可矩阵化的行。"
        />
      ) : null}
    </Drawer>
  );
}

/** 单格视图：有(✓+md5 短码 mono)/无(—)/不可达(如实标)/查询中；偏离格可点发起对比。 */
function MatrixCellView({
  cell,
  isBase,
  diverged,
  canCompare,
  onCompare,
}: {
  cell: MatrixCell;
  isBase: boolean;
  /** present 且与基准 md5 不同（点击回调只在这种格上开放）。 */
  diverged: boolean;
  canCompare: boolean;
  onCompare: () => void;
}): React.JSX.Element {
  const clickable = diverged && canCompare;
  const body = cell.state === 'running'
    ? <Typography.Text type="secondary" style={{ fontSize: 12 }}>查询中…</Typography.Text>
    : cell.state === 'absent'
      ? <Typography.Text type="secondary" style={{ fontSize: 12 }}>—</Typography.Text>
      : cell.state === 'error'
        ? (
          <Typography.Text type="secondary" style={{ fontSize: 12, color: 'var(--qh-warning)' }} title={cell.errorText}>
            不可达
          </Typography.Text>
        )
        : (
          <Typography.Text
            style={{
              fontFamily: 'var(--qh-mono)',
              fontVariantNumeric: 'tabular-nums',
              fontSize: 12,
              color: diverged ? 'var(--qh-warning)' : undefined,
            }}
            title={cell.md5 ?? '该环境未返回 md5（旧网关无 ETag 响应头）'}
          >
            {isBase ? '◆ ' : ''}{cell.md5 ? `✓ ${shortMd5(normalizeMatrixMd5(cell.md5))}` : '✓ md5 未知'}
          </Typography.Text>
        );
  if (clickable) {
    return (
      <span>
        <button
          type="button"
          onClick={onCompare}
          title="与基准环境对比此文件（打开单文件对比抽屉）"
          style={{
            background: 'transparent',
            border: 0,
            padding: 0,
            cursor: 'pointer',
            textAlign: 'left',
            textDecoration: 'underline',
            font: 'inherit',
          }}
        >
          {body}
        </button>
      </span>
    );
  }
  return <span>{body}</span>;
}
