import React from 'react';
import { Tooltip } from 'antd';
import { QuestionCircleOutlined } from '@ant-design/icons';

/**
 * 2.0.30 列头字段含义（用户早期诉求"可视化信息以及相关字段含义"）：
 * 表格列名对首次使用者是黑话——「解析」「凭据」「结构漂移」不看说明完全无从理解。
 * 列头带 ? 图标 + Tooltip 全文，悬停即得定义；无 hint 的列保持纯文本零噪音。
 * 2.0.53：图标位可聚焦 + focus 触发 + aria-label——黑话定义不再只属于鼠标。
 */
const ColumnTitle: React.FC<{ title: string; hint?: string }> = ({ title, hint }) => {
  if (!hint) {
    return <>{title}</>;
  }
  return (
    <Tooltip title={hint} trigger={['hover', 'focus']}>
      <span role="img" className="infra-column-title" tabIndex={0} aria-label={`${title}：${hint}`}>
        {title}
        <QuestionCircleOutlined className="infra-column-title-icon" />
      </span>
    </Tooltip>
  );
};

export default ColumnTitle;
