/**
 * 接入治理页族页内页签（2026-11-27）：来源与规则 / 平台链接 / 链路监控 三张页共用同款
 * Segmented 交互与定位文案；路由保持不变（#/sources、#/platform-links、#/pipeline），
 * 跨页导航沿用控制台的 pushState+hashchange 约定，不整页 reload。
 */
import React from 'react';
import { Segmented } from 'antd';

export type IngestionFamilyTab = 'sources' | 'platform-links' | 'pipeline';

const OPTIONS: { value: IngestionFamilyTab; label: string }[] = [
  { value: 'sources', label: '接入与规则' },
  { value: 'platform-links', label: '平台链接' },
  { value: 'pipeline', label: '接入链路' },
];

export const PageFamilyTabs: React.FC<{ active: IngestionFamilyTab }> = ({ active }) => {
  const go = (value: IngestionFamilyTab) => {
    const target = `#/${value === 'sources' ? 'sources' : value}`;
    if (target === window.location.hash) return;
    window.history.pushState(null, '', `${window.location.pathname}${target}`);
    window.dispatchEvent(new HashChangeEvent('hashchange'));
  };
  return (
    <div className="infra-family-tabs" role="navigation" aria-label="接入治理">
      <Segmented
        size="small"
        value={active}
        onChange={(v) => go(v as IngestionFamilyTab)}
        options={OPTIONS}
      />
    </div>
  );
};

export default PageFamilyTabs;
