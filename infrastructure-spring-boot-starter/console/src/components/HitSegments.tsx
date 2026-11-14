import { splitMark } from '../utils/table-core/splitMark';

/* 二百四十四批（I3 尾巴·es ResultTable 格内 <mark> 切分对位）：结果内查找的
   逐格命中高亮——splitMark 切分段映射 <mark>（样式复用两页共享的
   .infrastructure-table mark 规则），非搜索态原样返回零开销。
   kw 空白/无命中时 splitMark 返回单段原文，渲染退化安全。 */
export function HitSegments({ text, kw, active }: { text: string; kw: string; active: boolean }) {
  if (!active) {
    return <>{text}</>;
  }
  return (
    <>
      {splitMark(text, kw).map((seg, i) => (
        seg.m ? <mark key={i}>{seg.t}</mark> : <span key={i}>{seg.t}</span>
      ))}
    </>
  );
}

export default HitSegments;
