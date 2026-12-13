import React from 'react';
import { PanelSkeleton } from '../../components/console/PanelSkeleton';
import { LoadFailureAlert } from '../../components/LoadFailureAlert';
import { Alert, Typography } from 'antd';
import {
  isHistoryNotAvailable,
  listConfigHistory,
  type ConfigHistoryEntry,
} from '../../api/configCenter';
import { formatHistoryTimestamp, historyActorText, shortMd5 } from './history';
import { EmptyState } from '../../components/EmptyState';
import { ConsoleTable } from '../../components/table/ConsoleTable';
import { SectionHint } from '../../components/SectionHint';

/*
 * 抽屉内嵌的配置历史面板（2026-11-20 W19）。
 *
 * <h3>能力探测透明（任务钉的口径）</h3>
 * 「历史」按钮**常驻**——数据面支不支持历史，点开才知道：409（或 200 体
 * available=false）时内嵌一条诚实提示「该数据面不支持历史查询」，**不藏按钮**。
 * 把不支持做成「没有按钮」会让用户以为功能丢了/权限没了，两种误读都比
 * 「点开看到不支持」更贵。
 *
 * <h3>分页口径：前 10 条 + 显示更多</h3>
 * 对齐配置列表 / xns 面板的 reveal 范式（append 下一页），不做页码翻页——
 * 历史条目是「翻最近几次改动」，往下加载比跳页更贴近动线。
 *
 * <h3>2026-11-22 波14 W-F10 S3 P0：双选版本对比</h3>
 * 「点行=查看该版原文」的既有语义不破坏——对比是**独立**的第二动作：每行（含
 * 顶部「当前版」哨兵行）带「对比」勾选钮，第一个勾选=A 基线侧、第二个=B 对比侧
 * （两满后再勾=替换 B 侧，A 是既定基线）；凑齐一对经 onDiffPair 上抛给抽屉调
 * /diff-history（current 哨兵行即「当前版」选项）。取消任一侧时上抛 null（抽屉
 * 清空结果）。
 *
 * <h3>零新 CSS</h3> 条目用原生 button + 内联样式（复用 --qh-* 令牌），
 * 样式预算零压力；md5 短码复用跨页原语 .infra-code-chip（既有 CSS，非新增）；
 * 列表滚动复用外层 <pre> 的 max-height。
 */
const HISTORY_PAGE_SIZE = 10;
/** diff-history 的当前版哨兵（后端契约：fromNid/toNid 可传 "current"）。 */
const CURRENT_NID = 'current';

/** 双选凑齐的一对版本（A=from 基线侧，B=to 对比侧；label 供 diff 头部标注）。 */
export interface ConfigHistoryDiffPair {
  fromNid: string;
  toNid: string;
  fromLabel: string;
  toLabel: string;
}

