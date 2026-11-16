package io.github.dengmeiluan.infra.core;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.common.BizException;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.dto.InfrastructureBatchSelectionRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureConnectionTemplatePreviewRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureExportPreflightRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureExportRequest;
import io.github.dengmeiluan.infra.spi.InfraUser;
import io.github.dengmeiluan.infra.core.InfrastructureBatchSelectionResolver.ResolvedSelection;
import io.github.dengmeiluan.infra.model.PermissionProofFact;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.model.SourceLocator;
import io.github.dengmeiluan.infra.parser.JavaPropertiesEncoder;
import io.github.dengmeiluan.infra.security.InfrastructurePermissionProofService;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;
import io.github.dengmeiluan.infra.vo.InfrastructureExportFormatRiskVO;
import io.github.dengmeiluan.infra.vo.InfrastructureExportManifestVO;
import io.github.dengmeiluan.infra.vo.InfrastructureExportPreflightItemVO;
import io.github.dengmeiluan.infra.vo.InfrastructureExportPreflightVO;
import io.github.dengmeiluan.infra.vo.InfrastructureExportTemplatePreviewVO;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static io.github.dengmeiluan.infra.core.InfrastructureExportPolicy.EXPORTABLE;
import static io.github.dengmeiluan.infra.core.InfrastructureExportPolicy.FORMAT_UNSUPPORTED;
import static io.github.dengmeiluan.infra.core.InfrastructureExportPolicy.METADATA_ONLY;
import static io.github.dengmeiluan.infra.core.InfrastructureExportPolicy.PARSE_FAILED;
import static io.github.dengmeiluan.infra.core.InfrastructureExportPolicy.PERMISSION_DENIED;
import static io.github.dengmeiluan.infra.core.InfrastructureExportPolicy.PRODUCTION_CONFIRMATION;

@Service
public class InfrastructureBatchExportService {

    private static final String STATUS_READY = "READY";
    private static final String SNAPSHOT_CHANGED = "SNAPSHOT_CHANGED";
    private static final String EXPORT_RECORD_FAILED = "EXPORT_RECORD_FAILED";
    private static final List<String> PREFLIGHT_CATEGORIES = Collections.unmodifiableList(
            Arrays.asList(EXPORTABLE, METADATA_ONLY, PRODUCTION_CONFIRMATION,
                    FORMAT_UNSUPPORTED, PARSE_FAILED, PERMISSION_DENIED,
                    SNAPSHOT_CHANGED));

    private final InfrastructureBatchSelectionResolver selectionResolver;
    private final InfrastructureConnectionResolver resolver;
    private final InfrastructureConnectionTemplateRegistry templateRegistry;
    private final InfrastructureExportPolicy exportPolicy;
    private final InfrastructureExportConfirmationService confirmationService;
    private final InfrastructureConnectionAuditService auditService;
    private final InfrastructureModuleProperties properties;
    private final ObjectMapper objectMapper;
    private final InfrastructurePermissionProofService permissionProofService;
    private final InfrastructureConnectionDeduplicator deduplicator =
            new InfrastructureConnectionDeduplicator();

    @Autowired
    public InfrastructureBatchExportService(
            InfrastructureBatchSelectionResolver selectionResolver,
            InfrastructureConnectionResolver resolver,
            InfrastructureConnectionTemplateRegistry templateRegistry,
            InfrastructureExportPolicy exportPolicy,
            InfrastructureExportConfirmationService confirmationService,
            InfrastructureConnectionAuditService auditService,
            InfrastructureModuleProperties properties,
            ObjectMapper objectMapper,
            InfrastructurePermissionProofService permissionProofService) {
        this.selectionResolver = selectionResolver;
        this.resolver = resolver;
        this.templateRegistry = templateRegistry;
        this.exportPolicy = exportPolicy;
        this.confirmationService = confirmationService;
        this.auditService = auditService;
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.permissionProofService = permissionProofService;
    }

