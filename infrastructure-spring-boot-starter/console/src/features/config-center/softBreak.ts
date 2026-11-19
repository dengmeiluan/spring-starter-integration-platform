/*
 * 长标识软断行（2026-11-19，对标 ES 控制台 DotKey #12）。
 *
 * 为什么存在：Data ID 这类多段点划线标识（onshore-bond-quote-parse-service-refresh.properties）
 * 在窄列里靠 overflow-wrap:anywhere 断行时会被**词中撕裂**（onsho/re-user）——用户实报、
 * 斥候对标 ES 的结论是：断点只应落在自然分隔符 [. _ -] 之后，标识的「词」保持完整。
 *
 * 实现：零宽断言后瞻切段，分隔符留在前段尾部（断行时 '-'/'.' 停在行尾，读感自然）；
 * 渲染侧对每段后插 <wbr> 把「在哪断」交还给标识结构。纯字符串函数、不依赖 React，
 * McpAccessPage 等后续消费方自行拼节点。
 */
export function softBreakPoints(text: string): string[] {
  // 空串返回 ['']、无分隔符原样单元素——join('') 恒等于原串，<wbr> 不吞字符（复制/检索仍走原始串）
  return text.split(/(?<=[._-])/);
}
