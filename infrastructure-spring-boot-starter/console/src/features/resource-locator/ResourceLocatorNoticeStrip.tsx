import { DatabaseOutlined,ReloadOutlined } from '@ant-design/icons';
import { Alert,Button,Space,Tooltip } from 'antd';
import SessionExpiredNotice from '../../components/SessionExpiredNotice';
import { PRODUCTION_OBSERVE_NOTICE,productionNoticeVisible } from './resourceLocatorView';
import { CONNECTION_CENTER_PATH } from './resourcePageModel';
import { alertType } from './resourcePagePresentation';
import type { ResourceLocatorPageModel } from './useResourceLocatorPage';

export function ResourceLocatorNoticeStrip({ model }: { model: ResourceLocatorPageModel }) {
  const { exactFallbackKeyword, setExactFallbackKeyword, listErrorBanner, dismissBanner, sessionExpired, loadResources, query, navigate, loading, records, optionsLoadFailed, dismissedBanners, optionsErrorPresentation, loadOptions, selectedEnvironments } = model;
  return (
<div className="infra-notice-strip">
      {/* 2.0.21：分片表并入合并组后单表名精确必落空——自动回退包含匹配的显式提示，
          避免"静默换了语义"和"搜不到表"两种困惑 */}
      {exactFallbackKeyword ? (
        <Alert
          className="infra-resource-alert infra-slim-alert"
          showIcon
          type="info"
          closable
          title={`精确匹配「${exactFallbackKeyword}」无命中，已按包含匹配展示（分片表已并入合并组）`}
          onClose={() => setExactFallbackKeyword(undefined)}
        />
      ) : null}

      <SessionExpiredNotice />
      {/* 2.0.25：会话过期是根因时抑制衍生错误（列表/选项失败都是它的症状）；
          2.0.51：刷新任务在途时抑制 not-ready 闪现——目录重转期间的瞬时缺口
          是刷新自身的副作用，任务完成后自然恢复，不必惊动用户。 */}
      {listErrorBanner ? (
        <Alert
          className="infra-resource-alert infra-slim-alert"
          showIcon
          closable
          onClose={() => dismissBanner('list-error')}
          type={alertType(listErrorBanner.kind)}
          title={(
            <Tooltip title={listErrorBanner.description || listErrorBanner.message}>
              <span>{listErrorBanner.message}</span>
            </Tooltip>
          )}
          action={(
            <Space size={4}>
              {listErrorBanner.kind !== 'forbidden' ? (
                <Button
                  type="link"
                  size="small"
                  icon={<ReloadOutlined />}
                  disabled={sessionExpired}
                  onClick={() => void loadResources(query)}
                >
                  重试
                </Button>
              ) : null}
              {listErrorBanner.kind === 'not-ready' ? (
                <Button
                  type="link"
                  size="small"
                  icon={<DatabaseOutlined />}
                  onClick={() => navigate(CONNECTION_CENTER_PATH)}
                >
                  前往连接中心
                </Button>
              ) : null}
            </Space>
          )}
        />
      ) : null}

      {/* 目录本身失败时不再顶「选项失败但目录不受影响」——两句话互相打脸，且同一次故障
          已经由上面那条错误条代表。选项独立失败（目录正常）时才出现。
          首载在途也不出现：选项先失败、列表后落定的那段窗口里，「目录不受影响」还没被证实，
          先说等于误导（实测失败态截图先弹出这句、1 秒后又被错条顶掉）。 */}
      {!listErrorBanner && !(loading && !records.length) && !sessionExpired && optionsLoadFailed && !dismissedBanners.has('options-error') ? (
        <Alert
          className="infra-resource-alert infra-slim-alert"
          showIcon
          closable
          onClose={() => dismissBanner('options-error')}
          type="warning"
          title={(
            <Tooltip title={optionsErrorPresentation.kind === 'forbidden'
              ? '当前账号无筛选选项加载权限，请联系管理员授权；目录查询不受影响。'
              : '目录查询不受影响；恢复选项后可继续使用环境、产品等筛选。'}
            >
              <span>筛选选项加载失败——目录查询不受影响（悬停看详情）</span>
            </Tooltip>
          )}
          action={optionsErrorPresentation.kind === 'forbidden' ? undefined : (
            <Button size="small" disabled={sessionExpired} onClick={() => void loadOptions()}>
              重试
            </Button>
          )}
        />
      ) : null}

      {productionNoticeVisible(selectedEnvironments) && !dismissedBanners.has('production-notice') ? (
        <Alert
          className="infra-resource-alert infra-slim-alert"
          showIcon
          closable
          onClose={() => dismissBanner('production-notice')}
          type="info"
          title={(
            <Tooltip title={PRODUCTION_OBSERVE_NOTICE}>
              <span>生产只读观测：可检索、筛选并查看结构，不提供刷新与写入（悬停看全文）</span>
            </Tooltip>
          )}
        />
      ) : null}
      </div>
  );
}
