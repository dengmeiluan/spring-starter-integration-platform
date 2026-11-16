package io.github.dengmeiluan.infra.scanner;

import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogOrigin;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogRuntime;
import io.github.dengmeiluan.infra.entity.InfrastructureResourceScanState;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceCatalogMapper;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceScanStateMapper;
import io.github.dengmeiluan.infra.vo.InfrastructureTableFingerprintSha;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 结构签名持久化实现（PG）：签名落 infra_resource_scan_state（签名列，按 origin+source
 * 幂等 upsert，绝不打断扫描），表级指纹 sha 复用 catalog 的 structure_fingerprint 列
 * （上一轮全量扫描写入，与本签名同轮）——恢复时一次轻量查询重组指纹映射。
 * 仅 REAL origin 落库（其余 origin 无 catalog 持久化语义）。
 */
@Component
public class InfrastructureStructureSignatureStorePersister implements StructureSignatureStore {

    private static final Logger log = LoggerFactory.getLogger(
            InfrastructureStructureSignatureStorePersister.class);

    private final InfrastructureCatalogRuntime runtime;
    private final InfrastructureResourceScanStateMapper scanStateMapper;
    private final InfrastructureResourceCatalogMapper catalogMapper;

    public InfrastructureStructureSignatureStorePersister(
            InfrastructureCatalogRuntime runtime,
            InfrastructureResourceScanStateMapper scanStateMapper,
            InfrastructureResourceCatalogMapper catalogMapper) {
        this.runtime = runtime;
        this.scanStateMapper = scanStateMapper;
        this.catalogMapper = catalogMapper;
    }

    @Override
    public void save(String sourceKey, String signatureSha,
                     Map<String, String> fingerprintShaByKey, Instant fullScanAt) {
        try {
            scanStateMapper.upsertStructureSignature(
                    runtime.origin(), sourceKey, signatureSha,
                    fullScanAt.toEpochMilli());
        } catch (RuntimeException exception) {
            log.warn("[DEEP-SCAN] structure signature persist failed (non-fatal) "
                            + "sourceKey={} msg={}",
                    sourceKey, exception.getMessage());
        }
    }

    @Override
    public StoredStructureSignature load(String sourceKey) {
        try {
            InfrastructureCatalogOrigin origin = runtime.origin();
            InfrastructureResourceScanState state =
                    scanStateMapper.selectStructureSignature(origin, sourceKey);
            if (state == null || state.getStructureSignature() == null
                    || state.getStructureSignatureMillis() == null) {
                return null;
            }
            List<InfrastructureTableFingerprintSha> rows =
                    catalogMapper.selectTableFingerprintShas(origin, sourceKey);
            if (rows == null || rows.isEmpty()) {
                return null;
            }
            Map<String, String> fingerprintShaByKey = new LinkedHashMap<>();
            for (InfrastructureTableFingerprintSha row : rows) {
                if (row.getParentPath() == null || row.getResourceName() == null
                        || row.getStructureFingerprint() == null) {
                    continue;
                }
                fingerprintShaByKey.put(row.getParentPath() + '\u0000' + row.getResourceName(),
                        row.getStructureFingerprint());
            }
            if (fingerprintShaByKey.isEmpty()) {
                return null;
            }
            return new StoredStructureSignature(
                    state.getStructureSignature(),
                    Instant.ofEpochMilli(state.getStructureSignatureMillis()),
                    fingerprintShaByKey);
        } catch (RuntimeException exception) {
            log.warn("[DEEP-SCAN] structure signature restore failed (non-fatal) "
                            + "sourceKey={} msg={}",
                    sourceKey, exception.getMessage());
            return null;
        }
    }
}
