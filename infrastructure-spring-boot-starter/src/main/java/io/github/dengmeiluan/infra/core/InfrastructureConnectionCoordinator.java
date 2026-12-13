package io.github.dengmeiluan.infra.core;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.common.BizException;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery;
import io.github.dengmeiluan.infra.dto.InfrastructureBatchSelectionRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureExportPreflightRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureResourceRefreshRequest;
import io.github.dengmeiluan.infra.spi.InfraUser;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionService;
import io.github.dengmeiluan.infra.core.InfrastructureResourceLocatorService;
import io.github.dengmeiluan.infra.catalog.InfrastructureAccessScope;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceRefreshProgress;
import io.github.dengmeiluan.infra.core.InfrastructureBatchSelectionResolver.ResolvedSelection;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.model.SourceLocator;
import io.github.dengmeiluan.infra.security.InfrastructurePermissionProofService;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionJobVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionProgressVO;
import io.github.dengmeiluan.infra.vo.InfrastructureExportPreflightVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceRefreshVO;
import io.github.dengmeiluan.infra.web.sse.InfrastructureStatusSseHub;
import io.github.dengmeiluan.infra.web.ws.InfraEventMessage;
import io.github.dengmeiluan.infra.web.ws.InfraEventType;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;

@Component
public class InfrastructureConnectionCoordinator {

    private static final List<String> REFRESH_STAGES = Collections.unmodifiableList(
            Arrays.asList("DISCOVER_SOURCES", "LOAD_COORDINATES", "READ_CONTENT",
                    "PARSE_AND_CLASSIFY", "BUILD_SNAPSHOT"));

    private final InfrastructureConnectionService connectionService;
    private final InfrastructureResourceLocatorService resourceLocatorService;
    private final InfrastructureBatchExportService exportService;
    private final InfrastructureBatchSelectionResolver selectionResolver;
    private final InfrastructureConnectionResolver connectionResolver;
    private final InfrastructureConnectionVerificationRegistry verificationRegistry;
    private final InfrastructureVerificationAuditService verificationAuditService;
    @Autowired(required = false)
    private InfrastructurePermissionProofService permissionProofService;
    @Autowired(required = false)
    private InfrastructureStatusSseHub statusSseHub;
    private final InfrastructureConnectionSnapshotCache snapshotCache;
    private final InfrastructureConnectionJobRegistry jobs;
    private final Executor executor;
    private final ExecutorService verificationExecutor;
    private final InfrastructureModuleProperties properties;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    @Autowired
    public InfrastructureConnectionCoordinator(
            InfrastructureConnectionService connectionService,
            InfrastructureResourceLocatorService resourceLocatorService,
            InfrastructureBatchExportService exportService,
            InfrastructureBatchSelectionResolver selectionResolver,
            InfrastructureConnectionResolver connectionResolver,
            InfrastructureConnectionVerificationRegistry verificationRegistry,
            InfrastructureConnectionSnapshotCache snapshotCache,
            InfrastructureConnectionJobRegistry jobs,
            @Qualifier("infrastructureJobExecutor") Executor executor,
            @Qualifier("infrastructureVerificationExecutor") ExecutorService verificationExecutor,
            InfrastructureModuleProperties properties,
            ObjectMapper objectMapper,
            Clock clock,
            InfrastructureVerificationAuditService verificationAuditService) {
        this.connectionService = connectionService;
        this.resourceLocatorService = resourceLocatorService;
        this.exportService = exportService;
        this.selectionResolver = selectionResolver;
        this.connectionResolver = connectionResolver;
        this.verificationRegistry = verificationRegistry;
        this.verificationAuditService = verificationAuditService;
        this.snapshotCache = snapshotCache;
        this.jobs = jobs;
        this.executor = executor;
        this.verificationExecutor = verificationExecutor;
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.clock = clock;
        verificationConcurrency();
        operationTimeoutSeconds();
        maxSelectedRecords();
    }

