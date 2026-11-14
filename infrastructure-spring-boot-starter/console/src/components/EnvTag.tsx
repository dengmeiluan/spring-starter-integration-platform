import { Tag } from 'antd';
import { connectionEnvironmentLabel, isProductionEnvironment } from '../features/connections/connectionCapabilities';

/**
 * 环境徽标唯一口径（2026-09-09 第 213 批体验审计 #2）：
 * 此前「生产」在连接行=琥珀、资源抽屉=红、资源表=无色，同一概念三套语义，
 * 颜色无法建立条件反射。统一后：环境身份测试环境=蓝（processing）、生产=琥珀
 * （warning「注意」语义）；红只留给 error 红线（禁止写入/连接异常），不再作身份色。
 */
export default function EnvTag({ environment }: { environment: string | null | undefined }) {
  const production = isProductionEnvironment(environment ?? undefined);
  return (
    <Tag color={production ? 'warning' : 'processing'}>
      {connectionEnvironmentLabel(environment)}
    </Tag>
  );
}
