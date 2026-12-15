import { InfoCircleOutlined,ReloadOutlined } from '@ant-design/icons';
import { Alert,Button,Tooltip,Typography } from 'antd';
import { searchInfrastructureResources } from '../api/infrastructure';
import { CommandPalette } from '../components/CommandPalette';
import ConsoleSessionGate from '../components/ConsoleSessionGate';
import { LiveTelemetryPill } from '../components/LiveTelemetryPill';
import { PageMasthead } from '../components/PageMasthead';
import { PRODUCTION_OBSERVE_NOTICE,catalogOriginLabel,scopeLabel } from '../features/resource-locator/resourceLocatorView';
import { resourcePaletteGroups } from '../features/resource-locator/resourcePaletteView';
import { labelOfFrom } from './crossModuleNav';
import { INFRA_TERMS } from './infraTerms';

import { ResourceLocatorActiveFilters } from '../features/resource-locator/ResourceLocatorActiveFilters';
import { ResourceLocatorDrawerHost } from '../features/resource-locator/ResourceLocatorDrawerHost';
import { ResourceLocatorNoticeStrip } from '../features/resource-locator/ResourceLocatorNoticeStrip';
import { ResourceLocatorReadout } from '../features/resource-locator/ResourceLocatorReadout';
import { ResourceLocatorResults } from '../features/resource-locator/ResourceLocatorResults';
import { ResourceLocatorToolbar } from '../features/resource-locator/ResourceLocatorToolbar';
import { useResourceLocatorPage } from '../features/resource-locator/useResourceLocatorPage';

