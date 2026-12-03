import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { PanelSkeleton } from '../../components/console/PanelSkeleton';
import { LoadFailureAlert } from '../../components/LoadFailureAlert';
import { Alert, Button, Drawer, Select, Space, Typography } from 'antd';
import { auditOpType, fetchPublishAudit, type ConfigPublishAuditRecord } from '../../api/configCenter';
import { useResizableDrawer } from '../../hooks/useResizableDrawer';
// 行 dataId 可点（2026-11-22 波14 W-A6·任务1）：跳配置中心定位该配置——buildConfigCenterUrl
// 单源构造器 + from 返回条；navigate 经 reactRouterShim（ConfigListenersPanel 同款先例，
// pushState 后手动派发 hashchange，KeepAlive 下 ConfigCenterPage 的 usePageUrlParamSync
// 会重读 cc-* 三键定位到该坐标）。
import { useNavigate } from '../../shell/reactRouterShim';
import { buildConfigCenterUrl, CONFIG_CENTER_PATH, postCrossModuleNavToHost } from '../../pages/crossModuleNav';
import { SoftBreakText } from '../../components/SoftBreakText';
import { formatHistoryTimestamp, shortMd5 } from './history';
import { ShowMoreRow } from '../../components/console/ShowMoreRow';
import { InlineSearch } from '../../components/InlineSearch.tsx';
import { EmptyState } from '../../components/EmptyState';
import { ConsoleTableSurface } from '../../components/table/ConsoleTable';
import { isBetaAuditReason } from './configPublishFlow';
import { DrawerResizeHandle } from '../../components/DrawerResizeHandle';

/*
 * 页面级「发布流水」抽屉（2026-11-21 波9 W-F2a）：跨配置、全库按时间倒序的
 * 最近发布记录。与 ConfigPublishAuditPanel（单配置抽屉内嵌、pageNum:1 固定 20 条
 * 无分页）互补：那个回答「这份文件谁发的」，本抽屉回答「整个库最近发生了什么」。
 *
 * <h3>数据面（后端契约已核：InfrastructureConfigCenterController#publishAudit）</h3>
 * GET /publish-audit 的 namespaceId/group/dataId **全部可选**——不传坐标即全库流水，
 * 任意组合过滤都成立，现有 api 函数 fetchPublishAudit 已暴露全部参数与分页
 * （本波 api/configCenter.ts 零改动，实态核真）。注意两点实态：
 * <ul>
 *   <li><b>无操作人参数</b>：后端只收 namespaceId/group/dataId——操作人筛选是
 *       **已加载记录的本地过滤**，UI 明示「在已加载 N 条中筛」，不冒充服务端过滤；</li>
 *   <li><b>无 total/totalPages</b>：响应只有 records+available，「还有没有下一页」
 *       只能按「末批条数 == pageSize」推断（本页拉满说明可能还有），如实实现。</li>
 * </ul>
 *
 * <h3>凭据纪律（ConfigPublishAuditPanel 同款）</h3>
 * contentMd5 是内容摘要（shortMd5 截 8 位 mono 展示，全串 title 悬停），
 * **绝不渲染原文**——审计表里就没有原文这一列，本抽屉也不可能显示它。
 *
 * <h3>宽度记忆（零新键裁决）</h3>
 * 复用 infra.config.drawerWidth.v1（ConfigContentDrawer 的键，默认宽同为 860——
 * GroupDiffDrawer 已开「同默认宽视图复用键保证手感一致」判例；prefsKeys 注册表
 * 不动，本波零新 localStorage 键）。
 *
 * <h3>默认宽 860→1004（2026-11-22 波15 平铺对称批）</h3>
 * 8 轨列模板最小宽合计 978px，860 默认宽下内容区仅约 812px——末两列（内容 md5/
 * 结果）恒落横滚，属「平铺后不对齐」病族。默认宽抬到 min(1004px, 100vw) 恰容纳
 * 列模板（978+16×2 内边距=1010≈1004 内尚余用户拖拽空间），记忆键已有宽度则不受
 * 影响；复用键不变（手感一致性优先于本默认值）。
 */

/** 单页条数：后端 AUDIT_MAX_PAGE_SIZE=100 的护栏内，取既有面板的 20 同档。 */
const STREAM_PAGE_SIZE = 20;

