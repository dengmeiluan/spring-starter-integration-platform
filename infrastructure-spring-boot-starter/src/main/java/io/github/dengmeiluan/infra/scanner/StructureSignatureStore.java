package io.github.dengmeiluan.infra.scanner;

import java.time.Instant;
import java.util.Collections;
import java.util.Map;

/**
 * 结构签名持久化仓（GC 治理 2026-09-14）：把最近一次全量深扫的「结构签名 + 表级指纹
 * sha256」存入 PG（scan_state 签名列 + catalog 指纹列），扫描器重启后恢复缓存，
 * 首轮即跳过 columns/indexes 重枚举——消灭发版/重启后的全源全量枚举分配风暴。
 * 实现为可选装配（无实现时扫描器自动退化为纯内存缓存，重启后首轮全量）。
 */
public interface StructureSignatureStore {

    /**
     * 全量深扫成功后持久化签名。实现必须自行吞掉存储异常（绝不打断扫描）。
     *
     * @param sourceKey           源键（全局唯一）
     * @param signatureSha        结构签名 sha256
     * @param fingerprintShaByKey 完整采集表 key（schema\0table）→ 结构指纹 sha256
     * @param fullScanAt          全量扫描完成时刻
     */
    void save(String sourceKey, String signatureSha,
              Map<String, String> fingerprintShaByKey, Instant fullScanAt);

    /**
     * 恢复某源的签名缓存。表级指纹来自 catalog 的 structure_fingerprint 列
     * （上一轮全量扫描写入，与本签名同轮）。
     *
     * @return 无记录 / 指纹缺失 / 存储异常时返回 null（调用方退化为全量枚举）
     */
    StoredStructureSignature load(String sourceKey);

    /** 不可变恢复条目。 */
    final class StoredStructureSignature {

        private final String signatureSha;
        private final Instant fullScanAt;
        private final Map<String, String> fingerprintShaByKey;

        public StoredStructureSignature(String signatureSha, Instant fullScanAt,
                                        Map<String, String> fingerprintShaByKey) {
            this.signatureSha = signatureSha;
            this.fullScanAt = fullScanAt;
            this.fingerprintShaByKey = Collections.unmodifiableMap(fingerprintShaByKey);
        }

        public String getSignatureSha() {
            return signatureSha;
        }

        public Instant getFullScanAt() {
            return fullScanAt;
        }

        public Map<String, String> getFingerprintShaByKey() {
            return fingerprintShaByKey;
        }
    }
}
