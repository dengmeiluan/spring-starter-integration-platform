-- 2026-09-21 301 批（产线 15 条 prod 连接「策略禁止」误拦修复）：
-- 权限证明补账号归属维度。存量表只按 connection_id + credential_domain 落证明、
-- 不分账号——2.0.89 把连接标注从 rw 账号翻转 ro 账号（ops_readonly）后，
-- 旧 rw 账号时代的写证明（RW 过期又粘滞恢复）永久压制新标注。principal 记录
-- 探针实际认证的账号名，读路径发现行内账号与期望账号（principalSummary）不等
-- 即 fail closed 降级 PROOF_ACCOUNT_MISMATCH；遗留行 principal 为空（无归属），
-- 只读标注连接由服务侧遗留降级（PROOF_LEGACY_UNATTRIBUTABLE）兜底。
-- ADD COLUMN IF NOT EXISTS：兼容存量库幂等重放，存量行 principal 为 NULL 即
-- 「无归属」语义，无需回填。

ALTER TABLE infra_connection_permission_proof
    ADD COLUMN IF NOT EXISTS principal VARCHAR(128) NULL;

COMMENT ON COLUMN infra_connection_permission_proof.principal IS '落证明时探针实际认证的账号名（可空；存量遗留行为 NULL=无归属，不存储凭据材料）';
