import { ReloadOutlined,WarningOutlined } from '@ant-design/icons';
import { Alert,Button,Space,Typography } from 'antd';
import type { InfrastructureResourceGroupVO } from '../../api/infrastructure';
import { BackToTop } from '../../components/BackToTop';
import { EmptyState } from '../../components/EmptyState';
import LoadingTopline from '../../components/LoadingTopline';
import PermissionButton from '../../components/PermissionButton';
import { TableContextMenu } from '../../components/TableContextMenu';
import { PanelSkeleton } from '../../components/console/PanelSkeleton';
import { ResetFiltersButton } from '../../components/console/ResetFiltersButton';
import { ConsoleTable } from '../../components/table/ConsoleTable';
import LocatorHero from '../../pages/LocatorHero';
import { INFRA_TERMS } from '../../pages/infraTerms';
import { REFRESH_PERMISSION } from './ResourceDetailTabs';
import { DEFAULT_PAGE_SIZE,emptyResultGuidance,persistLocatorPageSize } from './resourceLocatorView';
import type { ResourceLocatorPageModel } from './useResourceLocatorPage';

export function ResourceLocatorResults({ model }: { model: ResourceLocatorPageModel }) {
  const { loading, records, showLocatorHero, catalogStats, heroTypeCounts, browseType, catalogGuidance, refreshStarting, refreshAffordance, startResourceRefresh, credentialFailures, ctxMenu, setCtxMenu, copySafeIdentifier, openDetail, colMenu, setColMenu, columnMenuItems, listErrorBanner, resultStale, loadResources, query, tablePrefs, applyTablePrefs, resetSingleColumnWidth, visibleColumns, listLoadedOnce, drawerOpen, findCellText, resourceSortState, handleResourceSortChange, selectedResourceKey, copyRowJson, locatorTableScrollHeight, listError, guidanceBreakdown, applyMatchMode, updateFilter, resetFilters, total, aggPagerText, totalReliable, setQuery } = model;
  return (
loading && !records.length ? (
        <PanelSkeleton rows={8} ariaLabel="正在加载逻辑资源目录" />
      ) : showLocatorHero ? (
        <>
          <LocatorHero
            stats={catalogStats}
            typeCounts={heroTypeCounts}
            onTypeBrowse={browseType}
          />
          {catalogGuidance ? (
            <Alert
              className="infra-resource-alert"
              showIcon
              type="info"
              title={catalogGuidance.title}
              description={catalogGuidance.description}
              action={catalogGuidance.showRefreshAction ? (
                <PermissionButton
                  permission={REFRESH_PERMISSION}
                  size="small"
                  className="infra-refresh-btn"
                  icon={<ReloadOutlined />}
                  loading={refreshStarting === 'refresh'}
                  disabled={refreshAffordance.disabled}
                  onClick={() => void startResourceRefresh()}
                >
                  {INFRA_TERMS.refreshSources}
                </PermissionButton>
              ) : undefined}
            />
          ) : null}
          {credentialFailures.length > 0 ? (
            <ul className="infra-credential-failures" aria-label="凭据失败来源清单">
              {credentialFailures.map((row) => (
                /* 波14 任务6：三个截断 span 此前共享错位的 li title（retryHint 独占）——
                   改为 per-span title=自身全文（截断处悬停看全文），li 空白位兜底合成
                   「失败原因+重试提示」完整信息（span 自带 title 时子级优先显示）。 */
                <li
                  key={row.sourceLabel}
                  className={`infra-credential-failure${row.severity === 'persistent' ? ' is-persistent' : ''}`}
                  title={`${row.reason}——${row.retryHint}`}
                >
                  <span className="infra-credential-failure-source" title={row.sourceLabel}>{row.sourceLabel}</span>
                  <span className="infra-credential-failure-reason" title={row.reason}>{row.reason}</span>
                  <span className="infra-credential-failure-hint" title={row.retryHint}>{row.retryHint}</span>
                </li>
              ))}
            </ul>
          ) : null}
        </>
      ) : (
        <>
        <div className="infra-resource-table-wrap">
        <LoadingTopline active={loading && records.length > 0} />
        {/* 二百三十八批 I4：行右键菜单 */}
        {ctxMenu ? (
          <TableContextMenu
            x={ctxMenu.x}
            y={ctxMenu.y}
            onClose={() => setCtxMenu(null)}
            items={[
              // 二百四十四批·修复：复制走 manualCopy 兜底通道——产线 HTTP 嵌 iframe
              // 下 navigator.clipboard 不存在，裸 ?.writeText 是静默无操作（假功能）
              { key: 'copy-name', label: '复制资源名', onClick: () => void copySafeIdentifier(String((ctxMenu.record as unknown as Record<string, unknown>).resourceName ?? ''), '资源名') },
              { key: 'copy-key', label: '复制 resourceKey', onClick: () => void copySafeIdentifier(String((ctxMenu.record as unknown as Record<string, unknown>).resourceKey ?? ''), 'resourceKey') },
              { key: 'copy-json', label: '复制行 JSON', onClick: () => void copySafeIdentifier(JSON.stringify(ctxMenu.record, null, 2), '行 JSON') },
              { key: 'open-detail', label: '打开详情', onClick: () => openDetail(ctxMenu.record) },
            ]}
          />
        ) : null}
        {/* 二百四十四批（E 批）：列头右键菜单（列管理组：复制列名/隐藏/置首/移位/冻结） */}
        {colMenu ? (
          <TableContextMenu
            x={colMenu.x}
            y={colMenu.y}
            onClose={() => setColMenu(null)}
            items={columnMenuItems(colMenu.colKey)}
          />
        ) : null}
        {/* 2026-11-19 CMP R13（ES 法则 24）：改了关键词/筛选但检索失败不清场——
            旧结果冒充当前条件的答案是排障误导源，显式标旧 + 一键按当前输入重查。
            2026-11-24（UAT 横幅过载）：目录失败时这条已被上面的错误条代表，不再叠；
            单独出现时也收成一行文字提示，不再是整条黄底横幅。 */}
        {!listErrorBanner && resultStale ? (
          <div
            className="infra-resource-stale-hint"
            role="status"
            aria-label="检索结果已过期提示"
            style={{
              display: 'flex',
              alignItems: 'center',
              flexWrap: 'wrap',
              gap: 6,
              padding: '0 2px',
              marginBottom: 6,
              fontSize: 'var(--infra-font-size-group)',
              color: 'var(--qh-text-tertiary)',
            }}
          >
            <WarningOutlined style={{ color: 'var(--qh-warning)' }} />
            <span>结果对应上一次检索条件，不是当前输入</span>
            <Button
              type="link"
              size="small"
              style={{ padding: 0, height: 'auto', fontSize: 'inherit' }}
              onClick={() => void loadResources(query)}
            >
              用当前条件检索
            </Button>
          </div>
        ) : null}
        <ConsoleTable<InfrastructureResourceGroupVO>
          tableId="resources"
          widthsFromColumns
          widths={tablePrefs.widths}
          minColumnWidth={40}
          maxColumnWidth={1200}
          onWidthsChange={(widths) => {
            const next = { ...tablePrefs.widths };
            Object.entries(widths).forEach(([key, px]) => {
              next[key] = Math.min(1200, Math.max(40, Math.round(px)));
            });
            applyTablePrefs({ ...tablePrefs, widths: next });
          }}
          onWidthReset={resetSingleColumnWidth}
          onHeaderContextMenu={(key, event) => {
            event.preventDefault();
            setColMenu({ x: event.clientX, y: event.clientY, colKey: key });
          }}
          className={`infrastructure-table infra-resource-table connection-density-${tablePrefs.density}${records.length ? '' : ' infra-resource-table-empty'}`}
          rowKey="resourceKey"
          columns={visibleColumns}
          data={records}
          loading={loading && !listLoadedOnce}
          virtual={{ estimatedRowHeight: 65 }}
          search={drawerOpen ? false : 'hotkey'}
          findTextOf={findCellText}
          sort={{ value: resourceSortState, onChange: handleResourceSortChange }}
          activeRowKey={selectedResourceKey ?? null}
          onRowActivate={(record) => openDetail(record)}
          onRowCopy={copyRowJson}
          onRowContextMenu={(event, record) => {
            event.preventDefault();
            setCtxMenu({ x: event.clientX, y: event.clientY, record });
          }}
          scroll={{
            x: visibleColumns.reduce((sum, column) => sum + (typeof column.width === 'number' ? column.width : 0), 0),
            y: locatorTableScrollHeight,
          }}
          rowClassName={(record) => {
            const classes = ['infrastructure-table-row'];
            if (record.resourceKey === selectedResourceKey) {
              classes.push('infra-resource-row-selected');
            }
            if (record.environments && record.environments.includes('prod')) {
              classes.push('infra-resource-row-production');
            }
            return classes.join(' ');
          }}
          emptyText={listError ? (
            <div className="infra-resource-empty-state">
              <Typography.Text strong>资源配置未加载</Typography.Text>
              <Typography.Text type="secondary">
                {listError.kind === 'forbidden'
                  ? '当前账号无权查询该目录；请联系管理员授权。'
                  : '目录查询失败（网络或服务异常）；筛选与来源统计不受影响，可重试。'}
              </Typography.Text>
              {listError.kind !== 'forbidden' ? (
                <Button
                  icon={<ReloadOutlined />}
                  loading={loading}
                  onClick={() => void loadResources(query)}
                >
                  重试
                </Button>
              ) : null}
            </div>
          ) : (
            <div className="infra-resource-empty-state">
              <EmptyState compact description={null} />
              <Typography.Text type="secondary">
                {emptyResultGuidance(guidanceBreakdown, Boolean((query.keyword || '').trim()))}
              </Typography.Text>
              {query.sourceIds?.length ? (
                <Typography.Text type="secondary" className="infra-resource-empty-source">
                  当前仅在
                  {query.sourceIds
                    .map((id) => catalogStats?.sourceCounts?.find((source) => source.sourceId === id)?.sourceLabel || id)
                    .join('、')}
                  中检索
                </Typography.Text>
              ) : null}
              <Space size={8} className="infra-resource-empty-state-actions">
                {query.matchMode === 'EXACT' ? (
                  <Button size="small" onClick={() => applyMatchMode('PREFIX')}>切换为前缀匹配</Button>
                ) : null}
                {query.sourceIds?.length ? (
                  <Button size="small" onClick={() => updateFilter('sourceIds', undefined)}>清除来源筛选</Button>
                ) : null}
                <ResetFiltersButton size="small" onClick={resetFilters} />
              </Space>
            </div>
          )}
          pagination={{
            manual: true,
            total,
            page: query.pageNum || 1,
            pageSize: query.pageSize || DEFAULT_PAGE_SIZE,
            pageSizeOptions: [100, 200, 500, 1000],
            showSizeChanger: true,
            showQuickJumper: true,
            visibility: 'always',
            className: 'infra-resource-table-pager',
            summary: aggPagerText ? (
              <span className="infra-pager-agg" aria-label="列表聚合统计">{aggPagerText}</span>
            ) : null,
            showTotal: (count, range) => `${range[0]}-${range[1]} / ${count.toLocaleString()} 条${totalReliable ? '' : '（估算，可能还有更多）'}`,
            onChange: (page, nextPageSize) => {
              persistLocatorPageSize(nextPageSize);
              setQuery((current) => ({
                ...current,
                pageNum: nextPageSize !== current.pageSize ? 1 : page,
                pageSize: nextPageSize,
              }));
            },
          }}
        />
        </div>
        {/* 2.0.19 交互：表体深滚超一屏时右下角出现"回到顶部"（antd scroll.y 内滚，锚定表区） */}
        {/* 2.0.53：虚拟模式滚动容器是 .ant-table-tbody-virtual，双选择器兜底 */}
        <BackToTop resolveScrollContainer={() => document.querySelector(
          '.infra-resource-table .ant-table-body',
        ) || document.querySelector('.infra-resource-table .ant-table-tbody-virtual')} />
        </>
      )
  );
}
