import type {
  InfrastructurePlatformLinkSavePayload,
  InfrastructurePlatformLinkVO,
} from '../api/infrastructure';

// 平台链接用户可达错误码文案：与后端 InfrastructureCatalogErrorCode 的
// PLATFORM_LINK_* 一一对应；后端新增用户可达码时必须同步本表
// （纪律对齐 connectionCapabilities.ts 的 WS_ACTION_ERROR_TEXTS）。
export const PLATFORM_LINK_ERROR_TEXTS: Record<string, string> = {
  PLATFORM_LINK_NOT_FOUND: '该平台链接不存在或已被删除，请刷新列表',
  PLATFORM_LINK_NO_SECRET: '该条目未登记密码',
  PLATFORM_LINK_SECRET_NOT_CONFIGURED:
    '未配置平台链接加密密钥，请联系管理员在宿主配置 infrastructure.platform-link.secret-key',
  PLATFORM_LINK_INVALID_URL: '链接地址仅支持 http/https，请检查后重试',
  INVALID_REQUEST: '提交内容未通过校验，请检查必填项与长度后重试',
};

// code 来自 ApiError.domainCode，fallback 来自 ApiError.message（后端安全归因文案）。
export function platformLinkErrorText(code: string, fallback?: string): string {
  const raw = (code || '').trim();
  if (raw && Object.prototype.hasOwnProperty.call(PLATFORM_LINK_ERROR_TEXTS, raw)) {
    return PLATFORM_LINK_ERROR_TEXTS[raw];
  }
  if (fallback && /[一-龥]/.test(fallback) && fallback.length <= 60) {
    return fallback;
  }
  // 口径对齐 apiError.ts DOMAIN_CODE_PATTERN（字母开头、总长 2-64），
  // 凡是能穿过 safeDomainCode 的未知域码都能在此归因，不漏到通用兜底。
  if (/^[A-Z][A-Z0-9_]{1,63}$/.test(raw)) {
    return `操作未能完成（未知状态：${raw}）`;
  }
  return '操作未能完成，请检查网络后重试';
}

export interface PlatformLinkGroup {
  group: string;
  items: InfrastructurePlatformLinkVO[];
}

// 后端虽已按 platform_group+sort_no+id 排序输出，前端防御性重排：
// 分组字典序、组内 sortNo 升序、同号按 id 升序（先建先排）。
export function groupPlatformLinks(
  links: InfrastructurePlatformLinkVO[],
): PlatformLinkGroup[] {
  const byGroup = new Map<string, InfrastructurePlatformLinkVO[]>();
  for (const item of links) {
    const key = item.platformGroup || '';
    const bucket = byGroup.get(key);
    if (bucket) {
      bucket.push(item);
    } else {
      byGroup.set(key, [item]);
    }
  }
  return [...byGroup.entries()]
    .sort((a, b) => a[0].localeCompare(b[0]))
    .map(([group, items]) => ({
      group,
      items: [...items].sort((a, b) => (a.sortNo - b.sortNo) || (a.id - b.id)),
    }));
}

export function filterPlatformLinks(
  links: InfrastructurePlatformLinkVO[],
  keyword: string,
): InfrastructurePlatformLinkVO[] {
  const needle = (keyword || '').trim().toLowerCase();
  if (!needle) {
    return links;
  }
  return links.filter((item) => [
    item.platformGroup, item.linkName, item.environment, item.url, item.account,
  ].some((field) => (field || '').toLowerCase().includes(needle)));
}

export type PlatformLinkEnvironmentTone = 'production' | 'test' | 'uat' | 'neutral';

// 生产/测试/预发环境清单：模块级常量，与 connectionsView.ts 的 PRODUCTION_ENVIRONMENTS 同形
const PLATFORM_LINK_PRODUCTION_ENVIRONMENTS = ['prd', 'prod', 'production'];
// uat 独立成档（准生产语义），不与 qa/dev 混用 Tag 色
const PLATFORM_LINK_UAT_ENVIRONMENTS = ['uat'];
const PLATFORM_LINK_TEST_ENVIRONMENTS = ['dev', 'test', 'qa'];

