import React from 'react';
import { PanelSkeleton } from '../../components/console/PanelSkeleton';
import { LoadFailureAlert } from '../../components/LoadFailureAlert';
import { Alert, Typography } from 'antd';
import {
  fetchConfigListeners,
  getConfigContent,
  isListenerNotAvailable,
  type ConfigListener,
  type ConfigListenersResult,
} from '../../api/configCenter';
import { isRequestCancelled } from '../../api/apiError';
import { shortMd5 } from './history';
import { ShowMoreRow } from '../../components/console/ShowMoreRow';
import SemanticTag from '../../components/SemanticTag';
// 2026-11-21 W-F1：md5 自动比对（见 listenerMd5.ts——纯函数独立文件供 node:test 直测）。
import { staleListenerIndexes } from './listenerMd5';
// 2026-11-22 appName 可点：跳连接中心检索该应用名（crossModuleNav 统一出口——
// c-q 子串 + from 返回条 + postMessage 双轨，与配置行右键「在连接中心查此 Data ID」
// 同一条链）。useNavigate 经 reactRouterShim（闭包调用时才触碰 window/history）。
import { goConnectionsFromConfigCenter } from '../../pages/crossModuleNav';
import { useNavigate } from '../../shell/reactRouterShim';
import { ConsoleTableSurface } from '../../components/table/ConsoleTable';
import { SectionHint } from '../../components/SectionHint';
import { EmptyState } from '../../components/EmptyState';

/*
 * 抽屉内嵌的配置监听者面板（2026-11-20 C2，照 ConfigHistoryPanel 范式）。
 *
 * <h3>能力探测透明（与历史面板同一口径）</h3>
 * 「监听者」按钮**常驻**——数据面支不支持，点开才知道：409（或 200 体
 * available=false）时内嵌一条诚实提示「该数据面不支持监听者查询」，
 * **不藏按钮**（藏了会被误读成「功能丢了/权限没了」，两种误读都比
 * 「点开看到不支持」更贵）。
 *
 * <h3>排障语义（任务钉的口径）</h3>
 * 头部一句「md5 与服务端不一致 = 该实例未生效」——监听者列表的用途不是
 * 「看有哪些订阅」，而是回答「我改了配置，哪些实例还没收到」。
 *
 * <h3>md5 自动比对（2026-11-21 W-F1）</h3>
 * 头部口径让用户「肉眼比 8 位 hex」是给排障添活：面板自拉服务端当前内容的
 * ETag（= 内容 md5 hex），比对后不一致行挂警示档（var(--infra-warning)，
 * SourcesPage .sources-rule-origin.is-off 同族判例）+ 头部汇总「未生效 N/M」。
 * 服务端基准从哪来：页面 openConfig 把 getConfigContent 的 etag 解包丢弃了
 * （只 setContent），查看器抽屉 props 链上没有——本面板**自拉** getConfigContent
 * 取 ETag，ConfigEditDrawer「打开时自拉原文+ETag」同一先例。拿不到 ETag
 * （undefined/null：旧网关无该响应头、拉取失败）→ **不造对比**，退回人眼比对
 * 现状（staleListenerIndexes 的诚实降级分支，注释见彼处）。
 *
 * <h3>分批渲染（reveal）</h3>
 * 监听者端点一次性全量返回（无分页契约），大实例群（数百订阅者）全量建行
 * 会拖慢首屏——对齐 ConfigHistoryPanel 的 reveal 范式：首屏 10 条 +「显示更多」
 * 追加（步长与历史面板 HISTORY_PAGE_SIZE 同值 10；会话态常量不落盘，
 * 零新 localStorage 键）。
 *
 * <h3>字段降级纪律</h3>
 * 五字段全可空（null=数据面没回填，不是空串）：ip/appName 是行坐标，缺了
 * 用 — 占位（保持行结构可扫读）；agent/md5/status 缺了不渲染该段——
 * 长文本字段用 — 占位没有信息量，少一段比伪造一段诚实。
 *
 * <h3>零新 CSS</h3> 行用内联样式（复用 --qh-* 令牌，历史面板同款判例），
 * 列表滚动复用外层 <pre> 的 max-height；行是**纯信息展示**（没有点选动作），
 * 用 div 而不是 button（不可点的东西不做按钮）。
 */

/** 首屏渲染条数与「显示更多」步长（与历史面板 HISTORY_PAGE_SIZE 同值 10）。 */
const LISTENERS_REVEAL_STEP = 10;