    public InfrastructureBatchExportService(
            InfrastructureBatchSelectionResolver selectionResolver,
            InfrastructureConnectionResolver resolver,
            InfrastructureConnectionTemplateRegistry templateRegistry,
            InfrastructureExportPolicy exportPolicy,
            InfrastructureExportConfirmationService confirmationService,
            InfrastructureConnectionAuditService auditService,
            InfrastructureModuleProperties properties,
            ObjectMapper objectMapper) {
        this(selectionResolver, resolver, templateRegistry, exportPolicy,
                confirmationService, auditService, properties, objectMapper, null);
    }

    public InfrastructureExportPreflightVO preflight(
            InfrastructureExportPreflightRequest request, InfraUser user) {
        Objects.requireNonNull(request, "request");
        ResolvedSelection rawSelection = selectionResolver.resolve(request.getSelection());
        String digest = selectionResolver.digest(request.getSelection(),
                request.getTemplateKeys(), request.isIncludeCredentials(),
                request.getDeduplicationMode(), request.getPreferredProvider(),
                request.getProviderSelectionMode());
        String receiptId = auditService.newReceiptId();
        if (rawSelection.isSnapshotChanged()) {
            Map<String, Integer> counts = emptyPreflightCounts();
            counts.put(SNAPSHOT_CHANGED, 1);
            auditService.record(receiptId, user, "基础设施导出预检",
                    request.getRequestId(), digest, counts, false, false);
            return new InfrastructureExportPreflightVO(
                    SNAPSHOT_CHANGED,
                    request.getSelection().getSnapshotVersion(),
                    digest,
                    Collections.emptyList(),
                    counts,
                    false,
                    receiptId,
                    null, 0, 0, 0, 0, 0, 0, 0,
                    request.getPreferredProvider(),
                    request.getProviderSelectionMode().name(),
                    formatRisks(request.getTemplateKeys()));
        }
        requireRecordLimit(rawSelection.getRecords().size());
        InfrastructureConnectionDeduplicator.Result deduplication =
                deduplicator.deduplicate(rawSelection.getRecords(),
                        request.getDeduplicationMode(), request.getPreferredProvider(),
                        request.getProviderSelectionMode());
        ResolvedSelection selection = deduplicatedSelection(rawSelection, deduplication);
        List<InfrastructureExportPreflightItemVO> items = exportPolicy.classify(
                selection, request.getTemplateKeys(), request.isIncludeCredentials(), user,
                deduplication.getReferenceIdsByRepresentative());
        Map<String, Integer> counts = countCategories(items);
        boolean productionConfirmation = count(counts, PRODUCTION_CONFIRMATION) > 0;
        String confirmationToken = productionConfirmation
                ? confirmationService.issue(confirmationBinding(
                        user, digest, request.getSelection().getSnapshotVersion(),
                        request.getTemplateKeys(), true))
                : null;
        auditService.record(receiptId, user, "基础设施导出预检",
                request.getRequestId(), digest, counts, productionConfirmation, true);
        return new InfrastructureExportPreflightVO(
                STATUS_READY,
                request.getSelection().getSnapshotVersion(),
                digest,
                items,
                counts,
                productionConfirmation,
                receiptId,
                confirmationToken,
                deduplication.getInputReferenceCount(),
                deduplication.getCandidateReferenceCount(),
                deduplication.getUniqueConnectionCount(),
                deduplication.getDuplicateReferenceCount(),
                deduplication.getProviderExcludedReferenceCount(),
                deduplication.getPreferredProviderConnectionCount(),
                deduplication.getFallbackProviderConnectionCount(),
                request.getPreferredProvider(),
                request.getProviderSelectionMode().name(),
                formatRisks(request.getTemplateKeys()));
    }

    private List<InfrastructureExportFormatRiskVO> formatRisks(
            List<InfrastructureTemplateKey> templateKeys) {
        List<InfrastructureExportFormatRiskVO> risks = new ArrayList<>();
        if (templateKeys == null) {
            return risks;
        }
        for (InfrastructureTemplateKey key : templateKeys) {
            if (key == null) {
                continue;
            }
            InfrastructureConnectionTemplateRenderer renderer =
                    templateRegistry.require(key);
            risks.add(new InfrastructureExportFormatRiskVO(
                    key.toString(),
                    renderer.targetTool(),
                    renderer.riskLevel(),
                    renderer.containsShortLivedSecret()));
        }
        risks.sort(Comparator.comparing(InfrastructureExportFormatRiskVO::getFormatKey));
        return risks;
    }

