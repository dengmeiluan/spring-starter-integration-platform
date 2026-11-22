/**
 * properties/yaml 配置的「按注释分节」导航纯函数（2026-11-22）。
 *
 * <h3>背景</h3>
 * 抽屉早已把注释行渲染成分组标签（classifyConfigLine 的 comment 判据），但几百行的
 * 生产配置里「滚到 datasync 那一节」仍然只能拖滚动条肉眼找——注释标签看得见、够不着。
 * 这里把连续注释行聚合成「节」（标题+行号），供头部下拉点击跳转（对标 ES 控制台
 * SettingsGrid 的分节可跳观感）。
 *
 * <h3>为什么复用 classifyConfigLine</h3>
 * 「这行是不是注释」的判据（# 或 ! 开头，含行首空白缩进容忍）分词器已有 8 条单测
 * 锁着，另写一份判断就会在 yaml 的 `!` 变体上漂移——不重复造（contentValidator 同款裁决）。
 *
 * <h3>聚合规则</h3>
 * 连续注释行（中间不夹任何非注释行，空行也算打断）聚为一节；标题取首条注释文本
 * （剥 #/! 前缀与空白），截 60 字符；行号为节首行（1-based，与问题面板/行号槽同口径，
 * 跳转直接复用 jumpToIssueLine）。
 */
import { classifyConfigLine } from './configLineTokenize.ts';

export interface ConfigSection {
  /** 节标题：首条注释文本（剥前缀），截 60 字符；纯 # 行剥后为空则回退整行原文。 */
  title: string;
  /** 节首行行号（1-based）。 */
  line: number;
}

export function collectConfigSections(raw: string): ConfigSection[] {
  const sections: ConfigSection[] = [];
  let pending: ConfigSection | null = null;
  (raw ?? '').split('\n').forEach((line, index) => {
    if (classifyConfigLine(line).kind === 'comment') {
      if (!pending) {
        const text = line.trim().replace(/^[#!]\s*/, '').trim();
        pending = { title: (text || line.trim()).slice(0, 60), line: index + 1 };
      }
      return;
    }
    // 任何非注释行（含空行）都终结当前节：空行是视觉分隔，跨空行合并两段注释会造出假节
    if (pending) {
      sections.push(pending);
      pending = null;
    }
  });
  if (pending) {
    sections.push(pending);
  }
  return sections;
}
