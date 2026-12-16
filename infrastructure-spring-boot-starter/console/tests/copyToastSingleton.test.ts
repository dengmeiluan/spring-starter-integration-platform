// 复制回执单源守卫（2026-12-02 收编）。
//
// <h3>为什么要守卫</h3> 复制动作分两层：底层通道（writeClipboardText 兜底链）与
// 回执出口（copyWithToast：空值/掩码守卫 + 内容摘要 + unverified 自救 + 失败落
// 手动复制抽屉）。收编前 10 处页面各自手写「copyWithManualFallback → if (manual)
// … else notify(copiedToastText…)」，与 copyWithToast 逐字重复；其中「复制密码」
// 还只弹「密码已复制到剪贴板」——一旦有人把它迁到带摘要的通道，口令前 40 字符
// 就会显示在 toast 里（截图/投屏即泄露）。
//
// <h3>判据</h3>
// ① `copyWithManualFallback(` 直调只许出现在白名单（各有不可替代的理由）。
// ② 密钥/口令类复制必须传 `{ preview: false }`——密文不回显进 toast。
// ③ 单源契约：manualCopy.ts 必须保留空值/掩码守卫与 preview 开关。
// ④ 负控（历史留档）：临时文件直调底层会被咬，删除后恢复绿。
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import test from 'node:test';
import { fileURLToPath } from 'node:url';
import { stripComments } from './helpers/sourceText.ts';
import { mcpAccessImplementationSource } from './helpers/mcpAccessSource.ts';

const here = path.dirname(fileURLToPath(import.meta.url));
const SRC = path.resolve(here, '../src');

/**
 * 直调底层通道的在案白名单（文件 → 理由）。增删都要回来说明。
 */
const DIRECT_CALL_WHITELIST: Record<string, string> = {
  'utils/manualCopy.ts': '底层定义与高层单源自身的实现',
  'components/ManualCopyDrawer.tsx': '抽屉内「重试」按钮：成功即关抽屉，不走 toast',
  'pages/ConfigCenterPage.tsx': '右键菜单用 ctxStatus 就地反馈（不弹 toast）',
  'features/connections/useConnectionsPage.tsx': '连接中心 hook 的一次性适配仍需保留批量复制计数回执',
};

function listSources(): string[] {
  return fs.readdirSync(SRC, { recursive: true })
    .map((p) => String(p).replace(/\\/g, '/'))
    .filter((p) => /\.tsx?$/.test(p) && !p.endsWith('.d.ts'));
}

test('复制回执单源：copyWithManualFallback 直调只许白名单', () => {
  const offenders: string[] = [];
  for (const rel of listSources()) {
    const src = stripComments(fs.readFileSync(path.join(SRC, rel), 'utf8'));
    if (/copyWithManualFallback\(/.test(src) && !(rel in DIRECT_CALL_WHITELIST)) {
      offenders.push(rel);
    }
  }
  assert.deepEqual(
    offenders, [],
    `复制回执出现第二套实现（改用 copyWithToast）：${offenders.join(', ')}`,
  );
});

test('口令纪律：两个已知的密钥/口令复制点必须 preview:false（密文不回显进 toast）', () => {
  const platform = stripComments(fs.readFileSync(path.join(SRC, 'pages/PlatformLinksPage.tsx'), 'utf8'));
  assert.match(
    platform,
    /copyWithToast\(secret\.value, '密码', \{ preview: false \}\)/,
    '平台链接「复制密码」必须 preview:false（toast 不许出现密文前 40 字符）',
  );
  const mcp = mcpAccessImplementationSource();
  assert.match(
    mcp,
    /copyWithToast\(secret, `「\$\{key\.name\}」的完整 key`, \{ preview: false \}\)/,
    'MCP「完整 key」复制必须 preview:false（密文不回显进 toast）',
  );
  assert.match(
    mcp,
    /copyWithToast\(secret, '完整 key', \{ preview: false \}\)/,
    'MCP 一次性明文弹层「完整 key」复制必须 preview:false（密文不回显进 toast）',
  );
});

test('单源契约：manualCopy.ts 保留空值/掩码守卫与 preview 开关', () => {
  const src = stripComments(fs.readFileSync(path.join(SRC, 'utils/manualCopy.ts'), 'utf8'));
  assert.match(src, /'••••••••'/, '掩码值（••••••••）必须被空值守卫拦截——不许把掩码当内容复制');
  assert.match(src, /'—'/, '占位符 — 必须被拦截（复制上去等于复制了「没有」）');
  assert.match(src, /options\.preview === false/, 'preview 开关缺失（密文回显无从关闭）');
  assert.match(src, /copiedToastText\(label, normalized, outcome, options\)/, 'copyWithToast 没有把 preview 开关传给回执文案');
});