export default function ConfigHistoryPanel({
  namespaceId,
  group,
  dataId,
  activeNid,
  onPick,
  onRollback,
  canRollback,
  masked,
  onDiffPair,
}: {
  namespaceId: string;
  group: string;
  dataId: string;
  /** 正在查看的历史版 nid（null=当前版）；命中条目高亮，让人知道自己在看哪一版。 */
  activeNid: string | null;
  /** 点选某条历史：由抽屉切原文渲染区到该版本。 */
  onPick: (entry: ConfigHistoryEntry) => void;
  /**
   * 回滚到此版（2026-11-21 写侧闭环）：拉取该版本原文作草稿初值，喂编辑抽屉
   * （seedDraft）——天然复用 diff 预览+校验门+409 冲突+双红线四道闸。
   * 脱敏历史版（masked）由编辑抽屉的既有禁发兜底挡住。
   */
  onRollback?: (entry: ConfigHistoryEntry) => void;
  /** 回滚权限门（infra:config:write，页面层判定）；false 不渲染回滚钮。 */
  canRollback?: boolean;
  /** 服务端返回 masked=true 时锁定只读（默认保护生产配置；宿主显式开启 maskAllSecrets=true 时同样生效）。 */
  masked?: boolean;
  /**
   * 双选对比（2026-11-22 波14 W-F10）：凑齐 A/B 对时上抛（抽屉调 /diff-history）；
   * 不足一对时上抛 null（抽屉清空结果）。不传则整组对比交互不渲染（单选语义零变化）。
   */
  onDiffPair?: (pair: ConfigHistoryDiffPair | null) => void;
}): React.JSX.Element {
  const [entries, setEntries] = React.useState<ConfigHistoryEntry[]>([]);
  const [loading, setLoading] = React.useState(true);
  const [failed, setFailed] = React.useState(false);
  const [unavailable, setUnavailable] = React.useState(false);
  /** 1-based UI 页码（后端 /history 契约为 0-based，调用时转 page - 1）。 */
  const [page, setPage] = React.useState(1);
  const [pageSize, setPageSize] = React.useState(HISTORY_PAGE_SIZE);
  const [totalPages, setTotalPages] = React.useState(1);
  /** 防串台 epoch：快速翻页/换坐标作废慢回包。 */
  const epochRef = React.useRef(0);
  /** 跨页版本对比标签缓存（A 选在第 1 页、B 选在第 2 页时仍可展示 A 的时间戳）。 */
  const labelByNidRef = React.useRef<Map<string, string>>(new Map());
  /*
   * 双选对比态（2026-11-22 波14 W-F10）：值为 nid 或 CURRENT_NID 哨兵。
   * 面板自有会话态——关抽屉随 destroyOnHidden 卸载重置，不落盘。
   */
  const [diffPickA, setDiffPickA] = React.useState<string | null>(null);
  const [diffPickB, setDiffPickB] = React.useState<string | null>(null);

  const load = React.useCallback(async (targetPage: number, targetPageSize: number) => {
    const epoch = epochRef.current + 1;
    epochRef.current = epoch;
    setLoading(true);
    setFailed(false);
    setUnavailable(false);
    try {
      const result = await listConfigHistory({
        namespaceId,
        group,
        dataId,
        pageNum: Math.max(0, targetPage - 1),
        pageSize: targetPageSize,
      });
      if (epochRef.current !== epoch) {
        return;
      }
      if (!result.available) {
        // 200 但服务端声明不支持：与 409 同一条降级路径（防御位，见 api 注释）
        setUnavailable(true);
        return;
      }
      for (const entry of result.records) {
        labelByNidRef.current.set(entry.nid, formatHistoryTimestamp(entry.lastModifiedAt));
      }
      setTotalPages(Math.max(1, result.totalPages));
      setPage(targetPage);
      setPageSize(targetPageSize);
      setEntries(result.records);
    } catch (error) {
      if (epochRef.current !== epoch) {
        return;
      }
      if (isHistoryNotAvailable(error)) {
        setUnavailable(true);
        return;
      }
      // 其它失败（超时/5xx）按 failed 态呈现 + 重试，与原文抽屉同范式
      setFailed(true);
    } finally {
      if (epochRef.current === epoch) {
        setLoading(false);
      }
    }
  }, [namespaceId, group, dataId]);

  React.useEffect(() => {
    labelByNidRef.current.clear();
    void load(1, HISTORY_PAGE_SIZE);
  }, [load]);

  const retry = () => {
    setFailed(false);
    void load(page, pageSize);
  };

  /* ── 双选对比（2026-11-22 波14 W-F10 S3 P0）────────────────────────── */

  /** 勾选侧的展示标签：nid → 该版时间；current 哨兵 → 「当前版」。 */
  const diffPickLabel = React.useCallback((nid: string): string => {
    if (nid === CURRENT_NID) {
      return '当前版';
    }
    const cached = labelByNidRef.current.get(nid);
    if (cached) {
      return cached;
    }
    const entry = entries.find((candidate) => candidate.nid === nid);
    return entry ? formatHistoryTimestamp(entry.lastModifiedAt) : `nid ${nid}`;
  }, [entries]);

  /**
   * 勾选/取消一个版本：已选中→取消；空位→按序占 A、B；两满→替换 B 侧
   * （A 是既定基线，后勾的成为新对比侧——比「先清空再选」少一步且意图直读）。
   */
  const toggleDiffPick = (nid: string) => {
    if (diffPickA === nid) {
      setDiffPickA(null);
      return;
    }
    if (diffPickB === nid) {
      setDiffPickB(null);
      return;
    }
    if (diffPickA === null) {
      setDiffPickA(nid);
      return;
    }
    if (diffPickB === null) {
      setDiffPickB(nid);
      return;
    }
    setDiffPickB(nid);
  };

  /** 凑齐一对才上抛；任一侧取消上抛 null（抽屉清结果）。onDiffPair 由抽屉 useCallback 稳定。 */
  React.useEffect(() => {
    if (!onDiffPair) {
      return;
    }
    if (diffPickA && diffPickB && diffPickA !== diffPickB) {
      onDiffPair({
        fromNid: diffPickA,
        toNid: diffPickB,
        fromLabel: diffPickLabel(diffPickA),
        toLabel: diffPickLabel(diffPickB),
      });
    } else {
      onDiffPair(null);
    }
  }, [diffPickA, diffPickB, onDiffPair, diffPickLabel]);

  /** 「对比」勾选钮（与「回滚到此版」同款次级动作形态；A/B 态直读）。 */
  const diffToggleButton = (nid: string) => {
    if (!onDiffPair) {
      return null;
    }
    const picked = diffPickA === nid ? 'A' : diffPickB === nid ? 'B' : null;
    return (
      <button
        type="button"
        data-testid="cc-history-diff-pick"
        aria-pressed={picked !== null}
        onClick={() => toggleDiffPick(nid)}
        title={picked
          ? `已选为对比 ${picked} 侧（${diffPickLabel(nid)}），点击取消`
          : '勾选参与版本对比：第一个勾选=A 基线侧，第二个=B 对比侧（可在顶部选「当前版」）'}
        style={{
          flex: '0 0 auto',
          padding: '2px 8px',
          background: 'transparent',
          border: `1px solid ${picked ? 'var(--qh-primary)' : 'var(--qh-border-secondary)'}`,
          borderRadius: 'var(--infra-radius-md)',
          cursor: 'pointer',
          fontSize: 12,
          color: 'var(--qh-primary)',
        }}
      >
        对比{picked ? ` ${picked}` : ''}
      </button>
    );
  };

  if (loading && !entries.length) {
    return <PanelSkeleton rows={6} />;
  }
  if (unavailable) {
    return (
      <Alert
        type="info"
        showIcon
        message="该数据面不支持历史查询"
        description="当前接入的配置数据面没有开放历史版本接口（HTTP 409 · HISTORY_NOT_AVAILABLE）。这不是网络故障，也不是权限不足——历史能力取决于数据面本身，当前版原文不受影响。"
      />
    );
  }
  if (failed && !entries.length) {
    return (
      <LoadFailureAlert
        title="历史列表未加载"
        description="请求失败或数据面超时——这不代表该配置没有历史，请重试。"
        onRetry={retry}
      />
    );
  }
  if (!entries.length) {
    /* 2026-12-02 空态单源：面板级空态改用 EmptyState（compact=抽屉嵌套档），
       与全站 13 个宿主同一视觉（Alert 式「暂无…」是第二套空态）。 */
    return (
      <EmptyState
        compact
        description="暂无历史记录"
        hint="数据面没有返回该配置的任何历史版本。"
      />
    );
  }
  const total = totalPages <= 1
    ? entries.length
    : (page >= totalPages ? (totalPages - 1) * pageSize + entries.length : totalPages * pageSize);
  /*
   * 2026-12-07 统一真分页：历史列表切到服务端真实翻页（ConsoleTable manual pagination + ConsolePager），
   * 替换旧「显示更多」追加模式；哨兵「当前版」在首页置顶呈现。
   */
  const historyRows: Array<{ kind: 'current' } | { kind: 'entry'; entry: ConfigHistoryEntry }> = [];
  if (onDiffPair && entries.length && page === 1) {
    historyRows.push({ kind: 'current' });
  }
  for (const entry of entries) {
    historyRows.push({ kind: 'entry', entry });
  }
  return (
    <div aria-label="配置历史版本列表">
      {/* 波15 W-B5：头部口径句 '4px 6px' → '4px 8px'（DetailDrawer 同节协同值；左缘随行内距 8px 对齐） */}
      {onDiffPair ? (
        <SectionHint>
          点行=查看该版原文；勾「对比」选两版（可含当前版）在下方出两版差异。
        </SectionHint>
      ) : null}
      <ConsoleTable<{ kind: 'current' } | { kind: 'entry'; entry: ConfigHistoryEntry }>
        tableId="config|history"
        density="compact"
        loading={loading}
        loadError={failed ? {
          title: '历史列表未加载',
          description: '请求失败或数据面超时——这不代表该配置没有历史，请重试。',
          onRetry: retry,
        } : null}
        rowKey={(row) => (row.kind === 'current' ? CURRENT_NID : row.entry.nid)}
        storageKey="infra.configCenter.historyColWidths.v1"
        fitToContainer
        findTextOf={(row) => (row.kind === 'current'
          ? '当前版 current'
          : `${formatHistoryTimestamp(row.entry.lastModifiedAt)} ${historyActorText(row.entry)} ${row.entry.md5}`)}
        activeRowKey={activeNid}
        rowClassName={() => 'config-center-data-row'}
        onRowActivate={(row) => {
          if (row.kind === 'entry') {
            onPick(row.entry);
          }
        }}
        data={historyRows}
        pagination={{
          manual: true,
          page,
          pageSize,
          total,
          pageSizeOptions: [10, 20, 50],
          showSizeChanger: true,
          visibility: 'always',
          summary: totalPages <= 1
            ? `共 ${entries.length.toLocaleString()} 条 · 第 1/1 页 · 每页 ${pageSize} 条`
            : `第 ${page}/${totalPages} 页 · 每页 ${pageSize} 条（本页 ${entries.length} 条）`,
          onChange: (nextPage, nextSize) => {
            const target = nextSize === pageSize ? nextPage : 1;
            void load(target, nextSize);
          },
        }}
        columns={[
          {
            key: 'version',
            widthKey: 'config|history|version',
            title: '版本',
            width: 200,
            sortKind: 'time',
            sortValue: (row) => (row.kind === 'current' ? Number.MAX_SAFE_INTEGER : row.entry.lastModifiedAt),
            render: (_value: unknown, row) => {
              if (row.kind === 'current') {
                return (
                  <span style={{ display: 'inline-flex', alignItems: 'baseline', gap: 8, minWidth: 0 }}>
                    <Typography.Text type="secondary" style={{ fontFamily: 'var(--qh-mono)', fontVariantNumeric: 'tabular-nums', whiteSpace: 'nowrap' }}>
                      当前版
                    </Typography.Text>
                    <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                      当前生效内容
                    </Typography.Text>
                  </span>
                );
              }
              const isActive = row.entry.nid === activeNid;
              return (
                <Typography.Text
                  type="secondary"
                  style={{ fontFamily: 'var(--qh-mono)', fontVariantNumeric: 'tabular-nums', whiteSpace: 'nowrap', opacity: isActive ? 1 : 0.85 }}
                  title={`nid ${row.entry.nid}`}
                >
                  {isActive ? '◆ ' : ''}{formatHistoryTimestamp(row.entry.lastModifiedAt)}
                </Typography.Text>
              );
            },
          },
          {
            key: 'actor',
            widthKey: 'config|history|actor',
            title: '操作人',
            width: 200,
            sortKind: 'text',
            sortValue: (row) => (row.kind === 'current' ? '' : historyActorText(row.entry)),
            render: (_value: unknown, row) => {
              if (row.kind === 'current') {
                return <Typography.Text type="secondary" style={{ fontSize: 12 }}>当前生效内容（diff 哨兵 current）</Typography.Text>;
              }
              const actor = historyActorText(row.entry);
              return actor
                ? <Typography.Text type="secondary" style={{ fontSize: 12, overflowWrap: 'break-word' }} title={actor}>{actor}</Typography.Text>
                : <span className="infra-muted" title="数据面未提供操作人/时间">—</span>;
            },
          },
          {
            key: 'md5',
            widthKey: 'config|history|md5',
            title: '内容 md5',
            width: 130,
            render: (_value: unknown, row) => (row.kind === 'current'
              ? null
              : <span className="infra-code-chip" title={`内容 md5 ${row.entry.md5}`}>{shortMd5(row.entry.md5)}</span>),
          },
          {
            key: 'diff',
            widthKey: 'config|history|diff',
            title: '对比',
            width: 90,
            searchable: false,
            render: (_value: unknown, row) => diffToggleButton(row.kind === 'current' ? CURRENT_NID : row.entry.nid),
          },
          {
            key: 'rollback',
            widthKey: 'config|history|rollback',
            title: '回滚',
            width: 110,
            searchable: false,
            render: (_value: unknown, row) => {
              if (row.kind === 'current' || !onRollback || !canRollback) return null;
              const lockedByMask = masked === true;
              return (
                <button
                  type="button"
                  disabled={lockedByMask}
                  onClick={(event) => {
                    event.stopPropagation();
                    if (!lockedByMask) {
                      onRollback(row.entry);
                    }
                  }}
                  title={lockedByMask
                    ? '含已脱敏密钥 · 控制台锁定只读（防 ****** 覆盖或误删真实凭据）'
                    : `以 ${formatHistoryTimestamp(row.entry.lastModifiedAt)} 的版本内容为草稿打开编辑器，走对比预览+校验门后受控发布`}
                  style={{
                    padding: '2px 8px',
                    background: 'transparent',
                    border: '1px solid var(--qh-border-secondary)',
                    borderRadius: 'var(--infra-radius-md)',
                    cursor: lockedByMask ? 'not-allowed' : 'pointer',
                    opacity: lockedByMask ? 0.45 : 1,
                    fontSize: 12,
                    color: lockedByMask ? 'var(--qh-text-tertiary)' : 'var(--qh-primary)',
                    whiteSpace: 'nowrap',
                  }}
                >
                  回滚到此版
                </button>
              );
            },
          },
        ]}
      />
    </div>
  );
}
