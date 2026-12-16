import { Alert, Tooltip } from 'antd';
import { WarningFilled } from '@ant-design/icons';
import React, { useState } from 'react';
import { useAuthStore } from '../store/auth';
import { resolveLoginUrl } from '../utils/hostLogin.ts';

/**
 * D1：门户会话失效位（两页共用）。
 * 2.0.25：单行细条——失效是高频稳态（工作时段超 2h 必现），97px 大横幅
 * 会与衍生错误叠成错误墙吞掉工作区；衍生错误（列表/选项加载失败）由
 * 页面在 sessionExpired 时抑制，根因唯一则横幅唯一。
 * 2026-09-04 用户硬约束「不允许弹横幅无法关闭」：补 closable——关闭后原位
 * 降为可重开小徽标（阻断根因的可发现性保住：悬停看全文、点击展开横幅）。
 * 无 token（匿名直达）与「曾有会话但已失效」分文案——对从未登录的人说
 * "会话已失效"是错误归因。
 */
const SESSION_EXPIRED_TEXT = '门户会话已失效，数据接口与实时通道已暂停——请回门户重新进入';

const SessionExpiredNotice: React.FC = () => {
  const sessionExpired = useAuthStore((state) => state.sessionExpired);
  const token = useAuthStore((state) => state.token);
  const [dismissed, setDismissed] = useState(false);
  if (!sessionExpired) {
    return null;
  }
  const text = token ? SESSION_EXPIRED_TEXT : '尚未登录：请先从门户进入基础设施控制台';
  if (dismissed) {
    return (
      <Tooltip title={`${text}（点击重新展开）`} trigger={['hover', 'focus']}>
        <button
          type="button"
          className="infra-session-expired-chip"
          aria-label={`会话已失效提示（已收起，点击重新展开）：${text}`}
          onClick={() => setDismissed(false)}
        >
          <WarningFilled /> 会话已失效
        </button>
      </Tooltip>
    );
  }
  // 2026-12-03：自动跳转被防抖/宿主识别拦住时的手动入口——不允许「只报错、无出路」。
  const loginUrl = typeof window === 'undefined' ? null : resolveLoginUrl(window.location.href);
  return (
    <Alert
      className="infra-session-expired-notice infra-slim-alert"
      type="error"
      showIcon
      closable
      onClose={() => setDismissed(true)}
      // SR 用户必须收到这一状态突变（antd 6 Alert 不自动产生 alert 语义）
      role="alert"
      title={text}
      action={loginUrl ? (
        <a href={loginUrl} target="_top" rel="noreferrer">去登录</a>
      ) : undefined}
    />
  );
};

export default SessionExpiredNotice;
