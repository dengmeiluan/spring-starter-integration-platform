/**
 * 生成 src/design/tokens.css。
 *
 * 令牌的唯一来源是 src/design/tokens.ts；CSS 只是它的一个产物（另一个产物是
 * antd ConfigProvider 的 token）。改了 tokens.ts 就跑一次 `npm run tokens`，
 * 忘了跑会被 tests/designTokens.test.ts 挡下。
 */
import { writeFileSync } from 'node:fs';
import { renderDesignTokenCss } from '../src/design/tokens.ts';

const target = new URL('../src/design/tokens.css', import.meta.url);
writeFileSync(target, renderDesignTokenCss(), 'utf8');
process.stdout.write(`generated ${target.pathname}\n`);
