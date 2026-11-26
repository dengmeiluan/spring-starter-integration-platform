/**
 * 资源分布可视化·React 层（2026-11-21 波7 K5，用户令「聚合识别做到极致」）。
 *
 * 三件套的渲染壳（纯逻辑在 resourceDistributionView.ts，node:test 直测那边）：
 * ① MemberHistogramStrip：读数带下的「规模分布」横条——memberHistogram 归一桶 +
 *    coverage 胶囊轨道（列漏斗 mini-bar 同款复用，零新增 CSS）；
 * ② InstanceTypeMatrixDrawer：实例×资源类型热力矩阵——HealthHeatGrid 形态克隆
 *    （行=实例 title 全名、列=资源类型、格=计数+tone 分档、行/列合计），点格回写
 *    主表资源类型筛选；useResizableDrawer 拖宽（ResourceLocatorPage 既有形态）；
 * ③ AdoptionAuditDrawer：跨源收养与孤儿审计——跨源同源组（来源 chips 带 provider
 *    分类色/EnvTag/成员数，点组按 displayName 检索）+ 孤儿嫌疑（scanStatus 徽标
 *    ScanStatusBadge 形态 + activeResources + 「源失联但资源仍活跃」hint）。
 *
 * 视觉纪律（CSS 预算余量≈1 行）：全部复用既有类（infra-heading-coverage-* /
 * infra-health-grid-* / infra-readout-* 等）+ 内联 token；缺席诚实降级——后端
 * K4 子波3 未上线时不装数据，给空态或整区隐藏（沿列漏斗契约⑧口径）。
 */
import React from 'react';
import { Button, Drawer, Tag, Tooltip, Typography } from 'antd';
import { useResizableDrawer } from '../../hooks/useResizableDrawer';
import EmptyState from '../../components/EmptyState';
import { ShowMoreRow } from '../../components/console/ShowMoreRow';
import { PanelSkeleton } from '../../components/console/PanelSkeleton';
import EnvTag from '../../components/EnvTag';
import SemanticTag from '../../components/SemanticTag';
import { scanBadgeDotClass } from './ScanStatusBadge';
import { scanStatusPresentation } from './scanTimelineView';
import { providerTypeLabel, resourceTypeLabel } from './resourceLocatorView';
import { buildSourcesUrl, postCrossModuleNavToHost } from '../../pages/crossModuleNav';
// 经 vite alias，'react-router' 即 shell/reactRouterShim——0 参调用工厂取导航闭包
//（PlatformLinkCard 同款先例：闭包在调用时才触碰 window/history，模块加载无副作用）。
import { useNavigate as navigateConsoleRoute } from '../../shell/reactRouterShim';
import {
  type MatrixCellTone,
  type MemberHistogramBucket,
  accumulateAdoptionAudit,
  adoptionGroupViews,
  matrixCellTone,
  pivotInstanceTypeMatrix,
} from './resourceDistributionView';
import {
  getAdoptionAudit,
  type AdoptionAuditVO,
  type InstanceTypeMatrixVO,
} from '../../api/infrastructure';

const navigateInConsole = navigateConsoleRoute();

/*
 * 2026-11-22 跨页域布局残余清零：三处固定高列表（矩阵 460 / 同源组 380 / 孤儿 300）
 * 的「展开全部/收起」偏好——长清单此前只能在小窗内滚，展开后 maxHeight 解除、列表
 * 随抽屉整体滚动，收起回原值。localStorage 记忆（'1'=展开 / '0'=收起，未设置=
 * 收起默认，不破坏既有视觉），键沿 infra.locator.*.v1 命名风格三处各自独立（矩阵与
 * 两张审计清单的展开诉求互不相关）；隐私模式静默降级为仅本次会话生效
 * （useChromeCollapse 同款容错口径）。切换钮形态对照 SourcesPage 读数带收起钮
 * （Button type="text" size="small" + aria-expanded + title）。
 */
