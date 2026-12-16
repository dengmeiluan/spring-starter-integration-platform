// 文件落盘单源守卫（2026-12-02 收编）。
//
// <h3>为什么要守卫</h3> 「把字节落成用户文件」曾四处各写一套 anchor：downloadText
// （setTimeout revoke 0ms）、downloadXlsx（立即 revoke）、DBX 配置（30s）、DDL 下载
// （立即 revoke）。撤销时机不一致是真实缺陷——立即/0ms revoke 在慢内核与无头
// Chromium 下会把「仍在写盘」的下载取消（receivedBytes 已满但文件没落地）。
// 现统一为 tableExport.ts 的 saveBlob：离屏 anchor 插文档再点 + **撤销延后 30s**。
//
// <h3>判据</h3>
// ① 全源扫描：`URL.createObjectURL` / `document.createElement('a')` 只许在
//    features/table-align/tableExport.ts（唯一落盘实现）。
// ② saveBlob 契约：30s 撤销（不是 0/立即）；downloadText/downloadXlsx 都委托它。
// ③ 负控（历史留档）：临时文件手搓 anchor 会被咬。
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import test from 'node:test';
import { fileURLToPath } from 'node:url';
import { stripComments } from './helpers/sourceText.ts';

const here = path.dirname(fileURLToPath(import.meta.url));
const SRC = path.resolve(here, '../src');
const read = (rel: string) => stripComments(fs.readFileSync(path.join(SRC, rel), 'utf8'));

function listSources(): string[] {
  return fs.readdirSync(SRC, { recursive: true })
    .map((p) => String(p).replace(/\\/g, '/'))
    .filter((p) => /\.tsx?$/.test(p) && !p.endsWith('.d.ts'));
}

/**
 * 直调白名单（文件 → 理由）。这些依赖注入点是为了让编排逻辑可单测，不是第二套落盘实现。
 */
const WHITELIST: Record<string, string> = {
  'features/connections/connectionExportWorkflow.ts': 'saveInfrastructureExport 的 DI 契约（create/click/revoke 三回调可测，测试直接注入）',
  'features/connections/useConnectionsPage.tsx': '注入上述 DI 回调（连接中心 hook 的一次性适配）',
};

test('文件落盘单源：createObjectURL / 手搓 anchor 只许在 tableExport.saveBlob', () => {
  const offenders: string[] = [];
  for (const rel of listSources()) {
    if (rel === 'features/table-align/tableExport.ts' || rel in WHITELIST) {
      continue;
    }
    const src = read(rel);
    if (/URL\.createObjectURL\(/.test(src)) {
      offenders.push(`${rel}（createObjectURL）`);
    }
    if (/document\.createElement\(['"]a['"]\)/.test(src)) {
      offenders.push(`${rel}（手搓 anchor）`);
    }
  }
  assert.deepEqual(offenders, [], `文件落盘出现第二套实现（改用 tableExport.saveBlob）：${offenders.join(', ')}`);
});

test('saveBlob 契约：撤销延后 30s；downloadText/downloadXlsx 都委托它', () => {
  const src = read('features/table-align/tableExport.ts');
  assert.match(src, /export function saveBlob\(filename: string, blob: Blob\): void/, '缺 saveBlob 导出');
  assert.match(src, /URL\.revokeObjectURL\(url\), 30_000\)/, '撤销必须延后 30s（0/立即撤销在慢内核下会取消下载）');
  // 两个既有入口都只调 saveBlob，不再各自手搓 anchor
  assert.match(src, /export function downloadText[\s\S]{0,200}?saveBlob\(filename, new Blob/, 'downloadText 未委托 saveBlob');
  assert.match(src, /export async function downloadXlsx[\s\S]{0,220}?const bytes = await buildXlsx\(sheets\);[\s\S]{0,180}?saveBlob\(filename, new Blob/, 'downloadXlsx 未懒加载 XLSX 写入器并委托 saveBlob');
});
