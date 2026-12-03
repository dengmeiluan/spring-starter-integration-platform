import { Button, Result } from 'antd';
import { ReloadOutlined } from '@ant-design/icons';

/**
 * 「会话或权限状态不可用」整页结果（2026-12-03 收编）。
 *
 * 此前来源页 / 平台链接页 / MCP 接入页各手写一份**逐字相同**的 Result 块：
 * 标题、两条副标题（会话过期 / 权限集加载失败）、两枚按钮与说明 tooltip 完全一致
 * （三份切片 sha 相同）。改口径要改三处，漏一处就出现两种文案。
 *
 * 分支纪律（§11「不给出无法兑现的承诺」）：
 * - 会话过期时重载不会把过期会话变回来——按钮只承诺「重新检测一次」，
 *   tooltip 说明真正恢复路径（回门户重新登录）。
 * - 网络/服务异常时重载是真办法，按钮叫「重新加载」。
 *
 * 宿主只保留自己的页面外层 div 与 `permissionsFailed || sessionExpired` 条件；
 * 403（明确无权限）不归本组件——那一支不能给重试按钮。
 */
export function PermissionStateResult({ sessionExpired }: { sessionExpired: boolean }) {
  return (
    <Result
      status="warning"
      title="会话或权限状态不可用"
      subTitle={sessionExpired
        ? '门户会话已失效，请回到门户重新进入本控制台'
        : '权限集未成功加载（网络或服务异常）。这不代表缺少授权——刷新重试即可。'}
      extra={sessionExpired ? (
        <Button
          icon={<ReloadOutlined />}
          onClick={() => window.location.reload()}
          title="重新检测不会恢复过期会话；若仍不可用，请回门户重新登录后再进入本控制台"
        >
          重新检测
        </Button>
      ) : (
        <Button icon={<ReloadOutlined />} onClick={() => window.location.reload()}>
          重新加载
        </Button>
      )}
    />
  );
}

export default PermissionStateResult;
