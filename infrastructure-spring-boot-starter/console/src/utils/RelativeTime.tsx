import { Tooltip } from 'antd';
import { formatDateTime, formatRelativeTime } from './datetime';

/** 相对时间为主文案、绝对时间进 Tooltip 的列表单元格（两页「最近发现/最近确认」共用）。
 *  213 批审计#5：排障第一问是「多久没见」，绝对时间降级为悬停权威值。 */
export function RelativeTime({ value }: { value: string | null | undefined }) {
  if (!value) {
    return <span>-</span>;
  }
  const absolute = formatDateTime(value);
  if (absolute === '-') {
    return <span>-</span>;
  }
  return (
    <Tooltip title={absolute}>
      <span className="infra-relative-time">{formatRelativeTime(value)}</span>
    </Tooltip>
  );
}
