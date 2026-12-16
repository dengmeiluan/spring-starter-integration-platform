/**
 * 配置检索命中的「定位路径」（2026-11-18）。
 *
 * <h3>为什么需要</h3>
 * 配置抽屉里能搜关键字、能跳第 n/m 处，但**搜到之后没法把它带走**——
 * 用户要回群里/工单里说清楚"改哪个 key"，只能手抄 `命名空间 / 分组 / Data ID / 键` 四段。
 * 这条路径就是那四段的规范写法，交给剪贴板即可。
 *
 * <h3>为什么抽成纯函数</h3>
 * 拼装规则有几种边界（没有键命中、键里带空格、分组含斜杠），用单测钉住比在 UI 上试快得多。
 */
export function configHitPath(input: {
  namespaceId: string;
  group: string;
  dataId: string;
  /** 当前命中所在的键名；无键上下文时传空。 */
  key?: string | null;
}): string {
  const base = `${input.namespaceId}/${input.group}/${input.dataId}`;
  const key = (input.key ?? '').trim();
  if (!key) {
    return base;
  }
  // 键名里的空白压成单空格：粘到聊天/工单里时换行会把路径截断
  return `${base}#${key.replace(/\s+/g, ' ')}`;
}
