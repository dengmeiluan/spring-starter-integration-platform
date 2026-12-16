import React from 'react';

export interface LocatorHeroProps {
  /** W3 接入 catalog-stats 后传入；W1 传 null 显示静态文案 */
  stats: { logicalCount: number; physicalCount: number } | null;
  typeCounts: Array<{ resourceType: string; label: string; count: number | null }>;
  onTypeBrowse: (resourceType: string) => void;
}

const LocatorHero: React.FC<LocatorHeroProps> = ({ stats, typeCounts, onTypeBrowse }) => (
  <div className="infra-locator-hero">
    <h2 className="infra-locator-hero-title">
      {stats
        ? `搜索 ${stats.logicalCount.toLocaleString()} 个逻辑资源 · ${stats.physicalCount.toLocaleString()} 个物理成员`
        : '搜索全部逻辑资源与物理成员'}
    </h2>
    <p className="infra-locator-hero-subtitle">
      表 / Topic / 消费组 / 索引 / 集合 — 支持包含、精确、前缀三种匹配，输入即搜
    </p>
    <div className="infra-locator-hero-types">
      <span className="infra-locator-hero-label">按类型浏览：</span>
      {typeCounts.map((t) => (
        <button
          key={t.resourceType}
          type="button"
          className="infra-locator-hero-chip"
          onClick={() => onTypeBrowse(t.resourceType)}
        >
          {/* R186 扁平高亮：计数是数值读法——tabular-nums + secondary 降权
              （infra-source-filter-count 同判例，样式住 polish.css）。 */}
          {t.label}{t.count === null ? '' : <>{' '}<span className="infra-locator-hero-count">{t.count.toLocaleString()}</span></>}
        </button>
      ))}
    </div>
  </div>
);

export default LocatorHero;
