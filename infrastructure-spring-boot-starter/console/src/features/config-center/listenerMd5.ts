import type { ConfigListener } from '../../api/configCenter';

/*
 * 监听者 md5 比对纯函数（2026-11-21 W-F1）。
 *
 * <h3>为什么独立成 .ts 文件</h3>
 * 仓内纯函数惯例（history.ts / contentExport.ts 同款）：行为逻辑独立文件，
 * node:test 可直接 import 直测（.tsx 里的 JSX 在 node:test 无转译环境不可加载，
 * 「比对纯函数测试不含 DOM」就无从谈起）。
 *
 * <h3>诚实降级纪律（任务钉的口径）</h3>
 * serverMd5 拿不到（null/undefined/空白串——旧网关无 ETag 头、etag 拉取失败）
 * → 返回**空集**：面板维持「人眼比对」现状，绝不造对比。实例 md5 未回填
 * （null/空白）不计入不一致——「没回填」≠「未生效」，伪造进警示档比少标一行更贵。
 *
 * <h3>大小写与引号归一（波9 兵蚁 P0-1 修复）</h3>
 * ETag 响应头与数据面 listener.md5 都是内容 md5 hex，但两侧形态来源不保证一致：
 * 大小写（网关可能回大写、数据面回小写）+ **引号**（HTTP ETag 头按 RFC 7232 形如
 * `"hex"` 原样透传，listener.md5 是裸 hex）——不剥成对引号则所有回填 md5 的实例
 * 恒被误报「未生效」。比对前统一 trim + toLowerCase + 剥成对首尾引号。
 */

const normalizeMd5 = (value: string | null | undefined): string => {
  const trimmed = (value ?? '').trim().toLowerCase();
  return trimmed.length >= 2 && trimmed.startsWith('"') && trimmed.endsWith('"')
    ? trimmed.slice(1, -1)
    : trimmed;
};

/**
 * 找出「实例本地 md5 与服务端当前内容 md5 不一致」的监听者（= 未收到最新配置的实例）。
 *
 * @param listeners 监听者列表（全量，与渲染行序一致）
 * @param serverMd5 服务端当前内容 md5（GET /config 的 ETag 响应头）；缺席时返回空集
 * @returns 不一致行的索引集合（行 key 无稳定 id，按渲染序索引锚定）
 */
export function staleListenerIndexes(
  listeners: readonly ConfigListener[],
  serverMd5: string | null | undefined,
): Set<number> {
  const expected = normalizeMd5(serverMd5);
  if (!expected) {
    return new Set();
  }
  const stale = new Set<number>();
  listeners.forEach((listener, index) => {
    // 实例 md5 没回填：不计入（null 是「没给」，不是「没收到」）
    const local = normalizeMd5(listener.md5);
    if (!local) {
      return;
    }
    if (local !== expected) {
      stale.add(index);
    }
  });
  return stale;
}
