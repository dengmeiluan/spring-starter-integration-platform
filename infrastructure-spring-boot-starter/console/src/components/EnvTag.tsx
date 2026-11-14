import { Tag } from 'antd';
import { connectionEnvironmentLabel, isProductionEnvironment } from '../features/connections/connectionCapabilities';

/**
 * 环境徽标唯一口径（2026-09-09 第 213 批体验审计 #2）：
 * 此前「生产」在连接行=琥珀、资源抽屉=红、资源表=无色，同一概念三套语义，
 * 颜色无法建立条件反射。统一后：环境身份测试环境=中性、生产=琥珀（「注意」语义）；
 * 红只留给 error 红线（禁止写入/连接异常），不再作身份色。
 *
 * <h3>2026-11-14 v3：从 antd 预设色名改为自研语义类（对比度修正）</h3>
 * 旧实现 `<Tag color={production ? 'warning' : 'processing'}>` 走 antd 调色板。
 * **量化审计实测它是不达标的**：antd 的 `processing` 蓝底配其自动调浅的文字，
 * 在真实渲染下对比度只有 **2.67:1**——WCAG AA 对小字（<18.66px）要求 4.5:1。
 * 这是全站 170 处不达标的一大来源，而且是**真缺陷**（不是审美偏好）：
 * 低视力用户读不清「QA / 生产」这两个最关键的判断依据。
 *
 * 换成自研 `--qh-*` 不透明淡底 + 深一档文字后达标：
 *   生产 `#8a5a00` on `#fdf4e3` = 5.43:1
 *   测试 `#4d5a5a` on `#fbfcfc` = 7.18:1
 *
 * **不要给它加回 `color` 属性**：一旦传了，antd 会用它的调色板覆盖背景与文字，
 * 对比度立刻掉回不达标。
 */
export default function EnvTag({ environment }: { environment: string | null | undefined }) {
  const production = isProductionEnvironment(environment ?? undefined);
  return (
    <Tag
      bordered={false}
      className={`infra-env-tag ${production ? 'infra-env-tag--production' : 'infra-env-tag--test'}`}
    >
      {connectionEnvironmentLabel(environment)}
    </Tag>
  );
}