    InfrastructureConnectionCoordinator(
            InfrastructureConnectionService connectionService,
            InfrastructureResourceLocatorService resourceLocatorService,
            InfrastructureBatchExportService exportService,
            InfrastructureBatchSelectionResolver selectionResolver,
            InfrastructureConnectionResolver connectionResolver,
            InfrastructureConnectionVerificationRegistry verificationRegistry,
            InfrastructureConnectionSnapshotCache snapshotCache,
            InfrastructureConnectionJobRegistry jobs,
            Executor executor,
            ExecutorService verificationExecutor,
            InfrastructureModuleProperties properties,
            ObjectMapper objectMapper,
            Clock clock) {
        this(connectionService, resourceLocatorService, exportService, selectionResolver,
                connectionResolver, verificationRegistry, snapshotCache, jobs, executor,
                verificationExecutor, properties, objectMapper, clock, null);
    }

    InfrastructureConnectionCoordinator(
            InfrastructureConnectionService connectionService,
            InfrastructureResourceLocatorService resourceLocatorService,
            InfrastructureBatchExportService exportService,
            InfrastructureConnectionJobRegistry jobs,
            Executor executor,
            ObjectMapper objectMapper,
            Clock clock) {
        this.connectionService = connectionService;
        this.resourceLocatorService = resourceLocatorService;
        this.exportService = exportService;
        this.selectionResolver = null;
        this.connectionResolver = null;
        this.verificationRegistry = null;
        this.verificationAuditService = null;
        this.snapshotCache = null;
        this.jobs = jobs;
        this.executor = executor;
        this.verificationExecutor = null;
        this.properties = null;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    public InfrastructureConnectionJobVO startRefresh(
            String requestId,
            Map<String, Object> payload,
            Long ownerUserId,
            String auditReceiptId,
            Consumer<InfrastructureConnectionProgressVO> progressSink) {
        InfrastructureConnectionQuery query = objectMapper.convertValue(
                payload == null ? Collections.emptyMap() : payload,
                InfrastructureConnectionQuery.class);
        InfrastructureConnectionJobVO accepted = jobs.create(
                requestId, "REFRESH", ownerUserId,
                REFRESH_STAGES.size(), auditReceiptId);
        executor.execute(() -> runRefresh(accepted, ownerUserId, query, progressSink));
        return jobs.requireOwned(accepted.getJobId(), ownerUserId);
    }

    public InfrastructureConnectionJobVO startVerification(
            String requestId,
            Map<String, Object> payload,
            Long ownerUserId,
            String auditReceiptId,
            Consumer<InfrastructureConnectionProgressVO> progressSink) {
        requireVerificationDependencies();
        InfrastructureBatchSelectionRequest selection = selection(payload);
        ResolvedSelection resolved = selectionResolver.resolve(selection);
        if (resolved.isSnapshotChanged()) {
            throw new BizException("SNAPSHOT_CHANGED");
        }
        ResolvedSelection verificationSelection = verificationEligibleSelection(resolved);
        if (verificationSelection.getRecords().isEmpty()) {
            throw new BizException("VERIFICATION_SELECTION_NOT_ELIGIBLE");
        }
        if (verificationSelection.getRecords().size() > maxSelectedRecords()) {
            throw new BizException("VERIFICATION_SELECTION_LIMIT_EXCEEDED");
        }
        InfrastructureConnectionJobVO accepted = jobs.create(
                requestId, "VERIFY", ownerUserId,
                verificationSelection.getRecords().size(), auditReceiptId);
        executor.execute(() -> runVerification(
                accepted, ownerUserId, selection.getSnapshotVersion(),
                verificationSelection, progressSink));
        return jobs.requireOwned(accepted.getJobId(), ownerUserId);
    }

    /**
     * 单连接**同步**只读校验（2026-11-25，MCP {@code infra_connections.verify}）。
     *
     * <p>为什么不是复用 {@link #startVerification} 的作业链：那是 WS 的「批量 + 进度推送 +
     * 可取消」，依赖 ownerUserId 与作业表；MCP 侧已有的软预算是「2s 内同步作答，超时由
     * handler 转 ASYNC_ACCEPTED + tasks/get 续传」，单连接走同步更简单，也不需要伪造作业。
     * 结论仍经 {@code snapshotCache.updateVerification} 回写记录表与投影——与页面校验同源。</p>
     *
     * <p>生产/未知环境由调用方（MCP invoker）先行拒绝；本方法只负责「解析→探针→回写」，
     * 探针本身是只读的（连接 + 读元数据，不写任何中间件）。</p>
     */
    public ConnectionVerificationResult verifySingle(
            String requestId, String connectionId, String snapshotVersion) {
        requireVerificationDependencies();
        if (snapshotVersion == null || snapshotVersion.trim().isEmpty()) {
            throw new BizException("SNAPSHOT_CHANGED");
        }
        InfrastructureBatchSelectionRequest selection = new InfrastructureBatchSelectionRequest();
        selection.setSelectionMode(InfrastructureBatchSelectionRequest.SelectionMode.EXPLICIT_IDS);
        selection.setConnectionIds(Collections.singletonList(connectionId));
        selection.setSnapshotVersion(snapshotVersion);
        ResolvedSelection resolved = selectionResolver.resolve(selection);
        if (resolved.isSnapshotChanged()) {
            throw new BizException("SNAPSHOT_CHANGED");
        }
        ResolvedSelection eligible = verificationEligibleSelection(resolved);
        SourceLocator locator = eligible.getLocators().get(connectionId);
        if (eligible.getRecords().isEmpty() || locator == null) {
            throw new BizException("VERIFICATION_SELECTION_NOT_ELIGIBLE");
        }
        ConnectionVerificationContext context = new ConnectionVerificationContext(
                requestId, "mcp-verify-" + connectionId,
                clock.instant().plusSeconds(operationTimeoutSeconds()),
                () -> false, clock);
        ConnectionVerificationResult result;
        try {
            result = connectionResolver.withResolvedConnection(locator,
                    resolvedConnection -> verificationRegistry.verify(resolvedConnection, context));
        } catch (RuntimeException exception) {
            result = safeFailure(context, "NOT_VERIFIED", "VERIFICATION_EXECUTION_FAILED",
                    "Read-only verification could not complete");
        }
        if (result == null) {
            result = safeFailure(context, "NOT_VERIFIED", "VERIFICATION_EXECUTION_FAILED",
                    "Read-only verification returned no result");
        }
        snapshotCache.updateVerification(snapshotVersion, connectionId, result, clock.instant());
        publishConnectionUpdated("VERIFY_SINGLE", snapshotVersion, connectionId, result.getConnectivityStatus());
        return result;
    }

    private ResolvedSelection verificationEligibleSelection(ResolvedSelection selection) {
        List<InfrastructureConnectionVO> records = new ArrayList<>();
        Map<String, SourceLocator> locators = new LinkedHashMap<>();
        for (InfrastructureConnectionVO record : selection.getRecords()) {
            if (!InfrastructureConnectionVerificationEligibility.isEligible(record)) {
                continue;
            }
            SourceLocator locator = selection.getLocators().get(record.getConnectionId());
            if (locator == null) {
                return ResolvedSelection.changed();
            }
            records.add(record);
            locators.put(record.getConnectionId(), locator);
        }
        return ResolvedSelection.ready(records, locators);
    }

    public InfrastructureConnectionJobVO startResourceRefresh(
            String requestId,
            Map<String, Object> payload,
            Long ownerUserId,
            String auditReceiptId,
            Consumer<InfrastructureConnectionProgressVO> progressSink) {
        InfrastructureResourceRefreshRequest request = objectMapper.convertValue(
                payload == null ? Collections.emptyMap() : payload,
                InfrastructureResourceRefreshRequest.class);
        InfrastructureConnectionJobVO accepted = jobs.create(
                requestId, "RESOURCE_REFRESH", ownerUserId, 0, auditReceiptId);
        executor.execute(() -> runResourceRefresh(
                accepted, ownerUserId, request, progressSink));
        return jobs.requireOwned(accepted.getJobId(), ownerUserId);
    }

    public InfrastructureExportPreflightVO preflight(
            String requestId, Map<String, Object> payload, InfraUser user) {
        InfrastructureExportPreflightRequest request = objectMapper.convertValue(
                payload == null ? Collections.emptyMap() : payload,
                InfrastructureExportPreflightRequest.class);
        request.setRequestId(requestId);
        return exportService.preflight(request, user);
    }

    public InfrastructureConnectionJobVO cancel(String jobId, Long ownerUserId) {
        if (jobId == null || jobId.trim().isEmpty()) {
            throw new BizException("JOB_ID_REQUIRED");
        }
        return jobs.cancel(jobId.trim(), ownerUserId);
    }

    public InfrastructureConnectionJobVO jobStatus(String jobId, Long ownerUserId) {
        if (jobId == null || jobId.trim().isEmpty()) {
            throw new BizException("JOB_ID_REQUIRED");
        }
        return jobs.requireOwned(jobId.trim(), ownerUserId);
    }

    private void runRefresh(
            InfrastructureConnectionJobVO accepted,
            Long ownerUserId,
            InfrastructureConnectionQuery query,
            Consumer<InfrastructureConnectionProgressVO> progressSink) {
        Instant started = clock.instant();
        String jobId = accepted.getJobId();
        try {
            if (!jobs.markRunning(jobId, ownerUserId)) {
                cancelJob(accepted, ownerUserId, progressSink, started, 0);
                return;
            }
            for (int index = 0; index < REFRESH_STAGES.size(); index++) {
                if (jobs.isCancellationRequested(jobId, ownerUserId)) {
                    cancelJob(accepted, ownerUserId, progressSink, started, index);
                    return;
                }
                String stage = REFRESH_STAGES.get(index);
                if ("PARSE_AND_CLASSIFY".equals(stage)) {
                    connectionService.refresh(query, sourceProgress ->
                            progressSink.accept(sourceProgress(
                                    accepted, sourceProgress, started)));
                }
                InfrastructureConnectionJobVO current = jobs.progress(
                        jobId, ownerUserId, index + 1);
                progressSink.accept(progress(current, stage, "COMPLETED",
                        elapsed(started), null, progressMessage(stage)));
            }
            jobs.complete(jobId, ownerUserId);
            publishConnectionUpdated("REFRESH_COMPLETED", null, null, "COMPLETED");
        } catch (RuntimeException exception) {
            InfrastructureConnectionJobVO failed = jobs.fail(
                    jobId, ownerUserId, "REFRESH_FAILED");
            progressSink.accept(progress(failed, currentStage(failed.getCompleted()),
                    "FAILED", elapsed(started), "REFRESH_FAILED",
                    "Refresh stopped; the last safe snapshot remains available"));
        }
    }

    private void runVerification(
            InfrastructureConnectionJobVO accepted,
            Long ownerUserId,
            String snapshotVersion,
            ResolvedSelection selection,
            Consumer<InfrastructureConnectionProgressVO> progressSink) {
        Instant started = clock.instant();
        String jobId = accepted.getJobId();
        try {
            if (!jobs.markRunning(jobId, ownerUserId)) {
                cancelVerification(accepted, ownerUserId, progressSink, started);
                return;
            }
            List<InfrastructureConnectionVO> records = selection.getRecords();
            int concurrency = verificationConcurrency();
            int completed = 0;
            for (int offset = 0; offset < records.size(); offset += concurrency) {
                if (jobs.isCancellationRequested(jobId, ownerUserId)) {
                    cancelVerification(accepted, ownerUserId, progressSink, started);
                    return;
                }
                int end = Math.min(records.size(), offset + concurrency);
                List<VerificationTask> tasks = new ArrayList<>();
                for (int index = offset; index < end; index++) {
                    InfrastructureConnectionVO record = records.get(index);
                    SourceLocator locator = selection.getLocators().get(record.getConnectionId());
                    if (locator == null) {
                        throw new BizException("SNAPSHOT_CHANGED");
                    }
                    Instant deadline = clock.instant().plusSeconds(operationTimeoutSeconds());
                    Future<ConnectionVerificationResult> future = verificationExecutor.submit(
                            () -> verifyOne(accepted, ownerUserId, locator, deadline));
                    tasks.add(new VerificationTask(record, locator, future, deadline));
                }
                for (VerificationTask task : tasks) {
                    ConnectionVerificationResult result = awaitVerification(
                            accepted, ownerUserId, task);
                    if ("JOB_CANCELLED".equals(result.getReasonCode())) {
                        cancelTasks(tasks);
                        cancelVerification(accepted, ownerUserId, progressSink, started);
                        return;
                    }
                    snapshotCache.updateVerification(
                            snapshotVersion, task.record.getConnectionId(), result,
                            clock.instant());
                    recordCompletedVerification(task, result, jobId, ownerUserId);
                    markReachableProof(task, result);
                    InfrastructureConnectionJobVO current = jobs.progress(
                            jobId, ownerUserId, ++completed);
                    progressSink.accept(verificationProgress(
                            current, task.record, result, started));
                }
            }
            InfrastructureConnectionJobVO completedJob = jobs.complete(jobId, ownerUserId);
            progressSink.accept(progress(completedJob, "VERIFY", "COMPLETED",
                    elapsed(started), null, "Read-only verification completed"));
            publishConnectionUpdated("VERIFY_COMPLETED", snapshotVersion, null, "COMPLETED");
        } catch (RuntimeException exception) {
            InfrastructureConnectionJobVO failed = jobs.fail(
                    jobId, ownerUserId, "VERIFICATION_FAILED");
            progressSink.accept(progress(failed, "VERIFY", "FAILED",
                    elapsed(started), "VERIFICATION_FAILED",
                    "Read-only verification stopped; the safe snapshot remains available"));
        }
    }

    private void runResourceRefresh(
            InfrastructureConnectionJobVO accepted,
            Long ownerUserId,
            InfrastructureResourceRefreshRequest request,
            Consumer<InfrastructureConnectionProgressVO> progressSink) {
        Instant started = clock.instant();
        String jobId = accepted.getJobId();
        try {
            if (!jobs.markRunning(jobId, ownerUserId)) {
                cancelResourceRefresh(accepted, ownerUserId, progressSink, started);
                return;
            }
            InfrastructureResourceRefreshVO result = resourceLocatorService.refresh(
                    request, new InfrastructureAccessScope(true, true),
                    sourceProgress -> {
                        jobs.updateTotal(jobId, ownerUserId, sourceProgress.getTotal());
                        if ("SCAN_SOURCE".equals(sourceProgress.getStage())
                                && sourceProgress.getSourceKey() != null
                                && !"RUNNING".equals(sourceProgress.getStatus())) {
                            jobs.progress(jobId, ownerUserId,
                                    sourceProgress.getCompleted());
                        }
                        progressSink.accept(resourceProgress(
                                accepted, sourceProgress, started));
                    },
                    () -> jobs.isCancellationRequested(jobId, ownerUserId));
            finishResourceRefresh(
                    accepted, ownerUserId, result, progressSink, started);
        } catch (RuntimeException exception) {
            if (jobs.isCancellationRequested(jobId, ownerUserId)) {
                cancelResourceRefresh(accepted, ownerUserId, progressSink, started);
                return;
            }
            String reasonCode = exception instanceof InfrastructureCatalogException
                    ? ((InfrastructureCatalogException) exception).getErrorCode().name()
                    : "RESOURCE_REFRESH_FAILED";
            InfrastructureConnectionJobVO failed = jobs.fail(
                    jobId, ownerUserId, reasonCode);
            progressSink.accept(progress(
                    failed, "RESOURCE_REFRESH", "FAILED", elapsed(started),
                    reasonCode, "Resource refresh stopped; existing catalog remains available"));
        }
    }

    private void finishResourceRefresh(
            InfrastructureConnectionJobVO accepted,
            Long ownerUserId,
            InfrastructureResourceRefreshVO result,
            Consumer<InfrastructureConnectionProgressVO> progressSink,
            Instant started) {
        if (result == null) {
            throw new BizException("RESOURCE_REFRESH_FAILED");
        }
        jobs.updateTotal(accepted.getJobId(), ownerUserId, result.getSourceCount());
        jobs.progress(accepted.getJobId(), ownerUserId,
                result.getSuccessCount() + result.getFailedCount());
        if ("CANCELLED".equals(result.getStatus())) {
            cancelResourceRefresh(accepted, ownerUserId, progressSink, started);
            return;
        }
        String reasonCode = result.getErrorCode() == null
                ? null : result.getErrorCode().name();
        InfrastructureConnectionJobVO terminal;
        String terminalStatus;
        if ("SUCCESS".equals(result.getStatus())) {
            terminal = jobs.complete(accepted.getJobId(), ownerUserId);
            terminalStatus = "COMPLETED";
        } else if ("PARTIAL".equals(result.getStatus())) {
            terminal = jobs.partial(accepted.getJobId(), ownerUserId,
                    reasonCode == null ? "SOURCE_PARTIAL" : reasonCode);
            terminalStatus = "PARTIAL";
        } else {
            terminal = jobs.fail(accepted.getJobId(), ownerUserId,
                    reasonCode == null ? "RESOURCE_REFRESH_FAILED" : reasonCode);
            terminalStatus = "FAILED";
        }
        progressSink.accept(progress(
                terminal, "RESOURCE_REFRESH", terminalStatus,
                elapsed(started), terminal.getReasonCode(),
                "Resource refresh finished: " + result.getSuccessCount()
                        + " succeeded, " + result.getFailedCount() + " failed"));
    }

    private void cancelResourceRefresh(
            InfrastructureConnectionJobVO accepted,
            Long ownerUserId,
            Consumer<InfrastructureConnectionProgressVO> progressSink,
            Instant started) {
        InfrastructureConnectionJobVO cancelled = jobs.cancelled(
                accepted.getJobId(), ownerUserId);
        progressSink.accept(progress(
                cancelled, "RESOURCE_REFRESH", "CANCELLED", elapsed(started),
                "JOB_CANCELLED",
                "Resource refresh cancelled at a safe source boundary"));
    }

    private ConnectionVerificationResult verifyOne(
            InfrastructureConnectionJobVO accepted,
            Long ownerUserId,
            SourceLocator locator,
            Instant deadline) {
        ConnectionVerificationContext context = new ConnectionVerificationContext(
                accepted.getRequestId(), accepted.getJobId(), deadline,
                () -> jobs.isCancellationRequested(accepted.getJobId(), ownerUserId),
                clock);
        try {
            return connectionResolver.withResolvedConnection(locator,
                    resolved -> verificationRegistry.verify(resolved, context));
        } catch (RuntimeException exception) {
            return safeFailure(context, "NOT_VERIFIED", "VERIFICATION_EXECUTION_FAILED",
                    "Read-only verification could not complete");
        }
    }

    private ConnectionVerificationResult awaitVerification(
            InfrastructureConnectionJobVO accepted,
            Long ownerUserId,
            VerificationTask task) {
        while (true) {
            if (jobs.isCancellationRequested(accepted.getJobId(), ownerUserId)) {
                task.future.cancel(true);
                return safeFailure(
                        accepted, "NOT_VERIFIED", "JOB_CANCELLED",
                        "Verification was cancelled at a safe boundary");
            }
            long remaining = Math.max(0L, Duration.between(
                    clock.instant(), task.deadline).toMillis());
            if (remaining == 0L) {
                task.future.cancel(true);
                return safeFailure(
                        accepted, "NOT_VERIFIED", "JOB_TIMEOUT",
                        "Verification exceeded its deadline");
            }
            try {
                ConnectionVerificationResult result = task.future.get(
                        Math.min(remaining, 100L), TimeUnit.MILLISECONDS);
                return result == null
                        ? safeFailure(accepted, "NOT_VERIFIED", "VERIFICATION_EXECUTION_FAILED",
                        "Read-only verification returned no result")
                        : result;
            } catch (TimeoutException exception) {
                // Poll cancellation without extending the absolute deadline.
            } catch (CancellationException exception) {
                return safeFailure(
                        accepted, "NOT_VERIFIED", "JOB_CANCELLED",
                        "Verification was cancelled at a safe boundary");
            } catch (InterruptedException exception) {
                task.future.cancel(true);
                Thread.currentThread().interrupt();
                return safeFailure(
                        accepted, "NOT_VERIFIED", "JOB_CANCELLED",
                        "Verification was cancelled at a safe boundary");
            } catch (ExecutionException exception) {
                return safeFailure(
                        accepted, "NOT_VERIFIED", "VERIFICATION_EXECUTION_FAILED",
                        "Read-only verification could not complete");
            }
        }
    }

    /**
     * 三百批：只读连通探针成功（REACHABLE）后，对非 SQL 目录产品落
     * PROVEN_REACHABLE 可达性证明——此前非 SQL 中间件的 proof 永远停在
     * UNPROVEN，与「SQL 待扫描证明」混在同一分类产生误解（用户实报）。
     * 存储失败不改变验证结果本身。
     */
    private void markReachableProof(VerificationTask task, ConnectionVerificationResult result) {
        if (permissionProofService == null
                || !"REACHABLE".equals(result.getConnectivityStatus())) {
            return;
        }
        try {
            connectionResolver.withResolvedConnection(task.locator, resolved -> {
                permissionProofService.markReachableIfUnproven(resolved,
                        InfrastructurePermissionProofService.credentialDomainOf(
                                task.record.getEnvironment()));
                return null;
            });
        } catch (RuntimeException ignored) {
            // 可达性证明存储失败不改变验证结果。
        }
    }

    private void recordCompletedVerification(
            VerificationTask task,
            ConnectionVerificationResult result,
            String jobId,
            Long ownerUserId) {
        if (verificationAuditService == null
                || !result.isCompletedByVerifier()
                || !verificationAuditService.isPersistEligible(result)) {
            return;
        }
        try {
            connectionResolver.withResolvedConnection(task.locator, resolved -> {
                verificationAuditService.record(
                        resolved, task.record, result, jobId, ownerUserId);
                return null;
            });
        } catch (RuntimeException ignored) {
            // Failure to persist audit data must not change the live verification result.
        }
    }

    private InfrastructureConnectionProgressVO verificationProgress(
            InfrastructureConnectionJobVO job,
            InfrastructureConnectionVO record,
            ConnectionVerificationResult result,
            Instant started) {
        return new InfrastructureConnectionProgressVO(
                job.getRequestId(), job.getJobId(), "VERIFY",
                result.getConnectivityStatus(), job.getCompleted(), job.getTotal(),
                record.getConnectionId(), safeDisplayName(record), elapsed(started),
                result.getReasonCode(), result.getMessage());
    }

    private String safeDisplayName(InfrastructureConnectionVO record) {
        if (record.getDisplayName() != null && !record.getDisplayName().trim().isEmpty()) {
            return record.getDisplayName().trim();
        }
        return record.getProductType() + " / " + record.getInstanceName();
    }

    private void cancelTasks(List<VerificationTask> tasks) {
        for (VerificationTask task : tasks) {
            task.future.cancel(true);
        }
    }

    private void cancelVerification(
            InfrastructureConnectionJobVO accepted,
            Long ownerUserId,
            Consumer<InfrastructureConnectionProgressVO> progressSink,
            Instant started) {
        InfrastructureConnectionJobVO cancelled = jobs.cancelled(
                accepted.getJobId(), ownerUserId);
        progressSink.accept(progress(cancelled, "VERIFY", "CANCELLED",
                elapsed(started), "JOB_CANCELLED",
                "Verification cancelled; completed safe diagnostics remain available"));
    }

    private ConnectionVerificationResult safeFailure(
            ConnectionVerificationContext context,
            String status,
            String reasonCode,
            String message) {
        return ConnectionVerificationResult.builder()
                .connectivityStatus(status)
                .reasonCode(reasonCode)
                .verifiedAt(context.getClock().instant())
                .latencyMs(0L)
                .message(message)
                .build();
    }

    private ConnectionVerificationResult safeFailure(
            InfrastructureConnectionJobVO job,
            String status,
            String reasonCode,
            String message) {
        return ConnectionVerificationResult.builder()
                .connectivityStatus(status)
                .reasonCode(reasonCode)
                .verifiedAt(clock.instant())
                .latencyMs(0L)
                .message(message)
                .build();
    }

    private InfrastructureBatchSelectionRequest selection(Map<String, Object> payload) {
        if (payload == null || payload.size() != 1 || !payload.containsKey("selection")) {
            throw new BizException("VERIFICATION_REQUEST_INVALID");
        }
        return objectMapper.convertValue(
                payload.get("selection"), InfrastructureBatchSelectionRequest.class);
    }

    private void requireVerificationDependencies() {
        if (selectionResolver == null || connectionResolver == null
                || verificationRegistry == null || snapshotCache == null
                || verificationExecutor == null || properties == null) {
            throw new BizException("VERIFICATION_NOT_CONFIGURED");
        }
    }

    private int verificationConcurrency() {
        int value = properties.getVerification().getMaxConcurrency();
        if (value < 1 || value > 2) {
            throw new IllegalArgumentException(
                    "Infrastructure verification concurrency must be between 1 and 2");
        }
        return value;
    }

    private int operationTimeoutSeconds() {
        int value = properties.getVerification().getOperationTimeoutSeconds();
        if (value < 1 || value > 30) {
            throw new IllegalArgumentException(
                    "Infrastructure verification timeout must be between 1 and 30 seconds");
        }
        return value;
    }

    private int maxSelectedRecords() {
        int value = properties.getVerification().getMaxSelectedRecords();
        if (value < 1 || value > 1000) {
            throw new IllegalArgumentException(
                    "Infrastructure verification selection limit is invalid");
        }
        return value;
    }

    private static final class VerificationTask {
        private final InfrastructureConnectionVO record;
        private final SourceLocator locator;
        private final Future<ConnectionVerificationResult> future;
        private final Instant deadline;

        private VerificationTask(
                InfrastructureConnectionVO record,
                SourceLocator locator,
                Future<ConnectionVerificationResult> future,
                Instant deadline) {
            this.record = record;
            this.locator = locator;
            this.future = future;
            this.deadline = deadline;
        }
    }

    private void cancelJob(
            InfrastructureConnectionJobVO accepted,
            Long ownerUserId,
            Consumer<InfrastructureConnectionProgressVO> progressSink,
            Instant started,
            int completed) {
        jobs.progress(accepted.getJobId(), ownerUserId, completed);
        InfrastructureConnectionJobVO cancelled = jobs.cancelled(
                accepted.getJobId(), ownerUserId);
        progressSink.accept(progress(cancelled, currentStage(completed),
                "CANCELLED", elapsed(started), "JOB_CANCELLED",
                "Job cancelled; the last safe snapshot remains available"));
    }

    private InfrastructureConnectionProgressVO progress(
            InfrastructureConnectionJobVO job,
            String stage,
            String status,
            long elapsedMs,
            String reasonCode,
            String message) {
        return new InfrastructureConnectionProgressVO(
                job.getRequestId(), job.getJobId(), stage, status,
                job.getCompleted(), job.getTotal(), null, null,
                elapsedMs, reasonCode, message);
    }

    private InfrastructureConnectionProgressVO sourceProgress(
            InfrastructureConnectionJobVO job,
            InfrastructureConnectionRefreshProgress sourceProgress,
            Instant started) {
        return new InfrastructureConnectionProgressVO(
                job.getRequestId(), job.getJobId(), sourceProgress.getStage(),
                sourceProgress.getStatus(), sourceProgress.getCompleted(),
                sourceProgress.getTotal(), sourceProgress.getSourceKey(),
                sourceProgress.getSourceDisplayName(), elapsed(started),
                sourceProgress.getReasonCode(), sourceProgress.getMessage());
    }

    private InfrastructureConnectionProgressVO resourceProgress(
            InfrastructureConnectionJobVO job,
            InfrastructureResourceRefreshProgress sourceProgress,
            Instant started) {
        return new InfrastructureConnectionProgressVO(
                job.getRequestId(), job.getJobId(), sourceProgress.getStage(),
                sourceProgress.getStatus(), sourceProgress.getCompleted(),
                sourceProgress.getTotal(), sourceProgress.getSourceKey(),
                sourceProgress.getSourceDisplayName(), elapsed(started),
                sourceProgress.getReasonCode(), sourceProgress.getMessage(),
                sourceProgress.getProcessedResources(),
                sourceProgress.getTotalResources());
    }

    private long elapsed(Instant started) {
        return Math.max(0L, Duration.between(started, clock.instant()).toMillis());
    }

    private String currentStage(int completed) {
        int index = Math.max(0, Math.min(completed, REFRESH_STAGES.size() - 1));
        return REFRESH_STAGES.get(index);
    }

    public void setStatusSseHub(InfrastructureStatusSseHub statusSseHub) {
        this.statusSseHub = statusSseHub;
    }

    private void publishConnectionUpdated(
            String trigger, String snapshotVersion, String connectionId, String status) {
        if (statusSseHub == null) {
            return;
        }
        Map<String, Object> data = new LinkedHashMap<String, Object>();
        data.put("trigger", trigger);
        data.put("status", status);
        data.put("updatedAtEpochMs", Long.valueOf(System.currentTimeMillis()));
        if (snapshotVersion != null) {
            data.put("snapshotVersion", snapshotVersion);
        }
        if (connectionId != null) {
            data.put("connectionId", connectionId);
        }
        if (snapshotCache != null) {
            data.put("summary", snapshotCache.cachedSummary());
        }
        statusSseHub.publish(
                InfraEventType.INFRA_CONNECTION_UPDATED,
                new InfraEventMessage(InfraEventType.INFRA_CONNECTION_UPDATED, null, null, data));
    }

    private String progressMessage(String stage) {
        if ("DISCOVER_SOURCES".equals(stage)) {
            return "Allowed sources discovered";
        }
        if ("LOAD_COORDINATES".equals(stage)) {
            return "Safe source coordinates loaded";
        }
        if ("READ_CONTENT".equals(stage)) {
            return "Allowed source content read";
        }
        if ("PARSE_AND_CLASSIFY".equals(stage)) {
            return "Connections parsed and classified";
        }
        return "Safe snapshot published";
    }
}