export default function ResourceLocatorPage({ active = true }: { active?: boolean } = {}) {
  const model = useResourceLocatorPage(active);
  const { pageRef, sessionToken, navFrom, fromBannerDismissed, setFromBannerDismissed, navigate, freshnessText, optionsLoaded, options, sseStream, toggleReadout, readoutCollapsed, catalogStatsFailed, listError, catalogStatsErrorDetail, statsRetryAttemptedRef, loadCatalogStats, coverageBadge, paletteOpen, setPaletteOpen, applyKeyword, resetFilters, exportTable, setAutoRefreshSec, startResourceRefresh, openDetail, autoRefreshSec, hasRefreshPermission } = model;
  if (!sessionToken) {
    return (
      <div ref={pageRef} className="page-panel infrastructure-resource-locator">
        <ConsoleSessionGate />
      </div>
    );
  }
  return (
<div ref={pageRef} className="page-panel infrastructure-resource-locator">
      {/* ══ 波8 B3（任务10 from 消费端，A3 移交）：跨模块跳入的来源条 ══
          仅当 URL from 参数存在时渲染（parseResourceLocatorFrom 挂载读一次）；
          标题走 labelOfFrom 单源映射（「来自接入与规则」等已注册标题，未注册
          path 回「来自${label}」拼装），label 作次级上下文。样式参考连接页来源条
          形态（Alert + infra-slim-alert 共享微条类）但用 resource-locator.css 自有
          类 infra-resource-from-banner（不碰 connections.css）；可关闭（仅组件态，
          与连接页 fromBannerDismissed 同款纪律）。 */}
      {navFrom && !fromBannerDismissed ? (
        <Alert
          className="infra-resource-from-banner infra-slim-alert"
          type="info"
          showIcon
          closable
          onClose={() => setFromBannerDismissed(true)}
          title={`${labelOfFrom(navFrom)}${navFrom.label && navFrom.label !== labelOfFrom(navFrom).replace('来自', '') ? ` · ${navFrom.label}` : ''}`}
          action={(
            <Button size="small" onClick={() => navigate(navFrom.path)}>
              返回来源页
            </Button>
          )}
        />
      ) : null}
      {/* 2.0.28：标题行只留标题+一个信息图标——三个长期静态政策 tag（目录来源/测试环境
          口径/生产只读）与目录更新时间全部收进 Tooltip；数据出处（更新时间）同时并入
          摘要行前缀，数据与出处同行呈现。 */}
      <PageMasthead
        className="infra-page-heading"
        title="资源中心"
        subtitle="跨来源检索库表与索引，查看实时元信息"
        titleExtras={(
          <>
            <Tooltip
              trigger={['hover', 'focus']}
              title={(
                <div className="infra-policy-tooltip">
                  <div>{freshnessText}</div>
                  <div>{optionsLoaded ? catalogOriginLabel(options.catalogOrigin) : '目录'}</div>
                  <div>{scopeLabel('uat')}</div>
                  {options.productionAvailable ? <div>{PRODUCTION_OBSERVE_NOTICE}</div> : null}
                </div>
              )}
            >
              {/* tabIndex：键盘 Tab 聚焦即出 tooltip——纯 hover 信息点不许键盘不可达 */}
              <Typography.Text type="secondary" className="infra-heading-info" tabIndex={0}>
                <InfoCircleOutlined /> 目录口径
              </Typography.Text>
            </Tooltip>
            <LiveTelemetryPill stream={sseStream} />
            {/* 2026-11-23 密度收口：概览开合从独占 30px 的一行收进身份条。
                概览是页面的次级信息，控制它的开关不该比读数本身更占高度。 */}
            <Button
              type="text"
              size="small"
              className="infra-chrome-toggle"
              onClick={toggleReadout}
              aria-expanded={!readoutCollapsed}
              title={readoutCollapsed ? '展开概览（目录读数带）' : '收起概览，给表格让出高度'}
            >
              {readoutCollapsed ? '展开概览' : '收起概览'}
            </Button>
          </>
        )}
        underSubtitle={catalogStatsFailed && !listError ? (
          <Tooltip
            trigger={['hover', 'focus']}
            title={catalogStatsErrorDetail ? `目录统计暂不可用：${catalogStatsErrorDetail}` : '目录统计暂不可用，点击重试'}
          >
            <Button
              size="small"
              type="text"
              icon={<ReloadOutlined />}
              onClick={() => {
                statsRetryAttemptedRef.current = false;
                loadCatalogStats();
              }}
            >
              统计暂不可用 · 重试
            </Button>
          </Tooltip>
        ) : null}
        aside={coverageBadge ? (
          /* 坐标台（2026-11-13）：统计搬进读数带（.infra-readout-band），masthead 只留
             目录覆盖度微条——「大号数字」全页只有一处，页头不再和它抢量级。
             215 批（#13d）：覆盖度微条——「已扫 X/Y」进度条+五档明细 Tooltip。
             VO→视图形态适配同 emptyCatalogGuidance；不可考/零来源时函数返回
             null 整条不渲染（T8/T9：不编造进度）。键盘 Tab 可达出明细。 */
          <Tooltip
            trigger={['hover', 'focus']}
            title={(
              <div className="infra-policy-tooltip">
                {coverageBadge.summary.map((row) => (
                  <div key={row.label}>{row.label}：{row.value}</div>
                ))}
              </div>
            )}
          >
            <span
              className={`infra-heading-coverage is-${coverageBadge.tone}`}
              tabIndex={0}
              role="img"
              aria-label={`目录覆盖度 ${coverageBadge.label}，${coverageBadge.summary.map((r) => `${r.label} ${r.value}`).join('，')}`}
            >
              <i className="infra-heading-coverage-track">
                <i className="infra-heading-coverage-fill" style={{ width: `${coverageBadge.fillPct}%` }} />
              </i>
              <span className="infra-heading-coverage-label">{coverageBadge.label}</span>
            </span>
          </Tooltip>
        ) : null}
      />

      {/* 坐标台（2026-11-13）：读数带——与连接中心同一条横向带、同一套量级。
          左 = 四格读数（逻辑资源 / 物理成员 / 来源 / 结构漂移），右 = 目录更新时间。
          失败/未就绪时读数是「—」不是 0：0 是一个结论（这里没有资源），「—」才是实情
          （没拿到/还没扫）。假零比空白更危险——它看起来像数据。 */}
      {/* 2026-11-19：断网实测（刷新时请求失败）此页**没有任何提示**——顶部继续显示上一次的
          统计与列表，用户点了「刷新」看不出发生了什么。出口是下方插槽里那条 kind-aware
          错误条（原因 + 重试/前往连接中心）；此处不再叠第二条同义横幅。 */}
      <ResourceLocatorReadout model={model} />

      <ResourceLocatorToolbar model={model} />

      <ResourceLocatorActiveFilters model={model} />

      {/* 2.0.51 预留横幅插槽：常驻 min-height，横幅出现/消失不再推动下方内容
          （刷新点击后 not-ready/error 横幅闪现造成两次全页 reflow 的终修）。 */}
      <ResourceLocatorNoticeStrip model={model} />


      <ResourceLocatorResults model={model} />

      <ResourceLocatorDrawerHost model={model} />

      <CommandPalette
        open={paletteOpen}
        onClose={() => setPaletteOpen(false)}
        onOpen={() => setPaletteOpen(true)}
        active={active}
        searchFn={async (keyword) => {
          // 授权硬约束：资源结果只能来自带 infra:resource-locator:view 的 resource-locator
          // 端点，绝不下推统一搜索（那边刻意不含 RESOURCE，放行等于开授权后门）
          const page = await searchInfrastructureResources({ keyword, pageNum: 1, pageSize: 8 });
          return resourcePaletteGroups(page.records);
        }}
        // 刻意不传 suggestFn：资源建议只有 keyword 维，而筛选流经 suggestMenuItems
        // 按 SUGGEST_DIMENSION_TO_FIELD 查 field，查不到即整条丢弃；keyword 不在该表
        // 里是 Task 3 定的约束（tests/resourcePaletteView.test.ts 有断言钉住）。
        // 传了等于每次输入空跑一次 /suggest 再把结果全扔掉，故整个不传。
        onToggleFilter={(field, value) => {
          setPaletteOpen(false);
          // 资源建议只产 keyword 维（资源域没有连接 URL 那些 facet），
          // 其余字段宁可不动也不错筛——落到别的维度只会筛出与用户意图无关的结果
          if (field === 'keyword') {
            applyKeyword(value);
          }
        }}
        onRunCommand={(command) => {
          setPaletteOpen(false);
          // 审计#1：EMPTY_STATE_COMMANDS 是连接域命令——资源页原样渲染就是两个
          // 点了只关面板的死按钮。只注入本域真实现的命令
          if (command.kind === 'clear-filters') {
            resetFilters();
            return;
          }
          // 二百四十四批（质感 #2）：表格域命令——导出族/只看命中行/自动刷新
          if (command.kind.startsWith('rl-export-')) {
            exportTable(command.kind.slice('rl-export-'.length) as 'csv' | 'json' | 'md' | 'xlsx');
            return;
          }
          if (command.kind === 'rl-auto-refresh-30') {
            setAutoRefreshSec((v) => (v === 30 ? 0 : 30));
            return;
          }
          if (command.kind === 'rl-auto-refresh-off') {
            setAutoRefreshSec(0);
            return;
          }
          // 波14 任务9：刷新来源（服务级重动作）进空态命令面——无目录可搜时最该给
          // 的下一步就是「把目录建起来」。与工具栏同一道 REFRESH_PERMISSION 闸
          // （hasRefreshPermission，注入侧门控）+ 同一 startResourceRefresh 入口。
          if (command.kind === 'rl-refresh-sources') {
            void startResourceRefresh();
          }
        }}
        onOpenItem={(item) => {
          setPaletteOpen(false);
          // 不在此记最近使用：面板内每条通往 onOpenItem 的路径都已记过
          // （空态最近项/二级动作出口），宿主再记就是同一次打开发两次请求。
          // 连接页 openPaletteItem 同样只做导航，不记埋点。
          // 审计#2：listRecentObjects 返回全域——连接/平台链接项拿 resourceKey
          // 请求资源详情必然落错误 Alert，按类型收窄到 RESOURCE
          if (item.objectType === 'RESOURCE') {
            openDetail({ resourceKey: item.objectKey });
          }
        }}
        // 审计#6：取数只走 resource 端点，连接域占位与 ~/* 操作符提示是撒谎
        placeholder="搜索资源名称 / 数据库 / 表 / 实例…"
        syntaxHints={['输入即搜', '空格 分隔多个词']}
        recentObjectTypes={['RESOURCE']}
        emptyCommands={[
          { key: 'clear-filters', label: '清空全部筛选', kind: 'clear-filters' },
          // 二百四十四批（质感 #2）：表格域命令（空态命令面=主发现位）
          { key: 'rl-export-csv', label: '导出表数据 CSV（所见即所导）', kind: 'rl-export-csv' },
          { key: 'rl-export-xlsx', label: '导出表数据 XLSX', kind: 'rl-export-xlsx' },
          { key: 'rl-export-json', label: '导出表数据 JSON', kind: 'rl-export-json' },
          { key: 'rl-export-md', label: '导出表数据 Markdown', kind: 'rl-export-md' },
          { key: 'rl-auto-refresh-30', label: autoRefreshSec === 30 ? '关闭自动刷新（当前每 30 秒）' : '自动刷新：每 30 秒', kind: 'rl-auto-refresh-30' },
          // 波14 任务9：REFRESH_PERMISSION 门控同款（无权限的账号不注入——面板里
          // 出一个点了没反应的死命令比没有更糟；PaletteCommand 是纯数据无 permission 位）
          ...(hasRefreshPermission
            ? [{ key: 'rl-refresh-sources', label: `${INFRA_TERMS.refreshSources}（全量重扫，服务级动作）`, kind: 'rl-refresh-sources' }]
            : []),
        ]}
      />
    </div>
  );
}
