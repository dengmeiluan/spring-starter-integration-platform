import React from 'react';

/**
 * 2.0.31 实时交互：内容区顶部细进度条（后台在途指示）。
 * 首载有骨架屏，此后搜索/筛选/翻页/WS 推送触发的后台刷新此前完全无感——
 * 数据"原地静默换新"没有回应感。此条以 2px 滑动光条表达"正在更新"，
 * 不遮挡任何内容（GitHub/Linear 同款范式），离开随数据到达消失。
 */
const LoadingTopline: React.FC<{ active: boolean }> = ({ active }) => (
  // 常驻 DOM（active 只切可见性）：role="status" 的 live region 必须先于内容变化
  // 存在才能被读屏可靠播报，插拔式 region 在 NVDA/JAWS 上经常静默
  <div
    className="infra-load-topline"
    role="status"
    aria-label="正在更新数据"
    style={{ display: active ? undefined : 'none' }}
  />
);

export default LoadingTopline;