export default function ConfigListenersPanel({
  namespaceId,
  group,
  dataId,
}: {
  namespaceId: string;
  group: string;
  dataId: string;
}): React.JSX.Element {
  const [listeners, setListeners] = React.useState<ConfigListener[]>([]);
  const [loading, setLoading] = React.useState(true);
  const [failed, setFailed] = React.useState(false);
  const [unavailable, setUnavailable] = React.useState(false);
  /*
   * 服务端当前内容 md5（ETag）：自动比对的基准。null=未取到（拉取失败/旧网关
   * 无 ETag 头）——staleListenerIndexes 对缺席基准返回空集，面板退回人眼比对，
   * 绝不拿列表数据猜。后台拉取不阻塞列表首显（见 load 尾部）。
   */
  const [serverMd5, setServerMd5] = React.useState<string | null>(null);
  /** etag 后台拉取的防串台 epoch（ConfigDiffDrawer ignoreEpochRef 同范式）：换配置重开时作废在途回包。 */
  const etagEpochRef = React.useRef(0);
  /** 已渲染条数（reveal）：换配置/重试时随 load 重置回首屏步长。 */
  const [revealed, setRevealed] = React.useState(LISTENERS_REVEAL_STEP);
  // 2026-11-22 appName 可点：跳连接中心的导航闭包（shim 工厂，0 参调用）
  const navigateConsoleRoute = useNavigate();

  /** 2026-11-27：监听者读 Nacos——关抽屉/换配置即 abort（与详情链同纪律）。 */
  const abortRef = React.useRef<AbortController | null>(null);
  const load = React.useCallback(async () => {
    abortRef.current?.abort();
    const controller = new AbortController();
    abortRef.current = controller;
    setLoading(true);
    setFailed(false);
    setUnavailable(false);
    setServerMd5(null);
    setRevealed(LISTENERS_REVEAL_STEP);
    let result: ConfigListenersResult;
    try {
      result = await fetchConfigListeners({ namespaceId, group, dataId, signal: controller.signal });
    } catch (error) {
      if (isRequestCancelled(error)) {
        return;
      }
      if (isListenerNotAvailable(error)) {
        setUnavailable(true);
        return;
      }
      // 其它失败（超时/5xx）按 failed 态呈现 + 重试，与历史面板同范式
      setFailed(true);
      return;
    } finally {
      setLoading(false);
    }
    if (!result.available) {
      // 200 但服务端声明不支持：与 409 同一条降级路径（防御位，见 api 注释）
      setUnavailable(true);
      return;
    }
    setListeners(result.listeners);
    /*
     * 服务端基准后台拉取（不 await：原文可能几百 KB，不该拖住列表首显；列表
     * 先见、比对结果到货后着色）。失败/无 ETag → null（诚实降级不比对）。
     * epoch 防串台：快速换配置时上一次的 etag 晚到不许写进新配置的面板。
     */
    const epoch = etagEpochRef.current + 1;
    etagEpochRef.current = epoch;
    void getConfigContent({ namespaceId, group, dataId })
      .then(({ etag }) => {
        if (etagEpochRef.current !== epoch) {
          return;
        }
        setServerMd5(etag);
      })
      .catch(() => {
        if (etagEpochRef.current !== epoch) {
          return;
        }
        setServerMd5(null);
      });
  }, [namespaceId, group, dataId]);

  React.useEffect(() => {
    void load();
    return () => abortRef.current?.abort();
  }, [load]);

  if (loading) {
    return <PanelSkeleton rows={6} />;
  }
  if (unavailable) {
    return (
      <Alert
        type="info"
        showIcon
        message="该数据面不支持监听者查询"
        description="当前接入的配置数据面没有开放监听者接口（HTTP 409 · LISTENER_NOT_AVAILABLE），通常受数据面版本/端点形态限制。这不是网络故障，也不是权限不足——配置原文与历史不受影响。"
      />
    );
  }
  if (failed) {
    return (
      <LoadFailureAlert
        title="监听者列表未加载"
        description="请求失败或数据面超时——这不代表没有实例订阅该配置，请重试。"
        onRetry={() => void load()}
      />
    );
  }
  if (!listeners.length) {
    /* 2026-12-02 空态单源：面板级空态改用 EmptyState（compact 档），与全站同一视觉。 */
    return (
      <EmptyState
        compact
        description="暂无监听者"
        hint="该配置当前没有客户端订阅（数据面返回空列表）。"
      />
    );
  }
  /*
   * md5 自动比对（2026-11-21 W-F1）：stale=不一致行索引集合；comparable=有 md5
   * 可比的行数（分母用它而不是订阅总数——「未回填」的行既不算生效也不算未生效，
   * 分母虚高会让人把「未知」读成「已生效」）。serverMd5 缺席时 stale 恒为空集
   * （纯函数降级），头部比对段与行级警示随之整体沉默——不造对比。
   */
  const stale = staleListenerIndexes(listeners, serverMd5);
  const comparable = listeners.filter((listener) => listener.md5?.trim()).length;
  const visibleListeners = listeners.slice(0, revealed);
  return (
    <div aria-label="配置监听者列表">
      {/* 波15 W-B5：头部口径句 '4px 6px' → '4px 8px'（DetailDrawer 同节协同值；左缘随行内距 8px 对齐） */}
      <SectionHint>
        排障口径：实例 md5 与服务端不一致 = 该实例还没收到最新配置（未生效）——共 {listeners.length} 位订阅者。
        {serverMd5 ? (
          <>
            {' '}
            <span style={stale.size > 0 ? { color: 'var(--infra-warning)', fontWeight: 600 } : undefined}>
              自动比对：未生效 {stale.size}/{comparable}
            </span>
            {comparable < listeners.length ? `（${listeners.length - comparable} 位未回填 md5，未计入）` : ''}。
          </>
        ) : null}
      </SectionHint>
      {/*
        2026-12-02 收编引擎：监听者列表此前是自绘 flex 行（第二套列表渲染，无列宽/无表内查找）。
        现与主列表/历史同一张 ConsoleTableSurface。行携带原始索引，stale 判定吃全量口径。
      */}
      <ConsoleTableSurface<{ listener: ConfigListener; index: number }>
        tableId="config|listeners"
        density="compact"
        rowKey={(row) => `${row.listener.ip ?? 'no-ip'}-${row.index}`}
        storageKey="infra.configCenter.listenersColWidths.v1"
        widthKeyOf={(key) => `config|listeners|${key}`}
        defaultWidthOf={(key) => (key === 'ip' ? 160 : key === 'app' ? 220 : key === 'agent' ? 200 : key === 'status' ? 110 : 130)}
        fitToContainer
        findTextOf={(row) => `${row.listener.ip ?? ''} ${row.listener.appName ?? ''} ${row.listener.agent ?? ''} ${row.listener.status ?? ''} ${row.listener.md5 ?? ''}`}
        data={visibleListeners.map((listener, index) => ({ listener, index }))}
        columns={[
          {
            key: 'ip',
            title: 'IP',
            width: 160,
            sortKind: 'text',
            sortValue: ({ listener }) => listener.ip ?? '',
            render: (_value: unknown, { listener }) => (
              <Typography.Text
                style={{ fontFamily: 'var(--qh-mono)', fontVariantNumeric: 'tabular-nums', whiteSpace: 'nowrap' }}
                title={listener.ip ?? undefined}
              >
                {listener.ip ?? '—'}
              </Typography.Text>
            ),
          },
          {
            key: 'app',
            title: '应用',
            sortKind: 'text',
            sortValue: ({ listener }) => listener.appName ?? '',
            width: 220,
            render: (_value: unknown, { listener }) => (listener.appName ? (
              <button
                type="button"
                onClick={() => goConnectionsFromConfigCenter(listener.appName ?? '', navigateConsoleRoute)}
                title={`在连接中心查此应用（c-q=${listener.appName}，带 from 返回条）`}
                style={{
                  border: 0, background: 'transparent', padding: 0, cursor: 'pointer', textAlign: 'left',
                  minWidth: 0, overflowWrap: 'break-word', color: 'inherit', font: 'inherit',
                  textDecoration: 'underline', textDecorationColor: 'var(--qh-border-secondary)', textUnderlineOffset: 2,
                }}
              >
                {listener.appName ?? '—'}
              </button>
            ) : (
              <Typography.Text style={{ minWidth: 0, overflowWrap: 'break-word' }}>{listener.appName ?? '—'}</Typography.Text>
            )),
          },
          {
            key: 'agent',
            title: 'Agent',
            width: 200,
            render: (_value: unknown, { listener }) => (listener.agent ? (
              <Typography.Text
                type="secondary"
                style={{ fontSize: 12, overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}
                title={listener.agent}
              >
                {listener.agent}
              </Typography.Text>
            ) : <span className="infra-muted" title="数据面未回填 agent">—</span>),
          },
          {
            key: 'status',
            title: '状态',
            width: 110,
            sortKind: 'status',
            sortValue: ({ listener }) => listener.status ?? '',
            render: (_value: unknown, { listener }) => (listener.status
              ? <SemanticTag tone="neutral" title={`status ${listener.status}`}>{listener.status}</SemanticTag>
              : <span className="infra-muted">—</span>),
          },
          {
            key: 'md5',
            title: 'md5',
            width: 130,
            render: (_value: unknown, { listener, index }) => (listener.md5 ? (
              <Typography.Text
                type="secondary"
                style={{
                  fontFamily: 'var(--qh-mono)', fontVariantNumeric: 'tabular-nums', whiteSpace: 'nowrap',
                  ...(stale.has(index) ? { color: 'var(--infra-warning)', fontWeight: 600 } : null),
                }}
                title={stale.has(index)
                  ? `实例 md5 ${listener.md5} 与服务端当前内容不一致（该实例未收到最新配置）`
                  : listener.md5}
              >
                {shortMd5(listener.md5)}
              </Typography.Text>
            ) : null),
          },
        ]}
      />
      {revealed < listeners.length ? (
        <ShowMoreRow
          ariaLabel="显示更多监听者"
          onClick={() => setRevealed((current) => current + LISTENERS_REVEAL_STEP)}
          label={`显示更多（${revealed}/${listeners.length}）`}
        />
      ) : null}
    </div>
  );
}
