import type { ReactNode } from 'react';
import { classifyConfigLine, jsonLineTokens } from '../../features/config-center/configLineTokenize';

/**
 * 只读代码块（2026-11-26「同类数据同一组件」）：MCP JSON、来源 properties 契约、
 * 资源 DDL 此前各有容器类与字号/边框口径（mcp-code-block 10×12 无边框 tag 字阶、
 * sources-contract-code 12×12 有边框 group 字阶）。分词器早已共用
 * `configLineTokenize`（classifyConfigLine/jsonLineTokens，token 类名
 * infra-ddl-token-*），这里把**容器**也收成一份：统一背景/边框/圆角/字号/行高/
 * 横滚策略；页面只通过 className 表达布局差异（max-height、展开态）。
 */
export type CodeLang = 'json' | 'properties' | 'plain';

export interface CodeBlockProps {
  text?: string;
  lang?: CodeLang;
  /** 折行（长 yml 默认不折；true 时 pre-wrap + break-word）。 */
  wrap?: boolean;
  /** 纯文本（不按 lang 分词）——错误提示等非配置文本走这里，仍共享容器。 */
  plain?: boolean;
  className?: string;
  /** 自定义渲染（如带链接的 argsDigest）；给出时忽略 text/lang。 */
  children?: ReactNode;
}

function renderTokens(text: string, lang: CodeLang): ReactNode {
  if (lang === 'json') {
    return jsonLineTokens(text).map((token, index) => (token.kind === 'plain'
      ? <span key={index}>{token.text}</span>
      : <span key={index} className={`infra-ddl-token-${token.kind}`}>{token.text}</span>
    ));
  }
  if (lang === 'properties') {
    return text.split('\n').map((line, index) => {
      const token = classifyConfigLine(line);
      if (token.kind === 'comment') {
        return <span key={index} className="console-code-line is-comment">{line}</span>;
      }
      if (token.kind === 'kv') {
        return (
          <span key={index} className="console-code-line">
            <span className="infra-ddl-token-key">{token.key}</span>
            <span className="infra-ddl-token-punct">{token.separator}</span>
            <span className="infra-ddl-token-val">{token.value}</span>
          </span>
        );
      }
      return <span key={index} className="console-code-line">{line}</span>;
    });
  }
  return text;
}

export function CodeBlock({ text = '', lang = 'plain', wrap = false, plain = false, className, children }: CodeBlockProps) {
  const classes = ['console-code-block'];
  if (wrap) {
    classes.push('is-wrap');
  }
  if (className) {
    classes.push(className);
  }
  return (
    <pre className={classes.join(' ')} tabIndex={0} aria-label="代码内容，可滚动查看">
      {children != null ? children : plain ? text : renderTokens(text, lang)}
    </pre>
  );
}
