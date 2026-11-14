package io.github.dengmeiluan.infra.vo;

import lombok.Data;

/**
 * 目录表级结构指纹投影（GC 治理 2026-09-14）：结构签名持久化恢复时，
 * 从 catalog 读回「schema/表名 → 结构指纹 sha256」映射，免重枚举重组资源。
 */
@Data
public class InfrastructureTableFingerprintSha {

    private String parentPath;
    private String resourceName;
    private String structureFingerprint;
}
