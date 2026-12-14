import { AppstoreOutlined,AuditOutlined,ClockCircleOutlined,DownloadOutlined,FilterOutlined,InfoCircleOutlined,LinkOutlined,ReloadOutlined,SyncOutlined } from '@ant-design/icons';
import { Button,Dropdown,Popover,Select,Space,Tooltip } from 'antd';
import type { InfrastructureProductType,InfrastructureResourceType } from '../../api/infrastructure';
import { CopyViewLinkButton } from '../../components/CopyButton';
import PermissionButton from '../../components/PermissionButton';
import { SavedViewsMenu } from '../../components/SavedViewsMenu';
import { SearchInput } from '../../components/SearchInput';
import SemanticTag from '../../components/SemanticTag';
import { StatusDot } from '../../components/StatusDot';
import { ColumnSettingsPopover } from '../../components/table/ColumnSettingsPopover';
import { CONNECTIONS_PATH,buildConnectionUrlQuery } from '../../pages/crossModuleNav';
import { INFRA_TERMS } from '../../pages/infraTerms';
import { DensitySwitch } from '../tableDensitySwitch.tsx';
import { REFRESH_PERMISSION } from './ResourceDetailTabs';
import { LOCATION_HEALTH_FILTER_OPTIONS,MATCH_MODE_OPTIONS,STRUCTURE_FILTER_OPTIONS,locationHealthLabel,resourceTypeLabel,resourceTypeOptions } from './resourceLocatorView';
import { collapsedTagSummary,structureStatusLabel,valueOptions } from './resourcePageModel';
import type { ResourceLocatorPageModel } from './useResourceLocatorPage';

