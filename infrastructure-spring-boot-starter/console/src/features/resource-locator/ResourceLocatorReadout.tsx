import { CopyOutlined,WarningOutlined } from '@ant-design/icons';
import { Button,Popover,Space,Tooltip,Typography } from 'antd';
import type { InfrastructureProductType,InfrastructureStructureStatus } from '../../api/infrastructure';
import { ReadoutCell } from '../../components/ReadoutCell';
import { SearchInput } from '../../components/SearchInput';
import { ShowMoreRow } from '../../components/console/ShowMoreRow';
import HealthHeatGrid from '../../pages/HealthHeatGrid';
import { MemberHistogramStrip } from './ResourceDistributionDrawers';
import { providerTypeLabel } from './resourceLocatorView';
import { SOURCE_KEYWORD_MODE_LABEL } from './resourcePageModel';
import { SOURCE_REVEAL_STEP } from './sourcePicker';
import type { ResourceLocatorPageModel } from './useResourceLocatorPage';

export function ResourceLocatorReadout({ model }: { model: ResourceLocatorPageModel }) {
  const { readoutCollapsed, readoutValue, total, readoutHints, physicalTotal, sourceDescriptors, sourceFilter, setSourceFilter, setSourceReveal, sourceListForPopover, updateFilter, driftCount, hasDrift, readoutUnknown, driftChipActive, catalogStats, sourceCountsForPicker, query, sourceDescriptorById, toggleSource, copySafeIdentifier, familyChips, familyChipActive, setQuery, catalogUpdatedAtShort, memberHistogramBuckets, adoptedGroupTotal, providerCountRows, sourceReconcileRows, candidatesUnconfirmed, shardPatternBuckets, sourceReconcileSummary, reconcileDrawerOpen, setReconcileDrawerOpen } = model;
  return (
readoutCollapsed ? null : (
        <>
        <section className="infra-readout-band" aria-label="目录读数">
        <ReadoutCell
          value={readoutValue(total)}
          label="逻辑资源"
          title={readoutHints.logical ?? undefined}
        />
        <ReadoutCell
          value={readoutValue(physicalTotal)}
          label="本页物理成员"
          title={readoutHints.physical ?? undefined}
        />
        {/*
          2026-11-18：后端 `catalog-stats` 没有 sourceCounts 这一维，这里改用**已有的**来源声明接口
          （`/resource-locator/sources`，页面本来就加载到 `sourceDescriptors`），它带
          `sourceLabel` 与 `itemCount`——比硬凑一个后端新维度更省、也更准。
          没有来源声明时显示「—」并说明原因，绝不给假零。
        */}
        {sourceDescriptors.length > 0 ? (
          <Popover
            trigger="click"
            placement="bottomLeft"
            title={`按来源筛选（共 ${sourceDescriptors.length} 个）`}
            content={(
              /*
               * 2026-11-18：实测这里有 308 个来源，此前一次性铺进弹层——
               * 既滚不到底也没有检索，"信息多到无法用"正是用户最初的抱怨形态。
               * 现在：顶部可筛 + 默认只列 12 条 + 显示更多（分批 20）。
               */
              <div style={{ display: 'flex', flexDirection: 'column', gap: 6, minWidth: 320 }}>
                <SearchInput
                  value={sourceFilter}
                  onChange={(next) => { setSourceFilter(next); setSourceReveal(SOURCE_REVEAL_STEP); }}
                  ariaLabel="按来源名 / 环境 / 区域搜索"
                  placeholder="按来源名 / 环境 / 区域搜索"
                  width="100%"
                  wrapperStyle={{ display: 'contents' }}
                />
                <Space direction="vertical" size={2}>
                  {sourceListForPopover.visible.map((source) => (
                    <Button
                      key={source.sourceId}
                      type="text"
                      size="small"
                      block
                      style={{ display: 'flex', justifyContent: 'space-between', gap: 12 }}
                      onClick={() => updateFilter('sourceIds', [source.sourceId])}
                    >
                      <span>{source.sourceLabel}</span>
                      <span style={{ fontVariantNumeric: 'tabular-nums' }}>{source.itemCount.toLocaleString()}</span>
                    </Button>
                  ))}
                </Space>
                {sourceListForPopover.remaining > 0 ? (
                  <ShowMoreRow
                    inline
                    label={`显示更多（还有 ${sourceListForPopover.remaining} 个）`}
                    onClick={() => setSourceReveal((prev) => prev + SOURCE_REVEAL_STEP)}
                  />
                ) : null}
                {sourceListForPopover.total === 0 ? (
                  <Typography.Text type="secondary">没有匹配的来源</Typography.Text>
                ) : null}
              </div>
            )}
          >
            {/* Popover 触发器要求元素能挂 ref/事件，外壳交给 wrap；读数结构仍是唯一的 ReadoutCell。 */}
            <ReadoutCell
              value={sourceDescriptors.length.toLocaleString()}
              label="来源"
              className="infra-readout-cell--action"
              wrap={({ body, classes }) => (
                <div
                  className={classes}
                  role="button"
                  tabIndex={0}
                  aria-label={`${sourceDescriptors.length}来源，点击查看各来源的资源数`}
                  title="点击查看各来源的资源数，并可一键按来源筛选"
                >
                  {body}
                </div>
              )}
            />
          </Popover>
        ) : (
          <ReadoutCell
            value="—"
            label="来源"
            title={readoutHints.source ?? '来源不可用'}
          />
        )}
        {/*
          2026-11-18：「结构漂移 N」此前是纯数字——读得到、动不了（用户想看是哪 N 个必须自己去下方筛选器里选）。
          这里把它变成可点：与摘要行的漂移 chip 同一个动作（toggle STRUCTURE_DRIFT 筛选），
          并有 aria-pressed 与选中态样式，点了再点即取消。
          用 div+role=button 而非 <button>：沿用 .infra-readout-cell 既有样式，不加一条 CSS。
        */}
        <ReadoutCell
          value={readoutValue(driftCount)}
          label="结构漂移"
          tone={hasDrift && !readoutUnknown ? 'warn' : 'default'}
          pressed={driftChipActive}
          className={`infra-readout-cell--action${driftChipActive ? ' is-active' : ''}`}
          title={readoutUnknown ? (readoutHints.drift ?? '结构漂移不可用') : '点击只看结构漂移的资源；再点取消'}
          onClick={() => updateFilter('structureStatuses', driftChipActive ? [] : ['STRUCTURE_DRIFT'])}
        />
          {/* 2026-11-25：chips 从身份条移入读数带——身份条只留标题/覆盖度/动作；
              读数带本就是白名单内的可滚统计带，chips 是筛选动作，与读数同簇更合理。
              平板档不再出现「页头内层横滚」（reachability 判据：溢出应就地解决） */}
          <span className="infra-heading-chip-row">
            {(catalogStats?.sourceCounts?.length || 0) > 1 ? (
              <Popover
                trigger={['click']}
                placement="bottomLeft"
                content={(
                  <div className="infra-source-filter-list">
                    {/* 2026-11-20：与读数带「来源」弹层对齐——同一维度两个入口共用检索+分批，
                        此前全量铺开，来源多时弹层数屏长（读数带弹层 2026-11-18 已修，这里补齐） */}
                    <SearchInput
                      value={sourceFilter}
                      onChange={(next) => { setSourceFilter(next); setSourceReveal(SOURCE_REVEAL_STEP); }}
                      ariaLabel="按来源名搜索"
                      placeholder="按来源名搜索"
                      width="100%"
                      wrapperStyle={{ display: 'contents' }}
                      inputStyle={{ marginBottom: 4 }}
                    />
                    {sourceCountsForPicker.visible.map((source) => {
                      const active = (query.sourceIds || []).includes(source.sourceId);
                      const descriptor = sourceDescriptorById.get(source.sourceId);
                      // 来源约定摘要单行省略（CSS ellipsis）时悬停给全串——口径与显示同串，不另编说明
                      const ruleSummary = descriptor ? `P${descriptor.priority} · ${descriptor.itemCount} 项 · ${descriptor.rules.length ? `${descriptor.rules.length} 条规则 · ` : ''}${SOURCE_KEYWORD_MODE_LABEL[descriptor.keywordMode]} ${descriptor.keywordFields.join('/')}` : '';
                      return (
                        <div key={source.sourceId} className="infra-source-filter-row">
                          <button
                            type="button"
                            aria-pressed={active}
                            className={`infra-source-filter-item${active ? ' is-active' : ''}`}
                            onClick={() => toggleSource(source.sourceId)}
                          >
                            <span>{source.sourceLabel}</span>
                            <span className="infra-source-filter-count">{source.logicalCount.toLocaleString()} 条</span>
                          </button>
                          {descriptor ? (
                            <div className="infra-source-filter-meta">
                              <span className="infra-source-filter-rule" title={ruleSummary}>
                                {ruleSummary}
                              </span>
                              <Tooltip title="复制来源约定（不含数据）">
                                <button
                                  type="button"
                                  className="infra-source-filter-copy"
                                  aria-label={`复制${source.sourceLabel}的来源约定`}
                                  onClick={() => void copySafeIdentifier(descriptor.contract, `${source.sourceLabel}来源约定`)}
                                >
                                  <CopyOutlined />
                                </button>
                              </Tooltip>
                            </div>
                          ) : null}
                        </div>
                      );
                    })}
                    {sourceCountsForPicker.remaining > 0 ? (
                      <ShowMoreRow
                        inline
                        label={`显示更多（还有 ${sourceCountsForPicker.remaining} 个）`}
                        onClick={() => setSourceReveal((prev) => prev + SOURCE_REVEAL_STEP)}
                      />
                    ) : null}
                    {sourceCountsForPicker.total === 0 ? (
                      <Typography.Text type="secondary">没有匹配的来源</Typography.Text>
                    ) : null}
                    {query.sourceIds?.length ? (
                      <button
                        type="button"
                        className="infra-source-filter-clear"
                        onClick={() => updateFilter('sourceIds', undefined)}
                      >
                        清除来源筛选
                      </button>
                    ) : null}
                    <div className="infra-source-filter-note">跨源按优先级合并，重复资源只保留高优先级来源</div>
                  </div>
                )}
              >
                <button
                  type="button"
                  className={`infra-resource-summary-chip${query.sourceIds?.length ? ' is-active' : ''}`}
                  aria-label={`多源 ${catalogStats!.sourceCounts!.length}，按来源筛选`}
                >
                  多源 {catalogStats!.sourceCounts!.length}
                </button>
              </Popover>
            ) : null}
            {familyChips.map((chip) => (
              <button
                key={chip.family}
                type="button"
                className={`infra-resource-summary-chip${familyChipActive(chip) ? ' is-active' : ''}`}
                aria-pressed={familyChipActive(chip)}
                onClick={() => updateFilter('productTypes', familyChipActive(chip) ? [] : chip.productTypes)}
              >
                {chip.label}
              </button>
            ))}
            {hasDrift ? (
              <button
                type="button"
                className={`infra-resource-summary-chip infra-resource-summary-chip--warn${driftChipActive ? ' is-active' : ''}`}
                aria-pressed={driftChipActive}
                onClick={() => updateFilter('structureStatuses', driftChipActive ? [] : ['STRUCTURE_DRIFT'])}
              >
                <WarningOutlined /> 结构漂移 {driftCount.toLocaleString()}
              </button>
            ) : (
              <span className="infra-heading-drift-plain">结构漂移 {readoutValue(driftCount)}</span>
            )}
            {/* 第四十九轮：结构健康热力格独立入口——与漂移 chip 的 toggle 语义解耦
                （同钮双职责会导致重渲锚点替换 Popover 开不住），点格=联动筛选 */}
            {(catalogStats?.productStructureCounts?.length || 0) > 0 ? (
              <Popover
                trigger={['click']}
                placement="bottomLeft"
                overlayClassName="infra-health-grid-popover"
                content={(
                  <HealthHeatGrid
                    counts={catalogStats?.productStructureCounts || []}
                    onPick={(productType: string, structureStatus: string) => {
                      setQuery((current) => ({
                        ...current,
                        productTypes: [productType] as InfrastructureProductType[],
                        structureStatuses: [structureStatus] as InfrastructureStructureStatus[],
                        pageNum: 1,
                      }));
                    }}
                  />
                )}
              >
                <button
                  type="button"
                  className="infra-resource-summary-chip"
                  aria-label="打开产品结构健康热力格"
                >
                  结构健康
                </button>
              </Popover>
            ) : null}
          </span>
        <span className="infra-readout-note">{catalogUpdatedAtShort}</span>
      </section>
      {/* 2026-12-07 紧凑收口：将原 3-4 条纵向堆叠的观测带（规模分布 / 目录观测 / 收养观测）
          合成为单行紧凑观测栏，规模分布与分片模式明细通过点击 Popover 按需展开，消除多段异步
          CLS 推挤，同时在收起概览时整组折叠为 0px。 */}
      {memberHistogramBuckets || adoptedGroupTotal != null || providerCountRows || (sourceReconcileRows && sourceReconcileRows.length) || candidatesUnconfirmed != null || shardPatternBuckets ? (
        <div
          className="infra-member-histogram"
          aria-label="目录观测读数"
          style={{ display: 'flex', flexWrap: 'wrap', alignItems: 'center', gap: '4px 8px', padding: '2px 0 4px', fontSize: 12 }}
        >
          <Typography.Text type="secondary" style={{ alignSelf: 'center' }}>目录观测</Typography.Text>
          {memberHistogramBuckets ? (
            <Popover
              trigger={['click']}
              placement="bottomLeft"
              content={memberHistogramBuckets ? <MemberHistogramStrip buckets={memberHistogramBuckets} /> : null}
            >
              <button
                type="button"
                className="infra-resource-summary-chip"
                aria-label="查看逻辑资源规模分布"
              >
                规模分布（{memberHistogramBuckets.length} 档）
              </button>
            </Popover>
          ) : null}
          {adoptedGroupTotal != null ? (
            <Tooltip trigger={['hover', 'focus']} title="同一逻辑资源被多于一个来源声明的组数（HAVING 全量计数——审计抽屉的 200 组上限是截断视图，本读数回答截断前全量）">
              <span
                className="infra-member-histogram-bucket"
                tabIndex={0}
                aria-label={`多源组 ${adoptedGroupTotal} 组`}
                style={{ display: 'inline-flex', alignItems: 'center', gap: 6 }}
              >
                <span style={{ color: 'var(--qh-text-secondary)' }}>多源组</span>
                <span style={{ fontVariantNumeric: 'tabular-nums', color: 'var(--qh-primary)' }}>
                  {adoptedGroupTotal.toLocaleString()}
                </span>
              </span>
            </Tooltip>
          ) : null}
          {providerCountRows && providerCountRows.length ? (
            <Tooltip trigger={['hover', 'focus']} title="按接入来源 provider 维的逻辑资源组数分布（全量口径，与当前筛选无关）">
              <span
                className="infra-member-histogram-bucket"
                tabIndex={0}
                aria-label={providerCountRows.map((row) => `${providerTypeLabel(row.providerType)} ${row.count}`).join('，')}
                style={{ display: 'inline-flex', alignItems: 'center', gap: 6 }}
              >
                <span style={{ color: 'var(--qh-text-secondary)' }}>provider 分布</span>
                <span style={{ fontVariantNumeric: 'tabular-nums', color: 'var(--qh-text-secondary)' }}>
                  {providerCountRows.map((row) => `${providerTypeLabel(row.providerType)} ${row.count.toLocaleString()}`).join(' · ')}
                </span>
              </span>
            </Tooltip>
          ) : null}
          {sourceReconcileRows && sourceReconcileRows.length ? (() => {
            const {
              total: reconcileTotal,
              driftCount: reconcileDriftCount,
              partialCount: reconcilePartialCount,
              graceCount: reconcileGraceCount,
              diffCount: reconcileDiffCount,
            } = sourceReconcileSummary;
            const expectedNotes: string[] = [];
            if (reconcilePartialCount > 0) expectedNotes.push(`${reconcilePartialCount} 限流保留`);
            if (reconcileGraceCount > 0) expectedNotes.push(`${reconcileGraceCount} 宽限观察`);
            const tooltipTitle = reconcileDiffCount > 0 ? (
              <div>
                <div>
                  异常差异 {reconcileDriftCount} 个 · 限流截断保留 {reconcilePartialCount} 个 · 宽限期观察 {reconcileGraceCount} 个
                </div>
                <div>点击打开横向对账明细表（共 {reconcileTotal} 来源）</div>
              </div>
            ) : (
              <div>
                <div>扫描计数与目录活跃计数逐来源对账：全部一致（共 {reconcileTotal} 来源）</div>
                <div>点击打开横向对账明细表</div>
              </div>
            );
            const ariaSummary = reconcileDriftCount > 0
              ? `扫描对账：${reconcileDriftCount} 个异常差异${expectedNotes.length ? `，${expectedNotes.join('，')}` : ''}，共 ${reconcileTotal} 来源，点击打开对账明细抽屉`
              : reconcileDiffCount > 0
                ? `扫描对账：对账正常（${expectedNotes.join('，')}），共 ${reconcileTotal} 来源，点击打开对账明细抽屉`
                : `扫描对账：全部一致（${reconcileTotal} 来源），点击打开对账明细抽屉`;
            return (
              <Tooltip trigger={['hover', 'focus']} title={tooltipTitle}>
                <span
                  className="infra-member-histogram-bucket"
                  role="button"
                  tabIndex={0}
                  aria-label={ariaSummary}
                  aria-expanded={reconcileDrawerOpen}
                  onClick={() => setReconcileDrawerOpen(true)}
                  onKeyDown={(event) => {
                    if (event.key === 'Enter' || event.key === ' ') {
                      event.preventDefault();
                      setReconcileDrawerOpen(true);
                    }
                  }}
                  style={{
                    display: 'inline-flex', alignItems: 'center', gap: 6,
                    cursor: 'pointer',
                    background: 'transparent', border: 0, padding: 0, font: 'inherit', color: 'inherit',
                  }}
                >
                  <span style={{ color: 'var(--qh-text-secondary)' }}>扫描对账</span>
                  {reconcileDriftCount > 0 ? (
                    <>
                      <span style={{ fontVariantNumeric: 'tabular-nums', color: 'var(--qh-error)', fontWeight: 600 }}>
                        {reconcileDriftCount} 个异常差异
                      </span>
                      {expectedNotes.length ? (
                        <span style={{ fontVariantNumeric: 'tabular-nums', color: 'var(--qh-text-secondary)' }}>
                          · {expectedNotes.join(' · ')}
                        </span>
                      ) : null}
                      <span style={{ fontVariantNumeric: 'tabular-nums', color: 'var(--qh-text-tertiary)' }}>
                        /{reconcileTotal} 来源
                      </span>
                    </>
                  ) : reconcileDiffCount > 0 ? (
                    <>
                      <span style={{ fontVariantNumeric: 'tabular-nums', color: 'var(--qh-primary)', fontWeight: 500 }}>
                        对账正常（{expectedNotes.join(' · ')}）
                      </span>
                      <span style={{ fontVariantNumeric: 'tabular-nums', color: 'var(--qh-text-tertiary)' }}>
                        /{reconcileTotal} 来源
                      </span>
                    </>
                  ) : (
                    <span style={{ fontVariantNumeric: 'tabular-nums', color: 'var(--qh-primary)' }}>
                      全部一致（{reconcileTotal} 来源）
                    </span>
                  )}
                  <span aria-hidden="true" style={{ color: 'var(--qh-text-tertiary)' }}>
                    明细 ›
                  </span>
                </span>
              </Tooltip>
            );
          })() : null}
          {candidatesUnconfirmed != null ? (
            <Tooltip trigger={['hover', 'focus']} title="扫描期两级确认未收养的孤行候选数（上界口径：名字带分片后缀形态即计入，真实可确认数 ≤ 本值）——数值大说明还有收养空间，0 说明孤行都已处理">
              <span
                className="infra-member-histogram-bucket"
                tabIndex={0}
                aria-label={`未确认候选 ${candidatesUnconfirmed} 条`}
                style={{ display: 'inline-flex', alignItems: 'center', gap: 6 }}
              >
                <span style={{ color: 'var(--qh-text-secondary)' }}>未确认候选</span>
                <span style={{ fontVariantNumeric: 'tabular-nums', color: candidatesUnconfirmed > 0 ? 'var(--qh-warning)' : 'var(--qh-primary)' }}>
                  {candidatesUnconfirmed.toLocaleString()} 条
                </span>
              </span>
            </Tooltip>
          ) : null}
          {shardPatternBuckets ? (
            <Popover
              trigger={['click']}
              placement="bottomLeft"
              content={(
                <div
                  aria-label="收养聚合观测"
                  style={{ display: 'flex', flexWrap: 'wrap', gap: '4px 8px', maxWidth: 520, fontSize: 12 }}
                >
                  {shardPatternBuckets.map((bucket) => (
                    <Tooltip
                      key={bucket.key}
                      trigger={['hover', 'focus']}
                      title={`${bucket.label}：${bucket.groupCount.toLocaleString()} 组 · 占比 ${(bucket.share * 100).toFixed(1)}%`}
                    >
                      <span
                        className="infra-member-histogram-bucket"
                        tabIndex={0}
                        aria-label={`${bucket.label}：${bucket.groupCount} 组`}
                        style={{ display: 'inline-flex', alignItems: 'center', gap: 6, minWidth: 108, flex: '0 1 auto' }}
                      >
                        <span style={{ color: 'var(--qh-text-secondary)', minWidth: 60 }}>{bucket.label}</span>
                        <span className="infra-heading-coverage-track infra-member-histogram-track" aria-hidden="true" style={{ width: 56 }}>
                          <span
                            className="infra-heading-coverage-fill infra-member-histogram-fill"
                            style={{ width: `${bucket.barPercent}%` }}
                          />
                        </span>
                        <span style={{ fontVariantNumeric: 'tabular-nums', color: 'var(--qh-primary)' }}>
                          {bucket.groupCount.toLocaleString()}
                        </span>
                      </span>
                    </Tooltip>
                  ))}
                </div>
              )}
            >
              <button type="button" className="infra-resource-summary-chip" aria-label="查看收养分片模式分布">
                分片模式（{shardPatternBuckets.length} 类）
              </button>
            </Popover>
          ) : null}
        </div>
      ) : null}
        </>
      )
  );
}
