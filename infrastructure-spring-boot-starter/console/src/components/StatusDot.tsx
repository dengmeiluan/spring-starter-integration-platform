/*
 * 状态点（色标冗余）：点只配色、语义靠相邻文字/title（a11y 判例，2026-11-19 R65）。
 * 渲染统一走这里——类名拼装在 infraDot.ts（单源），宿主不再各写 <i className=…>。
 */
import { infraDotClass } from './infraDot';

export function StatusDot({ tone, spacing = true }: { tone?: string | null; spacing?: boolean }) {
  return <i className={`${infraDotClass(tone)}${spacing ? '' : ' is-tight'}`} aria-hidden="true" />;
}