export function ResourceLocatorToolbar({ model }: { model: ResourceLocatorPageModel }) {
  const { matchMode, applyMatchMode, catalogQueryBlocked, query, dynamicSearchPlaceholder, applyKeyword, fetchSuggestions, matchDisplay, searchIntent, goConnections, applyQualifiedName, selectedEnvironments, options, updateFilter, selectedProducts, selectedTypes, moreFilterCount, moreFilterSummary, clearMoreFilters, moreFilterLabel, tablePrefs, applyTableDensity, toggleColumnVisibility, resetTablePrefs, resetColumnWidths, exportTable, setMatrixOpen, setAuditOpen, savedViewsState, setPaletteOpen, requeryAffordance, loading, refreshStarting, refreshAffordance, startResourceRefresh, autoRefreshSec, setAutoRefreshSec } = model;
  return (
<div className="toolbar infra-resource-toolbar">
        <div className="infra-toolbar-row">
        <div className="toolbar-search infra-resource-filters">
          <div className="infra-locator-search">
            {/* Task 14：Space.Compact 换 flex 容器（gap 由 .infra-locator-search 提供）；
                matchMode 定宽交给 CSS（.infra-locator-search .ant-select 96px）*/}
            <Select
              aria-label="检索匹配模式"
              size="middle"
              value={matchMode}
              onChange={applyMatchMode}
              disabled={catalogQueryBlocked}
              options={MATCH_MODE_OPTIONS}
            />
            {/* Task 14：关键词输入换共享 SearchBox——300ms 防抖/斜杠聚焦/挂载自动聚焦/Escape
                守卫/建议下拉全部内建；受控回显依赖 rc-select mergedProps 覆盖顺序（自定义 input
                的 value/onChange 优先且组合双跑），升级 antd 大版本需回归验证 URL 预填与选中回显 */}
            <SearchInput
              value={query.keyword || ''}
              ariaLabel="搜索资源目录"
              placeholder={dynamicSearchPlaceholder}
              disabled={catalogQueryBlocked}
              onDebouncedChange={applyKeyword}
              fetchSuggestions={fetchSuggestions}
              onSelectSuggestion={(item) => applyKeyword(item.label)}
            />
              <CopyViewLinkButton />

          </div>
          {matchMode !== 'CONTAINS' && (query.keyword || '').trim() && matchDisplay ? (
            <SemanticTag tone="info" className="infra-match-mode-tag">{matchDisplay.label}匹配</SemanticTag>
          ) : null}
          {searchIntent.kind === 'connection-config' ? (
            <Tooltip title={searchIntent.hint}>
              <Button
                type="link"
                size="small"
                icon={<LinkOutlined />}
                onClick={() => goConnections(
                  `${CONNECTIONS_PATH}?${buildConnectionUrlQuery({ keyword: (query.keyword || '').trim() })}`,
                )}
              >
                连接配置去连接中心查找
              </Button>
            </Tooltip>
          ) : null}
          {/* 2.0.43「库.表」限定名：建议而非自动改写——Kafka Topic/ES 索引名合法含点号，
              不能替用户断定 order.created.v1 是「order 库的 created.v1」 */}
          {searchIntent.kind === 'qualified-name' && searchIntent.qualified ? (
            <Tooltip title={searchIntent.hint}>
              <Button
                type="link"
                size="small"
                icon={<FilterOutlined />}
                onClick={() => applyQualifiedName(searchIntent.qualified!)}
              >
                按 {searchIntent.qualified.parentPath} 库精确筛选
              </Button>
            </Tooltip>
          ) : null}
          {/* 二百五十四批二改定稿（工具栏 2 行制，用户裁决）：环境/产品/资源类型/结构状态
              四筛选收进「更多筛选」弹层 2×2 栅格——行 1=查询、行 2=视图+动作，任何视口恒 2 行。
              2026-11-21 波9 W-F6：位置健康并入弹层（第五维，尾行自然续格），工具栏仍恒 2 行 */}
          <Popover
            trigger="click"
            placement="bottomRight"
            content={(
              <div className="infra-resource-more-filters">
                <Select
                  aria-label="环境"
                  mode="multiple"
                  allowClear
                  disabled={catalogQueryBlocked}
                  maxTagCount="responsive"
                  showSearch
                  optionFilterProp="label"
                  popupMatchSelectWidth={false}
                  maxTagPlaceholder={collapsedTagSummary(selectedEnvironments, (value) => String(value))}
                  placeholder="环境"
                  value={selectedEnvironments}
                  options={valueOptions(options.environments)}
                  onChange={(values) => updateFilter('environments', values.length ? values : undefined)}
                />
                <Select<InfrastructureProductType[]>
                  aria-label="产品"
                  mode="multiple"
                  allowClear
                  disabled={catalogQueryBlocked}
                  maxTagCount="responsive"
                  showSearch
                  optionFilterProp="label"
                  popupMatchSelectWidth={false}
                  maxTagPlaceholder={collapsedTagSummary(selectedProducts, (value) => String(value))}
                  placeholder="产品"
                  value={selectedProducts}
                  options={valueOptions(options.productTypes)}
                  onChange={(values) => updateFilter('productTypes', values.length ? values : undefined)}
                />
                <Select<InfrastructureResourceType[]>
                  aria-label="资源类型"
                  mode="multiple"
                  allowClear
                  disabled={catalogQueryBlocked}
                  maxTagCount="responsive"
                  showSearch
                  optionFilterProp="label"
                  popupMatchSelectWidth={false}
                  maxTagPlaceholder={collapsedTagSummary(selectedTypes, resourceTypeLabel)}
                  placeholder="资源类型"
                  value={selectedTypes}
                  options={resourceTypeOptions(options.resourceTypes)}
                  onChange={(values) => updateFilter('resourceTypes', values.length ? values : undefined)}
                />
                <Select
                  aria-label="结构状态"
                  mode="multiple"
                  allowClear
                  disabled={catalogQueryBlocked}
                  maxTagCount="responsive"
                  showSearch
                  optionFilterProp="label"
                  popupMatchSelectWidth={false}
                  maxTagPlaceholder={collapsedTagSummary(query.structureStatuses || [], structureStatusLabel)}
                  placeholder="结构状态"
                  value={query.structureStatuses}
                  options={STRUCTURE_FILTER_OPTIONS}
                  onChange={(values) => updateFilter('structureStatuses', values.length ? values : undefined)}
                />
                {/* 2026-11-21 波9 W-F6（位置健康筛选，P1）：按位置的连接健康态过滤资源组
                    （后端 locationHealth，四态与 CHECK 同源大写；组内任一位置命中即入选）。
                    下拉项圆点走通用件 infra-dot 四色档（HEALTHY 绿/DEGRADED 琥珀/BLOCKED 红/
                    UNKNOWN 灰——scanTone 同族，不新造色）；label 保持纯文本串，
                    showSearch/optionFilterProp 三件套口径与其余四维一致 */}
                <Select
                  aria-label="位置健康"
                  mode="multiple"
                  allowClear
                  disabled={catalogQueryBlocked}
                  maxTagCount="responsive"
                  showSearch
                  optionFilterProp="label"
                  popupMatchSelectWidth={false}
                  maxTagPlaceholder={collapsedTagSummary(query.locationHealth || [], locationHealthLabel)}
                  placeholder="位置健康"
                  value={query.locationHealth}
                  options={LOCATION_HEALTH_FILTER_OPTIONS}
                  optionRender={(option) => {
                    const dot = (option.data as { dot?: 'ok' | 'warn' | 'err' | '' }).dot ?? '';
                    return (
                      <span>
                        <StatusDot tone={dot || undefined} />
                        {locationHealthLabel(String(option.value))}
                      </span>
                    );
                  }}
                  onChange={(values) => updateFilter('locationHealth', values.length ? values : undefined)}
                />
                {/* 二百七十二批（265 深化定稿）：弹层底部已选摘要条——跨双栏实时预览
                    全部激活值全文，配一键清空；无激活筛选时不渲染 */}
                {moreFilterCount > 0 ? (
                  <div className="infra-more-filters-foot">
                    <span className="infra-more-filters-foot-summary" title={moreFilterSummary}>
                      已选 {moreFilterCount} 类 · {moreFilterSummary}
                    </span>
                    <Button type="link" size="small" className="infra-more-filters-clear" onClick={clearMoreFilters}>清空</Button>
                  </div>
                ) : null}
              </div>
            )}
          >
            <Button
              className={moreFilterCount ? 'infra-more-filters-active' : undefined}
              title={moreFilterSummary || undefined}
            >{moreFilterLabel}</Button>
          </Popover>
        </div>
        {/* 二百五十四批二改：查询组|动作组|视图组 三簇以分隔线顺排——全线左对齐， */}
        </div>
        <div className="infra-toolbar-row infra-toolbar-actions">
        <Space size={[6, 6]} wrap className="infra-view-controls">
            {/* 2026-12-02 密度切换单源：与连接中心同一个 DensitySwitch（segmented 形态） */}
            <DensitySwitch value={tablePrefs.density} onChange={applyTableDensity} />
            <ColumnSettingsPopover
              columns={tablePrefs.columns.map((column) => ({
                key: column.key,
                title: column.title,
                locked: column.fixed === 'left',
              }))}
              visibleKeys={tablePrefs.columns.filter((column) => column.visible).map((column) => column.key)}
              onChangeVisible={toggleColumnVisibility}
              onResetColumns={resetTablePrefs}
              hasCustomWidths={Boolean(tablePrefs.widths && Object.keys(tablePrefs.widths).length)}
              onResetWidths={resetColumnWidths}
            />
            {/* 二百三十八批 I4：表数据导出（CSV/JSON/MD/XLSX——所见即所导：当前排序与筛选后的行集） */}
            <Dropdown
              trigger={['click']}
              menu={{ items: [
                { key: 'csv', label: '导出 CSV' },
                { key: 'json', label: '导出 JSON' },
                { key: 'md', label: '导出 Markdown' },
                { key: 'xlsx', label: '导出 XLSX' },
              ], onClick: (info) => exportTable(info.key as 'csv' | 'json' | 'md' | 'xlsx') }}
            >
              <Button size="small" icon={<DownloadOutlined />}>导出</Button>
            </Dropdown>
            {/* 波7 K5（2026-11-21 聚合识别）：两入口都是目录级视图（不随当前筛选），
                独立抽屉承载；旧后端无对应端点时抽屉内给诚实空态 */}
            <Button
              size="small"
              icon={<AppstoreOutlined />}
              title="实例 × 资源类型热力矩阵：全目录实例维分布，点格即按类型筛选"
              onClick={() => setMatrixOpen(true)}
            >
              分布
            </Button>
            <Button
              size="small"
              icon={<AuditOutlined />}
              title="跨源同源组与孤儿嫌疑审计：同一逻辑资源的来源收养关系、失联来源的残留资源"
              onClick={() => setAuditOpen(true)}
            >
              跨源与孤儿
            </Button>
          </Space>
        <span className="infra-toolbar-divider" aria-hidden="true" />
        <Space size={[6, 6]} wrap>
          <SavedViewsMenu views={savedViewsState} />
          {/* 213 批审计#14：与连接中心同款 kbd 键帽——全局能力同一视觉呈现；
              二百八十三批：文案与连接中心统一为「命令面板」（2.0.53 同一动作
              同一词纪律），kbd 角标两侧同款，aria 快捷键披露不丢；
              2026-12-08：与左簇控件统一 small 尺寸 + Space wrap，1280/1440 零右裁切 */}
          <Button size="small" aria-label="命令面板（Ctrl+K）" onClick={() => setPaletteOpen(true)}>命令面板 <span className="infra-kbd-hint">Ctrl K</span></Button>
          {requeryAffordance.visible ? (
            <Button
              size="small"
              icon={<SyncOutlined />}
              loading={loading}
              disabled={catalogQueryBlocked}
              title={requeryAffordance.hint}
              onClick={() => applyKeyword(query.keyword || '')}
            >
              重新查询
            </Button>
          ) : null}
          <PermissionButton
            size="small"
            permission={REFRESH_PERMISSION}
            className="infra-refresh-btn"
            icon={<ReloadOutlined />}
            loading={refreshStarting === 'refresh'}
            disabled={refreshAffordance.disabled}
            title={INFRA_TERMS.refreshSources}
            onClick={() => void startResourceRefresh()}
          >
            {INFRA_TERMS.refreshSources}
          </PermissionButton>
          {/* 二百四十四批（G 批）：自动刷新档位（0=关不默认开，es 232 批纪律）——
              tick=保当前筛选/页码静默重拉；页面隐藏时 core 跳过，在途时 guard 跳过 */}
          <Dropdown
            trigger={['click']}
            menu={{ items: [
              { key: '0', label: '关闭自动刷新' },
              { key: '10', label: '每 10 秒' },
              { key: '30', label: '每 30 秒' },
              { key: '60', label: '每 60 秒' },
            ], selectable: true, selectedKeys: [String(autoRefreshSec)],
              onClick: (info) => setAutoRefreshSec(Number(info.key)) }}
          >
            <Button size="small" icon={<ClockCircleOutlined />} title="自动刷新：按档位静默重拉当前列表">
              自动刷新{autoRefreshSec ? ` · ${autoRefreshSec}s` : ''}
            </Button>
          </Dropdown>
          {refreshAffordance.hint ? (
            // 说明与 tooltip 同文：收成 ⓘ 图标悬停查看，不再占筛选区一行（换行元凶实测）
            // tabIndex+focus 触发：键盘用户 Tab 到 ⓘ 也能看到禁用原因
            <Tooltip title={refreshAffordance.hint} trigger={['hover', 'focus']}>
              <InfoCircleOutlined className="infra-refresh-hint-icon" aria-label="刷新来源说明" tabIndex={0} />
            </Tooltip>
          ) : null}
        </Space>
        </div>
      </div>
  );
}