// 生产环境口径对齐 connectionsView.ts 的 PRODUCTION_ENVIRONMENTS
export function platformLinkEnvironmentTone(environment: string): PlatformLinkEnvironmentTone {
  const normalized = (environment || '').trim().toLowerCase();
  if (PLATFORM_LINK_PRODUCTION_ENVIRONMENTS.includes(normalized)) {
    return 'production';
  }
  if (PLATFORM_LINK_UAT_ENVIRONMENTS.includes(normalized)) {
    return 'uat';
  }
  if (PLATFORM_LINK_TEST_ENVIRONMENTS.includes(normalized)) {
    return 'test';
  }
  return 'neutral';
}

const pad2 = (n: number) => String(n).padStart(2, '0');

// 卡片页脚时间戳：当年省年份（MM-DD HH:mm），跨年补全年份；
// null/空白/非法输入一律返回 ''，由调用方决定降级文案（不粉饰成有效时间）。
export function formatPlatformLinkUpdatedAt(
  updatedAt: string | null,
  now: Date = new Date(),
): string {
  if (!updatedAt) {
    return '';
  }
  const time = new Date(updatedAt);
  if (Number.isNaN(time.getTime())) {
    return '';
  }
  const mdHm = `${pad2(time.getMonth() + 1)}-${pad2(time.getDate())} ${pad2(time.getHours())}:${pad2(time.getMinutes())}`;
  return time.getFullYear() === now.getFullYear()
    ? mdHm
    : `${time.getFullYear()}-${mdHm}`;
}

/**
 * R44（2026-11-19，DEEP-COMPARE-50 视觉审计留档项）：相对时间——「3 小时前」
 * 比「11-18 16:58」更适合扫读「这条还新鲜吗」；绝对时间完整值保留在
 * 悬停 title（调用方拼）。跨年/超 30 天回退绝对格式（相对语失去锚点）。
 */
export function relativePlatformLinkUpdatedAt(
  updatedAt: string | null,
  now: Date = new Date(),
): string {
  if (!updatedAt) {
    return '';
  }
  const time = new Date(updatedAt);
  if (Number.isNaN(time.getTime())) {
    return '';
  }
  const diffMs = now.getTime() - time.getTime();
  if (diffMs < 0 || diffMs > 30 * 24 * 3600 * 1000) {
    return formatPlatformLinkUpdatedAt(updatedAt, now);
  }
  const minutes = Math.floor(diffMs / 60000);
  if (minutes < 1) return '刚刚';
  if (minutes < 60) return `${minutes} 分钟前`;
  const hours = Math.floor(minutes / 60);
  if (hours < 24) return `${hours} 小时前`;
  return `${Math.floor(hours / 24)} 天前`;
}

export interface PlatformLinkFormValues {
  platformGroup: string;
  linkName: string;
  environment?: string;
  url: string;
  account?: string;
  password?: string;
  clearSecret?: boolean;
  remark?: string;
  sortNo?: number;
}

function blankToNull(value: string | undefined): string | null {
  const trimmed = (value || '').trim();
  return trimmed === '' ? null : trimmed;
}

// 密码三态（与后端 SaveRequest 语义一一对应）：
// clearSecret=true → ''（清除）；留空 → null（create=不设凭据 / edit=不改动）；
// 非空 → 原样透传（密码允许含空格，trim 只用于判空）。
export function buildPlatformLinkSavePayload(
  values: PlatformLinkFormValues,
): InfrastructurePlatformLinkSavePayload {
  const rawPassword = values.password ?? '';
  return {
    platformGroup: values.platformGroup.trim(),
    linkName: values.linkName.trim(),
    environment: (values.environment ?? '').trim(),
    url: values.url.trim(),
    account: blankToNull(values.account),
    remark: blankToNull(values.remark),
    sortNo: values.sortNo ?? 0,
    password: values.clearSecret ? '' : (rawPassword.trim() === '' ? null : rawPassword),
  };
}