    public void export(InfrastructureExportRequest request,
                       HttpServletResponse response,
                       InfraUser user) {
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(response, "response");
        ResolvedSelection rawSelection = selectionResolver.resolve(request.getSelection());
        if (rawSelection.isSnapshotChanged()) {
            throw new BizException("SNAPSHOT_CHANGED");
        }
        requireRecordLimit(rawSelection.getRecords().size());
        InfrastructureConnectionDeduplicator.Result deduplication =
                deduplicator.deduplicate(rawSelection.getRecords(),
                        request.getDeduplicationMode(), request.getPreferredProvider(),
                        request.getProviderSelectionMode());
        ResolvedSelection selection = deduplicatedSelection(rawSelection, deduplication);
        String digest = selectionResolver.digest(request.getSelection(),
                request.getTemplateKeys(), request.isIncludeCredentials(),
                request.getDeduplicationMode(), request.getPreferredProvider(),
                request.getProviderSelectionMode());
        List<InfrastructureExportPreflightItemVO> preflightItems = exportPolicy.classify(
                selection, request.getTemplateKeys(), request.isIncludeCredentials(), user,
                deduplication.getReferenceIdsByRepresentative());
        Map<String, Integer> preflightCounts = countCategories(preflightItems);
        boolean productionConfirmation = count(preflightCounts, PRODUCTION_CONFIRMATION) > 0;
        if (productionConfirmation) {
            confirmationService.consume(request.getConfirmationToken(), confirmationBinding(
                    user, digest, request.getSelection().getSnapshotVersion(),
                    request.getTemplateKeys(), true));
        }

        String receiptId = auditService.newReceiptId();
        configureResponse(response, receiptId);
        Map<String, Integer> manifestCounts = new LinkedHashMap<>();
        manifestCounts.put("SUCCESS", 0);
        manifestCounts.put("FAILED", 0);
        manifestCounts.put("DUPLICATE_REFERENCES",
                deduplication.getDuplicateReferenceCount());
        manifestCounts.put("PROVIDER_EXCLUDED_REFERENCES",
                deduplication.getProviderExcludedReferenceCount());
        List<InfrastructureExportManifestVO.Item> manifestItems = new ArrayList<>();
        CountingState counting = new CountingState(maxBytes());
        boolean completed = false;
        try (ZipOutputStream zip = new ZipOutputStream(response.getOutputStream())) {
            for (int index = 0; index < selection.getRecords().size(); index++) {
                InfrastructureConnectionVO record = selection.getRecords().get(index);
                SourceLocator locator = selection.getLocators().get(record.getConnectionId());
                InfrastructureExportPreflightItemVO preflightItem = preflightItems.get(index);
                try {
                    if (locator == null || isBlocked(preflightItem.getCategory())) {
                        throw new RecordExportException(preflightItem.getReasonCode());
                    }
                    boolean credentialExport = exportPolicy.mayWriteCredentialFile(
                            record, preflightItem, request.isIncludeCredentials(),
                            productionConfirmation);
                    if (credentialExport) {
                        try {
                            requireProdHandoffProof(record);
                        } catch (RecordExportException blocked) {
                            recordHandoffDecision(user, record, false, blocked.reasonCode);
                            throw blocked;
                        }
                        recordHandoffDecision(user, record, true, null);
                    }
                    List<String> files = resolver.withResolvedConnection(locator, resolved ->
                            writeResolvedRecord(zip, counting, record, resolved,
                                    exportPolicy.compatibleTemplateKeys(
                                            record, request.getTemplateKeys()),
                                    credentialExport));
                    manifestItems.add(new InfrastructureExportManifestVO.Item(
                            record.getConnectionId(), record.getEnvironment(),
                            record.getProductType(), "SUCCESS",
                            preflightItem.getReasonCode(), files));
                    increment(manifestCounts, "SUCCESS");
                } catch (RuntimeException exception) {
                    if (exception instanceof ExportWriteException) {
                        throw exception;
                    }
                    manifestItems.add(new InfrastructureExportManifestVO.Item(
                            record.getConnectionId(), record.getEnvironment(),
                            record.getProductType(), "FAILED",
                            safeFailureReason(exception), Collections.emptyList()));
                    increment(manifestCounts, "FAILED");
                }
            }
            byte[] manifest = manifestBytes(receiptId,
                    request.getSelection().getSnapshotVersion(), digest,
                    manifestItems, manifestCounts);
            try {
                writeManifestEntry(zip, manifest);
            } finally {
                Arrays.fill(manifest, (byte) 0);
            }
            zip.finish();
            completed = true;
        } catch (IOException | ExportWriteException exception) {
            throw new BizException("导出连接已中断");
        } finally {
            auditService.record(receiptId, user, "导出基础设施连接",
                    request.getRequestId(), digest, manifestCounts,
                    productionConfirmation, completed);
        }
    }

