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
 * <h3>零新 CSS</h3> 条目用原生 button + 内联样式（复用 --qh-* 令牌），
 * 样式预算零压力；md5 短码复用跨页原语 .infra-code-chip（既有 CSS，非新增）；
 * 列表滚动复用外层 <pre> 的 max-height。
 */
const HISTORY_PAGE_SIZE = 10;

export default function ConfigHistoryPanel({
  namespaceId,
  group,
  dataId,
  activeNid,
  onPick,
  onRollback,
  canRollback,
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
}): React.JSX.Element {
  const [entries, setEntries] = React.useState<ConfigHistoryEntry[]>([]);
  const [loading, setLoading] = React.useState(true);
  const [loadingMore, setLoadingMore] = React.useState(false);
  const [failed, setFailed] = React.useState(false);
  const [unavailable, setUnavailable] = React.useState(false);
  const [page, setPage] = React.useState(0);
  const [totalPages, setTotalPages] = React.useState(1);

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
            style={{ display: 'flex', alignItems: 'baseline', gap: 8, borderTop: '1px solid var(--qh-border-secondary)' }}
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
                padding: '7px 6px',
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
            padding: '6px 6px',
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
