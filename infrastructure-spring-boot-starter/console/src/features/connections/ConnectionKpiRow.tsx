import {Tooltip} from 'antd';
import { isProductionEnvironment } from './connectionCapabilities';
import { useAuthStore } from '../../store/auth';
import { kpiSharePct } from './connectionsView.ts';
import SemanticTag from '../../components/SemanticTag';
import { ReadoutCell } from '../../components/ReadoutCell';

/**
 * Plan2-E1 壳瘦身：KPI 卡片行（2.0.22 引入、2.0.28 口径如实化、2.0.38 瘦身），
 * 自 ConnectionsPage 拆出的自包含区块。概览结论句为总量卡 tooltip，scope tag 同行右置。
 * 2.0.53：会话失效时渲染「—」而非 0——接口暂停后拿不到数据，0 是假数据；
 * 「—」与失效细条一起诚实表达「暂停」。
 */
export interface ConnectionKpiRowProps {
  overviewConclusion: string | null;
  overviewScope: any;
  records: any[];
  scopeSummary: any;
  workbenchSummary: any;
  total: number;
  /** F1 同款门槛：首响到达前为 false——五卡渲染「—」，不渲染 0 假数据。 */
  loaded?: boolean;
}

export function ConnectionKpiRow(props: ConnectionKpiRowProps) {
  const {
    overviewConclusion,
    overviewScope,
    records,
    scopeSummary,
    workbenchSummary,
    total,
    loaded = true,
  } = props;
  const paused = useAuthStore((state) => state.sessionExpired);
  const pausedValue = '—';
  const live = paused || !loaded;
  const liveValue = (value: number) => (live ? pausedValue : value.toLocaleString());
  // 第四十五轮：状态卡迷你占比条（相对同源总量）——paused/未加载不编码（卡为「—」）
  const summary = scopeSummary ?? workbenchSummary;
  const share = (value: number) => (live ? null : kpiSharePct(value, summary.total));
  // 2026-09-03 审计#3：标签 hover 化后语义只剩 Tooltip——键盘/读屏用户面对一排裸数字。
  // 五卡补 tabIndex + focus 触发 + aria-label（health-band refresh-guard 同款范式）
  const kpiCards: Array<{ key: string; label: string; className?: string; value: string; tooltip: string; sharePct?: number | null }> = [
    {
      key: 'total', label: scopeSummary ? '当前范围连接' : '本页连接', className: 'is-total',
      value: liveValue(summary.total),
      tooltip: scopeSummary
        ? [overviewScope.hint, '统计口径：当前筛选范围（分页前）', '本页连接'].filter(Boolean).join('\n')
        : [overviewConclusion, total > records.length
          ? `本页展示 ${records.length.toLocaleString()} 条，筛选范围共 ${total.toLocaleString()} 条`
          : overviewScope.hint, '本页连接'].filter(Boolean).join('\n'),
    },
    {
      key: 'usable', label: '可直接复用', className: 'is-success',
      value: liveValue(summary.directlyUsable),
      sharePct: share(summary.directlyUsable),
      tooltip: '可直接复用',
    },
    {
      key: 'pending', label: '待验证', className: 'is-warning',
      value: liveValue(summary.notVerified),
      sharePct: share(summary.notVerified),
      tooltip: '待验证',
    },
    {
      key: 'meta', label: '仅元数据',
      value: liveValue(summary.metadataOnly),
      sharePct: share(summary.metadataOnly),
      tooltip: '仅元数据',
    },
    {
      key: 'prod', label: '生产连接', className: 'is-prod',
      // 与其余四卡同源：scopeSummary 优先（筛选范围、分页前口径）——此前此卡
      // 恒用本页 records（分页后 100 条），同一行两套口径互相打架
      value: liveValue(scopeSummary ? scopeSummary.production : records.filter((record) => isProductionEnvironment(record.environment)).length),
      tooltip: '生产连接',
    },
  ];
  /*
   * 为什么这一排读数**不加 onClick**（2026-12-02 收编到 ReadoutCell 时保留）：
   * 五卡里 usable 是复合条件（解析成功 + 权限证明 + 可复制/可揭示），prod 是白名单外
   * 的一切——两者都无法单一化成后端筛选维度，无法映射。只让 2–3 张卡可点、其余不可点，
   * 比全都不可点更让人困惑（真能下推的另两处——MCP 的「即将耗尽」——走 ReadoutCell 的
   * onClick/pressed，说明原语本身支持可点，这里是不用）。
   */
  return (
        <div className="connection-kpi-row" aria-label={scopeSummary ? '筛选范围连接概览' : '本页连接概览'}>
          {kpiCards.map((card) => (
            /* 2026-12-02 收编：卡片主体走 components/ReadoutCell（与配置/MCP 同一原语）。
               此前这五张卡的 value/label/占比条/无障碍名在本文件手拼，另两页各有一份，
               三者字号已漂移。外壳（行布局/scope 标签）仍属本页信息架构，保留。 */
            <ReadoutCell
              key={card.key}
              value={card.value}
              label={card.label}
              tooltip={card.tooltip}
              sharePct={card.sharePct}
              className={`connection-kpi-card ${card.className ?? ''}`.trim()}
            />
          ))}
          <div className="connection-kpi-scope">
            <Tooltip title={overviewScope.hint} placement="bottom">
              <SemanticTag
                className={`connection-overview-scope${overviewScope.scoped ? ' is-scoped' : ''}`}
                tone={overviewScope.scoped ? 'info' : 'neutral'}
                title={overviewScope.hint}
              >
                {overviewScope.label}
              </SemanticTag>
            </Tooltip>
          </div>
        </div>
  );
}