    /**
     * 单连接+单模板内容预览（复制/导出前「先看后拿」）。
     * 安全约束：渲染只用 safeFields（与 writeResolvedRecord 同款上下文），
     * 绝不触碰 includeCredentials/reveal 路径；分类非 EXPORTABLE/METADATA_ONLY
     * 或快照变更时返回 blocked，不做任何渲染；预检语义与 preflight 同源。
     */
    public InfrastructureExportTemplatePreviewVO previewTemplate(
            String connectionId,
            String snapshotVersion,
            InfrastructureTemplateKey templateKey,
            InfraUser user) {
        InfrastructureBatchSelectionRequest selection = new InfrastructureBatchSelectionRequest();
        selection.setSelectionMode(InfrastructureBatchSelectionRequest.SelectionMode.EXPLICIT_IDS);
        selection.setConnectionIds(new ArrayList<>(Collections.singletonList(connectionId)));
        selection.setSnapshotVersion(snapshotVersion);
        String receiptId = auditService.newReceiptId();
        ResolvedSelection raw = selectionResolver.resolve(selection);
        if (raw.isSnapshotChanged()) {
            auditService.record(receiptId, user, "导出模板预览", null, null,
                    Collections.emptyMap(), false, false);
            return InfrastructureExportTemplatePreviewVO.blocked(SNAPSHOT_CHANGED);
        }
        List<InfrastructureExportPreflightItemVO> items = exportPolicy.classify(
                raw, Collections.singletonList(templateKey), false, user,
                Collections.emptyMap());
        String category = items.isEmpty() ? EXPORT_RECORD_FAILED
                : items.get(0).getCategory();
        boolean renderable = EXPORTABLE.equals(category) || METADATA_ONLY.equals(category);
        Map<String, Integer> counts = Collections.singletonMap(
                renderable ? category : category + "_PREVIEW_BLOCKED", 1);
        auditService.record(receiptId, user, "导出模板预览", null, null,
                counts, false, renderable);
        if (!renderable) {
            return InfrastructureExportTemplatePreviewVO.blocked(category);
        }
        InfrastructureConnectionVO record = raw.getRecords().get(0);
        SourceLocator locator = raw.getLocators().get(record.getConnectionId());
        try {
            return resolver.withResolvedConnection(locator, resolved -> {
                if (resolved == null) {
                    return InfrastructureExportTemplatePreviewVO.blocked("SOURCE_DISABLED");
                }
                try (InfrastructureTemplateContext context = InfrastructureTemplateContext.builder()
                        .connection(record)
                        .resolvedFields(new LinkedHashMap<>(resolved.getSafeFields()))
                        .applicationName(safeApplicationName(record))
                        .profile(safeProfile(record.getEnvironment()))
                        .requestedDataIds(Collections.singletonList(record.getDataId()))
                        .refreshFlags(Collections.singletonMap(record.getDataId(), true))
                        .build()) {
                    Map<String, byte[]> rendered =
                            templateRegistry.require(templateKey).render(context);
                    for (Map.Entry<String, byte[]> entry : rendered.entrySet()) {
                        byte[] bytes = entry.getValue();
                        boolean truncated = bytes.length > PREVIEW_MAX_BYTES;
                        String content = new String(
                                bytes, 0, Math.min(bytes.length, PREVIEW_MAX_BYTES),
                                StandardCharsets.UTF_8);
                        try {
                            java.util.Arrays.fill(bytes, (byte) 0);
                        } catch (RuntimeException ignored) {
                            // 只读缓冲的防御清零；失败不影响预览
                        }
                        return new InfrastructureExportTemplatePreviewVO(
                                true, null, entry.getKey(), content, truncated);
                    }
                    return InfrastructureExportTemplatePreviewVO.blocked("EXPORT_RECORD_FAILED");
                } catch (RuntimeException exception) {
                    return InfrastructureExportTemplatePreviewVO.blocked("EXPORT_RECORD_FAILED");
                }
            });
        } catch (RuntimeException exception) {
            return InfrastructureExportTemplatePreviewVO.blocked("SOURCE_PARTIAL");
        }
    }

