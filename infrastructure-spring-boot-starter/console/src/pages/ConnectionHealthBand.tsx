import { Tooltip } from 'antd';
import { ReloadOutlined } from '@ant-design/icons';
import { useNavigate } from 'react-router';
import SemanticTag from '../components/SemanticTag';
// 2026-11-21 R161 B6 健康态势出线：异常块「同环境资源检索」次级动作，URL 用
// crossModuleNav.buildConnectionToResourceUrl 现成构造器（签名/用法与 ConnectionsPage
// openConnectionInResourceLocator 同款：environments+productTypes → env/product 裸参），
// 跳转走 postMessage 双轨 + shim navigate 兜底（本页文件锁内，ConnectionsPage 主文件
// 本轮不可改——见下方 failedEnvironments 注释）。
import { buildConnectionToResourceUrl, postCrossModuleNavToHost } from './crossModuleNav';

export interface ConnectionHealthBandProps {
  sourceOk: number;
  sourceTotal: number;
  snapshotLabel: string;
  /** 2.0.28：快照新鲜度全文（最近成功刷新/有效期时间戳）——页头瘦身后的单点承载，
   *  悬停快照槽位可见，不再在标题下占一行常驻文字。 */
  snapshotDetail?: string;
  reachableCount: number;
  failedCount: number;
  totalCount: number;
  pendingCount: number;
  /** 当前筛选范围总条数（分页前口径，用于与本页 totalCount 区分展示口径）。 */
  scopeTotalCount?: number;
  /** 当前筛选范围待验证总数（来自服务端 scopeSummary.notVerified，与本页 pendingCount 区分）。 */
  scopePendingCount?: number;
  pendingExpanded: boolean;
  onTogglePending: () => void;
  onRefresh: () => void;
  refreshDisabled: boolean;
  refreshHint: string;
  /** 2.0.51：无 refresh 权限（服务端仅超管授予）时隐藏刷新入口整钮。 */
  refreshHidden?: boolean;
  /** F1: 首次响应到达前为 false——计数位渲染「-」，不渲染绿色 0/0 假象。 */
  loaded: boolean;
  /** F1: 首次加载失败——与 loaded=false 组合时，占位态 Tooltip 改述失败事实而非声称加载进行中。 */
  loadFailed?: boolean;
  /**
   * 2026-11-21 R161 B6：失败连接所在环境的去重集合（「同环境资源检索」的带参面）。
   * 可选 prop——ConnectionsPage 已注入（B3 任务：从失败记录聚合 environments 后
   * 传入点亮动作，2026-11-21 兵蚁 P3-6 注释随迁）。无值/空数组时次级动作不渲染：
   * 「同环境」没有环境上下文就名不副实，宁可不出现也不给一个全量跳转冒充。
   * 值域走连接侧原始值（prd/prod 并存）——buildConnectionToResourceUrl 内的
   * resourceQueryFromConnection 会做 prd→prod 目录值域归一，调用方无需预归一。
   */
  failedEnvironments?: readonly string[] | null;
}

