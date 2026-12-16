import {
ReloadOutlined,
SafetyCertificateOutlined
} from '@ant-design/icons';
import {
Button
} from 'antd';
import React from 'react';
import { CopyButton } from '../../components/CopyButton';
import { EmptyState } from '../../components/EmptyState';
import { ReadoutBand } from '../../components/ReadoutBand';
import SemanticTag from '../../components/SemanticTag';
import { SplitterHandle } from '../../components/SplitterHandle';
import { TrendBarChart } from '../../components/charts/TrendBarChart';
import { McpKeyForm } from './McpKeyForm';
import { McpKeyInspector } from './McpKeyInspector';
import { McpKeyLedger } from './McpKeyLedger';
import type { McpWorkbenchModel } from './useMcpWorkbench';
export function McpKeysWorkbench({ model }: { model: McpWorkbenchModel }) {
  const { overview, overviewCollapsed, kpi, nearLimitOnly, setNearLimitOnly, caller, toggleOverview, loadKeys, loadCalls, selectedKeyId, canIssue, formOpen, setFormOpen, openIssueForm, filteredKeys, keys, usageTotal, usageSeries, usageTrendLoading, loadUsageTrend, keysLoading, keysFailed, inspectorWidth, INSPECTOR_MIN_WIDTH, INSPECTOR_MAX_WIDTH, startInspectorResize, setInspectorWidth, INSPECTOR_DEFAULT_WIDTH, onInspectorHandleKeyDown } = model;
  const firstRun = !keysLoading && !keysFailed && keys.length === 0;
  const keyForm = <McpKeyForm model={model} />;
  const ledger = <McpKeyLedger model={model} />;
  const inspector = <McpKeyInspector model={model} />;
  const renderKeys = () => (
    <div className="mcp-stage-body">
      {/* 能力矩阵：把「你为什么看不到某个按钮」变成可读事实。
          权限不足时按钮只是消失，用户只会以为「我没有权限」——根因可能是宿主库里
          根本没有那一行权限点（2026-11-18 一位超管就因此找不到「签发密钥」）。 */}
      {overview?.permissionMatrix?.length ? (
        <section className="mcp-card" aria-label="能力与权限">
          <div className="mcp-card-head">
            <span className="mcp-card-title">能力与权限</span>
            <span className="mcp-card-note">
              {overview.permissionMatrix.filter((row) => row.granted).length}/{overview.permissionMatrix.length} 已授
            </span>
          </div>
          <div className="mcp-perm-grid">
            {overview.permissionMatrix.map((row) => (
              <div className={`mcp-perm${row.granted ? ' is-granted' : ''}`} key={row.key}>
                <span className="mcp-perm-label">{row.label}</span>
                <code className="mcp-perm-code" title={row.permission}>{row.permission}</code>
                <CopyButton
                  size="small"
                  value={row.permission}
                  label={`复制权限串 ${row.permission}`}
                  subject="权限串"
                />
                <SemanticTag tone={row.granted ? 'success' : 'neutral'}>
                  {row.granted ? '已授' : '未授'}
                </SemanticTag>
              </div>
            ))}
          </div>
          {overview.permissionMatrix.some((row) => !row.granted) ? (
            <p className="mcp-note mcp-note-tight">
              未授的能力按钮不显示。授权在宿主的角色模型里做（本仓口径：权限串进角色）；
              若宿主权限表里根本没有这一行，怎么授都不会生效——先把权限点建出来。
            </p>
          ) : null}
        </section>
      ) : null}
      {firstRun ? null : (
        <>
          <ReadoutBand
            ariaLabel="密钥台账读数"
            items={overviewCollapsed ? undefined : [
              { key: 'total', value: kpi.total, label: '密钥总数' },
              { key: 'active', value: kpi.active, label: '启用' },
              { key: 'today', value: kpi.today, label: '今日请求' },
              { key: 'month', value: kpi.month, label: '本月请求' },
              {
                key: 'nearLimit',
                value: kpi.nearLimit,
                label: '即将耗尽',
                tone: kpi.nearLimit > 0 ? 'warn' : 'default',
                tooltip: `已用 ≥80% 日配额或月配额的 key 数量——点击${nearLimitOnly ? '取消' : ''}只看这几把`,
                onClick: kpi.nearLimit > 0 ? () => setNearLimitOnly((current) => !current) : undefined,
                pressed: nearLimitOnly,
              },
            ]}
            scope={(
              <div className="mcp-actions-row">
                <span className="mcp-muted">
                  当前身份 {caller?.username ?? '—'} · {caller?.role ?? '—'}
                  {caller?.canManageAll ? '（可见全部）' : '（仅本人）'}
                </span>
                <Button size="small" onClick={toggleOverview} aria-expanded={!overviewCollapsed}>
                  {overviewCollapsed ? '展开读数 ›' : '收起读数 ‹'}
                </Button>
                <Button size="small" icon={<ReloadOutlined />} onClick={() => { void loadKeys(); void loadCalls(selectedKeyId ?? undefined); }}>刷新</Button>
                {canIssue ? (
                  formOpen
                    ? <Button size="small" onClick={() => setFormOpen(false)}>收起表单</Button>
                    : <Button size="small" type="primary" icon={<SafetyCertificateOutlined />} onClick={openIssueForm}>签发密钥</Button>
                ) : null}
              </div>
            )}
          />

          {overviewCollapsed ? null : (
            <section className="mcp-usage" aria-label="近 7 天用量">
              <div className="mcp-card-head">
                <span className="mcp-card-title">近 7 天用量</span>
                <span className="mcp-card-note">
                  {usageTotal > 0 ? `合计 ${usageTotal} 次 · UTC 日 · 当前筛选 ${filteredKeys.length} 把 key` : '暂无留档'}
                </span>
                <Button size="small" type="text" loading={usageTrendLoading} onClick={() => void loadUsageTrend(selectedKeyId)}>
                  刷新趋势
                </Button>
              </div>
              {usageTotal > 0 ? (
                <TrendBarChart
                  data={usageSeries.map((item) => ({ date: item.day, success: item.count }))}
                  ariaLabel="近 7 天调用趋势"
                  height={216}
                />
              ) : (
                <EmptyState compact description="暂无留档" hint="没有任何 key 在这 7 天里被调用过（或 P2 的日账单还没落库）。这里不画空柱——空柱会被读成「有 7 天数据且都是 0」。" />
              )}
            </section>
          )}
        </>
      )}
      {keyForm}

      {/* 筛选播报放在卡片**外面**：`.mcp-card` 是 `flex + gap:10px` 的列容器，
          把 .mcp-sr-only 当子元素塞进去实测会多吃一个 gap（1440×606 下正好多 10px，
          页面级滚动守卫直接红）。和 05 一样挂在 stage body 更稳。 */}
      <span className="mcp-sr-only" aria-live="polite" aria-atomic="true">
        {`密钥台账：筛选后 ${filteredKeys.length} 把，共 ${keys.length} 把`}
      </span>

      {/*
        2026-11-19 刀1：检查器宽度经 CSS 变量下发（--mcp-inspector-w），纪律同页面顶部的
        --mcp-rail-cols 注释：不能直接内联 gridTemplateColumns——内联声明会压过 ≤1024
        媒体查询的单列降级，窄档会被拖出的宽度顶爆；变量只提供取值，降级照常覆盖声明。
      */}
      <div
        className="mcp-split mcp-split-ledger"
        style={{ '--mcp-inspector-w': `${inspectorWidth}px` } as React.CSSProperties}
      >
        {ledger}
        {/*
          拖宽手柄：台账/检查器之间的 grid 独立一列（6px，见 .mcp-split-ledger 模板中间列），
          不是检查器内 absolute——sticky/滚动语境会裁掉越界子元素。role=separator +
          双击复位 320px，键盘路径见 onInspectorHandleKeyDown，全套与 rail 手柄同语言。
        */}
                <SplitterHandle
          className="mcp-inspector-handle"
          label="拖拽调整检查器宽度，双击恢复默认"
          title="拖拽调整宽度；双击恢复 320px"
          value={inspectorWidth}
          min={INSPECTOR_MIN_WIDTH}
          max={INSPECTOR_MAX_WIDTH}
          onMouseDown={startInspectorResize}
          onDoubleClick={() => setInspectorWidth(INSPECTOR_DEFAULT_WIDTH)}
          onKeyDown={onInspectorHandleKeyDown}
        />
        {inspector}
      </div>
    </div>
  );
  return renderKeys();
}