    private static final int PREVIEW_MAX_BYTES = 64 * 1024;

    private List<String> writeResolvedRecord(
            ZipOutputStream zip,
            CountingState counting,
            InfrastructureConnectionVO record,
            ResolvedInfrastructureConnection resolved,
            List<InfrastructureTemplateKey> templateKeys,
            boolean includeCredentials) {
        Map<String, String> resolvedFields = new LinkedHashMap<>(resolved.getSafeFields());
        InfrastructureSecretCapabilities secretCapabilities =
                exportPolicy.secretCapabilities(resolved);
        List<String> files = new ArrayList<>();
        Map<String, Boolean> refresh = Collections.singletonMap(record.getDataId(), true);
        try (InfrastructureTemplateContext context = InfrastructureTemplateContext.builder()
                .connection(record)
                .resolvedFields(resolvedFields)
                .applicationName(safeApplicationName(record))
                .profile(safeProfile(record.getEnvironment()))
                .requestedDataIds(Collections.singletonList(record.getDataId()))
                .refreshFlags(refresh)
                .build()) {
            for (InfrastructureTemplateKey key : templateKeys) {
                InfrastructureConnectionTemplateRenderer renderer = templateRegistry.require(key);
                Map<String, byte[]> rendered = renderer.render(context);
                for (Map.Entry<String, byte[]> entry : rendered.entrySet()) {
                    String path = templateRoot(key) + "/"
                            + safePathSegment(record.getConnectionId()) + "/"
                            + safePathSegment(entry.getKey());
                    byte[] bytes = entry.getValue();
                    try {
                        writeEntry(zip, counting, path, bytes);
                        files.add(path);
                    } finally {
                        Arrays.fill(bytes, (byte) 0);
                    }
                }
            }
            if (includeCredentials
                    && !secretCapabilities.getAllowedRevealFields().isEmpty()) {
                Map<String, String> credentials = new LinkedHashMap<>();
                for (String field : secretCapabilities.getAllowedRevealFields()) {
                    credentials.put(field, resolved.reveal(field));
                }
                byte[] bytes = JavaPropertiesEncoder.render(credentials)
                        .getBytes(StandardCharsets.UTF_8);
                String path = "secrets/" + safePathSegment(record.getConnectionId())
                        + "/credentials.properties";
                try {
                    writeEntry(zip, counting, path, bytes);
                    files.add(path);
                } finally {
                    Arrays.fill(bytes, (byte) 0);
                    credentials.clear();
                }
            }
            return files;
        } finally {
            resolvedFields.clear();
        }
    }

    private ResolvedSelection deduplicatedSelection(
            ResolvedSelection source,
            InfrastructureConnectionDeduplicator.Result result) {
        Map<String, SourceLocator> locators = new LinkedHashMap<>();
        for (InfrastructureConnectionVO record : result.getRecords()) {
            locators.put(record.getConnectionId(),
                    source.getLocators().get(record.getConnectionId()));
        }
        return ResolvedSelection.ready(result.getRecords(), locators);
    }

