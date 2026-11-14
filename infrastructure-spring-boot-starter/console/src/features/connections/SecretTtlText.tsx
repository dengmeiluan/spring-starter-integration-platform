import { useEffect, useState } from 'react';
import { Button, Typography } from 'antd';
import { isSecretExpired, remainingSeconds } from '../../pages/secretVisibility.ts';

export interface SecretTtlTextProps {
  expiresAt: string;
  /** 到期自动隐藏：由组件在 tick 里回调（此前页面级 1Hz tick 为这一行文案
   *  每秒全量 reconcile 整页含千行表——时钟下沉到唯一消费点）。 */
  onHide: () => void;
}

/** 临时明文的剩余秒数行：自持 1s 时钟，只重渲染本行。 */
export function SecretTtlText({ expiresAt, onHide }: SecretTtlTextProps) {
  const [now, setNow] = useState(() => Date.now());
  useEffect(() => {
    const tick = () => {
      const current = Date.now();
      setNow(current);
      if (isSecretExpired(expiresAt, current)) {
        onHide();
      }
    };
    tick();
    const timer = window.setInterval(tick, 1000);
    return () => window.clearInterval(timer);
  }, [expiresAt, onHide]);
  return (
    <Typography.Text type="secondary" className="infrastructure-secret-ttl">
      {Math.max(0, remainingSeconds(expiresAt, now))} 秒后自动隐藏 ·{' '}
      <Button type="link" size="small" onClick={onHide}>立即隐藏</Button>
    </Typography.Text>
  );
}

export default SecretTtlText;