export default function ConfigPublishStreamDrawer({
  open,
  onClose,
  namespaces,
}: {
  open: boolean;
  onClose: () => void;
  /** 全部可见命名空间（筛选下拉 + namespaceId → 名称映射展示）。 */
  namespaces: Array<{ namespaceId: string; namespaceName: string | null }>;
}): React.JSX.Element {
  const [records, setRecords] = useState<ConfigPublishAuditRecord[]>([]);
  const [loading, setLoading] = useState(false);
  const [loadingMore, setLoadingMore] = useState(false);
  const [failed, setFailed] = useState(false);
  /** available=false：宿主没配 DataSource（只有 SPI 账）——与「没发布过」必须可区分。 */
  const [unavailable, setUnavailable] = useState(false);
  const [pageNum, setPageNum] = useState(1);
  /** 末批条数：hasMore 推断依据（后端无 total，见头注释）。 */
  const [lastBatchSize, setLastBatchSize] = useState(0);
  /** 翻页失败：保留已加载内容，按钮态如实提示（与首屏 failed 分开）。 */
  const [appendFailed, setAppendFailed] = useState(false);

  // 服务端过滤项：命名空间（下拉即改即查）+ 组 / Data ID（回车/失焦提交，避免每键一请求）。
  // dataId 过滤（2026-11-22 波14 W-A6·任务1）：REST 契约本就收（头注释「后端只收
  // namespaceId/group/dataId」），api 层 fetchPublishAudit 已透传——本波零 api 改动补 UI。
  const [nsFilter, setNsFilter] = useState<string | null>(null);
  const [groupDraft, setGroupDraft] = useState('');
  const [groupApplied, setGroupApplied] = useState('');
  const [dataIdDraft, setDataIdDraft] = useState('');
  const [dataIdApplied, setDataIdApplied] = useState('');
  // 操作人：本地过滤（后端无此参数，见头注释）。
  const [operatorFilter, setOperatorFilter] = useState('');
  /** 防串台 epoch：翻页在途时筛选变更/关闭作废慢回包（GroupDiffDrawer 同范式）。 */
  const epochRef = useRef(0);

  const load = useCallback(async (page: number, append: boolean) => {
    const epoch = epochRef.current + 1;
    epochRef.current = epoch;
    if (append) {
      setLoadingMore(true);
      setAppendFailed(false);
    } else {
      setLoading(true);
      setFailed(false);
      setUnavailable(false);
      setAppendFailed(false);
    }
    try {
      const result = await fetchPublishAudit({
        // 不传的坐标必须从 params 里整个消失（api 层按空串跳过）——全库流水就是三者全空
        ...(nsFilter ? { namespaceId: nsFilter } : {}),
        ...(groupApplied.trim() ? { group: groupApplied.trim() } : {}),
        ...(dataIdApplied.trim() ? { dataId: dataIdApplied.trim() } : {}),
        pageNum: page,
        pageSize: STREAM_PAGE_SIZE,
      });
      if (epochRef.current !== epoch) {
        return;
      }
      if (!result.available) {
        setUnavailable(true);
        setRecords([]);
        setLastBatchSize(0);
        return;
      }
      setRecords((prev) => (append ? [...prev, ...result.records] : result.records));
      setPageNum(page);
      setLastBatchSize(result.records.length);
    } catch {
      if (epochRef.current === epoch) {
        // 翻页失败保留已加载内容（按钮态如实提示可重试），首屏失败才有整屏 failed 态
        if (!append) {
          setFailed(true);
        } else {
          setAppendFailed(true);
        }
      }
    } finally {
      if (epochRef.current === epoch) {
        setLoading(false);
        setLoadingMore(false);
      }
    }
  }, [nsFilter, groupApplied, dataIdApplied]);

  // 打开重置会话态（上一轮筛选不带进下一轮）+ 首屏；筛选项变化即重查（回第一页）。
  useEffect(() => {
    if (!open) {
      return;
    }
    epochRef.current += 1; // 关闭→重开作废在途回包
    setRecords([]);
    setPageNum(1);
    setLastBatchSize(0);
    void load(1, false);
    // eslint-disable-next-line react-hooks/exhaustive-deps -- 打开动作与筛选项驱动重查；load 闭包已含 nsFilter/groupApplied/dataIdApplied
  }, [open, nsFilter, groupApplied, dataIdApplied]);

  const nsNameById = useMemo(() => {
    const map = new Map<string, string>();
    for (const item of namespaces) {
      map.set(item.namespaceId, item.namespaceName ?? '');
    }
    return map;
  }, [namespaces]);

  const operatorKeyword = operatorFilter.trim().toLowerCase();
  /** 操作人本地过滤（null operator 不匹配——「未记录操作人」的条目在按人筛时不出现）。 */
  const visibleRecords = useMemo(() => (
    operatorKeyword
      ? records.filter((record) => (record.operator ?? '').toLowerCase().includes(operatorKeyword))
      : records
  ), [records, operatorKeyword]);

  const hasMore = lastBatchSize === STREAM_PAGE_SIZE;
  const { drawerWidth, startDrawerResize, resetDrawerWidth } =
    useResizableDrawer('infra.config.drawerWidth.v1');
  const navigateConsoleRoute = useNavigate();
  /*
   * 行 dataId → 配置中心定位（2026-11-22 波14 W-A6·任务1）：buildConfigCenterUrl
   * 单源构造器（cc-ns/cc-group/cc-kw 三键 + from JSON），keyword=dataId（主搜框本就是
   * dataId 检索）；from 固定「发布流水」（path=配置页——发布流水不是独立路由，返回条
   * 落回本页）。双轨出口与 goConnectionsFromConfigCenter 同款：IAB 嵌入下 postMessage
   * 先行，shim navigate 后行；关抽屉防跳转后流水还盖在目标视图上。
   */
  const openDataIdInConfigCenter = useCallback((record: ConfigPublishAuditRecord) => {
    const url = buildConfigCenterUrl({
      namespaceId: record.namespaceId,
      group: record.group,
      keyword: record.dataId,
      from: { path: CONFIG_CENTER_PATH, label: '发布流水' },
    });
    postCrossModuleNavToHost(url);
    navigateConsoleRoute(url);
    onClose();
  }, [navigateConsoleRoute, onClose]);

  return (
    <Drawer
      rootClassName="infra-console-layer"
      open={open}
      onClose={onClose}
      width={drawerWidth ?? 'min(1004px, 100vw)'}
      destroyOnHidden
      title="发布流水 · 全库"
      extra={(
        <Space size={8}>
          <Typography.Text type="secondary" style={{ fontSize: 12, fontVariantNumeric: 'tabular-nums' }}>
            已加载 {records.length} 条
          </Typography.Text>
          <Button size="small" onClick={() => void load(1, false)} title="回到第一页重新拉取当前筛选下的最新流水">
            刷新
          </Button>
        </Space>
      )}
    >
      <DrawerResizeHandle onMouseDown={startDrawerResize} onDoubleClick={resetDrawerWidth} />
      <Space size={8} style={{ marginBottom: 8 }} wrap data-testid="cc-publish-stream-filters">
        <Select
          size="small"
          style={{ minWidth: 200 }}
          aria-label="按命名空间筛选发布流水"
          placeholder="全部命名空间"
          value={nsFilter ?? undefined}
          onChange={(value: string | undefined) => setNsFilter(value ?? null)}
          allowClear
          showSearch
          optionFilterProp="label"
          popupMatchSelectWidth={false}
          options={namespaces.map((item) => ({
            label: item.namespaceId,
            value: item.namespaceId,
            title: item.namespaceName || item.namespaceId,
          }))}
        />
        <InlineSearch
          width={200}
          ariaLabel="按分组筛选发布流水"
          placeholder="按分组过滤（回车应用）"
          value={groupDraft}
          onChange={(value) => {
            setGroupDraft(value);
            // allowClear 的清除按钮不触发回车——清空须同步应用到查询
            if (value === '' && groupApplied !== '') {
              setGroupApplied('');
            }
          }}
          onPressEnter={() => setGroupApplied(groupDraft)}
        />
        {/*
          dataId 服务端过滤（2026-11-22 波14 W-A6·任务1）：与组同款 draft/applied 两段式
          （回车/失焦提交，避免每键一请求）；allowClear 清空同步应用的坑同上。
        */}
        <InlineSearch
          width={200}
          ariaLabel="按数据文件筛选发布流水"
          placeholder="按 Data ID 过滤（回车应用）"
          value={dataIdDraft}
          onChange={(value) => {
            setDataIdDraft(value);
            if (value === '' && dataIdApplied !== '') {
              setDataIdApplied('');
            }
          }}
          onPressEnter={() => setDataIdApplied(dataIdDraft)}
        />
        <InlineSearch
          width={180}
          ariaLabel="按操作人过滤已加载的发布流水"
          placeholder="按操作人过滤（本地）"
          value={operatorFilter}
          onChange={setOperatorFilter}
        />
      </Space>
      <Typography.Paragraph type="secondary" style={{ fontSize: 12, marginBottom: 8 }}>
        全库按时间倒序的最近发布（跨配置，不限定坐标）；命名空间/分组/Data ID 由服务端过滤，
        {operatorKeyword
          ? `操作人为已加载 ${records.length} 条记录中的本地过滤`
          : '操作人过滤在已加载记录中进行（后端无此参数）'}
        。每条只含内容 md5 摘要，无原文。点 Data ID 可在服务配置中定位该配置。
      </Typography.Paragraph>

      {loading ? (
        <PanelSkeleton rows={8} />
      ) : unavailable ? (
        <Alert
          type="info"
          showIcon
          message="该宿主未配置内置发布审计表"
          description="发布审计双写中的内置表（infra_config_publish_audit）需要宿主提供 DataSource；当前宿主只有 SPI 审计账（宿主侧审计链可查），控制台不可用。"
        />
      ) : failed ? (
        <LoadFailureAlert
          title="发布流水未加载"
          description="请求失败或服务端超时——这不代表没有发布记录，请重试。"
          onRetry={() => void load(1, false)}
        />
      ) : !records.length ? (
        /* 2026-12-02 空态单源：面板级空态改用 EmptyState（compact 档），与全站同一视觉。 */
        <EmptyState
          compact
          description="暂无发布记录"
          hint={groupApplied || nsFilter || dataIdApplied
            ? '当前筛选条件下没有发布记录（内置审计表只记本 starter 写路径的决策）。'
            : '本控制台还没有任何发布记录（内置审计表只记本 starter 写路径的决策，存量配置不在此账内）。'}
        />
      ) : (
        <div aria-label="发布流水列表" data-testid="cc-publish-stream-list">
          {/*
            2026-12-02 收编引擎：发布流水此前是手写 8 列 grid 行模板（第二套表格形态）。
            现与审计/历史/监听者同一张 ConsoleTableSurface：列宽可拖拽/记忆、表内查找、
            统一空态；行仍是纯展示（无行点击），dataId 单元保留可点跳转 testid。
          */}
          <ConsoleTableSurface<{ record: ConfigPublishAuditRecord; index: number }>
            tableId="config|publish-stream"
            density="compact"
            rowKey={(row) => `${row.record.atEpochMs}-${row.record.namespaceId ?? ''}-${row.record.dataId ?? ''}-${row.index}`}
            storageKey="infra.configCenter.publishStreamColWidths.v1"
            widthKeyOf={(key) => `config|publish-stream|${key}`}
            defaultWidthOf={(key) => (key === 'at' ? 150 : key === 'op' ? 60 : key === 'operator' ? 110 : key === 'ns' ? 130 : key === 'group' ? 150 : key === 'dataId' ? 190 : key === 'md5' ? 110 : 100)}
            fitToContainer
            findTextOf={(row) => `${formatHistoryTimestamp(row.record.atEpochMs)} ${row.record.operator ?? ''} ${row.record.namespaceId ?? ''} ${row.record.group ?? ''} ${row.record.dataId ?? ''} ${row.record.reasonCode ?? ''}`}
            data={visibleRecords.map((record, index) => ({ record, index }))}
            columns={[
              {
                key: 'at',
                title: '时间',
                width: 150,
                render: (_value: unknown, { record }) => (
                  <Typography.Text style={{ fontVariantNumeric: 'tabular-nums', fontFamily: 'var(--qh-mono)', whiteSpace: 'nowrap' }}>
                    {formatHistoryTimestamp(record.atEpochMs)}
                  </Typography.Text>
                ),
              },
              {
                key: 'op',
                title: '动作',
                width: 60,
                render: (_value: unknown, { record }) => {
                  const op = auditOpType(record);
                  return (
                    <Typography.Text
                      type={op === 'DELETE' || op === 'ROLLBACK' ? undefined : 'secondary'}
                      style={{
                        whiteSpace: 'nowrap',
                        ...(op === 'DELETE' ? { color: 'var(--qh-warning)', fontWeight: 600 }
                          : op === 'ROLLBACK' ? { color: 'var(--qh-warning)' }
                            : null),
                      }}
                      title={op === 'DELETE'
                        ? '删除动作（该行是删除记录，md5 是删除前内容摘要）'
                        : op === 'ROLLBACK'
                          ? '回滚动作（历史版本一键回滚的受控发布，md5 是回滚后内容摘要）'
                          : '发布动作'}
                    >
                      {op === 'DELETE' ? '删除' : op === 'ROLLBACK' ? '回滚' : '发布'}
                    </Typography.Text>
                  );
                },
              },
              {
                key: 'operator',
                title: '操作人',
                width: 110,
                render: (_value: unknown, { record }) => (
                  <Typography.Text type="secondary" style={{ overflowWrap: 'break-word' }} title={record.operator ?? '未记录操作人'}>
                    {record.operator ?? '—'}
                  </Typography.Text>
                ),
              },
              {
                key: 'ns',
                title: '命名空间',
                width: 130,
                render: (_value: unknown, { record }) => (
                  <Typography.Text type="secondary" style={{ overflowWrap: 'break-word' }} title={nsNameById.get(record.namespaceId ?? '') || (record.namespaceId ?? '')}>
                    {record.namespaceId ?? '—'}
                  </Typography.Text>
                ),
              },
              {
                key: 'group',
                title: '分组',
                width: 150,
                render: (_value: unknown, { record }) => (
                  <Typography.Text type="secondary" style={{ overflowWrap: 'break-word' }}>
                    {record.group ?? '—'}
                  </Typography.Text>
                ),
              },
              {
                key: 'dataId',
                title: 'Data ID',
                width: 190,
                render: (_value: unknown, { record }) => (
                  <Typography.Text style={{ overflowWrap: 'break-word' }}>
                    {record.dataId ? (
                      <button
                        type="button"
                        data-testid="cc-publish-stream-dataid"
                        title={`在服务配置中定位 ${record.dataId}（按该行坐标过滤，返回条=发布流水）`}
                        onClick={() => openDataIdInConfigCenter(record)}
                        style={{
                          border: 0,
                          padding: 0,
                          background: 'transparent',
                          cursor: 'pointer',
                          color: 'var(--qh-primary)',
                          textAlign: 'left',
                          fontFamily: 'inherit',
                          fontVariantNumeric: 'inherit',
                        }}
                      >
                        <SoftBreakText text={record.dataId} />
                      </button>
                    ) : '—'}
                  </Typography.Text>
                ),
              },
              {
                key: 'md5',
                title: '内容 md5',
                width: 110,
                render: (_value: unknown, { record }) => (
                  <Typography.Text
                    type="secondary"
                    title={record.contentMd5 ?? undefined}
                    style={{ fontFamily: 'var(--qh-mono)', fontVariantNumeric: 'tabular-nums' }}
                  >
                    {record.contentMd5 ? shortMd5(record.contentMd5) : '—'}
                  </Typography.Text>
                ),
              },
              {
                key: 'result',
                title: '结果',
                width: 100,
                render: (_value: unknown, { record }) => {
                  const op = auditOpType(record);
                  return (
                    <Typography.Text
                      style={{
                        whiteSpace: 'nowrap',
                        color: record.success ? 'var(--qh-primary)' : 'var(--qh-error)',
                      }}
                      title={record.success
                        ? `${op === 'DELETE' ? '删除' : op === 'ROLLBACK' ? '回滚' : '发布'}成功${isBetaAuditReason(record.reasonCode) ? '（灰度：只推送到指定 IP，正式内容未动）' : ''}`
                        : `被拒：${record.reasonCode ?? '未知原因'}`}
                    >
                      {record.success ? (
                        <>
                          成功
                          {isBetaAuditReason(record.reasonCode) ? (
                            <span
                              data-testid="cc-beta-badge"
                              style={{
                                marginLeft: 8,
                                padding: '0 4px',
                                border: '1px solid var(--qh-warning)',
                                borderRadius: 'var(--infra-radius-sm)',
                                color: 'var(--qh-warning)',
                                fontSize: 11,
                                lineHeight: '16px',
                                display: 'inline-block',
                              }}
                            >
                              灰度
                            </span>
                          ) : null}
                        </>
                      ) : `被拒 ${record.reasonCode ?? ''}`}
                    </Typography.Text>
                  );
                },
              },
            ]}
          />
          {operatorKeyword && visibleRecords.length === 0 ? (
            <Typography.Text type="secondary" style={{ fontSize: 12, display: 'block', padding: '8px 0' }}>
              已加载的 {records.length} 条中没有操作人含「{operatorFilter.trim()}」的记录——
              本地过滤只覆盖已加载部分，可「加载更多」或放宽筛选。
            </Typography.Text>
          ) : null}
          {hasMore ? (
            <ShowMoreRow
              ariaLabel="加载更多发布流水"
              busy={loadingMore}
              onClick={() => void load(pageNum + 1, true)}
              label={appendFailed
                ? '本页加载失败，点击重试（已加载内容不受影响）'
                : `加载更多（已加载 ${records.length} 条，每页 ${STREAM_PAGE_SIZE} 条）`}
            />
          ) : (
            <Typography.Text type="secondary" style={{ fontSize: 12, display: 'block', padding: '8px 0' }}>
              没有更多了（末页不足 {STREAM_PAGE_SIZE} 条）。
            </Typography.Text>
          )}
        </div>
      )}
    </Drawer>
  );
}