export function useListExpandedPreference(storageKey: string) {
  const [expanded, setExpanded] = React.useState<boolean>(() => {
    try {
      return window.localStorage.getItem(storageKey) === '1';
    } catch {
      return false;
    }
  });
  const toggle = React.useCallback(() => {
    setExpanded((current) => {
      const next = !current;
      try {
        window.localStorage.setItem(storageKey, next ? '1' : '0');
      } catch { /* 隐私模式：偏好写不进只影响「记忆」，不影响本次切换 */ }
      return next;
    });
  }, [storageKey]);
  return { expanded, toggle };
}

/* ═══ ① 规模分布横条 ═══ */

export function MemberHistogramStrip({ buckets }: { buckets: readonly MemberHistogramBucket[] }) {
  return (
    <div
      className="infra-member-histogram"
      aria-label="逻辑资源规模分布"
      style={{ display: 'flex', flexWrap: 'wrap', gap: '4px 16px', padding: '2px 0 4px', fontSize: 12 }}
    >
      <Typography.Text type="secondary" style={{ alignSelf: 'center' }}>规模分布</Typography.Text>
      {buckets.map((bucket) => (
        <Tooltip
          key={bucket.key}
          trigger={['hover', 'focus']}
          title={`${bucket.label} 成员：${bucket.groupCount.toLocaleString()} 组 · 共 ${bucket.memberSum.toLocaleString()} 个物理成员 · 占组数 ${(bucket.share * 100).toFixed(1)}%`}
        >
          {/* span 模拟可聚焦读数（Tooltip focus 触发的键盘可达口径，readout-cell 先例） */}
          <span
            className="infra-member-histogram-bucket"
            tabIndex={0}
            aria-label={`${bucket.label} 成员：${bucket.groupCount} 组`}
            style={{ display: 'inline-flex', alignItems: 'center', gap: 6, minWidth: 132, flex: '0 1 auto' }}
          >
            <span style={{ color: 'var(--qh-text-secondary)', minWidth: 34 }}>{bucket.label}</span>
            <span className="infra-heading-coverage-track infra-member-histogram-track" aria-hidden="true" style={{ width: 56 }}>
              <span
                className="infra-heading-coverage-fill infra-member-histogram-fill"
                style={{ width: `${bucket.barPercent}%` }}
              />
            </span>
            <span style={{ fontVariantNumeric: 'tabular-nums', color: 'var(--qh-primary)' }}>
              {bucket.groupCount.toLocaleString()} 组
            </span>
            <span style={{ fontVariantNumeric: 'tabular-nums', color: 'var(--qh-text-tertiary)' }}>
              /{bucket.memberSum.toLocaleString()}
            </span>
          </span>
        </Tooltip>
      ))}
    </div>
  );
}

/* ═══ ② 实例×类型热力矩阵抽屉 ═══ */

/** tone → 格样式（全部 token 派生：低=中性填充、中=主色淡底、高=主色淡底+主色描边加粗）。 */
const MATRIX_TONE_STYLES: Record<Exclude<MatrixCellTone, 'empty'>, React.CSSProperties> = {
  low: { background: 'var(--infra-fill)', color: 'var(--qh-text-secondary)' },
  mid: { background: 'var(--qh-primary-bg)', color: 'var(--qh-primary)' },
  high: {
    background: 'var(--qh-primary-bg)',
    color: 'var(--qh-primary)',
    border: '1px solid var(--qh-primary)',
    fontWeight: 600,
  },
};

export interface InstanceTypeMatrixDrawerProps {
  open: boolean;
  onClose: () => void;
  /** 端点数据；null=请求失败或旧后端缺席（诚实空态）。 */
  matrix: InstanceTypeMatrixVO | null;
  loading?: boolean;
  /** 点格回写主表资源类型筛选（页面层注入 updateFilter('resourceTypes', ...)）。 */
  onPickType: (resourceType: string) => void;
  /**
   * 双维点格（2026-11-21 波10 R187 矩阵下推）：实例名 + 资源类型两维一起交给页面
   * （热力格本来就是 实例×类型 二维，「点格只下推类型」丢了行维度）。**接线方下批
   * 补**：ResourceLocatorPage 归 W-F1 本批禁碰，接线形态同 onPickType 挂载点
   * （updateFilter('instances'/'resourceTypes', …) 双筛 + hint + 关抽屉）。缺席时
   * 降级 onPickType 单维——本刀之前的行为逐字不变（既有消费方零改动）。
   */
  onPickCell?: (instanceName: string, resourceType: string) => void;
}

