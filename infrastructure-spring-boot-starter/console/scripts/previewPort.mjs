// 预览站端口的唯一来源（2026-12-02）。
//
// <h3>为什么要单源</h3> 此前 14 个门禁脚本各自抄一遍默认端口（8898 / 8899 / 8892 /
// 19021 / 8877 / 8871），互相还对不上：同一条命令换个脚本就打到了别的端口。更糟的是
// 缺探活的那几个（probe-interactions）连不上也照样 exit 0——门禁全绿但根本没测。
// 所以端口从这里取、探活也从这里做，探不到一律 exit 1，绝不静默跳过。
//
// <h3>兼容</h3> 旧脚本与文档里用的是 FLAT_PREVIEW_PORT，保留为回退名，只在**这一处**
// 读，别处不许再出现端口字面量（tests/previewPortSingleton.test.ts 钉住）。

/* 默认值与 npm run preview / README 的历史值一致（8899）；此前脚本各抄 8898，与服务器本体对不上。 */
export const DEFAULT_PREVIEW_PORT = 8899;

/**
 * 预览站端口：PREVIEW_PORT > FLAT_PREVIEW_PORT > 默认。非法值直接判死。
 *
 * <p>`fallback` 只给「门禁自起 flat-preview」那族用：它们各自监听一个独占端口
 * （8896 / 8874 / 8875 / 8887 / 8885 / 8897 / 8876 / 8889），不能都并到共享预览端口——
 * 那样会和用户已开的预览撞车，也会互相撞车。**被统一的是解析规则**（环境变量优先级 + 非法值判死），
 * 那套规则 2026-12-02 之前在这 8 个脚本里各抄了一份，写成 `Number(process.env.PREVIEW_PORT || 自各的默认)`。
 */
export function previewPort(fallback = DEFAULT_PREVIEW_PORT) {
  const raw = process.env.PREVIEW_PORT ?? process.env.FLAT_PREVIEW_PORT;
  const port = Number(raw ?? fallback);
  if (!Number.isInteger(port) || port <= 0 || port > 65535) {
    console.error(`  ✗ PREVIEW_PORT 不是合法端口：${String(raw)}`);
    process.exit(2);
  }
  return port;
}

/**
 * 预览站**源**地址（只到端口，不带 `/index.html`）。
 *
 * 两个函数必须并存而不是用一个拼出来：门禁群里住着两族用法——
 * 「直接开某条 hash 路由」的用 `previewBase()`（含 index.html），
 * 「拼 base + hash」或「探活根路径」的用 `previewOrigin()`。
 * 早先各脚本自己写 `http://127.0.0.1:8899` 时两种形态混用，
 * 统一时必须按原语义分流，否则替换会静默改变行为。
 */
export function previewOrigin(port = previewPort()) {
  return `http://127.0.0.1:${port}`;
}

/** 预览站首页地址（端口可选传入，默认取 previewPort()）。 */
export function previewBase(port = previewPort()) {
  return `${previewOrigin(port)}/index.html`;
}

/**
 * 探活：探不到就 exit 1。
 *
 * 这条硬断言是本次真正要修的东西——不是变量名。历史上键盘/尺寸门禁把端口写错后
 * 页面根本没打开，结果却因为「没找到目标 = 0 个缺陷」而算通过。
 */
export async function assertPreviewUp(base = previewBase(), label = '预览站') {
  let reason = '';
  try {
    const res = await fetch(base, { signal: AbortSignal.timeout(5000) });
    if (res.ok) return base;
    reason = `HTTP ${res.status}`;
  } catch (error) {
    reason = error?.message ?? String(error);
  }
  console.error(`  ✗ ${label}未启动（${base}）：${reason}`);
  console.error('    先 npm run build && npm run preview，或用 PREVIEW_PORT 指到已起的站。');
  process.exit(1);
}
