/*
 * 构建信息（2026-11-24）：版本来自 starter pom（vite define 注入），构建时刻同注入。
 * `typeof` 对未注入的标识符是安全的——本地 tsx/vitest 场景回落 'dev'，不会 ReferenceError。
 */
declare const __INFRA_VERSION__: string;
declare const __INFRA_BUILT_AT__: string;

export const CONSOLE_VERSION = typeof __INFRA_VERSION__ === 'string' ? __INFRA_VERSION__ : 'dev';
export const CONSOLE_BUILT_AT = typeof __INFRA_BUILT_AT__ === 'string' ? __INFRA_BUILT_AT__ : '';
/** 左轨只有 208/58px：徽标显示短版本（去掉 .RELEASE），完整形态进 title。 */
export const CONSOLE_VERSION_SHORT = CONSOLE_VERSION.replace(/\.RELEASE$/i, '');
