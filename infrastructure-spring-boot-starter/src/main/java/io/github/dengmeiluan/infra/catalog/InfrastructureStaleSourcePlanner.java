package io.github.dengmeiluan.infra.catalog;

import io.github.dengmeiluan.infra.entity.InfrastructureResourceScanState;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 陈旧来源选源（2026-11-25，2.0.159）。
 *
 * <p>用户口径：「每个可达的连接都要拿到最新最全的元数据，同时尽量少给中间件压力」。
 * 全量重扫是无差别压力，逐条单刷又答不了「到底哪条旧了」——这里把两件事接上：
 * 只挑元数据已过窗口（或从未成功）的来源，按「最旧优先」限量刷新。</p>
 *
 * <p>纯函数：不触达数据库/中间件，只做判定与排序，便于单测钉住语义：
 * <ul>
 *   <li>没有扫描状态行 = 从未扫描 → 陈旧（不是「刚扫过」）；</li>
 *   <li>{@code lastSuccessAt} 为空 = 从未成功 → 陈旧（年龄按 {@code lastAttemptAt} 计）；</li>
 *   <li>退避未到期（{@code nextAttemptAfter} 在未来）→ 跳过，不白打失败源；</li>
 *   <li>{@code onlySourceKeys} 非空 = 只看这些来源（其余不参与计数）。</li>
 * </ul>
 */
public final class InfrastructureStaleSourcePlanner {

    private InfrastructureStaleSourcePlanner() {
    }

    /** 一个陈旧候选：来源 + 年龄（null=从未扫描）+ 是否从未扫描。 */
    public static final class Candidate {
        private final InfrastructureSource source;
        private final Long ageSeconds;
        private final boolean neverScanned;

        Candidate(InfrastructureSource source, Long ageSeconds, boolean neverScanned) {
            this.source = source;
            this.ageSeconds = ageSeconds;
            this.neverScanned = neverScanned;
        }

        public InfrastructureSource getSource() {
            return source;
        }

        public Long getAgeSeconds() {
            return ageSeconds;
        }

        public boolean isNeverScanned() {
            return neverScanned;
        }
    }

    /** 选源结果：候选全集计数 + 截断标记 + 截断后的选中集。 */
    public static final class Plan {
        private final List<Candidate> selected;
        private final int candidateCount;
        private final int skippedFresh;
        private final int skippedBackoff;
        private final boolean truncated;

        Plan(List<Candidate> selected, int candidateCount, int skippedFresh,
             int skippedBackoff, boolean truncated) {
            this.selected = selected;
            this.candidateCount = candidateCount;
            this.skippedFresh = skippedFresh;
            this.skippedBackoff = skippedBackoff;
            this.truncated = truncated;
        }

        public List<Candidate> getSelected() {
            return selected;
        }

        public int getCandidateCount() {
            return candidateCount;
        }

        public int getSkippedFresh() {
            return skippedFresh;
        }

        public int getSkippedBackoff() {
            return skippedBackoff;
        }

        public boolean isTruncated() {
            return truncated;
        }
    }

    public static Plan plan(Collection<InfrastructureSource> discovered,
                            Map<String, InfrastructureResourceScanState> states,
                            LocalDateTime now,
                            int olderThanSeconds,
                            int maxSources,
                            Set<String> onlySourceKeys) {
        Map<String, InfrastructureResourceScanState> stateByKey = states == null
                ? Collections.<String, InfrastructureResourceScanState>emptyMap() : states;
        LocalDateTime referenceNow = now == null ? LocalDateTime.now() : now;
        long window = Math.max(0L, olderThanSeconds);
        int cap = Math.max(1, maxSources);

        List<Candidate> candidates = new ArrayList<Candidate>();
        int skippedFresh = 0;
        int skippedBackoff = 0;
        Map<String, Boolean> seen = new LinkedHashMap<String, Boolean>();
        if (discovered != null) {
            for (InfrastructureSource source : discovered) {
                if (source == null || source.getSourceKey() == null
                        || source.getSourceKey().trim().isEmpty()) {
                    continue;
                }
                if (seen.put(source.getSourceKey(), Boolean.TRUE) != null) {
                    continue;
                }
                if (onlySourceKeys != null && !onlySourceKeys.contains(source.getSourceKey())) {
                    continue;
                }
                InfrastructureResourceScanState state = stateByKey.get(source.getSourceKey());
                if (state != null && state.getNextAttemptAfter() != null
                        && state.getNextAttemptAfter().isAfter(referenceNow)) {
                    skippedBackoff += 1;
                    continue;
                }
                LocalDateTime reference = state == null ? null
                        : (state.getLastSuccessAt() != null
                                ? state.getLastSuccessAt() : state.getLastAttemptAt());
                if (state != null && state.getLastSuccessAt() != null && reference != null) {
                    long age = Math.max(0L, Duration.between(reference, referenceNow).getSeconds());
                    if (age <= window) {
                        skippedFresh += 1;
                        continue;
                    }
                    candidates.add(new Candidate(source, Long.valueOf(age), false));
                } else {
                    Long age = reference == null ? null : Long.valueOf(
                            Math.max(0L, Duration.between(reference, referenceNow).getSeconds()));
                    candidates.add(new Candidate(source, age, state == null));
                }
            }
        }
        Collections.sort(candidates, new Comparator<Candidate>() {
            @Override
            public int compare(Candidate left, Candidate right) {
                Long leftAge = left.getAgeSeconds();
                Long rightAge = right.getAgeSeconds();
                if (leftAge == null && rightAge == null) {
                    return left.getSource().getSourceKey()
                            .compareTo(right.getSource().getSourceKey());
                }
                if (leftAge == null) {
                    return -1;
                }
                if (rightAge == null) {
                    return 1;
                }
                int byAge = rightAge.compareTo(leftAge);
                return byAge != 0 ? byAge
                        : left.getSource().getSourceKey().compareTo(right.getSource().getSourceKey());
            }
        });
        boolean truncated = candidates.size() > cap;
        List<Candidate> selected = truncated
                ? new ArrayList<Candidate>(candidates.subList(0, cap))
                : candidates;
        return new Plan(selected, candidates.size(), skippedFresh, skippedBackoff, truncated);
    }
}