    private void writeEntry(
            ZipOutputStream zip, CountingState counting, String path, byte[] bytes) {
        counting.reserve(bytes.length);
        try {
            zip.putNextEntry(new ZipEntry(path));
            zip.write(bytes);
            zip.closeEntry();
        } catch (IOException exception) {
            throw new ExportWriteException(exception);
        }
    }

    private void writeManifestEntry(ZipOutputStream zip, byte[] bytes) {
        try {
            zip.putNextEntry(new ZipEntry("manifest.json"));
            zip.write(bytes);
            zip.closeEntry();
        } catch (IOException exception) {
            throw new ExportWriteException(exception);
        }
    }

    private byte[] manifestBytes(
            String receiptId,
            String snapshotVersion,
            String digest,
            List<InfrastructureExportManifestVO.Item> items,
            Map<String, Integer> counts) {
        try {
            return objectMapper.writeValueAsBytes(new InfrastructureExportManifestVO(
                    receiptId, snapshotVersion, digest, items, counts));
        } catch (JsonProcessingException exception) {
            throw new BizException("生成安全导出清单失败");
        }
    }

    private InfrastructureExportConfirmationService.Binding confirmationBinding(
            InfraUser user,
            String digest,
            String snapshotVersion,
            List<InfrastructureTemplateKey> keys,
            boolean productionReadOnly) {
        return InfrastructureExportConfirmationService.Binding.builder()
                .userId(actorId(user))
                .selectionDigest(digest)
                .snapshotVersion(snapshotVersion)
                .formats(selectionResolver.formatKeys(keys))
                .productionReadOnly(productionReadOnly)
                .build();
    }

    private String actorId(InfraUser user) {
        if (user == null || user.getId() == null) {
            return "";
        }
        return String.valueOf(user.getId());
    }

    private Map<String, Integer> countCategories(
            List<InfrastructureExportPreflightItemVO> items) {
        Map<String, Integer> counts = emptyPreflightCounts();
        for (InfrastructureExportPreflightItemVO item : items) {
            increment(counts, item.getCategory());
        }
        return counts;
    }

    private Map<String, Integer> emptyPreflightCounts() {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (String category : PREFLIGHT_CATEGORIES) {
            counts.put(category, 0);
        }
        return counts;
    }

    private void increment(Map<String, Integer> counts, String key) {
        counts.put(key, count(counts, key) + 1);
    }

    private int count(Map<String, Integer> counts, String key) {
        Integer value = counts.get(key);
        return value == null ? 0 : value;
    }

    private boolean isBlocked(String category) {
        return FORMAT_UNSUPPORTED.equals(category)
                || PARSE_FAILED.equals(category)
                || PERMISSION_DENIED.equals(category);
    }

    /**
     * SAFE-06/SAFE-10: production credential files require a fresh
     * PROVEN_OBSERVE_ONLY proof. Blocked rows surface in the manifest as
     * FAILED with reason PROD_HANDOFF_BLOCKED and are never silently
     * included; a missing proof service keeps the gate fail-closed.
     */
    private void requireProdHandoffProof(InfrastructureConnectionVO record) {
        if (!isProductionEnvironment(record.getEnvironment())) {
            return;
        }
        // 只读标注直通（20260921 裁决）：分类层发 PROD_READ_ONLY_ANNOTATED 时已经
        // 用带账号的证明裁决过写红线（遗留无账号 RW 行降级、账号不匹配降级），
        // 交付面收敛为只读制品，此处直接放行，无需新鲜 OBSERVE_ONLY 证明。
        if ("PROD_READ_ONLY_ANNOTATED".equals(record.getCredentialHandoffProfile())) {
            return;
        }
        Instant now = Instant.now();
        PermissionProofFact proof = permissionProofService == null ? null
                : permissionProofService.currentProof(
                        record.getConnectionId(), "PROD", now);
        if (proof == null
                || !PermissionProofFact.PROVEN_OBSERVE_ONLY.equals(proof.getProofStatus())
                || proof.isExpired(now)) {
            throw new RecordExportException("PROD_HANDOFF_BLOCKED");
        }
    }

