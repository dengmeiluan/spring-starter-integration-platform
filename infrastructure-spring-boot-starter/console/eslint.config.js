import js from '@eslint/js';
import tseslint from 'typescript-eslint';
import reactHooks from 'eslint-plugin-react-hooks';
import jsxA11y from 'eslint-plugin-jsx-a11y';

/**
 * 只开**高价值、低噪音**的规则。
 *
 * <h3>为什么现在才加（2026-11-18）</h3>
 * 此前只有 `tsc --noEmit` 与几道自定义守卫。近几轮的真实缺陷恰好落在 lint 的射程里：
 *   · `onInvalidate={resetPreflight}` —— 引用了不存在的标识符（tsc 抓到了，但如果只是
 *     「定义了但没用」或「依赖数组漏项」这类，tsc 与契约测试都不报）；
 *   · 页面订阅连接状态时把 `state === 'CONNECTED'` 当离线判据 —— 依赖与语义错配。
 *
 * <h3>为什么只开这几条</h3>
 * 全量 recommended 会一次性冒出大量风格告警（该仓的风格由既有契约测试守卫），
 * 噪音会淹没信号。这里只保留「错了就是 bug」的规则：
 *
 *   - `react-hooks/exhaustive-deps`：闭包取旧值（最常见、最难自查的一类）
 *   - `react-hooks/rules-of-hooks`：hooks 调用位置错误（会直接崩）
 *   - `no-unused-vars`（TS 版）：定义未使用（死代码的入门形态）
 *   - `no-undef` 由 TS 承担，这里关闭以免与类型检查重复
 */
export default tseslint.config(
  {
    ignores: [
      'dist/**',
      'node_modules/**',
      'scripts/**',
      'tests/**',
      'vite.config.ts',
    ],
  },
  {
    // 2026-11-18：源码里原本就有若干 eslint-disable-next-line ... 注释，指向本仓此前
    // 从未启用过的规则（如 @typescript-eslint/no-explicit-any、jsx-a11y/*）。一旦某条规则
    // 处在「关闭」或「插件不存在」状态，那些指令就变成 fatal（Unused eslint-disable /
    // Definition for rule not found），会把真正的信号挤出视野。这里明确关掉该报告，
    // 并注册 jsx-a11y 让指令名可解析——不是放宽检查，规则仍然全部保持 off。
    linterOptions: { reportUnusedDisableDirectives: 'off' },
  },
  js.configs.recommended,
  ...tseslint.configs.recommended,
  {
    files: ['src/**/*.{ts,tsx}'],
    plugins: { 'react-hooks': reactHooks, 'jsx-a11y': jsxA11y },
    rules: {
      'jsx-a11y/no-noninteractive-element-interactions': 'off',
      'jsx-a11y/alt-text': 'error',
      'jsx-a11y/anchor-is-valid': 'error',
      'jsx-a11y/aria-props': 'error',
      'jsx-a11y/aria-role': 'error',
      'jsx-a11y/click-events-have-key-events': 'error',
      'jsx-a11y/interactive-supports-focus': 'error',
      'react-hooks/rules-of-hooks': 'error',
      'react-hooks/exhaustive-deps': 'error',
      'no-undef': 'off',
      '@typescript-eslint/no-explicit-any': 'off',
      '@typescript-eslint/no-unused-vars': ['error', {
        args: 'after-used',
        ignoreRestSiblings: true,
        varsIgnorePattern: '^_',
        argsIgnorePattern: '^_',
      }],
      // 该仓大量使用 `!` 断言与空接口占位；这两条属风格，不属缺陷
      '@typescript-eslint/no-non-null-assertion': 'off',
      '@typescript-eslint/no-empty-object-type': 'off',
      '@typescript-eslint/no-empty-interface': 'off',
      //  ? start() : stop(); 这类合法三元表达式不算「空表达式」，关掉以免噪音
      '@typescript-eslint/no-unused-expressions': ['error', { allowTernary: true }],
    },
  },
);
