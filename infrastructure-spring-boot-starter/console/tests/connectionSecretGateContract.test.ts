import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { stripComments } from './helpers/sourceText.ts';

/**
 * 行内秘密动作闸门（`useConnectionSecretGate`）的语义守卫（2026-11-13 下沉时随实现搬走）。
 *
 * 三条都不是风格问题，每条都对应一次真实体验故障：
 *
 * 1. **快照过期一律不动**：过期快照里的连接可能已失效，此时揭示/复制等于展示过期凭据。
 * 2. **同一时刻只允许一个秘密动作**：并发请求会把同一格 UI 的 loading 抢来抢去，
 *    用户看到图标闪两次、不知道点没点上。
 * 3. **收尾只清自己的键**：无条件置空会抹掉后发那条的 loading ——**后发的那次永久转圈**。
 */
const source = stripComments(readFileSync(
  new URL('../src/hooks/useConnectionSecretGate.ts', import.meta.url),
  'utf8',
)).replace(/\r\n/g, '\n');

test('快照过期两条路径都给同一句话，且不发起动作', () => {
  assert.match(source, /const SNAPSHOT_EXPIRED_TEXT = '连接快照已过期，请刷新来源后继续';/);
  const guards = [...source.matchAll(/if \(snapshotExpired\) \{\s*\n\s*notify\(SNAPSHOT_EXPIRED_TEXT\);\s*\n\s*return;\s*\n\s*\}/g)];
  assert.equal(guards.length, 2, 'reveal 与 copy 都必须有快照门');
});

test('全局互斥：在途时直接返回，不起第二个请求', () => {
  // 判据放宽但语义不变：互斥门可以读 state（`secretActionKey`）或读 ref
  // （`secretActionKeyRef.current`）——2026-11-14 改成 ref 读取是为了把 state 从
  // useCallback 依赖里移出（否则 copySecret 每帧换引用 → 整页白屏 React #185）。
  // **互斥语义完全一致**：非空即直接 return。
  const mutex = [...source.matchAll(/if \(secretActionKey(?:Ref\.current)?\) return;/g)];
  assert.equal(mutex.length, 2, 'reveal 与 copy 都必须过互斥门');
});

test('收尾只清自己的键（无条件置空会让后发那次的 loading 永久转圈）', () => {
  assert.match(source, /setSecretActionKey\(\(current\) => \(current === actionKey \? null : current\)\)/);
  assert.doesNotMatch(source, /finally \{\s*\n\s*setSecretActionKey\(null\)/, '收尾出现了无条件置空');
});

test('闸门不吞错：错误交给 actions（网络与呈现），这里只还键', () => {
  // 只有 try/finally，没有 catch —— 吞掉错误会让失败静默
  assert.match(source, /try \{\s*\n\s*await action\(\);\s*\n\s*\} finally \{/);
  assert.doesNotMatch(source, /catch \(/);
});

test('键格式唯一：reveal 与 copy 前缀不可混用', () => {
  assert.match(source, /`reveal:\$\{record\.connectionId\}:\$\{field\}`/);
  assert.match(source, /`copy:\$\{record\.connectionId\}:\$\{format\}`/);
});
