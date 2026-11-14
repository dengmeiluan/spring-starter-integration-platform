import { Tooltip } from 'antd';

/**
 * 214 批审计#13b：批量选择分布堆叠条——把「值 N · 值 N」文本 Tag 升级为
 * 相对占比条+图例。维度必须互斥（一连接一环境/一产品）才可堆叠：
 * 产线 156+271>301 的重叠教训只禁「互相重叠的维度」，环境/产品维度合法。
 * 行内只留维度名+总数（不抢批量条宽度），明细图例进 Tooltip（hover+focus）。
 */
export interface DistributionSegment {
  label: string;
  count: number;
}

export default function DistributionBar({
  dimension,
  items,
}: {
  dimension: string;
  items: DistributionSegment[];
}) {
  if (items.length === 0) {
    return null;
  }
  const total = items.reduce((sum, item) => sum + item.count, 0);
  if (total <= 0) {
    return null;
  }
  const tooltip = items
    .map((item) => `${item.label} ${item.count.toLocaleString()}（${Math.round((item.count / total) * 100)}%）`)
    .join(' · ');
  return (
    <span className="infra-distribution-bar" aria-label={`${dimension}分布：${tooltip}`}>
      <span className="infra-distribution-bar-dimension">{dimension}</span>
      <Tooltip title={tooltip} trigger={['hover', 'focus']}>
        <span
          className="infra-distribution-bar-track"
          tabIndex={0}
        >
          {items.map((item, index) => (
            <i
              key={item.label}
              className={`is-seg-${index + 1}`}
              style={{ width: `${(item.count / total) * 100}%` }}
            />
          ))}
        </span>
      </Tooltip>
      <span className="infra-distribution-bar-total">{total.toLocaleString()}</span>
    </span>
  );
}
