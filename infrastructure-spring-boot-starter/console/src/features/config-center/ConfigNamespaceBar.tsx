import { isProductionEnvironment } from '../connections/connectionCapabilities';
import type { ConfigNamespace } from '../../api/configCenter';

interface ConfigNamespaceBarProps {
  namespaces: ConfigNamespace[];
  counts: Readonly<Record<string, number>>;
  loading: boolean;
  crossNamespaceMode: boolean;
  activeNamespaceId: string | null;
  onSwitch: (namespaceId: string) => void;
  onToggleCrossNamespace: () => void;
  status: string | null;
}

/** 命名空间导航及跨命名空间入口，共用页面注入的导航回调。 */
export default function ConfigNamespaceBar({
  namespaces,
  counts,
  loading,
  crossNamespaceMode,
  activeNamespaceId,
  onSwitch,
  onToggleCrossNamespace,
  status,
}: ConfigNamespaceBarProps) {
  return (
    <div className="config-center-ns-bar">
      <div className="config-center-ns-tabs" role="tablist" aria-label="按命名空间切换">
        {loading ? (
          <span className="config-center-ns-status">正在加载命名空间…</span>
        ) : (
          namespaces.map((namespace) => {
            const known = namespace.configCount >= 0 ? namespace.configCount : counts[namespace.namespaceId];
            const displayName = namespace.namespaceName || namespace.namespaceId;
            const environment = namespace.environment || '';
            const active = !crossNamespaceMode && namespace.namespaceId === activeNamespaceId;
            return (
              <button
                key={namespace.namespaceId}
                type="button"
                role="tab"
                aria-selected={active}
                className={`config-center-ns-tab${active ? ' is-active' : ''}${isProductionEnvironment(namespace.environment) ? ' is-prod' : ''}`}
                title={`${displayName}${environment ? `（${environment}）` : ''} · ${known === undefined ? '条数统计中' : `${known} 条配置`}`}
                onClick={() => onSwitch(namespace.namespaceId)}
              >
                <span className="config-center-ns-tab-name">{displayName}</span>
                {environment && environment !== displayName ? (
                  <span className="config-center-ns-tab-env">{environment}</span>
                ) : null}
                <span className="config-center-ns-tab-count">{known === undefined ? '(…)' : `(${known})`}</span>
              </button>
            );
          })
        )}
        {namespaces.length > 0 ? (
          <>
            <span className="config-center-ns-divider" aria-hidden="true" />
            <button
              type="button"
              role="tab"
              aria-selected={crossNamespaceMode}
              className={`config-center-ns-tab${crossNamespaceMode ? ' is-active' : ''}`}
              onClick={onToggleCrossNamespace}
              title="跨全部命名空间按 group / dataId 检索（首次开启会汇总各命名空间配置）"
            >
              <span className="config-center-ns-tab-name">全命名空间</span>
            </button>
          </>
        ) : null}
      </div>
      {status ? <span className="config-center-ns-status" title={status}>{status}</span> : null}
    </div>
  );
}
