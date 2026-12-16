/*
 * 长标识软断行渲染（单一实现，2026-12-01 收敛）。
 *
 * softBreakPoints 只给切段规则；把「每段后插 <wbr>」的渲染节点拼装也收在这里，
 * 否则每个宿主各写一遍 .map(...<wbr />)（曾 2 处组件定义 + 5 处 inline 克隆）。
 * 断点只落在 [._-] 分隔符后，词中不撕裂；复制/检索仍走原始串（wbr 不吞字符）。
 */
import React from 'react';
import { softBreakPoints } from './softBreak';

/** 与页面同一软断行语言：按 [._-] 分段插 <wbr>（词中不撕裂）。 */
export function SoftBreakText({ text }: { text: string }) {
  return (
    <>
      {softBreakPoints(text).map((part, partIndex) => (
        <React.Fragment key={`${part}-${partIndex}`}>{part}<wbr /></React.Fragment>
      ))}
    </>
  );
}
