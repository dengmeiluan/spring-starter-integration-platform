package io.github.dengmeiluan.infra.scanner;

import io.github.dengmeiluan.infra.entity.InfrastructureResourceStructureSnapshot;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceStructureSnapshotMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogRuntime;
import io.github.dengmeiluan.infra.catalog.InfrastructureSource;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

/**
 * 真实结构快照持久化实现：注入 runtime（取 catalog_origin）、mapper（幂等 upsert）与
 * JSON codec（序列化列/索引明细）。collect 批量缓冲，flush 一次性提交。
 * 仅当扫描器已构造结构明细（指纹非空）时才落库，未采字段的产品不写。
 */

@Component
public class InfrastructureStructureSnapshotPersister implements StructureSnapshotSink {

    private static final Logger log = LoggerFactory.getLogger(InfrastructureStructureSnapshotPersister.class);

    /**
     * 增量刷盘阈值（2.0.7 内存防护）：collect 原为「攒完整个扫描再 flush」——
     * 单源大库（实测 3.6 万表）深扫把全量结构行堆在内存，稳定窗口下（2026-08-21
     * 13:2x 实测）退避到期的百余源同时开扫直接把 1G 堆推向 GC 死亡螺旋（应用
     * 无响应、CPU 12 核打满）。达到阈值即刷（幂等 upsert + 连接重试复用 flush()），
     * 扫描结束的 flush() 兜底余量。synchronized：sink 为单例，4 个扫描工作线程
     * 并发 collect/flush 共享缓冲。
     */
    static final int FLUSH_THRESHOLD = 500;

    private final InfrastructureCatalogRuntime runtime;
    private final InfrastructureResourceStructureSnapshotMapper snapshotMapper;
    private final StructureSnapshotJsonCodec codec;
    private final List<InfrastructureResourceStructureSnapshot> buffer = new ArrayList<>();

    public InfrastructureStructureSnapshotPersister(
            InfrastructureCatalogRuntime runtime,
            InfrastructureResourceStructureSnapshotMapper snapshotMapper,
            ObjectMapper objectMapper) {
        this.runtime = runtime;
        this.snapshotMapper = snapshotMapper;
        this.codec = new StructureSnapshotJsonCodec(objectMapper);
    }

    @Override
    public synchronized void collect(InfrastructureSource source, String resourceKey,
                        DatabaseTableStructureFingerprint fingerprint, Instant capturedAt) {
        if (fingerprint == null || resourceKey == null || resourceKey.isEmpty()) {
            return;
        }
        DatabaseStructureMetadataView view = fingerprint.asView();
        InfrastructureResourceStructureSnapshot row = new InfrastructureResourceStructureSnapshot();
        row.setCatalogOrigin(runtime.origin().name());
        row.setResourceKey(resourceKey);
        row.setEnvironment(source.getEnvironment());
        row.setStructureFingerprint(fingerprint.sha256());
        row.setSchemaVersion(1);
        row.setColumnsJson(codec.serializeColumns(view));
        row.setIndexesJson(codec.serializeIndexes(view));
        row.setCapturedAt(LocalDateTime.ofInstant(capturedAt, ZoneOffset.UTC));
        buffer.add(row);
        if (buffer.size() >= FLUSH_THRESHOLD) {
            flushInternal();
        }
    }

    @Override
    public synchronized void flush() {
        flushInternal();
    }

    private void flushInternal() {
        if (buffer.isEmpty()) {
            return;
        }
        // 传副本，避免 clear() 改变传给 mapper 的 list（Mockito 记录引用，且 mapper 可能异步处理）
        List<InfrastructureResourceStructureSnapshot> batch = new ArrayList<>(buffer);
        try {
            // 2.0.6 连接韧性：结构快照 upsert 幂等（ON CONFLICT）——共享 PG 杀长连接
            // 打断深扫的结构落库会中断整轮扫描（2026-08-21 实测 390/400 深扫中断源于
            // 此，被笼统误标 READONLY_VERIFICATION_FAILED 而源库凭据实测可用）——
            // 连接级瞬时故障一次重试即恢复；二次失败照常冒泡。
            try {
                snapshotMapper.upsertBatch(batch);
            } catch (org.springframework.dao.DataAccessResourceFailureException transientFailure) {
                snapshotMapper.upsertBatch(batch);
            } catch (org.springframework.dao.QueryTimeoutException timeout) {
                /*
                 * 2026-11-18：生产日志实测每天 2,159 次 statement timeout，其中最多的一类就是
                 * 这条结构快照批量 upsert（254 次/日）。此前只对「连接级故障」重试一次，
                 * 而 SQLState 57014（statement timeout）在 Spring 里映射为 QueryTimeoutException，
                 * 不被上面那个 catch 捕获 → 一条语句超时就让**整轮扫描中断**，
                 * 于是投影表长期不完整、页面数据陈旧。
                 *
                 * 这里的处置不是把它吞掉，而是**对半拆批再试**：批越大单语句越接近阈值，
                 * 拆开通常就能落库（每行数据本身很小，是条数与 jsonb 转换把时间堆上去的）。
                 * 拆到单行仍超时则照常抛出——那是真的连一行都写不进去，需要人介入。
                 */
                int half = batch.size() / 2;
                if (half == 0) {
                    throw timeout;
                }
                log.warn("[Infrastructure] 结构快照批量 upsert 超时，拆批重试：{} 行 → {} + {} 行",
                        batch.size(), half, batch.size() - half);
                snapshotMapper.upsertBatch(new ArrayList<>(batch.subList(0, half)));
                snapshotMapper.upsertBatch(new ArrayList<>(batch.subList(half, batch.size())));
            }
        } finally {
            buffer.clear();
        }
    }
}
