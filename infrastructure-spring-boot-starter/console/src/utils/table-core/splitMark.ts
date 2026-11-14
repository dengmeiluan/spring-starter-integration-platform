/* 二百三十七批 I1：自 es console（useGridSearch 229 批）平移的命中文本切分纯函数。
   大小写不敏感、命中文本保留原大小写、多处全切、kw 纯空白返回单段原文。
   渲染端按段映射 <mark>（高亮），不开 dangerouslySetInnerHTML 注入面。 */

export interface MarkSegment { t: string; m: boolean }

export function splitMark(text: string, kw: string): MarkSegment[] {
  const k = kw.trim();
  if (!k) return [{ t: text, m: false }];
  const lower = text.toLowerCase(), lk = k.toLowerCase();
  const out: MarkSegment[] = [];
  let i = 0;
  while (i < text.length) {
    const at = lower.indexOf(lk, i);
    if (at < 0) { out.push({ t: text.slice(i), m: false }); break; }
    if (at > i) out.push({ t: text.slice(i, at), m: false });
    out.push({ t: text.slice(at, at + k.length), m: true });
    i = at + k.length;
  }
  return out;
}