    private boolean isProductionEnvironment(String environment) {
        String value = environment == null ? ""
                : environment.trim().toUpperCase(Locale.ROOT);
        return "PRD".equals(value) || "PROD".equals(value) || "PRODUCTION".equals(value);
    }

    /**
     * SAFE-12: each per-record credential-file decision (allow and deny)
     * leaves one audit row alongside the batch summary — never secret bodies.
     */
    private void recordHandoffDecision(InfraUser user,
                                       InfrastructureConnectionVO record,
                                       boolean allowed,
                                       String reasonCode) {
        auditService.recordHandoff(user, "导出凭据文件",
                record.getConnectionId(), record.getEnvironment(),
                record.getProductType(), "CREDENTIAL_FILE",
                record.getCredentialHandoffProfile(), allowed, reasonCode);
    }

    private String safeFailureReason(RuntimeException exception) {
        if (exception instanceof RecordExportException
                && ((RecordExportException) exception).reasonCode != null) {
            return ((RecordExportException) exception).reasonCode;
        }
        return EXPORT_RECORD_FAILED;
    }

    private void configureResponse(HttpServletResponse response, String receiptId) {
        response.setStatus(HttpServletResponse.SC_OK);
        response.setContentType("application/zip");
        response.setHeader("Content-Disposition",
                "attachment; filename=infrastructure-export.zip");
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("Pragma", "no-cache");
        response.setHeader("X-Infrastructure-Audit-Receipt", receiptId);
    }

    private void requireRecordLimit(int size) {
        int limit = properties.getExport().getMaxRecords();
        if (limit < 1 || size > limit) {
            throw new BizException("批量导出记录数超过限制");
        }
    }

    private long maxBytes() {
        long value = properties.getExport().getMaxBytes();
        if (value < 1024L) {
            throw new BizException("批量导出大小限制配置无效");
        }
        return value;
    }

    private String templateRoot(InfrastructureTemplateKey key) {
        if ("SPRING_BOOT".equals(key.getStack())) {
            return "applications";
        }
        if ("NACOS".equals(key.getProductType()) && "NATIVE".equals(key.getStack())) {
            return "nacos";
        }
        return "tools";
    }

    private String safePathSegment(String value) {
        String safe = value == null ? "item" : value.replaceAll("[^A-Za-z0-9._-]", "_");
        while (safe.contains("..")) {
            safe = safe.replace("..", "_");
        }
        while (safe.startsWith(".")) {
            safe = "_" + safe.substring(1);
        }
        if (safe.isEmpty()) {
            safe = "item";
        }
        return safe.length() <= 100 ? safe : safe.substring(0, 100);
    }

    private String safeApplicationName(InfrastructureConnectionVO record) {
        String value = valueOrDefault(record.getDisplayName(), record.getConnectionId());
        String safe = value.toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9._-]", "-");
        return safe.isEmpty() ? "application" : safe;
    }

    private String safeProfile(String environment) {
        String safe = environment == null ? "dev"
                : environment.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_-]", "");
        return safe.isEmpty() ? "dev" : safe;
    }

    private String valueOrDefault(String value, String fallback) {
        return value == null || value.trim().isEmpty() ? fallback : value;
    }

    private static final class CountingState {
        private final long maxBytes;
        private long bytes;

        private CountingState(long maxBytes) {
            this.maxBytes = maxBytes;
        }

        private void reserve(int length) {
            if (length < 0 || bytes > maxBytes - length) {
                throw new RecordExportException("EXPORT_SIZE_LIMIT_EXCEEDED");
            }
            bytes += length;
        }
    }

    private static final class RecordExportException extends RuntimeException {
        private final String reasonCode;

        private RecordExportException(String reasonCode) {
            super(reasonCode);
            this.reasonCode = reasonCode;
        }
    }

    private static final class ExportWriteException extends RuntimeException {
        private ExportWriteException(IOException cause) {
            super(cause);
        }
    }
}