export function InstanceTypeMatrixDrawer({ open, onClose, matrix, loading, onPickType, onPickCell }: InstanceTypeMatrixDrawerProps) {
  const { drawerWidth, startDrawerResize, resetDrawerWidth } = useResizableDrawer('infra.locator.matrixDrawer.width.v1');
  const { expanded: matrixExpanded, toggle: toggleMatrixExpanded } = useListExpandedPreference('infra.locator.matrixExpanded.v1');
  const view = React.useMemo(() => pivotInstanceTypeMatrix(matrix?.cells), [matrix]);
  const maxCell = React.useMemo(
    () => view.rows.reduce((peak, row) => Math.max(peak, ...Object.values(row.cells)), 0),
    [view],
  );
  return (
    <Drawer
      rootClassName="infra-console-layer"
      width={drawerWidth ?? 'min(760px, 100vw)'}
      title="实例 × 资源类型分布"
      open={open}
      onClose={onClose}
      destroyOnHidden
    >
      <div
        className="infra-drawer-resize-handle"
        role="separator"
        aria-orientation="vertical"
        aria-label="拖拽调整抽屉宽度，双击恢复默认"
        title="拖拽调整抽屉宽度；双击恢复默认宽度"
        onMouseDown={startDrawerResize}
        onDoubleClick={resetDrawerWidth}
      />
      {loading ? <PanelSkeleton rows={4} ariaLabel="正在加载实例类型矩阵" /> : null}
      {!loading && !view.rows.length ? (
        /* 旧后端无该端点 / 聚合为空：诚实空态，不拿当前页冒充（契约⑧口径） */
        <EmptyState
          compact
          description={matrix ? '当前目录没有实例×类型的聚合数据' : '后端未提供实例×类型聚合（需要 catalog-stats 扩展端点）'}
          hint={matrix ? '刷新来源重新扫描后，实例维度的资源分布会在这里出现' : '旧版本后端没有该端点；升级后此抽屉自动可用'}
        />
      ) : null}
      {!loading && view.rows.length ? (
        <div className="infra-health-grid" aria-label="实例与资源类型热力矩阵">
          <div className="infra-health-grid-head">
            <span className="infra-health-grid-title">
              {view.rows.length.toLocaleString()} 实例 × {view.types.length.toLocaleString()} 类型
            </span>
            <span className="infra-health-grid-legend">
              <span className="infra-health-grid-legend-item"><i className="infra-dot" aria-hidden="true" />低</span>
              <span className="infra-health-grid-legend-item">
                <i className="infra-health-grid-dot" aria-hidden="true" style={{ background: 'var(--qh-primary-bg)', border: '1px solid var(--qh-primary)' }} />
                中/高（按计数分档）
              </span>
              <span className="infra-health-grid-legend-item">合计 {view.grandTotal.toLocaleString()}</span>
            </span>
            {/* 展开全部/收起（SourcesPage 收起钮同款形态）：marginLeft:auto 推到标题行
                最右（孤儿行「去来源页」同款先例） */}
            <Button
              type="text"
              size="small"
              style={{ marginLeft: 'auto' }}
              aria-expanded={matrixExpanded}
              title={matrixExpanded ? '收起矩阵，恢复 460px 内滚' : '展开全部行：高度不设限，列表随抽屉整体滚动'}
              onClick={toggleMatrixExpanded}
            >
              {matrixExpanded ? '收起' : '展开全部'}
            </Button>
          </div>
          <div style={{ overflowX: 'auto', maxHeight: matrixExpanded ? undefined : 460, overflowY: 'auto' }}>
            {/* 表头行：实例名槽 + 各类型列（title 给中文全名）+ 行合计槽 */}
            <div className="infra-health-grid-row" style={{ position: 'sticky', top: 0, zIndex: 1, background: 'var(--row-bg, var(--qh-table-fixed-bg))' }}>
              <span className="infra-health-grid-product" style={{ fontWeight: 600 }}>实例</span>
              <span className="infra-health-grid-cells">
                {view.types.map((type) => (
                  <span
                    key={type.resourceType}
                    className="infra-health-grid-cell"
                    style={{ minWidth: 44, cursor: 'default', background: 'transparent', color: 'var(--qh-text-secondary)' }}
                    title={`${resourceTypeLabel(type.resourceType)} · 列合计 ${type.total.toLocaleString()}`}
                  >
                    {resourceTypeLabel(type.resourceType)}
                  </span>
                ))}
                <span className="infra-health-grid-cell" style={{ minWidth: 52, cursor: 'default', background: 'transparent', color: 'var(--qh-text-tertiary)' }}>合计</span>
              </span>
            </div>
            {view.rows.map((row) => (
              <div key={row.instanceId} className="infra-health-grid-row">
                <span className="infra-health-grid-product" title={row.instanceName}>{row.instanceName}</span>
                <span className="infra-health-grid-cells">
                  {view.types.map((type) => {
                    const count = row.cells[type.resourceType] ?? 0;
                    const tone = matrixCellTone(count, maxCell);
                    const label = `${row.instanceName} · ${resourceTypeLabel(type.resourceType)} ${count.toLocaleString()}`;
                    return (
                      <Tooltip key={type.resourceType} title={label}>
                        <button
                          type="button"
                          className={`infra-health-grid-cell${tone === 'empty' ? ' is-empty' : ''}`}
                          style={tone === 'empty' ? undefined : MATRIX_TONE_STYLES[tone]}
                          aria-label={label}
                          onClick={() => {
                            if (count <= 0) return;
                            // 双维优先（R187）；接线方（ResourceLocatorPage，W-F1）下批补 onPickCell
                            if (onPickCell) onPickCell(row.instanceName, type.resourceType);
                            else onPickType(type.resourceType);
                          }}
                        >
                          {count === 0 ? '·' : count.toLocaleString()}
                        </button>
                      </Tooltip>
                    );
                  })}
                  {/* 行合计：只读汇总格（不可点——它不对应任何单一类型筛选） */}
                  <span
                    className="infra-health-grid-cell"
                    style={{ minWidth: 52, cursor: 'default', background: 'transparent', color: 'var(--qh-text-tertiary)', fontVariantNumeric: 'tabular-nums' }}
                    title={`${row.instanceName} 行合计 ${row.total.toLocaleString()}`}
                  >
                    {row.total.toLocaleString()}
                  </span>
                </span>
              </div>
            ))}
          </div>
          {matrix?.generatedAtEpochMs ? (
            <Typography.Text type="secondary" style={{ fontSize: 12 }}>
              聚合生成于 {new Date(matrix.generatedAtEpochMs).toLocaleString()} · 点格即按该资源类型筛选主表
            </Typography.Text>
          ) : null}
        </div>
      ) : null}
    </Drawer>
  );
}

