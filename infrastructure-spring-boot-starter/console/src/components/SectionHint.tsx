/*
 * 抽屉/面板「分节口径句」单源（2026-12-02 收敛）。
 *
 * 此前 6 处（历史/监听者/引用资源/发布审计/连接详情的同源资源与同源配置）
 * 逐字重复 `<Typography.Text type="secondary" style={{ display:'block',
 * padding:'4px 8px', fontSize:12 }}>`，另有一处属性顺序变体——口径句的
 * 排印（次级灰、行内 8px 左缘、12px 字阶）应只有一处定义。
 * 需要附加样式时用 style 覆盖（不再整段复制）。
 */
import type { CSSProperties, ReactNode } from 'react';
import { Typography } from 'antd';

export function SectionHint({ children, style }: { children: ReactNode; style?: CSSProperties }) {
  return (
    <Typography.Text type="secondary" style={{ display: 'block', padding: '4px 8px', fontSize: 12, ...style }}>
      {children}
    </Typography.Text>
  );
}
