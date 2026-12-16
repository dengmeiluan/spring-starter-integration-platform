import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { PanelSkeleton } from '../../components/console/PanelSkeleton';
import { LoadFailureAlert } from '../../components/LoadFailureAlert';
import { Alert, Button, Select, Space, Typography } from 'antd';
import { auditOpType, fetchPublishAudit, type ConfigPublishAuditRecord } from '../../api/configCenter';
import { ConsoleDrawer } from '../../components/ConsoleDrawer';
// 行 dataId 可点（2026-11-22 波14 W-A6·任务1）：跳配置中心定位该配置——buildConfigCenterUrl
// 单源构造器 + from 返回条；navigate 经 reactRouterShim（ConfigListenersPanel 同款先例，
// pushState 后手动派发 hashchange，KeepAlive 下 ConfigCenterPage 的 usePageUrlParamSync
// 会重读 cc-* 三键定位到该坐标）。
import { useNavigate } from '../../shell/reactRouterShim';
import { buildConfigCenterUrl, CONFIG_CENTER_PATH, postCrossModuleNavToHost } from '../../pages/crossModuleNav';
import { SoftBreakText } from '../../components/SoftBreakText';
import { formatHistoryTimestamp, shortMd5 } from './history';
import { SearchInput } from '../../components/SearchInput';
import { EmptyState } from '../../components/EmptyState';
import { ConsoleTable } from '../../components/table/ConsoleTable';
import { isBetaAuditReason } from './configPublishFlow';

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
  const [failed, setFailed] = useState(false);
  /** available=false：宿主没配 DataSource（只有 SPI 账）——与「没发布过」必须可区分。 */
  const [unavailable, setUnavailable] = useState(false);
  const [pageNum, setPageNum] = useState(1);
  const [pageSize, setPageSize] = useState(STREAM_PAGE_SIZE);
  /** 末批条数：hasMore 推断依据（后端无 total，见头注释）。 */
  const [lastBatchSize, setLastBatchSize] = useState(0);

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

  const load = useCallback(async (page: number, size: number) => {
    const epoch = epochRef.current + 1;
    epochRef.current = epoch;
    setLoading(true);
    setFailed(false);
    setUnavailable(false);
    try {
      const result = await fetchPublishAudit({
        // 不传的坐标必须从 params 里整个消失（api 层按空串跳过）——全库流水就是三者全空
        ...(nsFilter ? { namespaceId: nsFilter } : {}),
        ...(groupApplied.trim() ? { group: groupApplied.trim() } : {}),
        ...(dataIdApplied.trim() ? { dataId: dataIdApplied.trim() } : {}),
        pageNum: page,
        pageSize: size,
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
      setRecords(result.records);
      setPageNum(page);
      setPageSize(size);
      setLastBatchSize(result.records.length);
    } catch {
      if (epochRef.current === epoch) {
        setFailed(true);
      }
    } finally {
      if (epochRef.current === epoch) {
        setLoading(false);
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
    void load(1, pageSize);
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

  const hasMore = lastBatchSize === pageSize;
  const estimatedTotal = hasMore
    ? (pageNum + 1) * pageSize
    : (pageNum - 1) * pageSize + records.length;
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
    <ConsoleDrawer
      rootClassName="infra-console-layer"
      open={open}
      onClose={onClose}
      storageKey="infra.config.drawerWidth.v1"
      defaultWidth="min(1004px, 100vw)"
      destroyOnHidden
      title="发布流水 · 全库"
      extra={(
        <Space size={8}>
          <Typography.Text type="secondary" style={{ fontSize: 12, fontVariantNumeric: 'tabular-nums' }}>
            第 {pageNum} 页 · 本页 {records.length} 条
          </Typography.Text>
          <Button size="small" onClick={() => void load(1, pageSize)} title="回到第一页重新拉取当前筛选下的最新流水">
            刷新
          </Button>
        </Space>
      )}
    >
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
        <SearchInput
          width={200}
          marginBottom={0}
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
        <SearchInput
          width={200}
          marginBottom={0}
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
        <SearchInput
          width={180}
          marginBottom={0}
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

      {loading && !records.length ? (
        <PanelSkeleton rows={8} />
      ) : unavailable ? (
        <Alert
          type="info"
          showIcon
          message="该宿主未配置内置发布审计表"
          description="发布审计双写中的内置表（infra_config_publish_audit）需要宿主提供 DataSource；当前宿主只有 SPI 审计账（宿主侧审计链可查），控制台不可用。"
        />
      ) : failed && !records.length ? (
        <LoadFailureAlert
          title="发布流水未加载"
          description="请求失败或服务端超时——这不代表没有发布记录，请重试。"
          onRetry={() => void load(pageNum, pageSize)}
        />
      ) : !records.length && pageNum === 1 ? (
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
            2026-12-07 统一真分页：发布流水改走 ConsoleTable 服务端翻页（manual pagination + ConsolePager），
            移除旧「加载更多」追加模式。
          */}
          <ConsoleTable<{ record: ConfigPublishAuditRecord; index: number }>
            tableId="config|publish-stream"
            density="compact"
            loading={loading}
            loadError={failed ? {
              title: '本页发布流水加载失败',
              description: '请求失败或服务端超时，当前展示的是上一页数据，可重试。',
              onRetry: () => void load(pageNum, pageSize),
            } : null}
            rowKey={(row) => `${row.record.atEpochMs}-${row.record.namespaceId ?? ''}-${row.record.dataId ?? ''}-${row.index}`}
            storageKey="infra.configCenter.publishStreamColWidths.v1"
            fitToContainer
            findTextOf={(row) => `${formatHistoryTimestamp(row.record.atEpochMs)} ${row.record.operator ?? ''} ${row.record.namespaceId ?? ''} ${row.record.group ?? ''} ${row.record.dataId ?? ''} ${row.record.reasonCode ?? ''}`}
            emptyDescription={operatorKeyword
              ? `本页 ${records.length} 条中没有操作人含「${operatorFilter.trim()}」的记录`
              : '本页暂无发布记录'}
            emptyHint={operatorKeyword
              ? '本地过滤只覆盖当前页记录，可翻页或放宽筛选。'
              : undefined}
            data={visibleRecords.map((record, index) => ({ record, index }))}
            pagination={{
              manual: true,
              page: pageNum,
              pageSize,
              total: estimatedTotal,
              pageSizeOptions: [10, 20, 50, 100],
              showSizeChanger: true,
              visibility: 'always',
              summary: hasMore
                ? `第 ${pageNum} 页（本页 ${visibleRecords.length} 条，还有下一页） · 每页 ${pageSize} 条`
                : `共 ${((pageNum - 1) * pageSize + records.length).toLocaleString()} 条 · 第 ${pageNum}/${pageNum} 页 · 每页 ${pageSize} 条`,
              onChange: (nextPage, nextSize) => {
                const targetPage = nextSize === pageSize ? nextPage : 1;
                void load(targetPage, nextSize);
              },
            }}
            columns={[
              {
                key: 'at',
                widthKey: 'config|publish-stream|at',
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
                widthKey: 'config|publish-stream|op',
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
                widthKey: 'config|publish-stream|operator',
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
                widthKey: 'config|publish-stream|ns',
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
                widthKey: 'config|publish-stream|group',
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
                widthKey: 'config|publish-stream|dataId',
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
                widthKey: 'config|publish-stream|md5',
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
                widthKey: 'config|publish-stream|result',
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
        </div>
      )}
    </ConsoleDrawer>
  );
}