/* ═══ ③ 跨源收养与孤儿审计抽屉 ═══ */

export interface AdoptionAuditDrawerProps {
  open: boolean;
  onClose: () => void;
  /** 端点数据；null=请求失败或旧后端缺席（诚实空态）。 */
  audit: AdoptionAuditVO | null;
  loading?: boolean;
  /** 点跨源组 → 主表按 displayName 检索（页面层注入 applyKeyword）。 */
  onPickGroup: (displayName: string) => void;
}

export function AdoptionAuditDrawer({ open, onClose, audit, loading, onPickGroup }: AdoptionAuditDrawerProps) {
  const { drawerWidth, startDrawerResize, resetDrawerWidth } = useResizableDrawer('infra.locator.auditDrawer.width.v1');
  const { expanded: groupsExpanded, toggle: toggleGroupsExpanded } = useListExpandedPreference('infra.locator.auditGroupsExpanded.v1');
  const { expanded: orphansExpanded, toggle: toggleOrphansExpanded } = useListExpandedPreference('infra.locator.auditOrphansExpanded.v1');
  /* 2026-11-22 翻页补缺：200 上限截断此前只有静态「已截断」标注——后端 adoption-audit
     加 offset 真翻页后，这里持有「第一页（props）+ Drawer 内追加页」的累积态：
     「加载更多」把 nextOffset 原样回传取下一页（SourcesPage 显示更多同款出口形态），
     组按 logicalKey 去重（offset 翻页跨请求数据漂移的重行不二现）。页面层
     （ResourceLocatorPage）禁改——追加页的取数收敛在 Drawer 内部，props 契约不变。 */
  const [extraPages, setExtraPages] = React.useState<AdoptionAuditVO[]>([]);
  const [loadingMore, setLoadingMore] = React.useState(false);
  const [loadMoreError, setLoadMoreError] = React.useState(false);
  /*
   * 会话序号（2026-11-22 终审 P1）：首页（props.audit）每变一次 = 新会话。旧会话在途
   * 的「加载更多」返回的追加页属于已被清空的旧账——.then 内比对序号，不一致则丢弃，
   * 否则旧 nextOffset 取回的幽灵组会混进新首页的累积清单。
   */
  const auditSeqRef = React.useRef(0);
  // 抽屉重开/首页重拉（props.audit 引用变化）时清空追加页与失败态（序号递增作废在途页）
  React.useEffect(() => {
    auditSeqRef.current += 1;
    setExtraPages([]);
    setLoadMoreError(false);
  }, [audit]);
  const accumulated = React.useMemo(
    () => accumulateAdoptionAudit(audit, extraPages),
    [audit, extraPages],
  );
  const nextOffset = accumulated.nextOffset;
  const loadMore = React.useCallback(() => {
    if (loadingMore || typeof nextOffset !== 'number') return;
    const seq = auditSeqRef.current;
    setLoadingMore(true);
    setLoadMoreError(false);
    getAdoptionAudit(nextOffset)
      .then((page) => {
        if (auditSeqRef.current !== seq) return;
        setExtraPages((pages) => [...pages, page]);
      })
      .catch(() => { if (auditSeqRef.current === seq) setLoadMoreError(true); })
      // finally 不比对：旧会话请求结束时必须释放 loadingMore 锁（比对丢弃会让新会话的
      // 「加载更多」永久禁用）
      .finally(() => { setLoadingMore(false); });
  }, [loadingMore, nextOffset]);
  const groups = React.useMemo(
    () => adoptionGroupViews(accumulated.groups),
    [accumulated],
  );
  const orphans = audit?.orphanSuspects ?? [];
  return (
    <Drawer
      rootClassName="infra-console-layer"
      width={drawerWidth ?? 'min(760px, 100vw)'}
      title="跨源与孤儿"
      open={open}
      onClose={onClose}
      destroyOnHidden
    >
      <div
        className="infra-drawer-resize-handle"
        role="separator"
        aria-orientation="vertical"
        aria-label="拖拽调整抽屉宽度，双击恢复默认"
        title="拖拽调整抽屉宽度；双击恢复默认宽度"
        onMouseDown={startDrawerResize}
        onDoubleClick={resetDrawerWidth}
      />
      {loading ? <PanelSkeleton rows={4} ariaLabel="正在加载跨源审计" /> : null}
      {!loading && !audit ? (
        <EmptyState
          compact
          description="后端未提供跨源审计（需要 adoption-audit 端点）"
          hint="旧版本后端没有该端点；升级后此抽屉自动可用"
        />
      ) : null}
      {!loading && audit ? (
        <div className="infra-detail-stack">
          {/* ── 节① 跨源同源组 ── */}
          <div className="infra-detail-section-heading">
            <Typography.Text strong>跨源同源组</Typography.Text>
            {/* 展开钮与计数同住一个右对齐容器：heading 是 space-between，按钮作第三
                child 会把计数挤到行中；容器 span 仍是 last-child，polish.css 的计数档
                （弱色/mono）经继承原样生效。空清单（0 组）不渲染钮——无展开意义。 */}
            <span style={{ display: 'inline-flex', alignItems: 'baseline', gap: 8 }}>
              <Typography.Text type="secondary">
                {groups.length.toLocaleString()} 组 · 同一逻辑资源被多个来源声明
              </Typography.Text>
              {groups.length ? (
                <Button
                  type="text"
                  size="small"
                  aria-expanded={groupsExpanded}
                  title={groupsExpanded ? '收起同源组清单，恢复 380px 内滚' : '展开全部组：高度不设限，列表随抽屉整体滚动'}
                  onClick={toggleGroupsExpanded}
                >
                  {groupsExpanded ? '收起' : '展开全部'}
                </Button>
              ) : null}
            </span>
          </div>
          {groups.length ? (
            <div style={{ display: 'flex', flexDirection: 'column', gap: 6, maxHeight: groupsExpanded ? undefined : 380, overflowY: 'auto' }}>
              {groups.map((group) => (
                <button
                  key={group.logicalKey}
                  type="button"
                  className="infra-source-filter-item"
                  style={{ display: 'flex', flexDirection: 'column', alignItems: 'stretch', gap: 4, textAlign: 'left' }}
                  title={`点击在主表检索 ${group.displayName}`}
                  onClick={() => onPickGroup(group.displayName)}
                >
                  <span style={{ display: 'flex', alignItems: 'center', gap: 8 }}>
                    {/* R159-R2：组名 ellipsis 此前只有 maxWidth 兜底、截断后无处看全名——
                        tooltip 模式 ellipsis 让悬停出全文（长逻辑键跨源声明常态超 60% 宽） */}
                    <Typography.Text strong ellipsis={{ tooltip: group.displayName }} style={{ maxWidth: '60%' }}>{group.displayName}</Typography.Text>
                    <Tag bordered={false}>{group.sourceCount} 源</Tag>
                    <span style={{ fontVariantNumeric: 'tabular-nums', color: 'var(--qh-text-tertiary)' }}>
                      {group.memberTotal.toLocaleString()} 成员
                    </span>
                  </span>
                  <span style={{ display: 'flex', flexWrap: 'wrap', gap: 4 }}>
                    {group.sources.map((source) => (
                      <span key={source.sourceKey} style={{ display: 'inline-flex', alignItems: 'center', gap: 4 }} title={`来源 ${source.sourceKey}`}>
                        <SemanticTag tone={source.tone}>{providerTypeLabel(source.providerType)}</SemanticTag>
                        <EnvTag environment={source.environment} />
                        <span style={{ fontVariantNumeric: 'tabular-nums', color: 'var(--qh-text-secondary)' }}>
                          {source.memberCount.toLocaleString()}
                        </span>
                      </span>
                    ))}
                  </span>
                </button>
              ))}
            </div>
          ) : (
            <Typography.Text type="secondary">没有跨源同源组——当前目录没有同一逻辑资源被多个来源声明</Typography.Text>
          )}
          {/* ── 节② 孤儿嫌疑 ── */}
          <div className="infra-detail-section-heading">
            <Typography.Text strong>孤儿嫌疑</Typography.Text>
            {/* 同节①：计数+展开钮同一右对齐容器（last-child 继承口径见上）；0 个不渲染钮 */}
            <span style={{ display: 'inline-flex', alignItems: 'baseline', gap: 8 }}>
              <Typography.Text type="secondary">
                {orphans.length.toLocaleString()} 个 · 源失联但资源仍活跃
              </Typography.Text>
              {orphans.length ? (
                <Button
                  type="text"
                  size="small"
                  aria-expanded={orphansExpanded}
                  title={orphansExpanded ? '收起孤儿清单，恢复 300px 内滚' : '展开全部孤儿：高度不设限，列表随抽屉整体滚动'}
                  onClick={toggleOrphansExpanded}
                >
                  {orphansExpanded ? '收起' : '展开全部'}
                </Button>
              ) : null}
            </span>
          </div>
          {orphans.length ? (
            <div style={{ display: 'flex', flexDirection: 'column', gap: 6, maxHeight: orphansExpanded ? undefined : 300, overflowY: 'auto' }}>
              {orphans.map((orphan) => {
                const presentation = scanStatusPresentation(orphan.scanStatus);
                return (
                  <div
                    key={orphan.sourceKey}
                    className="infra-orphan-row"
                    style={{
                      display: 'flex', alignItems: 'center', gap: 8, flexWrap: 'wrap',
                      padding: '2px 4px',
                      borderLeft: `3px solid var(${orphan.scanStatus === 'FAILED' || orphan.activeResources > 0 ? '--qh-error' : '--qh-warning'})`,
                    }}
                    title={`来源 ${orphan.sourceKey}`}
                  >
                    <i className={scanBadgeDotClass(presentation.tone)} aria-hidden="true" />
                    <Typography.Text ellipsis style={{ maxWidth: 260 }}>{orphan.sourceKey}</Typography.Text>
                    <Typography.Text type="secondary">{providerTypeLabel(orphan.providerType)}</Typography.Text>
                    <span className="scan-status-badge">{presentation.label}</span>
                    <span style={{ fontVariantNumeric: 'tabular-nums', color: 'var(--qh-primary)' }}>
                      {orphan.activeResources.toLocaleString()} 活跃
                    </span>
                    {orphan.activeResources > 0 ? (
                      <Typography.Text type="secondary" style={{ fontSize: 12 }}>源失联但资源仍活跃</Typography.Text>
                    ) : null}
                    {orphan.lastScanAtEpochMs ? (
                      <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                        最近扫描 {new Date(orphan.lastScanAtEpochMs).toLocaleString()}
                      </Typography.Text>
                    ) : null}
                    {/* 2026-11-21 波10 R187 板块打通·孤儿行→Sources：sourceKey/provider/env
                        此前零出口（失联来源只能看不能管——去 Sources 重新扫描/修 SPI 得自己翻）。
                        buildSourcesUrl 是全站唯一构造器（命令面板 SOURCE 深链同款消费），双轨跳转
                        （postMessage 请门户切 tab + shim navigate 兜底）与面板深链同一形态；
                        sourceKey 64 位 sha256 hex 天然过构造器的形状校验。按钮恒定行尾
                        （marginLeft:auto），不随行内元数据多少漂移。 */}
                    <Button
                      type="link"
                      size="small"
                      style={{ marginLeft: 'auto', padding: 0 }}
                      title={`在接入与规则页打开来源 ${orphan.sourceKey}`}
                      onClick={() => {
                        const url = buildSourcesUrl(orphan.sourceKey);
                        postCrossModuleNavToHost(url);
                        navigateInConsole(url);
                      }}
                    >
                      去来源页
                    </Button>
                  </div>
                );
              })}
            </div>
          ) : (
            <Typography.Text type="secondary">没有孤儿嫌疑——失联来源下没有仍活跃的资源</Typography.Text>
          )}
          {/* truncated 诚实标注：后端截断的载荷不得冒充全量（契约⑧同款纪律）。
              2026-11-22 翻页补缺：新后端带 nextOffset 时升级为「加载更多」（去服务端
              取下一页）；旧后端截断但无 nextOffset 时保留静态「已截断」标注。 */}
          {accumulated.truncatedWithoutPaging ? (
            <Typography.Text type="warning" style={{ fontSize: 12 }}>
              结果已截断：以上仅展示后端载荷上限内的条目，完整清单以来源侧为准
            </Typography.Text>
          ) : null}
          {typeof nextOffset === 'number' ? (
            <div style={{ display: 'flex', flexDirection: 'column', gap: 4 }}>
              <ShowMoreRow
                inline
                style={{ alignSelf: 'flex-start' }}
                busy={loadingMore}
                ariaLabel="加载更多跨源同源组"
                title={`已加载 ${groups.length.toLocaleString()} 组，去服务端取第 ${(nextOffset + 1).toLocaleString()} 组起的下一页`}
                onClick={loadMore}
                label={`加载更多（已加载 ${groups.length.toLocaleString()} 组，去服务端翻页）`}
              />
              {loadMoreError ? (
                <Typography.Text type="danger" style={{ fontSize: 12 }}>
                  加载下一页失败，可重试
                </Typography.Text>
              ) : null}
            </div>
          ) : null}
          {audit.generatedAtEpochMs ? (
            <Typography.Text type="secondary" style={{ fontSize: 12 }}>
              审计生成于 {new Date(audit.generatedAtEpochMs).toLocaleString()}
            </Typography.Text>
          ) : null}
        </div>
      ) : null}
    </Drawer>
  );
}
