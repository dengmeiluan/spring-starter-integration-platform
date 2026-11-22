import React from 'react';
import { Alert, Button, Skeleton, Typography } from 'antd';
import {
  isHistoryNotAvailable,
  listConfigHistory,
  type ConfigHistoryEntry,
} from '../../api/configCenter';
import { formatHistoryTimestamp, historyActorText, shortMd5 } from './history';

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
  /**
   * 双选对比（2026-11-22 波14 W-F10）：凑齐 A/B 对时上抛（抽屉调 /diff-history）；
   * 不足一对时上抛 null（抽屉清空结果）。不传则整组对比交互不渲染（单选语义零变化）。
   */
  onDiffPair?: (pair: ConfigHistoryDiffPair | null) => void;
}): React.JSX.Element {
  const [entries, setEntries] = React.useState<ConfigHistoryEntry[]>([]);
  const [loading, setLoading] = React.useState(true);
  const [loadingMore, setLoadingMore] = React.useState(false);
  const [failed, setFailed] = React.useState(false);
  const [unavailable, setUnavailable] = React.useState(false);
  const [page, setPage] = React.useState(0);
  const [totalPages, setTotalPages] = React.useState(1);
  /*
   * 双选对比态（2026-11-22 波14 W-F10）：值为 nid 或 CURRENT_NID 哨兵。
   * 面板自有会话态——关抽屉随 destroyOnHidden 卸载重置，不落盘。
   */
  const [diffPickA, setDiffPickA] = React.useState<string | null>(null);
  const [diffPickB, setDiffPickB] = React.useState<string | null>(null);

  const load = React.useCallback(async (pageNum: number, append: boolean) => {
    if (append) {
      setLoadingMore(true);
    } else {
      setLoading(true);
      setFailed(false);
      setUnavailable(false);
    }
    try {
      const result = await listConfigHistory({
        namespaceId,
        group,
        dataId,
        pageNum,
        pageSize: HISTORY_PAGE_SIZE,
      });
      if (!result.available) {
        // 200 但服务端声明不支持：与 409 同一条降级路径（防御位，见 api 注释）
        setUnavailable(true);
        return;
      }
      setTotalPages(result.totalPages);
      setPage(pageNum);
      setEntries((prev) => (append ? [...prev, ...result.records] : result.records));
    } catch (error) {
      if (isHistoryNotAvailable(error)) {
        setUnavailable(true);
        return;
      }
      // 其它失败（超时/5xx）按 failed 态呈现 + 重试，与原文抽屉同范式
      setFailed(true);
    } finally {
      setLoading(false);
      setLoadingMore(false);
    }
  }, [namespaceId, group, dataId]);

  React.useEffect(() => {
    void load(0, false);
  }, [load]);

  const retry = () => {
    setFailed(false);
    void load(0, false);
  };

  /* ── 双选对比（2026-11-22 波14 W-F10 S3 P0）────────────────────────── */

  /** 勾选侧的展示标签：nid → 该版时间；current 哨兵 → 「当前版」。 */
  const diffPickLabel = React.useCallback((nid: string): string => {
    if (nid === CURRENT_NID) {
      return '当前版';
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

  if (loading) {
    return <Skeleton active title={false} paragraph={{ rows: 6 }} />;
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
  if (failed) {
    return (
      <Alert
        type="error"
        showIcon
        message="历史列表未加载"
        description="请求失败或数据面超时——这不代表该配置没有历史，请重试。"
        action={<Button size="small" onClick={retry}>重试</Button>}
      />
    );
  }
  if (!entries.length) {
    return (
      <Alert
        type="info"
        showIcon
        message="暂无历史记录"
        description="数据面没有返回该配置的任何历史版本。"
      />
    );
  }
  const hasMore = page < totalPages - 1;
  return (
    <div aria-label="配置历史版本列表">
      {/* 波15 W-B5：头部口径句 '4px 6px' → '4px 8px'（DetailDrawer 同节协同值；左缘随行内距 8px 对齐） */}
      {onDiffPair ? (
        <Typography.Text type="secondary" style={{ display: 'block', padding: '4px 8px', fontSize: 12 }}>
          点行=查看该版原文；勾「对比」选两版（可含当前版）在下方出两版差异。
        </Typography.Text>
      ) : null}
      {onDiffPair && entries.length ? (
        /* 「当前版」哨兵行（diff 的 current 侧）：不可点开原文（就是脚下这份），只参与对比勾选。 */
        <div
          style={{
            display: 'flex',
            alignItems: 'baseline',
            gap: 8,
            /* 波15 W-B5：哨兵行补内距 8px 8px（标尺归一）。条目行的高由内层 button 的内距
               撑，哨兵行没有内层 button——原先零内距，比条目行矮一格（节奏断裂）。 */
            padding: '8px 8px',
            borderTop: '1px solid var(--qh-border-secondary)',
          }}
        >
          <Typography.Text type="secondary" style={{ fontFamily: 'var(--qh-mono)', fontVariantNumeric: 'tabular-nums', whiteSpace: 'nowrap' }}>
            当前版
          </Typography.Text>
          <Typography.Text type="secondary" style={{ fontSize: 12, flex: '1 1 auto' }}>
            当前生效内容（diff 哨兵 current）
          </Typography.Text>
          {diffToggleButton(CURRENT_NID)}
        </div>
      ) : null}
      {entries.map((entry) => {
        const isActive = entry.nid === activeNid;
        /*
         * 操作人段（2026-11-20 C3，契约可选下发）：「谁在什么时候改的」是历史面板
         * 最被问的问题。拼装走纯函数 historyActorText（有单测），三字段全空给空串
         * ——展示层据此不渲染该段（诚实降级：数据面给不了就不显示，不编造占位）。
         */
        const actor = historyActorText(entry);
        /*
         * 2026-11-21 写侧闭环：版本行加「回滚到此版」。行主体与回滚钮平铺在 div 里
         * （config-center-row-wrap 同款裁决：button 嵌 button 是无效 ARIA）；
         * 权限门 canRollback=false 不渲染（PermissionButton「无权限返回 null」同语义）。
         */
        return (
          <div
            key={entry.nid}
            style={{
              display: 'flex',
              alignItems: 'baseline',
              gap: 8,
              /* 波15 W-B5：右内距 8 与哨兵行右内距同值——两行的「对比」钮右缘对齐（哨兵行
                 自带 8px 右内距，条目行容器原先零内距会把动作钮顶到列表右缘，错开 8px）。
                 纵向仍零内距：行高只由内层 button 撑（见下）。 */
              paddingRight: 8,
              borderTop: '1px solid var(--qh-border-secondary)',
            }}
          >
            <button
              type="button"
              onClick={() => onPick(entry)}
              title={`nid ${entry.nid} · md5 ${entry.md5}`}
              aria-current={isActive ? 'true' : undefined}
              style={{
                display: 'flex',
                flex: '1 1 auto',
                minWidth: 0,
                gap: 12,
                /* 波15 W-B5 标尺归一：'7px 6px' → '8px 8px'（DetailDrawer 工蚁同节协同值，4/8 纪律） */
                padding: '8px 8px',
                background: 'transparent',
                border: 0,
                cursor: 'pointer',
                textAlign: 'left',
                alignItems: 'baseline',
                justifyContent: 'space-between',
                opacity: isActive ? 1 : 0.85,
              }}
            >
              {/*
               * 波9 B4 + C5 色调分层：时间戳是机器读数——与同行 md5 同走 --qh-mono 等宽
               * （竖读对齐），颜色降 secondary（时间/操作人是背景信息，md5 版本指纹才是
               * 行的辨识主体）；md5 短码套 .infra-code-chip 跨页原语（主列表行同款：
               * 等宽 + bg-code 底的「机器读法」语言），title 悬停给全串。
               */}
              <Typography.Text type="secondary" style={{ fontFamily: 'var(--qh-mono)', fontVariantNumeric: 'tabular-nums', whiteSpace: 'nowrap' }}>
                {isActive ? '◆ ' : ''}{formatHistoryTimestamp(entry.lastModifiedAt)}
              </Typography.Text>
              {actor ? (
                <Typography.Text
                  type="secondary"
                  style={{ fontSize: 12, flex: '1 1 auto', textAlign: 'center', overflowWrap: 'break-word' }}
                  title={actor}
                >
                  {actor}
                </Typography.Text>
              ) : null}
              <span className="infra-code-chip" title={`内容 md5 ${entry.md5}`}>{shortMd5(entry.md5)}</span>
            </button>
            {diffToggleButton(entry.nid)}
            {onRollback && canRollback ? (
              <button
                type="button"
                onClick={() => onRollback(entry)}
                title={`以 ${formatHistoryTimestamp(entry.lastModifiedAt)} 的版本内容为草稿打开编辑器，走对比预览+校验门后受控发布`}
                style={{
                  flex: '0 0 auto',
                  padding: '2px 8px',
                  background: 'transparent',
                  border: '1px solid var(--qh-border-secondary)',
                  borderRadius: 'var(--infra-radius-md)',
                  cursor: 'pointer',
                  fontSize: 12,
                  color: 'var(--qh-primary)',
                }}
              >
                回滚到此版
              </button>
            ) : null}
          </div>
        );
      })}
      {hasMore ? (
        <button
          type="button"
          disabled={loadingMore}
          onClick={() => void load(page + 1, true)}
          aria-label="加载更多历史版本"
          style={{
            display: 'block',
            width: '100%',
            /* 波15 W-B5：'6px 6px' → '8px 8px'（与行内距同族，ConfigCenterPage 同值协同） */
            padding: '8px 8px',
            background: 'transparent',
            border: 0,
            borderTop: '1px solid var(--qh-border-secondary)',
            cursor: 'pointer',
            textAlign: 'left',
            opacity: 0.75,
          }}
        >
          {loadingMore ? '加载中…' : `显示更多（第 ${page + 1}/${totalPages} 页）`}
        </button>
      ) : null}
    </div>
  );
}
