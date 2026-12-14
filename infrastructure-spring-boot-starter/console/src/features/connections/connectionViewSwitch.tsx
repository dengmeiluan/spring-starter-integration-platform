import { useCallback, useState } from 'react';
import { Segmented, Tooltip } from 'antd';
import { consolePrefsStorage } from '../../store/consolePrefs.ts';

/**
 * 连接中心的两种浏览粒度（2026-11-25）。
 *
 * <p>「连接条目」=来源里的一个配置；「实例聚合」=按 (productType, instanceId) 去重后的
 * 物理实例。偏好持久化在 `infra.connections.viewMode.v1`；切换到实例视图会清空批量
 * 选择（两个视图的「选中」语义不同，带着选择切视图会让人以为选择还生效）。</p>
 */
export type ConnectionViewMode = 'list' | 'instances';

const STORAGE_KEY = 'infra.connections.viewMode.v1';
const VIEW_SWITCH_HINT = '实例视图按「产品 + 实例」去重；同实例下的配置条目在行内展开';

export function useConnectionViewSwitch(): [ConnectionViewMode, (mode: ConnectionViewMode) => void] {
  const [view, setView] = useState<ConnectionViewMode>(() => {
    try {
      return consolePrefsStorage.getItem(STORAGE_KEY) === 'instances' ? 'instances' : 'list';
    } catch {
      return 'list';
    }
  });
  const change = useCallback((mode: ConnectionViewMode) => {
    setView(mode);
    try {
      consolePrefsStorage.setItem(STORAGE_KEY, mode);
    } catch {
      /* 无痕模式可能抛错：视图仍可切，只是不记忆 */
    }
  }, []);
  return [view, change];
}

export function ConnectionViewSwitch({
  value,
  onChange,
}: {
  value: ConnectionViewMode;
  onChange: (mode: ConnectionViewMode) => void;
}) {
  return (
    <Tooltip trigger={['hover', 'focus']} title={VIEW_SWITCH_HINT}>
      <div className="connection-view-switch" role="group" aria-label={`连接视图切换：${VIEW_SWITCH_HINT}`}>
        <Segmented
          size="small"
          value={value}
          onChange={(next) => onChange(next as ConnectionViewMode)}
          options={[
            { label: '连接条目', value: 'list' },
            { label: '实例聚合', value: 'instances' },
          ]}
        />
      </div>
    </Tooltip>
  );
}
