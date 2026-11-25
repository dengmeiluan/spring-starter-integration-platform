#!/usr/bin/env node
/**
 * 生产写禁令对抗测试的跨平台入口（2026-11-25）。
 *
 * <h3>为什么需要这个包装</h3>
 * 原脚本是 `"MCP_GUARD_BITE=1 node --test tests/...test.ts"`——`KEY=value cmd`
 * 是 POSIX 语法，**Windows 的 cmd.exe 不认**（实测报
 * `'MCP_GUARD_BITE' 不是内部或外部命令`），于是这条对抗测试在 Windows 上
 * 从来没真正跑过，只有人手敲 bash 时才会碰到。门禁在开发者主力平台上直接失效，
 * 比红更危险：它静默地什么都没验。
 *
 * <p>这里用 Node 设 `process.env` 再 spawn，两个平台行为一致。
 */
import { spawnSync } from 'node:child_process';
import process from 'node:process';

const result = spawnSync(
  process.execPath,
  ['--test', 'tests/mcpProductionBanBites.test.ts'],
  { stdio: 'inherit', env: { ...process.env, MCP_GUARD_BITE: '1' } },
);

if (result.error) {
  console.error(result.error.message);
  process.exit(1);
}
process.exit(result.status ?? 1);
