import {Tooltip} from 'antd';
import { isProductionEnvironment } from './connectionCapabilities';
import { useAuthStore } from '../../store/auth';
import { kpiSharePct } from './connectionsView.ts';
import SemanticTag from '../../components/SemanticTag';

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
  return (
        <div className="connection-kpi-row" aria-label={scopeSummary ? '筛选范围连接概览' : '本页连接概览'}>
          {kpiCards.map((card) => (
            <Tooltip key={card.key} title={card.tooltip} trigger={['hover', 'focus']} placement="bottom">
              {/* 2026-11-15 无障碍语义修正：这五张卡是**读数**，不是按钮。
                  tabIndex={0} 是为了让键盘用户能 focus 到卡片触发 Tooltip（否则
                  「一排裸数字」对键盘/读屏用户不可达）——这是对的，保留。
                  但 aria-label 原来只说「可直接复用 9」，读屏用户会按「可聚焦 +
                  有名字」推断成按钮，从而尝试激活它。实测点击无反应（cursor 也是
                  default，鼠标用户不会误试，但读屏用户没有 cursor 线索）。
                  补一句角色说明：明确告诉读屏「这是读数」。
                  ⚠ 不要改成 role="button" 或加 onClick——五张卡里只有 pending/meta/prod
                  三张能映射到后端筛选维度，usable 是复合条件（解析成功 + 权限证明 +
                  可复制/可揭示）无法单一化，prod 是白名单外的一切无法用一个值表达。
                  只让 2–3 张可点、其余不可点，比全都不可点更让人困惑。 */}
              <div
                className={`connection-kpi-card ${card.className ?? ''}`.trim()}
                tabIndex={0}
                aria-label={`${card.label}：${card.value}（读数，不可点击；可聚焦查看说明）`}
              >
                <span className="connection-kpi-value">{card.value}</span>
                <span className="connection-kpi-label">{card.label}</span>
                {/* 第四十五轮：卡内迷你占比条——⚠ 状态计数维度相互重叠（产线
                    156+271>301 实锤），堆叠条会视觉撒谎；各卡独立编码占总量比。
                    production 是环境维度非状态维度，不编码。
                    坐标台（2026-11-13）：0% 不再渲染——一条空轨道在读数带里
                    只是一道彩色短划线，读者会把它当成数据。 */}
                {card.sharePct != null && card.sharePct > 0 ? (
                  <span
                    className={`connection-kpi-share is-${card.key}`}
                    aria-label={`占总量 ${card.sharePct}%`}
                    title={`占总量 ${card.sharePct}%`}
                  >
                    <span className="connection-kpi-share-fill" style={{ width: `${card.sharePct}%` }} />
                  </span>
                ) : null}
              </div>
            </Tooltip>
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
