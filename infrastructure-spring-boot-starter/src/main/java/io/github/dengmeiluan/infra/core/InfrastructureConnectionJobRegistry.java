package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.common.BizException;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionJobVO;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class InfrastructureConnectionJobRegistry {

    private static final String JOB_NOT_FOUND = "JOB_NOT_FOUND";

    private final Map<String, JobState> jobs = new ConcurrentHashMap<>();
    private final Clock clock;
    private final InfrastructureModuleProperties properties;

    public InfrastructureConnectionJobRegistry(
            Clock clock, InfrastructureModuleProperties properties) {
        this.clock = clock;
        this.properties = properties;
    }

    InfrastructureConnectionJobVO create(
            String requestId, String action, Long ownerUserId,
            int total, String auditReceiptId) {
        prune();
        if (ownerUserId == null || jobs.size() >= maxJobs()) {
            throw new BizException("JOB_CAPACITY_EXCEEDED");
        }
        String jobId = "infra-job-" + UUID.randomUUID().toString().replace("-", "");
        JobState state = new JobState(
                jobId, requestId, action, ownerUserId,
                Math.max(0, total), auditReceiptId, clock.instant());
        jobs.put(jobId, state);
        return state.snapshot();
    }

    InfrastructureConnectionJobVO requireOwned(String jobId, Long ownerUserId) {
        prune();
        JobState state = jobs.get(jobId);
        if (state == null || !state.ownerUserId.equals(ownerUserId)) {
            throw new BizException(JOB_NOT_FOUND);
        }
        return state.snapshot();
    }

    InfrastructureConnectionJobVO cancel(String jobId, Long ownerUserId) {
        JobState state = requireState(jobId, ownerUserId);
        synchronized (state) {
            if (!state.isTerminal()) {
                state.cancelRequested = true;
                state.status = "CANCELLING";
            }
            return state.snapshot();
        }
    }

    boolean markRunning(String jobId, Long ownerUserId) {
        JobState state = requireState(jobId, ownerUserId);
        synchronized (state) {
            if (state.cancelRequested) {
                return false;
            }
            state.status = "RUNNING";
            return true;
        }
    }

    boolean isCancellationRequested(String jobId, Long ownerUserId) {
        JobState state = requireState(jobId, ownerUserId);
        return state.cancelRequested;
    }

    InfrastructureConnectionJobVO progress(
            String jobId, Long ownerUserId, int completed) {
        JobState state = requireState(jobId, ownerUserId);
        synchronized (state) {
            state.completed = Math.max(state.completed, Math.min(completed, state.total));
            return state.snapshot();
        }
    }

    InfrastructureConnectionJobVO updateTotal(
            String jobId, Long ownerUserId, int total) {
        JobState state = requireState(jobId, ownerUserId);
        synchronized (state) {
            int safeTotal = Math.max(0, total);
            if (safeTotal < state.completed) {
                throw new BizException("JOB_TOTAL_INVALID");
            }
            state.total = safeTotal;
            return state.snapshot();
        }
    }

    InfrastructureConnectionJobVO complete(String jobId, Long ownerUserId) {
        return terminal(jobId, ownerUserId, "COMPLETED", null);
    }

    InfrastructureConnectionJobVO fail(
            String jobId, Long ownerUserId, String reasonCode) {
        return terminal(jobId, ownerUserId, "FAILED", reasonCode);
    }

    InfrastructureConnectionJobVO cancelled(String jobId, Long ownerUserId) {
        return terminal(jobId, ownerUserId, "CANCELLED", "JOB_CANCELLED");
    }

    InfrastructureConnectionJobVO partial(
            String jobId, Long ownerUserId, String reasonCode) {
        return terminal(jobId, ownerUserId, "PARTIAL", reasonCode);
    }

    private InfrastructureConnectionJobVO terminal(
            String jobId, Long ownerUserId, String status, String reasonCode) {
        JobState state = requireState(jobId, ownerUserId);
        synchronized (state) {
            state.status = status;
            state.reasonCode = reasonCode;
            state.completedAt = clock.instant();
            return state.snapshot();
        }
    }

    private JobState requireState(String jobId, Long ownerUserId) {
        prune();
        JobState state = jobs.get(jobId);
        if (state == null || !state.ownerUserId.equals(ownerUserId)) {
            throw new BizException(JOB_NOT_FOUND);
        }
        return state;
    }

    private void prune() {
        Instant cutoff = clock.instant().minusSeconds(retentionSeconds());
        for (Map.Entry<String, JobState> entry : jobs.entrySet()) {
            JobState state = entry.getValue();
            Instant completedAt = state.completedAt;
            if (completedAt != null && completedAt.isBefore(cutoff)) {
                jobs.remove(entry.getKey(), state);
            }
        }
    }

    private int maxJobs() {
        int value = properties.getJobs().getMaxJobs();
        if (value < 1 || value > 1000) {
            throw new BizException("JOB_LIMIT_INVALID");
        }
        return value;
    }

    private int retentionSeconds() {
        int value = properties.getJobs().getRetentionSeconds();
        if (value < 30 || value > 3600) {
            throw new BizException("JOB_RETENTION_INVALID");
        }
        return value;
    }

    private static final class JobState {
        private final String jobId;
        private final String requestId;
        private final String action;
        private final Long ownerUserId;
        private volatile int total;
        private final String auditReceiptId;
        private final Instant startedAt;
        private volatile String status = "QUEUED";
        private volatile Instant completedAt;
        private volatile int completed;
        private volatile String reasonCode;
        private volatile boolean cancelRequested;

        private JobState(String jobId,
                         String requestId,
                         String action,
                         Long ownerUserId,
                         int total,
                         String auditReceiptId,
                         Instant startedAt) {
            this.jobId = jobId;
            this.requestId = requestId;
            this.action = action;
            this.ownerUserId = ownerUserId;
            this.total = total;
            this.auditReceiptId = auditReceiptId;
            this.startedAt = startedAt;
        }

        private boolean isTerminal() {
            return "COMPLETED".equals(status)
                    || "PARTIAL".equals(status)
                    || "FAILED".equals(status)
                    || "CANCELLED".equals(status);
        }

        private InfrastructureConnectionJobVO snapshot() {
            return new InfrastructureConnectionJobVO(
                    jobId, requestId, action, status, startedAt, completedAt,
                    completed, total, reasonCode, auditReceiptId);
        }
    }
}
