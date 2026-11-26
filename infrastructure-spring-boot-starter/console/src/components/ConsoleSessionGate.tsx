import { Button, Result } from 'antd';
import { ReloadOutlined } from '@ant-design/icons';

/**
 * 「未建立控制台会话」整页门禁（2026-11-27「同类数据同一组件」）。
 *
 * 此前来源页 / 平台链接页 / MCP 接入页各手写一份**完全相同**的 Result 块
 * （标题、副标题、重新加载按钮逐字一致，只有页面外层 div 不同）。三份并存时
 * 改口径要改三处，漏一处就出现两种文案。
 *
 * 宿主只保留自己的页面外层 div；本组件只负责门禁内容（标题/说明/重新加载）。
 * 说明文案刻意给出「从门户进入」的下一步，而不是只说未登录——无会话的直接打开
 * 是嵌入门户之前的常见路径，要把人送回正确入口。
 */
export function ConsoleSessionGate() {
  return (
    <Result
      status="warning"
      title="未建立控制台会话"
      subTitle="请从门户「基础设施控制台」入口进入；直接打开本页不带会话凭据。"
      extra={<Button icon={<ReloadOutlined />} onClick={() => window.location.reload()}>重新加载</Button>}
    />
  );
}

export default ConsoleSessionGate;
