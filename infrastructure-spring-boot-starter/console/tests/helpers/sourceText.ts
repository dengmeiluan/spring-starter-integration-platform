/**
 * 源码断言的**去注释**工具。
 *
 * <p>为什么需要它：守卫是「读源码文本做断言」的，而本仓的注释文化是
 * 「把为什么推翻旧做法写清楚」。于是同一段文字会同时出现在两处——
 * 代码里（该出现）与解释它的注释里（不该算数）。2026-11-18 两天内踩了三次：
 *
 * <ol>
 *   <li>「密钥卡片不再是 role=button」——注释里就写着 role="button"，负向断言判违规；</li>
 *   <li>「片段必须比配置路径更靠前」——注释里写着「配置路径」，顺序断言把注释当代码；</li>
 *   <li>「P3 补齐后可见」——注释里写着「原来的 P3 补齐后可见是过期承诺」，同样被判违规。</li>
 * </ol>
 *
 * <p>反过来也一样危险：`assert.match(page, /某个中文/)` 如果只被注释满足，
 * 就是**假绿**——代码里根本没有那段逻辑。
 *
 * <p>所以：**任何对源码文本的断言，都先过这个函数**。
 */

/**
 * 去掉注释，保留代码行结构（行号不变，便于失败信息定位）。
 *
 * <p>处理四类：整行 `//`、`{/* ... *\/}`（JSX，可跨行）、`/* ... *\/`（可跨行）、`*` 续行。
 * <p>**不**处理行尾的 `//`：`//` 可能属于字符串里的 URL（`http://…`），
 * 用正则粗暴切会把生产代码切坏——宁可漏掉行尾注释，也不制造假绿。
 */
export function stripComments(source: string): string {
  const out: string[] = [];
  let inBlock = false;

  for (const raw of source.split('\n')) {
    if (inBlock) {
      if (raw.includes('*/')) {
        inBlock = false;
      }
      out.push('');
      continue;
    }

    const trimmed = raw.trimStart();

    // 整行注释：直接丢
    if (trimmed.startsWith('//') || trimmed.startsWith('*')) {
      out.push('');
      continue;
    }

    // 块注释开始：跨行则进入块模式，单行则整行丢
    if (trimmed.startsWith('{/*') || trimmed.startsWith('/*')) {
      if (!raw.includes('*/')) {
        inBlock = true;
      }
      out.push('');
      continue;
    }

    // 行内的单行块注释：只摘掉注释片段，保留同行代码
    // （例如 <span>{/* 说明 */}文本</span> 不能整行丢掉，否则把代码也丢了）
    const withoutInlineBlocks = raw.replace(/\/\*[\s\S]*?\*\//g, '');
    out.push(withoutInlineBlocks);
  }

  return out.join('\n');
}
