/*
 * 配置内容检索的展示纯函数（2026-11-20 C1）。
 *
 * 为什么是独立 .ts 而不是塞进面板组件：node --test 直跑 .ts（strip-types），
 * 但 import 链不能碰 .tsx（JSX 解析不了）——ContentSearchPanel.tsx import 了
 * antd/组件树，函数放组件内无法被单测钉住。分段错一个偏移，预览就会漏高亮/
 * 吞字符，所以放这里可直测（history.ts 同款裁决）。
 */

/**
 * 把预览文本按关键词切成「普通段 / 命中段」序列，展示层把 hit 段包进 <mark>。
 *
 * 与 ConfigContentDrawer.highlightText 同一语言（大小写不敏感子串、多命中全标），
 * 但返回数据而不是 ReactNode——本模块不 import React。
 * 空关键词/空文本原样单段返回；join 恒等于原串（分段不吞字符，复制预览仍是原串）。
 */
export function splitPreviewHits(text: string, keyword: string): Array<{ text: string; hit: boolean }> {
  const needle = keyword.trim().toLowerCase();
  if (!needle || !text) {
    return [{ text, hit: false }];
  }
  const lower = text.toLowerCase();
  const parts: Array<{ text: string; hit: boolean }> = [];
  let from = 0;
  let hit = lower.indexOf(needle);
  while (hit >= 0) {
    if (hit > from) {
      parts.push({ text: text.slice(from, hit), hit: false });
    }
    parts.push({ text: text.slice(hit, hit + needle.length), hit: true });
    from = hit + needle.length;
    hit = lower.indexOf(needle, from);
  }
  if (from < text.length) {
    parts.push({ text: text.slice(from), hit: false });
  }
  return parts.length ? parts : [{ text, hit: false }];
}
