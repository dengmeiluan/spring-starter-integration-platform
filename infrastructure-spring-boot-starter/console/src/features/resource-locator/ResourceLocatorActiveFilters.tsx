import { Space,Typography } from 'antd';
import SemanticTag from '../../components/SemanticTag';
import { ResetFiltersButton } from '../../components/console/ResetFiltersButton';
import type { ResourceLocatorPageModel } from './useResourceLocatorPage';

export function ResourceLocatorActiveFilters({ model }: { model: ResourceLocatorPageModel }) {
  const { activeChips, records, total, resetFilters } = model;
  return (
activeChips.length ? (
        <div className="infra-resource-active-filters" aria-label="当前筛选条件">
          {/* R25（2026-11-19，ES 法则 24 筛选回声）：条件数 + shown/total 计数——
              筛掉九成数据时读者必须一眼知道"看到的是子集还是全部" */}
          <Typography.Text type="secondary">
            当前筛选 · {activeChips.length} 项 · {records.length}/{total} 行
          </Typography.Text>
          <Space size={[4, 4]} wrap>
            {activeChips.map((chip) => (
              <SemanticTag tone="neutral" key={`${chip.group}:${chip.value}`} title={`${chip.group}：${chip.value}`}>{chip.group}：{chip.value}</SemanticTag>
            ))}
          </Space>
          {/* 全站同一动作同一词（清除全部筛选）——此前「清除/重置筛选/清除全部筛选」三套文案，
              用户无法确认"清除"是否连关键词一起清（实际都清） */}
          <ResetFiltersButton variant="quiet" onClick={resetFilters} />
        </div>
      ) : null
  );
}
