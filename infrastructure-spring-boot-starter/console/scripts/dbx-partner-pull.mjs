#!/usr/bin/env node
/*
 * **指定机器一键拉取 DBX 生产配置**（2026-11-24，零依赖）。
 *
 * 场景（用户原话）：「某类、某台机器支持获取生产秘钥，让他导入到这台服务器的 DBX 中，
 * 并且配好生产只读，限制人群，限制机器，减少秘钥扩散和提高安全性」。
 *
 * 三层限制都在**服务端**判定，本脚本只负责「证明自己是那台机器」：
 *   1. 人群 → key 权限需含 infra:connection:export-production（超管）；
 *   2. 机器 → 调用方私钥签名，服务端只存公钥（本脚本不传任何长期凭据）；
 *   3. 网络 → 来源 IP 必须落在服务端 allowed-cidrs。
 *
 * 用法（私钥只存在于这台机器上，永不上传）：
 *
 *   INFRA_EXPORT_URL=https://infra.example.com/api/infrastructure/connections/dbx-config \
 *   INFRA_EXPORT_KEY_ID=ci-worker-01 \
 *   INFRA_PRIVATE_KEY_FILE=/etc/infra/export.key \
 *   INFRA_ACCESS_TOKEN=<宿主登录态 token，可选：网关层需要> \
 *   node dbx-partner-pull.mjs --out dbx-connections.json
 *
 * 产出的 JSON 直接走 DBX「设置 → 导入连接」；生产行自带 read_only/is_production，
 * DBX 侧写入会被 CONNECTION_READ_ONLY 拦住（真机 0.6.73 已验证）。
 *
 * 签名串（与服务器 ProductionExportGuard 逐字一致，两侧各有一条测试钉住）：
 *
 *   METHOD \n PATH?QUERY \n TIMESTAMP \n NONCE \n sha256Hex(body)
 *
 * 算法 SHA256withRSA；头 X-Infra-Export-Key/Timestamp/Nonce/Signature。
 */
import { createHash, createPrivateKey, randomBytes, sign } from 'node:crypto';
import { readFile, writeFile } from 'node:fs/promises';
import { pathToFileURL } from 'node:url';

export const HEADER_KEY = 'X-Infra-Export-Key';
export const HEADER_TIMESTAMP = 'X-Infra-Export-Timestamp';
export const HEADER_NONCE = 'X-Infra-Export-Nonce';
export const HEADER_SIGNATURE = 'X-Infra-Export-Signature';

/** 签名串的单一构造点（任何字符变化都会让服务端验签失败，别「顺手」调整顺序）。 */
export function canonicalString({ method, pathAndQuery, timestamp, nonce, body }) {
  const digest = createHash('sha256').update(body ?? Buffer.alloc(0)).digest('hex');
  return `${method}\n${pathAndQuery}\n${timestamp}\n${nonce}\n${digest}`;
}

export function signRequest({ privateKey, method, pathAndQuery, timestamp, nonce, body }) {
  return sign('RSA-SHA256', Buffer.from(canonicalString({ method, pathAndQuery, timestamp, nonce, body }), 'utf8'), privateKey)
    .toString('base64');
}

export function exportHeaders({ keyId, timestamp, nonce, signature }) {
  return {
    [HEADER_KEY]: keyId,
    [HEADER_TIMESTAMP]: timestamp,
    [HEADER_NONCE]: nonce,
    [HEADER_SIGNATURE]: signature,
  };
}

/** 解析 --flag 值（简单 CLI，不引依赖）。 */
export function parseArgs(argv) {
  const out = { out: 'dbx-connections.json', scope: 'all' };
  for (let i = 0; i < argv.length; i += 1) {
    const arg = argv[i];
    if (arg === '--out') out.out = argv[++i];
    else if (arg === '--scope') out.scope = argv[++i];
    else if (arg === '--help' || arg === '-h') out.help = true;
  }
  return out;
}

/**
 * @returns {Promise<{file: string, connections: number, skipped: number, scope: string}>}
 */
export async function pull({
  url, keyId, privateKeyFile, token, scope = 'all', out = 'dbx-connections.json',
  now = () => Date.now(), fetchImpl = fetch, nonceFactory = () => randomBytes(16).toString('hex'),
}) {
  const target = new URL(url);
  if (scope && scope !== 'all') target.searchParams.set('scope', scope);
  const pathAndQuery = `${target.pathname}${target.search}`;
  const timestamp = String(Math.floor(now() / 1000));
  const nonce = nonceFactory();
  const privateKey = createPrivateKey(await readFile(privateKeyFile, 'utf8'));
  const signature = signRequest({
    privateKey, method: 'GET', pathAndQuery, timestamp, nonce, body: Buffer.alloc(0),
  });
  const headers = {
    accept: 'application/json',
    ...exportHeaders({ keyId, timestamp, nonce, signature }),
  };
  if (token) headers.authorization = `Bearer ${token}`;

  const response = await fetchImpl(target, { method: 'GET', headers });
  const text = await response.text();
  if (!response.ok) {
    // 403 的报文本身就是「缺哪一层」的答案（未开启/缺超管/网段外/签名无效），原样带出。
    throw new Error(`导出被拒绝（HTTP ${response.status}）：${text.slice(0, 500)}`);
  }
  let parsed;
  try {
    parsed = JSON.parse(text);
  } catch {
    throw new Error('响应不是 JSON（可能被网关拦截成 HTML）');
  }
  if (parsed.format !== 'dbx-config' || !Array.isArray(parsed.connections)) {
    throw new Error('响应不是 dbx-config 载荷');
  }
  await writeFile(out, `${JSON.stringify(parsed, null, 2)}\n`, 'utf8');
  return {
    file: out,
    connections: parsed.connections.length,
    skipped: Array.isArray(parsed.skipped) ? parsed.skipped.length : 0,
    scope: parsed.scope ?? scope,
  };
}

async function main() {
  const args = parseArgs(process.argv.slice(2));
  if (args.help) {
    process.stdout.write(
      'node dbx-partner-pull.mjs --out dbx-connections.json [--scope all|non-production]\n'
      + '需要环境变量：INFRA_EXPORT_URL / INFRA_EXPORT_KEY_ID / INFRA_PRIVATE_KEY_FILE（可选 INFRA_ACCESS_TOKEN）\n',
    );
    return;
  }
  const url = process.env.INFRA_EXPORT_URL;
  const keyId = process.env.INFRA_EXPORT_KEY_ID;
  const privateKeyFile = process.env.INFRA_PRIVATE_KEY_FILE;
  const missing = [
    ['INFRA_EXPORT_URL', url], ['INFRA_EXPORT_KEY_ID', keyId], ['INFRA_PRIVATE_KEY_FILE', privateKeyFile],
  ].filter(([, value]) => !value).map(([name]) => name);
  if (missing.length) {
    process.stderr.write(`缺少环境变量：${missing.join(', ')}\n`);
    process.exitCode = 2;
    return;
  }
  const result = await pull({
    url, keyId, privateKeyFile, token: process.env.INFRA_ACCESS_TOKEN,
    scope: args.scope, out: args.out,
  });
  process.stdout.write(
    `已写入 ${result.file}：${result.connections} 条连接`
    + `${result.skipped ? `（跳过 ${result.skipped} 条，见 skipped）` : ''}`
    + '；生产行自带只读标记，DBX「设置 → 导入连接」直接可用。\n',
  );
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  main().catch((error) => {
    process.stderr.write(`${error instanceof Error ? error.message : String(error)}\n`);
    process.exitCode = 1;
  });
}