// 首屏状态健康带：把来源可用性、快照标识、验证覆盖与「待验证」入口压缩到一行，
// 替代原 10 格 KPI 按钮区与验证横幅。动作只有「刷新来源」；验证动作 W2 在展开面板回归。
// 2026-11-21 R161 B6：异常失败块新增「同环境资源检索」出线（数据 prop 注入归后续，
// 见 ConnectionHealthBandProps.failedEnvironments 注释）。
export default function ConnectionHealthBand(props: ConnectionHealthBandProps) {
  // B6：自持 navigate（ConnectionTableRegion B5 示范同款）——URL 在本块构造，
  // 不给纯展示组件再开一条回调 prop（调用方主文件本轮锁死，回调没人传就是死接线）。
  const navigate = useNavigate();
  const failedEnvHints = (props.failedEnvironments || []).filter((value) => value && value.trim());
  const searchSameEnvResources = () => {
    const url = buildConnectionToResourceUrl({ environments: [...failedEnvHints] });
    postCrossModuleNavToHost(url);
    navigate(url);
  };
  // 数据驱动：可达/失败都为 0 说明「一条都还没验证」——此时「可达 0/N」会误导成全部失联，
  // 改述「尚未验证」并把解释留给 tooltip，把待验证计数作为主信号。
  // 2026-12-08 口径统一：当总条数大于本页条数时显式标明「本页」与范围口径，避免与顶部全量 KPI 待验证数打架。
  const scopeTotal = props.scopeTotalCount ?? props.totalCount;
  const isPagedScope = props.loaded && scopeTotal > props.totalCount;
  const scopePending = typeof props.scopePendingCount === 'number' ? props.scopePendingCount : null;
  const nothingVerifiedYet = props.loaded && props.reachableCount === 0 && props.failedCount === 0;
  const meterPrefix = isPagedScope ? '本页验证' : '验证';
  const meterLabel = !props.loaded
    ? '-/-'
    : nothingVerifiedYet
      ? `尚未验证 0/${props.totalCount}`
      : `可达 ${props.reachableCount}/${props.totalCount}`;
  const scopeSummaryNote = isPagedScope
    ? `（本页 ${props.totalCount.toLocaleString()} 条 / 当前范围共 ${scopeTotal.toLocaleString()} 条${scopePending !== null ? `，范围待验证 ${scopePending.toLocaleString()} 条` : ''}）`
    : '';
  const meterTooltip = props.loaded
    ? (nothingVerifiedYet
      ? `尚未产生验证结果：执行验证后这里会显示可达/失败统计。${isPagedScope ? '本页' : '当前'}待验证 ${props.pendingCount} 条${scopeSummaryNote}。`
      : `${isPagedScope ? '本页' : ''}可达 ${props.reachableCount} · 失败 ${props.failedCount} · 待验证 ${props.pendingCount}${scopeSummaryNote}`)
    : props.loadFailed ? '加载失败，请使用上方错误提示重新加载' : '正在加载';
  const pendingButtonText = !props.loaded
    ? '- 待验证'
    : isPagedScope
      ? (scopePending !== null && scopePending !== props.pendingCount
        ? `本页 ${props.pendingCount}/${scopePending.toLocaleString()} 待验证`
        : `本页 ${props.pendingCount} 待验证`)
      : `${props.pendingCount} 待验证`;
  const pendingTooltip = props.loaded
    ? (props.pendingExpanded
      ? '点击收起验证面板'
      : isPagedScope
        ? `点击展开验证面板：可「验证当前筛选」或「验证当前页」（本页 ${props.totalCount.toLocaleString()} 条中 ${props.pendingCount} 条待验证 / 当前范围共 ${scopeTotal.toLocaleString()} 条${scopePending !== null ? `，其中 ${scopePending.toLocaleString()} 条待验证` : ''}）`
        : `点击展开验证面板：可「验证当前筛选」或「验证当前页」（当前 ${props.pendingCount} 条待验证）`)
    : '连接列表加载中';
  const failedTooltip = isPagedScope
    ? `本页 ${props.failedCount} 条连接已确认不可达或认证失败（本页 ${props.totalCount.toLocaleString()} 条 / 当前范围共 ${scopeTotal.toLocaleString()} 条），可点击「待验证」展开面板定位`
    : `${props.failedCount} 条连接已确认不可达或认证失败，可点击「待验证」展开面板定位`;
  // 213 批审计#13：单色 percent 条升级三段堆积条（可达=绿/失败=红/待验证=轨道灰）
  // ——三态互斥且和=总数，可堆叠（1601-1604 教训只禁「互相重叠的维度」）；
  // 失败占比一眼可辨，不再只活在 Tooltip 里。未加载/零总数=整条轨道灰。
  const meterTotal = Math.max(props.totalCount, 0);
  const seg = (count: number) => (meterTotal > 0
    ? `${Math.round((count / meterTotal) * 100)}%`
    : '0%');
  const pendingSegWidth = meterTotal > 0
    ? `${100 - Math.round((props.reachableCount / meterTotal) * 100) - Math.round((props.failedCount / meterTotal) * 100)}%`
    : '100%';
  return (
    <div className="infra-connection-health-band">
      <SemanticTag tone={!props.loaded || props.sourceTotal === 0 ? 'neutral' : props.sourceOk === props.sourceTotal ? 'success' : 'warning'}>
        {!props.loaded ? '来源 -/-' : props.sourceTotal === 0 ? '未配置来源' : `来源 ${props.sourceOk}/${props.sourceTotal}`}
      </SemanticTag>
      {/* #9: 快照槽位同受 loaded 门槛——首次响应到达前 snapshotVersion 初值 '' 会被
          snapshotBandLabel 算成「尚未生成快照」的过早断言，与来源/验证计数同族渲染占位。
          2026-09-03 审计#3：计数位补键盘可达（快照详情/验证构成只在 Tooltip 里） */}
      <Tooltip title={props.snapshotDetail} placement="bottom" trigger={['hover', 'focus']}>
        <span className="infra-connection-health-snapshot" tabIndex={0} aria-label={`快照：${props.loaded ? props.snapshotLabel : '加载中'}`}>
          {props.loaded ? props.snapshotLabel : '快照 -'}
        </span>
      </Tooltip>
      <Tooltip title={meterTooltip} placement="bottom" trigger={['hover', 'focus']}>
        <span className="infra-connection-health-meter" tabIndex={0} aria-label={meterTooltip.replace(/\n/g, '，')}>
          {meterPrefix}{' '}
          <span className="infra-health-meter-bar" aria-hidden="true">
            {props.loaded && props.reachableCount > 0 ? (
              <i className="is-reachable" style={{ width: seg(props.reachableCount) }} />
            ) : null}
            {props.loaded && props.failedCount > 0 ? (
              <i className="is-failed" style={{ width: seg(props.failedCount) }} />
            ) : null}
            <i className="is-pending" style={{ width: props.loaded ? pendingSegWidth : '100%' }} />
          </span>
          {' '}{meterLabel}
        </span>
      </Tooltip>
      {props.loaded && props.failedCount > 0 ? (
        <>
          <Tooltip title={failedTooltip} placement="bottom" trigger={['hover', 'focus']}>
            <span className="infra-connection-health-failed" aria-label={`失败 ${props.failedCount}`} tabIndex={0}>
              失败 {props.failedCount}
            </span>
          </Tooltip>
          {/*
            B6 健康态势出线：异常块旁「同环境资源检索」次级动作——失败连接的同环境
            资源（该环境的资源目录面）是排障时的下一个问题，原来要自己去资源中心重筛。
            样式走内联（表内查找条 findBar 同款纪律），形态与右侧「刷新来源」文字钮同族：
            透明底、主色 hover。波15 W-B4：高度对齐 24px 小控件档（min-height +
            inline-flex 居中）——此前 20px 行高与同带另两个原生按钮（约 18px）混档。
          */}
          {failedEnvHints.length ? (
            <button
              type="button"
              className="infra-connection-health-resource-lookup"
              title={`在资源中心按失败连接所在环境（${failedEnvHints.join('、')}）检索资源`}
              onClick={searchSameEnvResources}
              style={{
                border: 'none', background: 'transparent', cursor: 'pointer',
                font: 'inherit', fontSize: 12, padding: '0 6px',
                display: 'inline-flex', alignItems: 'center', minHeight: 24,
                borderRadius: 4, color: 'var(--qh-text-tertiary)', whiteSpace: 'nowrap',
              }}
            >
              同环境资源检索
            </button>
          ) : null}
        </>
      ) : null}
      {/*
        2026-11-19：这个控件看起来像"筛选器"（`100 待验证 ▾`），实际是**验证面板的开关**——
        点开后才出现「验证当前筛选 / 验证当前页」。走查时我自己先按筛选器理解了一次，
        所以补 Tooltip + aria-label 把用途说清，别让人靠试。
      */}
      <Tooltip
        title={pendingTooltip}
        placement="bottom"
        trigger={['hover', 'focus']}
      >
        <button
          type="button"
          className="infra-connection-health-pending"
          aria-expanded={props.pendingExpanded}
          aria-label={props.loaded
            ? `展开验证面板，${pendingButtonText}`
            : '待验证数量加载中'}
          disabled={!props.loaded}
          onClick={props.onTogglePending}
        >
          {pendingButtonText} {props.pendingExpanded ? '▴' : '▾'}
        </button>
      </Tooltip>
      <span style={{ flex: 1 }} />
      {/* 禁用归因恰恰只在 disabled 时需要，而 disabled 按钮不派发鼠标事件、原生 title 不显示——必须 Tooltip+span 包裹才能触达（同上方验证计数位范式）。
          2.0.51：refreshHidden=无 refresh 权限（服务端仅超主授）——入口整钮隐藏，非置灰。
          2.0.53：disabled 时 span 才进 tab 序（connection-quick-action-guard 同款）——
          此前键盘用户 Tab 直接跳过该钮，永远读不到禁用原因。 */}
      {props.refreshHidden ? null : (
        <Tooltip title={props.refreshHint} placement="bottom" trigger={['hover', 'focus']}>
          <span
            className="infra-refresh-guard"
            tabIndex={props.refreshDisabled ? 0 : -1}
            aria-label={props.refreshDisabled ? `刷新来源不可用：${props.refreshHint}` : undefined}
          >
            <button
              type="button"
              className="infra-connection-health-refresh infra-refresh-btn"
              disabled={props.refreshDisabled}
              onClick={props.onRefresh}
            >
              {/* 裸 Unicode ⟳ 的字形基线随字体回退漂移——与另两个刷新入口同用 antd 图标 */}
              <ReloadOutlined /> 刷新来源
            </button>
          </span>
        </Tooltip>
      )}
    </div>
  );
}
