package io.github.dengmeiluan.infra.cloud;

import io.github.dengmeiluan.infra.catalog.InfrastructureAccessScope;
import io.github.dengmeiluan.infra.catalog.InfrastructureCloudEnvironmentResolver;
import io.github.dengmeiluan.infra.core.InfrastructureCancelContext;
import io.github.dengmeiluan.infra.core.InfrastructureResourceLocatorService;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceDetailVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceLocationVO;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletionService;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * 资源级「实时数据」（2026-11-27）：拿到已入库的 TOPIC / CONSUMER_GROUP 资源 → 用其坐标
 * （regionId/instanceId/环境）走厂商 OpenAPI 实时拉取位点与在线状态。
 *
 * <p>REST（资源抽屉）与 MCP（infra_resources.cloud-detail）共用本服务，保证同一份判据：
 * 云坐标取自资源目录（不是调用方口述），厂商/产品未指定时按候选表逐个试，返回 attempts 证据；
 * 无云坐标 → 结构化 CLOUD_LOCATION_NOT_FOUND，且不发起任何云调用。只读，永不含凭据。</p>
 */
@Component
public class InfrastructureResourceCloudDetailService {

    /** 并行候选产品探测总预算（严格低于 2s SLA）。 */
    static final long CANDIDATE_PROBE_DEADLINE_MS = 1750L;
    private static final long PRIORITY_GRACE_MS = 150L;

    private static final ExecutorService CANDIDATE_POOL = Executors.newFixedThreadPool(7, runnable -> {
        Thread thread = new Thread(runnable, "infra-cloud-detail-probe");
        thread.setDaemon(true);
        return thread;
    });
    /** 组合富化专用池：与 CANDIDATE_POOL 物理隔离，杜绝父子任务共享池导致的饥饿或死锁。 */
    private static final ExecutorService COMPOSITE_ENRICH_POOL = Executors.newFixedThreadPool(8, runnable -> {
        Thread thread = new Thread(runnable, "infra-cloud-detail-enrich");
        thread.setDaemon(true);
        return thread;
    });

    private static final List<String[]> ALL_CANDIDATES = Arrays.asList(
            new String[]{"aliyun", "ROCKETMQ5"},
            new String[]{"aliyun", "ONS"},
            new String[]{"aliyun", "ALIKAFKA"},
            new String[]{"aliyun", "AMQP"},
            new String[]{"tencent", "TROCKET"},
            new String[]{"tencent", "CKAFKA"},
            new String[]{"tencent", "TRABBIT"});

    private final InfrastructureResourceLocatorService locator;
    private final InfrastructureCloudMetadataService cloud;
    private final InfrastructureCloudTopicLocator topicLocator;

    public InfrastructureResourceCloudDetailService(
            ObjectProvider<InfrastructureResourceLocatorService> locatorProvider,
            ObjectProvider<InfrastructureCloudMetadataService> cloudProvider,
            ObjectProvider<InfrastructureCloudTopicLocator> topicLocatorProvider) {
        this.locator = locatorProvider.getIfAvailable();
        this.cloud = cloudProvider.getIfAvailable();
        this.topicLocator = topicLocatorProvider.getIfAvailable();
    }

    public Map<String, Object> detail(String resourceKey, String operation, String topic, String groupId,
                                      String provider, String product, String environment,
                                      InfrastructureAccessScope access) {
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        if (locator == null) {
            out.put("available", Boolean.FALSE);
            out.put("code", "RESOURCE_LOCATOR_NOT_ASSEMBLED");
            return out;
        }
        if (cloud == null) {
            out.put("available", Boolean.FALSE);
            out.put("code", "CLOUD_SERVICE_NOT_ASSEMBLED");
            return out;
        }
        InfrastructureResourceDetailVO detail = locator.detail(resourceKey, access);
        String resourceType = detail.getResource() == null || detail.getResource().getResourceType() == null
                ? "" : detail.getResource().getResourceType().name();
        String resourceName = detail.getResource() == null ? null : detail.getResource().getLogicalResourceName();
        List<InfrastructureResourceLocationVO> candidateLocs = new ArrayList<InfrastructureResourceLocationVO>();
        InfrastructureResourceLocationVO loc = pickLocation(detail.getLocations(), environment, provider, candidateLocs);
        out.put("locationCandidates", describeLocations(candidateLocs));
        Map<String, Object> resource = new LinkedHashMap<String, Object>();
        resource.put("resourceKey", resourceKey);
        resource.put("resourceType", resourceType);
        resource.put("resourceName", resourceName);
        out.put("resource", resource);
        if (loc == null) {
            out.put("available", Boolean.FALSE);
            List<String> environments = environmentNames(detail.getLocations());
            if (!blank(provider)) {
                out.put("code", "CLOUD_LOCATION_PROVIDER_NOT_FOUND");
                out.put("hint", "环境 " + environment + " 下没有 provider=" + provider
                        + " 的云位置（可选位置已随 locationCandidates 返回）");
            } else if (!blank(environment)) {
                // 2026-11-30 用户实报：prod/qa 数据被混用——此前没有该环境的位置会静默回退到
                // 别的环境（qa 请求拿到 prod 腾讯坐标）。跨环境取云 = 把另一套数据当本环境。
                out.put("code", "CLOUD_LOCATION_NOT_FOUND");
                out.put("hint", "环境 " + environment + " 在目录中没有云坐标；不跨环境取数"
                        + (environments.isEmpty() ? "" : "（目录登记环境：" + String.join("/", environments) + "）"));
            } else {
                out.put("code", "CLOUD_LOCATION_NOT_FOUND");
                out.put("hint", "该资源没有可用的云坐标（regionId/instanceId）；直连类资源请走既有定义/元信息面板");
            }
            return out;
        }
        if (blank(provider) && candidateLocs.size() > 1 && ambiguousCandidates(candidateLocs)) {
            // 多个云位置（同环境多云、或调用方未带 environment）：不猜，交给调用方选。
            // 生产实测：抽屉未选环境时 environment 为空，旧行为取第一条 = 腾讯云数据
            // 冒充 prod（用户实报）。这里与 environment 是否为空无关，一律显式选择。
            // 2026-11-30：同一环境同一 provider 的重复 Nacos 位置（配置中心同实例多行）
            // 不再算歧义——它们没有可选项差异，选中任何一条结果相同。
            out.put("available", Boolean.TRUE);
            out.put("code", "CLOUD_LOCATION_AMBIGUOUS");
            out.put("hint", "该资源登记了多个云位置（不同环境或不同厂商），请先选定一个位置再取实时数据");
            return out;
        }
        String effectiveEnv = InfrastructureCloudEnvironmentResolver.effectiveEnvironment(loc);
        if (blank(effectiveEnv)) {
            effectiveEnv = loc.getEnvironment();
        }
        String env = blank(environment) ? effectiveEnv : environment;
        String cloudAccountEnv = InfrastructureCloudEnvironmentResolver.credentialEnvironment(loc);
        String virtualHost = resolveVirtualHost(loc);
        // 2026-11-28：RabbitMQ 队列等云承载资源的 location 记的是**配置中心实例**（mse-*），
        // 真正的云 MQ 实例 id 写在 safeAttributes.carrierInstanceId（扫描时落库）。
        // 不换算就会拿 mse-* 去调云 OpenAPI，五个候选全灭——表现为「RabbitMQ 资源
        // 永远打不开实时面板」。只在原 id 不像云实例时才采用承载坐标，避免覆盖真实坐标。
        String[] coords = resolveCloudCoords(loc);
        String effectiveInstanceId = coords[0];
        String effectiveRegionId = coords[1];
        String requestedOp = blank(operation) || "auto".equalsIgnoreCase(operation)
                ? defaultOperation(resourceType) : operation.trim().toLowerCase(java.util.Locale.ROOT);
        String op = normalizeOperation(requestedOp);
        // 2026-11-29 2.0.378：CONSUMER_GROUP 未显式带 topic 时不得回退成资源名——
        // 组名当 topic 传给 GetConsumerGroupLag 会静默返回 totalLag=0（产线实测：
        // onshore-clearing-venus_trd_asset_flow_divide 组名≠topic 名，位点恒「无堆积」）。
        // 云侧 groupId 单独查询（topicName 空）由 GetConsumerGroupLag 按组聚合。
        String topicName = resolveTopic(resourceType, topic, resourceName,
                loc.getPhysicalResourceName());
        String groupName = !blank(groupId) ? groupId
                : ("CONSUMER_GROUP".equals(resourceType) ? resourceName : null);

        Map<String, Object> location = new LinkedHashMap<String, Object>();
        location.put("regionId", effectiveRegionId);
        location.put("instanceId", effectiveInstanceId);
        location.put("instanceName", loc.getInstanceName());
        location.put("environment", env);
        location.put("effectiveEnvironment", effectiveEnv);
        if (!blank(cloudAccountEnv)) {
            location.put("cloudAccountEnv", cloudAccountEnv);
        }
        location.put("providerType", loc.getProviderType() == null ? null : loc.getProviderType().name());
        location.put("productType", loc.getProductType() == null ? null : loc.getProductType().name());
        location.put("physicalResourceName", loc.getPhysicalResourceName());
        String envHint = environmentHintOf(loc.getInstanceName());
        if (envHint != null) {
            location.put("environmentHint", envHint);
        }
        location.put("environmentConflict", isEnvironmentConflict(loc, effectiveEnv, envHint));
        if (!effectiveInstanceId.equals(loc.getInstanceId())) {
            location.put("carrierInstanceId", effectiveInstanceId);
        }
        out.put("location", location);
        out.put("operation", op);
        if (topicName != null) {
            out.put("topic", topicName);
        }
        if (groupName != null) {
            out.put("groupId", groupName);
        }
        if ("topic-detail".equals(op) && blank(topicName)) {
            out.put("available", Boolean.FALSE);
            out.put("code", "TOPIC_NAME_UNRESOLVED");
            return out;
        }
        if (("consumer-detail".equals(op) || "consumer-lag".equals(op)) && blank(groupName)) {
            out.put("available", Boolean.FALSE);
            out.put("code", "GROUP_ID_UNRESOLVED");
            out.put("hint", "consumer-detail".equals(op)
                    ? "消费组详情需要 groupId 参数（TOPIC 面板的消费组行会显式带上）"
                    : "实时位点需要 groupId 参数（TOPIC 面板的消费组行会显式带上）");
            return out;
        }

        long detailDeadline = Math.min(
                System.currentTimeMillis() + CANDIDATE_PROBE_DEADLINE_MS,
                InfrastructureCancelContext.deadlineMillis());

        // 目录里的 TOPIC 常来自 Nacos 配置文本，位置记的是配置实例（mse-*）——对云 MQ 实例
        // 逐个试必然全灭。此处先按 topic 反查承载它的云实例（只读、有界、带缓存），
        // 命中后直接拿到真实位点；未命中则快速诚实失败，不再白跑五个候选。
        boolean explicitTopic = !blank(topic);
        boolean consumerOnly = "CONSUMER_GROUP".equals(resourceType) && !explicitTopic && !blank(groupName);
        if (topicLocator != null && !looksLikeCloudInstance(effectiveInstanceId)
                && (consumerOnly || (topicName != null && ("TOPIC".equals(resourceType) || explicitTopic)))) {
            // 2026-11-30 用户裁决：位置只记 Nacos（mse-*）时按**命名空间/环境**推断云实例，
            // 不再全产品乱猜。环境来自位置（namespaceId/namespace 嗅探）或调用参数；
            // 产品族来自资源类型（ROCKETMQ/KAFKA/RABBITMQ），杜绝同名跨产品误命中。
            String locateEnv = normalizeEnvironment(blank(env) ? inferEnvironmentFromLocation(loc) : env);
            String family = loc.getProductType() == null ? null : loc.getProductType().name();
            Map<String, Object> locateContext = new LinkedHashMap<String, Object>();
            locateContext.put("environment", locateEnv);
            locateContext.put("productFamily", family);
            locateContext.put("namespace", loc.getNamespace());
            out.put("locateContext", locateContext);
            try {
                Map<String, Object> located = consumerOnly
                        ? topicLocator.locateConsumer(groupName, loc.getRegionId(), locateEnv, family)
                        : topicLocator.locate(topicName, loc.getRegionId(), locateEnv, family);
                out.put("locate", located);
                if (Boolean.TRUE.equals(located.get("found"))) {
                    Map<String, Object> resolvedArgs = new LinkedHashMap<String, Object>();
                    resolvedArgs.put("region", located.get("region"));
                    resolvedArgs.put("instanceId", located.get("instanceId"));
                    resolvedArgs.put("environment", env == null ? "" : env);
                    if (!blank(cloudAccountEnv)) {
                        resolvedArgs.put("cloudAccountEnv", cloudAccountEnv);
                    }
                    if (!blank(virtualHost)) {
                        resolvedArgs.put("virtualHost", virtualHost);
                    }
                    resolvedArgs.put("limit", 20);
                    resolvedArgs.put("offset", 0);
                    if (consumerOnly) {
                        resolvedArgs.put("groupId", groupName);
                    } else if (topicName != null) {
                        resolvedArgs.put("topic", topicName);
                    }
                    if (!consumerOnly && groupName != null) {
                        resolvedArgs.put("groupId", groupName);
                    }
                    String locatedProvider = (String) located.get("provider");
                    String locatedProduct = (String) located.get("product");
                    String locatedRegion = text(located.get("region"));
                    String locatedInstanceId = text(located.get("instanceId"));
                    String dispatchOp = resolveProductOperation(requestedOp, op, locatedProduct, topicName);
                    long locateDeadline = Math.min(
                            System.currentTimeMillis() + CANDIDATE_PROBE_DEADLINE_MS,
                            InfrastructureCancelContext.deadlineMillis());
                    Map<String, Object> result = cloud.query(locatedProvider,
                            locatedProduct, dispatchOp, resolvedArgs);
                    if (result.get("code") == null && !hasErrorEnvelope(result)) {
                        location.put("regionId", located.get("region"));
                        location.put("instanceId", located.get("instanceId"));
                        location.remove("instanceName");
                        // 位置只记 Nacos（mse-*）时，环境取自命名空间——回执必须说清推断依据，
                        // 不拿「topic-scan」含糊掉「按命名空间推断」这一层。
                        location.put("resolvedBy", blank(locateEnv) ? "topic-scan" : "namespace-inferred");
                        if (!blank(locateEnv)) {
                            location.put("inferredEnvironment", locateEnv);
                        }
                        if (!blank(loc.getNamespace())) {
                            location.put("namespace", loc.getNamespace());
                        }
                        out.put("available", Boolean.TRUE);
                        out.put("provider", locatedProvider);
                        out.put("product", locatedProduct);
                        out.put("result", result);
                        out.put("attempts", new ArrayList<Map<String, Object>>());
                        attachView(out);
                        enrichGroupCompositeParallel(
                                out, locatedProvider, locatedProduct, dispatchOp,
                                locatedRegion, locatedInstanceId, env, cloudAccountEnv, virtualHost,
                                topicName, groupName, locateDeadline);
                        return out;
                    }
                    out.put("locateQuery", result);
                }
                out.put("available", Boolean.TRUE);
                out.put("code", "CLOUD_TOPIC_LOCATE_FAILED");
                out.put("hint", "该 " + (consumerOnly ? "消费组" : "Topic") + " 在候选云实例中未定位到"
                        + (blank(locateEnv) ? "" : "（按命名空间推断环境 " + locateEnv
                            + "，仅在同环境 " + (blank(family) ? "" : family + " ") + "实例内反查）")
                        + "（见 locate.scanned/ms 与 locate.instanceEvidence）；"
                        + "可先刷新对应 MQ 连接把坐标入库，或显式指定 provider/product");
                return out;
            } catch (RuntimeException ignored) {
                // 定位失败不阻断既有候选链：继续下面的常规尝试
            }
        }

        List<String[]> candidates = orderedByInstance(candidates(provider, product), effectiveInstanceId);
        return probeCandidates(candidates, effectiveRegionId, effectiveInstanceId, env, cloudAccountEnv, virtualHost,
                requestedOp, op, topicName, groupName, detailDeadline, out);
    }

    private static String resolveVirtualHost(InfrastructureResourceLocationVO loc) {
        if (loc == null || loc.getSafeAttributes() == null) {
            return null;
        }
        String vh = loc.getSafeAttributes().get("vhost");
        if (blank(vh)) {
            vh = loc.getSafeAttributes().get("virtualHost");
        }
        return blank(vh) ? null : vh.trim();
    }

    private static final class CandidateOutcome {
        final int index;
        final String[] candidate;
        final Map<String, Object> attempt;
        final Map<String, Object> result;
        final boolean success;

        CandidateOutcome(int index, String[] candidate, Map<String, Object> attempt,
                         Map<String, Object> result, boolean success) {
            this.index = index;
            this.candidate = candidate;
            this.attempt = attempt;
            this.result = result;
            this.success = success;
        }
    }

    private CandidateOutcome invokeCandidate(int index, String[] candidate,
                                             String regionId, String instanceId, String env,
                                             String cloudAccountEnv, String virtualHost,
                                             String op, String topicName, String groupName) {
        Map<String, Object> args = new LinkedHashMap<String, Object>();
        args.put("region", regionId);
        args.put("instanceId", instanceId);
        args.put("environment", env == null ? "" : env);
        if (!blank(cloudAccountEnv)) {
            args.put("cloudAccountEnv", cloudAccountEnv);
        }
        if (!blank(virtualHost)) {
            args.put("virtualHost", virtualHost);
        }
        args.put("limit", 20);
        args.put("offset", 0);
        if (topicName != null) {
            args.put("topic", topicName);
        }
        if (groupName != null) {
            args.put("groupId", groupName);
        }
        Map<String, Object> attempt = new LinkedHashMap<String, Object>();
        attempt.put("provider", candidate[0]);
        attempt.put("product", candidate[1]);
        long startedAt = System.currentTimeMillis();
        try {
            InfrastructureCancelContext.checkCancelled();
            Map<String, Object> result = cloud.query(candidate[0], candidate[1], op, args);
            boolean errorEnvelope = hasErrorEnvelope(result);
            attempt.put("code", result.get("code") == null && errorEnvelope
                    ? "ERROR_ENVELOPE" : result.get("code"));
            attempt.put("ms", System.currentTimeMillis() - startedAt);
            boolean ok = result.get("code") == null && !errorEnvelope;
            return new CandidateOutcome(index, candidate, attempt, result, ok);
        } catch (IllegalArgumentException e) {
            attempt.put("code", "INVALID_ARGUMENTS");
            attempt.put("message", e.getMessage());
            attempt.put("ms", System.currentTimeMillis() - startedAt);
            return new CandidateOutcome(index, candidate, attempt, null, false);
        }
    }

    /**
     * 共享总预算（{@link #CANDIDATE_PROBE_DEADLINE_MS}）内并行探测多候选产品，
     * 取代旧 7 产品串行探测循环（避免首几个不匹配产品把延迟拖破 2s SLA）；
     * 对消费组位点/详情单请求并行聚合在线客户端、组配置与订阅 Topic 堆积。
     */
    private Map<String, Object> probeCandidates(
            List<String[]> candidates, String regionId, String instanceId, String env,
            String cloudAccountEnv, String virtualHost,
            String requestedOp, String op, String topicName, String groupName,
            long detailDeadline, Map<String, Object> out) {
        if (candidates.size() == 1) {
            String[] singleCand = candidates.get(0);
            String dispatchOp = resolveProductOperation(requestedOp, op, singleCand[1], topicName);
            List<String> compOps = complementaryGroupOps(singleCand[0], singleCand[1], dispatchOp, groupName);
            if (!compOps.isEmpty()) {
                return executeSingleCandidateComposite(
                        singleCand, regionId, instanceId, env, cloudAccountEnv, virtualHost,
                        dispatchOp, topicName, groupName, compOps, detailDeadline, out);
            }
            CandidateOutcome single = invokeCandidate(
                    0, singleCand, regionId, instanceId, env, cloudAccountEnv, virtualHost,
                    dispatchOp, topicName, groupName);
            List<Map<String, Object>> attempts = new ArrayList<Map<String, Object>>(1);
            attempts.add(single.attempt);
            if (single.success) {
                out.put("available", Boolean.TRUE);
                out.put("provider", single.candidate[0]);
                out.put("product", single.candidate[1]);
                out.put("result", single.result);
                out.put("attempts", attempts);
                attachView(out);
                finalizeCompositeGroupView(out, groupName);
                return out;
            }
            out.put("available", Boolean.TRUE);
            out.put("code", "CLOUD_LOCATION_PRODUCT_MISMATCH");
            out.put("hint", "所有候选产品都未取到数据；可用 provider/product 显式指定（见 attempts）");
            out.put("attempts", attempts);
            if (single.result != null) {
                out.put("last", single.result);
            }
            return out;
        }
        int total = candidates.size();
        long deadline = detailDeadline;
        CompletionService<CandidateOutcome> completion =
                new ExecutorCompletionService<CandidateOutcome>(CANDIDATE_POOL);
        List<Future<CandidateOutcome>> futures = new ArrayList<Future<CandidateOutcome>>(total);
        for (int i = 0; i < total; i++) {
            final int idx = i;
            final String[] cand = candidates.get(i);
            final String candOp = resolveProductOperation(requestedOp, op, cand[1], topicName);
            futures.add(completion.submit(InfrastructureCancelContext.wrapCallable(
                    new Callable<CandidateOutcome>() {
                        @Override
                        public CandidateOutcome call() {
                            return invokeCandidate(idx, cand, regionId, instanceId, env,
                                    cloudAccountEnv, virtualHost, candOp, topicName, groupName);
                        }
                    })));
        }
        CandidateOutcome[] outcomes = new CandidateOutcome[total];
        int completed = 0;
        CandidateOutcome bestWinner = null;
        long graceDeadline = deadline;
        try {
            while (completed < total) {
                InfrastructureCancelContext.checkCancelled();
                if (bestWinner != null && allEarlierDone(outcomes, bestWinner.index)) {
                    break;
                }
                long effectiveDeadline = bestWinner == null
                        ? deadline : Math.min(deadline, graceDeadline);
                long waitMs = effectiveDeadline - System.currentTimeMillis();
                if (waitMs <= 0L) {
                    break;
                }
                Future<CandidateOutcome> done;
                try {
                    done = completion.poll(waitMs, TimeUnit.MILLISECONDS);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    break;
                }
                if (done == null) {
                    break;
                }
                completed++;
                try {
                    CandidateOutcome outcome = done.get();
                    if (outcome != null) {
                        outcomes[outcome.index] = outcome;
                        if (outcome.success && (bestWinner == null || outcome.index < bestWinner.index)) {
                            if (bestWinner == null) {
                                graceDeadline = System.currentTimeMillis() + PRIORITY_GRACE_MS;
                            }
                            bestWinner = outcome;
                        }
                    }
                } catch (Exception ignored) {
                    // 单个候选异常不阻断其他候选
                }
            }
        } finally {
            for (Future<CandidateOutcome> future : futures) {
                if (!future.isDone()) {
                    future.cancel(true);
                }
            }
        }
        List<Map<String, Object>> attempts = new ArrayList<Map<String, Object>>(total);
        Map<String, Object> last = null;
        for (int i = 0; i < total; i++) {
            CandidateOutcome outcome = outcomes[i];
            if (outcome != null) {
                attempts.add(outcome.attempt);
                if (outcome.result != null) {
                    last = outcome.result;
                }
            }
        }
        if (bestWinner != null) {
            out.put("available", Boolean.TRUE);
            out.put("provider", bestWinner.candidate[0]);
            out.put("product", bestWinner.candidate[1]);
            out.put("result", bestWinner.result);
            out.put("attempts", attempts);
            attachView(out);
            String winnerOp = resolveProductOperation(requestedOp, op, bestWinner.candidate[1], topicName);
            enrichGroupCompositeParallel(
                    out, bestWinner.candidate[0], bestWinner.candidate[1], winnerOp,
                    regionId, instanceId, env, cloudAccountEnv, virtualHost, topicName, groupName, deadline);
            return out;
        }
        out.put("available", Boolean.TRUE);
        out.put("code", "CLOUD_LOCATION_PRODUCT_MISMATCH");
        out.put("hint", "所有候选产品都未取到数据；可用 provider/product 显式指定（见 attempts）");
        out.put("attempts", attempts);
        if (last != null) {
            out.put("last", last);
        }
        return out;
    }

    /**
     * 单候选已确定产品时的全并行组合查询：主操作与补充操作（在线客户端/组配置/订阅 Topic）同时发起，
     * 总延迟取 {@code max(...)} 而非串行叠加，严格受 {@code detailDeadline}（1750ms）封顶。
     */
    private Map<String, Object> executeSingleCandidateComposite(
            final String[] candidate, final String regionId, final String instanceId, final String env,
            final String cloudAccountEnv, final String virtualHost,
            final String primaryOp, final String topicName, final String groupName,
            final List<String> compOps, long detailDeadline, Map<String, Object> out) {
        Future<CandidateOutcome> primaryFuture = COMPOSITE_ENRICH_POOL.submit(
                InfrastructureCancelContext.wrapCallable(new Callable<CandidateOutcome>() {
                    @Override
                    public CandidateOutcome call() {
                        return invokeCandidate(0, candidate, regionId, instanceId, env,
                                cloudAccountEnv, virtualHost, primaryOp, topicName, groupName);
                    }
                }));
        Map<String, Future<Map<String, Object>>> compFutures =
                new LinkedHashMap<String, Future<Map<String, Object>>>();
        for (final String compOp : compOps) {
            compFutures.put(compOp, submitComplementaryQuery(
                    candidate[0], candidate[1], compOp, regionId, instanceId, env,
                    cloudAccountEnv, virtualHost, topicName, groupName));
        }
        CandidateOutcome single = null;
        try {
            long waitMs = Math.max(1L, detailDeadline - System.currentTimeMillis());
            single = primaryFuture.get(waitMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (Exception ignored) {
            primaryFuture.cancel(true);
        }
        if (single == null) {
            cancelAll(compFutures.values());
            Map<String, Object> timeoutAttempt = new LinkedHashMap<String, Object>();
            timeoutAttempt.put("provider", candidate[0]);
            timeoutAttempt.put("product", candidate[1]);
            timeoutAttempt.put("code", "DEADLINE_EXCEEDED");
            out.put("available", Boolean.TRUE);
            out.put("code", "CLOUD_LOCATION_PRODUCT_MISMATCH");
            out.put("hint", "云实时查询超出 SLA 预算（1750ms）；可稍后重试");
            out.put("attempts", java.util.Collections.singletonList(timeoutAttempt));
            return out;
        }
        List<Map<String, Object>> attempts = new ArrayList<Map<String, Object>>(1);
        attempts.add(single.attempt);
        if (!single.success) {
            cancelAll(compFutures.values());
            out.put("available", Boolean.TRUE);
            out.put("code", "CLOUD_LOCATION_PRODUCT_MISMATCH");
            out.put("hint", "所有候选产品都未取到数据；可用 provider/product 显式指定（见 attempts）");
            out.put("attempts", attempts);
            if (single.result != null) {
                out.put("last", single.result);
            }
            return out;
        }
        out.put("available", Boolean.TRUE);
        out.put("provider", single.candidate[0]);
        out.put("product", single.candidate[1]);
        out.put("result", single.result);
        out.put("attempts", attempts);
        attachView(out);
        collectAndMergeComplementary(out, groupName, compFutures, detailDeadline);
        return out;
    }

    /** 候选探测命中或 topicLocator 解析后，在剩余 1750ms 预算内并行拉取消费组补充面（不阻断主结果）。 */
    private void enrichGroupCompositeParallel(
            Map<String, Object> out, String provider, String product, String primaryOp,
            String regionId, String instanceId, String env, String cloudAccountEnv, String virtualHost,
            String topicName, String groupName, long detailDeadline) {
        List<String> compOps = complementaryGroupOps(provider, product, primaryOp, groupName);
        if (compOps.isEmpty()) {
            finalizeCompositeGroupView(out, groupName);
            return;
        }
        long remaining = detailDeadline - System.currentTimeMillis();
        if (remaining <= 50L) {
            finalizeCompositeGroupView(out, groupName);
            return;
        }
        Map<String, Future<Map<String, Object>>> compFutures =
                new LinkedHashMap<String, Future<Map<String, Object>>>();
        for (String compOp : compOps) {
            compFutures.put(compOp, submitComplementaryQuery(
                    provider, product, compOp, regionId, instanceId, env,
                    cloudAccountEnv, virtualHost, topicName, groupName));
        }
        collectAndMergeComplementary(out, groupName, compFutures, detailDeadline);
    }

    private Future<Map<String, Object>> submitComplementaryQuery(
            final String provider, final String product, final String compOp,
            final String regionId, final String instanceId, final String env,
            final String cloudAccountEnv, final String virtualHost,
            final String topicName, final String groupName) {
        return COMPOSITE_ENRICH_POOL.submit(InfrastructureCancelContext.wrapCallable(
                new Callable<Map<String, Object>>() {
                    @Override
                    public Map<String, Object> call() {
                        Map<String, Object> args = new LinkedHashMap<String, Object>();
                        args.put("region", regionId);
                        args.put("instanceId", instanceId);
                        args.put("environment", env == null ? "" : env);
                        if (!blank(cloudAccountEnv)) {
                            args.put("cloudAccountEnv", cloudAccountEnv);
                        }
                        if (!blank(virtualHost)) {
                            args.put("virtualHost", virtualHost);
                        }
                        args.put("limit", 20);
                        args.put("offset", 0);
                        if (topicName != null && ("consumer-lag".equals(compOp)
                                || "consumer-subscriptions".equals(compOp))) {
                            args.put("topic", topicName);
                        }
                        if (groupName != null) {
                            args.put("groupId", groupName);
                        }
                        try {
                            InfrastructureCancelContext.checkCancelled();
                            Map<String, Object> res = cloud.query(provider, product, compOp, args);
                            if (res == null || res.get("code") != null || hasErrorEnvelope(res)) {
                                return null;
                            }
                            return res;
                        } catch (RuntimeException ignored) {
                            return null;
                        }
                    }
                }));
    }

    @SuppressWarnings("unchecked")
    private void collectAndMergeComplementary(
            Map<String, Object> out,
            String groupName,
            Map<String, Future<Map<String, Object>>> compFutures,
            long detailDeadline) {
        List<String> enrichedOps = new ArrayList<String>();
        Map<String, Map<String, Object>> partitionOwners = new LinkedHashMap<String, Map<String, Object>>();
        try {
            for (Map.Entry<String, Future<Map<String, Object>>> entry : compFutures.entrySet()) {
                long remaining = detailDeadline - System.currentTimeMillis();
                if (remaining <= 0L) {
                    break;
                }
                Map<String, Object> compResult;
                try {
                    compResult = entry.getValue().get(remaining, TimeUnit.MILLISECONDS);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    break;
                } catch (Exception ignored) {
                    continue;
                }
                if (compResult == null) {
                    continue;
                }
                Map<String, Object> compOut = new LinkedHashMap<String, Object>();
                compOut.put("result", compResult);
                if (groupName != null) {
                    compOut.put("groupId", groupName);
                }
                attachView(compOut, groupName);
                extractPartitionOwners(compResult, partitionOwners);
                Object compViewObj = compOut.get("view");
                if (compViewObj instanceof Map && !((Map<?, ?>) compViewObj).isEmpty()) {
                    mergeCompositeView(out, (Map<String, Object>) compViewObj);
                    enrichedOps.add(entry.getKey());
                }
            }
        } finally {
            cancelAll(compFutures.values());
        }
        applyPartitionOwners(out, partitionOwners);
        finalizeCompositeGroupView(out, groupName);
        if (!enrichedOps.isEmpty()) {
            Object viewObj = out.get("view");
            if (viewObj instanceof Map) {
                Map<String, Object> view = (Map<String, Object>) viewObj;
                view.put("compositeEnriched", Boolean.TRUE);
                view.put("compositeOps", enrichedOps);
            }
        }
    }

    private static void cancelAll(java.util.Collection<Future<Map<String, Object>>> futures) {
        for (Future<Map<String, Object>> future : futures) {
            if (future != null && !future.isDone()) {
                future.cancel(true);
            }
        }
    }

    private static List<String> complementaryGroupOps(
            String provider, String product, String primaryOp, String groupName) {
        if (blank(groupName) || (!"consumer-lag".equals(primaryOp) && !"consumer-detail".equals(primaryOp))) {
            return java.util.Collections.emptyList();
        }
        String p = provider == null ? "" : provider.toLowerCase(java.util.Locale.ROOT);
        String prod = product == null ? "" : product.toUpperCase(java.util.Locale.ROOT);
        if ("aliyun".equals(p) && "ROCKETMQ5".equals(prod)) {
            return "consumer-lag".equals(primaryOp)
                    ? Arrays.asList("consumer-connections", "consumer-detail", "consumer-subscriptions")
                    : Arrays.asList("consumer-lag", "consumer-connections", "consumer-subscriptions");
        }
        if ("tencent".equals(p) && "CKAFKA".equals(prod)) {
            return java.util.Collections.singletonList("consumer-members");
        }
        if ("tencent".equals(p) && "TROCKET".equals(prod)) {
            return Arrays.asList("consumer-connections", "consumer-client-topics");
        }
        if ("aliyun".equals(p) && "ONS".equals(prod)) {
            return java.util.Collections.singletonList("consumer-connections");
        }
        if ("aliyun".equals(p) && "ALIKAFKA".equals(prod)) {
            return java.util.Collections.singletonList("consumer-groups");
        }
        return java.util.Collections.emptyList();
    }

    private static String normalizeOperation(String requestedOp) {
        if ("group-detail".equals(requestedOp)) {
            return "consumer-lag";
        }
        if ("topic-groups".equals(requestedOp)) {
            return "consumer-groups";
        }
        return requestedOp;
    }

    private static String resolveProductOperation(
            String requestedOp, String normalizedOp, String product, String topicName) {
        if (("topic-groups".equals(requestedOp) || "topic-subscriptions".equals(requestedOp)) && !blank(topicName)) {
            if ("TROCKET".equalsIgnoreCase(product)) {
                // TROCKET DescribeTopic 直接携带本 Topic 的 SubscriptionData（含在线/堆积/消费类型），比全实例列举更精准
                return "topic-detail";
            }
            if ("ROCKETMQ5".equalsIgnoreCase(product) || "ONS".equalsIgnoreCase(product)
                    || "ALIKAFKA".equalsIgnoreCase(product)) {
                return "topic-subscriptions";
            }
        }
        return normalizedOp;
    }

    @SuppressWarnings("unchecked")
    private static void mergeCompositeView(Map<String, Object> out, Map<String, Object> compView) {
        Object baseObj = out.get("view");
        Map<String, Object> baseView;
        if (baseObj instanceof Map) {
            baseView = (Map<String, Object>) baseObj;
        } else {
            baseView = new LinkedHashMap<String, Object>();
            out.put("view", baseView);
        }
        if (compView.get("groupInfo") instanceof Map) {
            Map<String, Object> baseInfo = groupInfo(baseView);
            for (Map.Entry<?, ?> entry : ((Map<?, ?>) compView.get("groupInfo")).entrySet()) {
                String key = text(entry.getKey());
                if (key != null && !baseInfo.containsKey(key) && entry.getValue() != null) {
                    baseInfo.put(key, entry.getValue());
                }
            }
        }
        copyListIfAbsent(baseView, compView, "members", "membersSource");
        copyListIfAbsent(baseView, compView, "topicLag", "topicLagSource");
        copyListIfAbsent(baseView, compView, "partitionLag", null);
        copyListIfAbsent(baseView, compView, "subscribedTopics", null);
    }

    private static void copyListIfAbsent(
            Map<String, Object> target, Map<String, Object> source, String listKey, String sourceKey) {
        Object existing = target.get(listKey);
        boolean existingEmpty = !(existing instanceof List) || ((List<?>) existing).isEmpty();
        Object incoming = source.get(listKey);
        if (existingEmpty && incoming instanceof List && !((List<?>) incoming).isEmpty()) {
            target.put(listKey, incoming);
            if (sourceKey != null && source.get(sourceKey) != null) {
                target.put(sourceKey, source.get(sourceKey));
            }
        }
    }

    /** 从 CKafka DescribeGroupInfo.Result[].Members[].Assignment 提取 topic:partition → (ClientId, ClientIp, MemberId)。 */
    private static void extractPartitionOwners(
            Map<String, Object> compResult, Map<String, Map<String, Object>> partitionOwners) {
        Map<?, ?> response = payloadOf(compResult);
        if (response == null) {
            return;
        }
        Object resultArray = response.get("Result");
        if (!(resultArray instanceof List)) {
            return;
        }
        for (Object groupObj : (List<?>) resultArray) {
            if (!(groupObj instanceof Map)) {
                continue;
            }
            Object membersObj = ((Map<?, ?>) groupObj).get("Members");
            if (!(membersObj instanceof List)) {
                continue;
            }
            for (Object memberObj : (List<?>) membersObj) {
                if (!(memberObj instanceof Map)) {
                    continue;
                }
                Map<?, ?> member = (Map<?, ?>) memberObj;
                Object assignmentObj = member.get("Assignment");
                if (!(assignmentObj instanceof Map)) {
                    continue;
                }
                Object topicsObj = ((Map<?, ?>) assignmentObj).get("Topics");
                if (!(topicsObj instanceof List)) {
                    continue;
                }
                String clientId = text(member.get("ClientId"));
                String clientIp = stripLeadingSlash(text(member.get("ClientHost")));
                String memberId = text(member.get("MemberId"));
                for (Object topicObj : (List<?>) topicsObj) {
                    if (!(topicObj instanceof Map)) {
                        continue;
                    }
                    Map<?, ?> topicMap = (Map<?, ?>) topicObj;
                    String tName = text(first(topicMap, "Topic", "TopicName"));
                    Object partitionsObj = topicMap.get("Partitions");
                    if (blank(tName) || !(partitionsObj instanceof List)) {
                        continue;
                    }
                    for (Object part : (List<?>) partitionsObj) {
                        if (part == null) {
                            continue;
                        }
                        Map<String, Object> owner = new LinkedHashMap<String, Object>();
                        putIfPresent(owner, "ClientId", clientId);
                        putIfPresent(owner, "ClientIp", clientIp);
                        putIfPresent(owner, "MemberId", memberId);
                        partitionOwners.put(tName + "#" + String.valueOf(part), owner);
                    }
                }
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static void applyPartitionOwners(
            Map<String, Object> out, Map<String, Map<String, Object>> partitionOwners) {
        if (partitionOwners.isEmpty()) {
            return;
        }
        Object viewObj = out.get("view");
        Map<String, Object> view;
        if (viewObj instanceof Map) {
            view = (Map<String, Object>) viewObj;
        } else {
            view = new LinkedHashMap<String, Object>();
            out.put("view", view);
        }
        Object partObj = view.get("partitionLag");
        List<Map<String, Object>> partitionRows;
        if (partObj instanceof List) {
            partitionRows = (List<Map<String, Object>>) partObj;
        } else {
            partitionRows = new ArrayList<Map<String, Object>>();
            view.put("partitionLag", partitionRows);
        }
        LinkedHashSet<String> seenKeys = new LinkedHashSet<String>();
        for (Object item : partitionRows) {
            if (!(item instanceof Map)) {
                continue;
            }
            Map<String, Object> row = (Map<String, Object>) item;
            String key = text(row.get("TopicName")) + "#" + text(row.get("Partition"));
            seenKeys.add(key);
            Map<String, Object> owner = partitionOwners.get(key);
            if (owner != null) {
                if (row.get("ClientId") == null) {
                    putIfPresent(row, "ClientId", owner.get("ClientId"));
                }
                if (row.get("ClientIp") == null) {
                    putIfPresent(row, "ClientIp", owner.get("ClientIp"));
                }
                if (row.get("MemberId") == null) {
                    putIfPresent(row, "MemberId", owner.get("MemberId"));
                }
            }
        }
        // 即使 CKafka DescribeConsumerGroup.SubscribedInfo 为空或遗漏未提交分区，也从
        // DescribeGroupInfo.Members[].Assignment.Topics 补全 partitionLag 与 subscribedTopics
        Map<String, List<Object>> assignedByTopic = new LinkedHashMap<String, List<Object>>();
        for (Map.Entry<String, Map<String, Object>> entry : partitionOwners.entrySet()) {
            String key = entry.getKey();
            int sep = key.lastIndexOf('#');
            if (sep <= 0 || sep >= key.length() - 1) {
                continue;
            }
            String topicName = key.substring(0, sep);
            String partStr = key.substring(sep + 1);
            Object partVal = parsePartitionNumber(partStr);
            List<Object> parts = assignedByTopic.get(topicName);
            if (parts == null) {
                parts = new ArrayList<Object>();
                assignedByTopic.put(topicName, parts);
            }
            if (!parts.contains(partVal)) {
                parts.add(partVal);
            }
            if (!seenKeys.contains(key)) {
                Map<String, Object> owner = entry.getValue();
                Map<String, Object> synth = new LinkedHashMap<String, Object>();
                synth.put("TopicName", topicName);
                synth.put("Partition", partVal);
                putIfPresent(synth, "ClientId", owner.get("ClientId"));
                putIfPresent(synth, "ClientIp", owner.get("ClientIp"));
                putIfPresent(synth, "MemberId", owner.get("MemberId"));
                partitionRows.add(synth);
                seenKeys.add(key);
            }
        }
        Object subObj = view.get("subscribedTopics");
        if ((!(subObj instanceof List) || ((List<?>) subObj).isEmpty()) && !assignedByTopic.isEmpty()) {
            List<Map<String, Object>> derivedSubs = new ArrayList<Map<String, Object>>();
            for (Map.Entry<String, List<Object>> entry : assignedByTopic.entrySet()) {
                Map<String, Object> subRow = new LinkedHashMap<String, Object>();
                subRow.put("TopicName", entry.getKey());
                subRow.put("Partition", entry.getValue());
                subRow.put("PartitionCount", Integer.valueOf(entry.getValue().size()));
                derivedSubs.add(subRow);
            }
            view.put("subscribedTopics", derivedSubs);
            view.remove("subscriptionsNote");
        }
    }

    private static Object parsePartitionNumber(String raw) {
        try {
            return Integer.valueOf(Integer.parseInt(raw));
        } catch (NumberFormatException ignored) {
            return raw;
        }
    }

    /** 统一收口消费组组合视图：补全 subscribedTopics / topicLag 互通、MemberCount 与规范 ClientIp。 */
    @SuppressWarnings("unchecked")
    private static void finalizeCompositeGroupView(Map<String, Object> out, String groupName) {
        Object viewObj = out.get("view");
        if (!(viewObj instanceof Map)) {
            return;
        }
        Map<String, Object> view = (Map<String, Object>) viewObj;
        Object membersObj = view.get("members");
        if (membersObj instanceof List && !((List<?>) membersObj).isEmpty()) {
            List<?> members = (List<?>) membersObj;
            Map<String, Object> info = groupInfo(view);
            if (info.get("MemberCount") == null && info.get("memberCount") == null) {
                info.put("MemberCount", Integer.valueOf(members.size()));
            }
            if (groupName != null && info.get("ConsumerGroupName") == null) {
                info.put("ConsumerGroupName", groupName);
            }
            for (Object item : members) {
                if (item instanceof Map) {
                    Map<String, Object> row = (Map<String, Object>) item;
                    if (row.get("ClientIp") == null) {
                        String addr = stripLeadingSlash(text(first(row, "ClientAddr", "ClientHost")));
                        putIfPresent(row, "ClientIp", addr);
                    }
                }
            }
        }
        Object topicLagObj = view.get("topicLag");
        Object subscribedObj = view.get("subscribedTopics");
        if (topicLagObj instanceof List && !((List<?>) topicLagObj).isEmpty()
                && (!(subscribedObj instanceof List) || ((List<?>) subscribedObj).isEmpty())) {
            List<Map<String, Object>> derived = new ArrayList<Map<String, Object>>();
            for (Object item : (List<?>) topicLagObj) {
                if (!(item instanceof Map)) {
                    continue;
                }
                Map<?, ?> lag = (Map<?, ?>) item;
                Map<String, Object> sub = new LinkedHashMap<String, Object>();
                putIfPresent(sub, "TopicName", lag.get("TopicName"));
                putIfPresent(sub, "ConsumerLag", first(lag, "ConsumerLag", "ReadyCount"));
                putIfPresent(sub, "PartitionCount", first(lag, "PartitionCount", "QueueNum"));
                putIfPresent(sub, "SubString", lag.get("SubString"));
                if (!sub.isEmpty()) {
                    derived.add(sub);
                }
            }
            if (!derived.isEmpty()) {
                view.put("subscribedTopics", derived);
            }
        } else if (subscribedObj instanceof List && !((List<?>) subscribedObj).isEmpty()
                && (!(topicLagObj instanceof List) || ((List<?>) topicLagObj).isEmpty())) {
            List<Map<String, Object>> derivedLag = new ArrayList<Map<String, Object>>();
            for (Object item : (List<?>) subscribedObj) {
                if (!(item instanceof Map)) {
                    continue;
                }
                Map<?, ?> sub = (Map<?, ?>) item;
                Map<String, Object> row = new LinkedHashMap<String, Object>();
                putIfPresent(row, "TopicName", sub.get("TopicName"));
                Object partitions = sub.get("Partition");
                if (partitions instanceof List) {
                    row.put("PartitionCount", Integer.valueOf(((List<?>) partitions).size()));
                }
                putIfPresent(row, "ConsumerLag", sub.get("ConsumerLag"));
                putIfPresent(row, "Offset", sub.get("Offset"));
                if (!row.isEmpty()) {
                    derivedLag.add(row);
                }
            }
            if (!derivedLag.isEmpty()) {
                view.put("topicLag", derivedLag);
            }
        }
    }

    private static String stripLeadingSlash(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.startsWith("/") ? trimmed.substring(1) : trimmed;
    }

    private static boolean allEarlierDone(CandidateOutcome[] outcomes, int winnerIndex) {
        for (int i = 0; i < winnerIndex; i++) {
            if (outcomes[i] == null) {
                return false;
            }
        }
        return true;
    }

    /**
     * 2026-11-30 用户反馈「实时卡把 result.Response.Tps 这种裸键摊平，不直观」：
     * 在原始 result 之外追加**结构化视图**（groups/topic/group/queue 四种），前端按视图渲染
     * 控制台式表格；原始 result 保留（MCP 与排障仍要看原样）。字段值仍由服务端格式化。
     */
    static void attachView(Map<String, Object> out) {
        attachView(out, text(out.get("groupId")));
    }

    @SuppressWarnings("unchecked")
    static void attachView(Map<String, Object> out, String requestedGroup) {
        Object raw = out.get("result");
        if (!(raw instanceof Map)) {
            return;
        }
        Map<?, ?> response = payloadOf((Map<?, ?>) raw);
        if (response == null) {
            return;
        }
        Object resultArray = response.get("Result");
        if (resultArray instanceof List && !((List<?>) resultArray).isEmpty()
                && ((List<?>) resultArray).get(0) instanceof Map) {
            // DescribeGroupInfo：Result 是数组（每元素一个组），Members 在元素内。
            Map<?, ?> first = (Map<?, ?>) ((List<?>) resultArray).get(0);
            Object members = first.get("Members");
            if (members instanceof List) {
                List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
                for (Object item : (List<?>) members) {
                    if (!(item instanceof Map)) {
                        continue;
                    }
                    Map<?, ?> m = (Map<?, ?>) item;
                    Map<String, Object> row = new LinkedHashMap<String, Object>();
                    String clientHost = stripLeadingSlash(text(m.get("ClientHost")));
                    putIfPresent(row, "ClientId", m.get("ClientId"));
                    putIfPresent(row, "ClientHost", clientHost);
                    putIfPresent(row, "ClientAddr", clientHost);
                    putIfPresent(row, "ClientIp", clientHost);
                    putIfPresent(row, "MemberId", m.get("MemberId"));
                    rows.add(row);
                }
                Map<String, Object> info = new LinkedHashMap<String, Object>();
                putIfPresent(info, "state", first.get("State"));
                putIfPresent(info, "State", first.get("State"));
                putIfPresent(info, "protocol", first.get("Protocol"));
                putIfPresent(info, "Protocol", first.get("Protocol"));
                putIfPresent(info, "memberCount", rows.size());
                putIfPresent(info, "MemberCount", rows.size());
                Map<String, Object> groupView = new LinkedHashMap<String, Object>();
                groupView.put("groupInfo", info);
                groupView.put("members", rows);
                groupView.put("membersSource", "cloud-api");
                out.put("view", groupView);
                return;
            }
        }
        // CKAFKA 的详情又嵌一层 Result（TopicList/GroupList 在其内）；仅在顶层无业务键时下钻，
        // 避免 TROCKET/TRABBIT 的平铺响应被误判。
        if (response.get("Result") instanceof Map && !hasResourceIdentity(response)) {
            response = (Map<?, ?>) response.get("Result");
        }
        Map<String, Object> view = new LinkedHashMap<String, Object>();
        attachConsumerConnections(response, view);
        attachGroupTopicsView(response, view);
        attachTopicSubscriptionsView(response, view, requestedGroup);

        attachTopicView(response, view);
        attachKafkaTopicStatusView(response, view);
        attachConsumerGroupsView(response, view);
        attachGroupView(response, view, requestedGroup);
        attachKafkaProgressView(response, view);
        attachRocketMqLagView(response, view);
        attachOnsAccumulateView(response, view);
        attachQueueView(response, view, requestedQueueName(out));
        Object info = view.get("groupInfo");
        if (requestedGroup != null && info instanceof Map
                && ((Map<?, ?>) info).get("ConsumerGroupName") == null) {
            // 2026-11-30 生产：腾讯 TROCKET DescribeConsumerGroup 不回组名，
            // 卡片只有请求参数知道它是哪个组——回填，别让「消费组」一格空着。
            ((Map<String, Object>) info).put("ConsumerGroupName", requestedGroup);
        }
        if (!view.isEmpty()) {
            out.put("view", view);
        }
    }

    /** TROCKET 组→订阅 Topic（DescribeConsumerClient.TopicList 聚合）：topics[] → view.topicLag。 */
    @SuppressWarnings("unchecked")
    private static void attachGroupTopicsView(Map<?, ?> response, Map<String, Object> view) {
        Object topics = response.get("topics");
        if (!(topics instanceof List)) {
            return;
        }
        List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
        for (Object item : (List<?>) topics) {
            if (!(item instanceof Map)) {
                continue;
            }
            Map<?, ?> topic = (Map<?, ?>) item;
            Map<String, Object> row = new LinkedHashMap<String, Object>();
            putIfPresent(row, "TopicName", first(topic, "TopicName", "Topic"));
            putIfPresent(row, "ConsumerLag", topic.get("ConsumerLag"));
            putIfPresent(row, "QueueNum", topic.get("QueueNum"));
            putIfPresent(row, "SubString", topic.get("SubString"));
            putIfPresent(row, "LastUpdateTime", topic.get("LastUpdateTime"));
            rows.add(row);
        }
        if (!rows.isEmpty()) {
            view.put("topicLag", rows);
            view.put("topicLagSource", "trocket-client-detail");
        }
    }

    /**
     * 消费者实例（IP）视图（2026-11-30 用户实报「看不到消费者实例 ip 列表」）：
     * - 阿里云 RocketMQ5 ListConsumerConnections：body.data.connections[{clientId,hostname,egressIp,language,version,messageModel}]
     * - 腾讯 TROCKET DescribeConsumerClientList：Response.Data[{ClientId,ClientAddr,Language,Version,ConsumerLag}]
     * 客户端地址优先 hostname（RocketMQ5 里含义是客户端 IP），其次 ClientAddr（形态 ip:port）。
     */
    private static void attachConsumerConnections(Map<?, ?> response, Map<String, Object> view) {
        Object list = response.get("connections");
        if (!(list instanceof List)) {
            list = response.get("Data");
        }
        if (!(list instanceof List)) {
            Object data = response.get("data");
            if (data instanceof Map) {
                list = ((Map<?, ?>) data).get("connections");
            }
        }
        // ONS OnsConsumerGetConnection：兼容 PascalCase (Data.ConnectionList.ConnectionDo) 与 Jackson camelCase (data.connectionList.connectionDo / connectionList.connectionDo)
        if (!(list instanceof List)) {
            Object connList = response.get("connectionList");
            if (connList == null) {
                connList = response.get("ConnectionList");
            }
            if (connList == null && response.get("Data") instanceof Map) {
                connList = first((Map<?, ?>) response.get("Data"), "ConnectionList", "connectionList");
            }
            if (connList == null && response.get("data") instanceof Map) {
                connList = first((Map<?, ?>) response.get("data"), "connectionList", "ConnectionList");
            }
            if (connList instanceof Map) {
                Object dos = first((Map<?, ?>) connList, "ConnectionDo", "connectionDo");
                if (dos instanceof List) {
                    list = dos;
                }
            }
        }
        if (!(list instanceof List)) {
            return;
        }
        List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
        for (Object item : (List<?>) list) {
            if (!(item instanceof Map)) {
                continue;
            }
            Map<?, ?> m = (Map<?, ?>) item;
            Object clientId = first(m, "clientId", "ClientId");
            Object clientAddr = first(m, "hostname", "ClientAddr", "clientAddr", "ClientIp", "clientIp", "address");
            if (clientId == null && clientAddr == null) {
                continue;
            }
            Map<String, Object> row = new LinkedHashMap<String, Object>();
            String normalizedIp = stripLeadingSlash(text(clientAddr));
            putIfPresent(row, "ClientId", clientId);
            putIfPresent(row, "ClientAddr", clientAddr);
            putIfPresent(row, "ClientIp", normalizedIp);
            putIfPresent(row, "EgressIp", first(m, "egressIp", "EgressIp"));
            putIfPresent(row, "Language", first(m, "language", "Language"));
            putIfPresent(row, "Version", first(m, "version", "Version"));
            putIfPresent(row, "MessageModel", first(m, "messageModel", "MessageModel"));
            putIfPresent(row, "ConsumerLag", first(m, "consumerLag", "ConsumerLag"));
            rows.add(row);
        }
        if (!rows.isEmpty()) {
            view.put("members", rows);
            view.put("membersSource", "cloud-api");
        }
    }

    /**
     * 从位置自身推断环境（2026-11-30）：优先 Nacos 命名空间（prd/qa/uat/intl-prd），
     * 其次实例名线索。位置只记 mse-*（Nacos）时，这就是「按命名空间推断云实例」的锚点。
     */
    static String inferEnvironmentFromLocation(InfrastructureResourceLocationVO loc) {
        if (loc == null) {
            return "";
        }
        String ns = !blank(loc.getNamespaceId()) ? loc.getNamespaceId() : loc.getNamespace();
        String normalized = normalizeEnvironment(ns);
        if (!blank(normalized)) {
            return normalized;
        }
        String hint = environmentHintOf(loc.getInstanceName());
        return hint == null ? "" : hint;
    }

    /** 实例名里的环境线索（uat2-rmq-5-tx → uat；prd-rmq-bond → prod）；无线索返回 null。 */
    static String environmentHintOf(String instanceName) {
        if (blank(instanceName)) {
            return null;
        }
        String name = instanceName.toLowerCase();
        java.util.regex.Matcher matcher = java.util.regex.Pattern
                .compile("(^|[^a-z])(uat|qa|sit|test|dev|prd|prod)([0-9]*)([^a-z]|$)")
                .matcher(name);
        if (!matcher.find()) {
            return null;
        }
        String token = matcher.group(2);
        if ("uat".equals(token)) return "uat";
        if ("qa".equals(token)) return "qa";
        if ("sit".equals(token) || "test".equals(token)) return "test";
        if ("dev".equals(token)) return "dev";
        return "prod";
    }

    static String normalizeEnvironment(String environment) {
        if (blank(environment)) {
            return "";
        }
        String env = environment.trim().toLowerCase();
        if ("prd".equals(env) || "production".equals(env)) return "prod";
        if ("sit".equals(env)) return "test";
        // Nacos 命名空间常带前缀/后缀（intl-prd / prd2）：仍归入 prod，供实例环境过滤使用。
        if (env.endsWith("-prd") || env.endsWith("-prod") || "prd2".equals(env)) return "prod";
        if (env.startsWith("prd-") || env.startsWith("prod-")) return "prod";
        return env;
    }

    /**
     * 2026-11-30：阿里云 MQ 三代的响应都没有腾讯的 {@code Response} 包裹——RocketMQ5/ALIKAFKA
     * 的 tea SDK 把业务字段放在顶层 {@code data}，ALIKAFKA GetConsumerProgress 更是顶层
     * {@code consumerProgress}。此前只认 Response/result.Response，于是这几类「详情永远空视图、
     * 界面只能摊平裸键」，与用户「元信息不直观」的反馈同根。
     */
    private static Map<?, ?> payloadOf(Map<?, ?> raw) {
        Object node = raw.get("Response");
        if (!(node instanceof Map)) {
            Object result = raw.get("result");
            if (result instanceof Map) {
                Map<?, ?> nested = (Map<?, ?>) result;
                node = nested.get("Response");
                if (!(node instanceof Map)) {
                    node = nested.get("data");
                }
                // 2026-11-30 生产：detail() 的 result 是 cloud.query 信封
                // {provider,...,result:{code,consumerProgress|topicStatus}}；阿里 tea 载荷
                // 没有 Response/data 包裹，必须把信封内层当业务体，否则视图仍恒空。
                if (!(node instanceof Map) && hasTeaBusinessKeys(nested)) {
                    node = nested;
                }
            }
        }
        if (!(node instanceof Map) && raw.get("data") instanceof Map) {
            node = raw.get("data");
        }
        if (node instanceof Map) {
            return (Map<?, ?>) node;
        }
        if (hasTeaBusinessKeys(raw)) {
            return raw;
        }
        return null;
    }

    private static boolean hasTeaBusinessKeys(Map<?, ?> node) {
        if (node.get("consumerProgress") != null || node.get("topicLagMap") != null
                || node.get("topicStatus") != null
                || node.get("topicSubscribeStatus") != null
                || node.get("consumerList") != null
                // RocketMQ5 ListTopicSubscriptions / ListConsumerGroupSubscriptions 顶层 data 是 List
                || node.get("data") instanceof List
                // TROCKET 组→订阅 Topic 聚合载荷（consumer-client-topics）也需被识别
                || node.get("topics") instanceof List
                // Tencent / Aliyun RabbitMQ 队列列表
                || node.get("QueueInfoList") instanceof List
                || node.get("queues") instanceof List
                || node.get("Queues") instanceof List) {
            return true;
        }
        Object upperData = node.get("Data");
        if (upperData instanceof Map) {
            Map<?, ?> d = (Map<?, ?>) upperData;
            if (d.get("ConnectionList") instanceof Map || d.get("TotalDiff") != null
                    || d.get("DetailInTopicList") instanceof Map || d.get("SubscribeInfoDo") instanceof List
                    || d.get("SubscriptionDataList") instanceof Map || d.get("Queues") instanceof List) {
                return true;
            }
        }
        Object lowerData = node.get("data");
        if (lowerData instanceof Map) {
            Map<?, ?> d = (Map<?, ?>) lowerData;
            if (d.get("connectionList") instanceof Map || d.get("totalDiff") != null
                    || d.get("detailInTopicList") instanceof Map || d.get("subscribeInfoDo") instanceof List
                    || d.get("subscriptionDataList") instanceof Map || d.get("queues") instanceof List) {
                return true;
            }
        }
        return false;
    }

    /**
     * 解析跨云 Topic 订阅消费组 & RocketMQ5 消费组订阅关系：
     * - RocketMQ5 ListTopicSubscriptions / ListConsumerGroupSubscriptions: {@code data[]}
     * - ONS OnsTopicSubDetail: {@code data.subscriptionDataList.subscriptionDataList[]}
     * - ALIKAFKA GetTopicSubscribeStatus: {@code topicSubscribeStatus.consumerGroups[]}
     */
    private static void attachTopicSubscriptionsView(Map<?, ?> response, Map<String, Object> view,
                                                     String requestedGroup) {
        // 1) ALIKAFKA GetTopicSubscribeStatus
        Object kafkaSub = first(response, "topicSubscribeStatus", "TopicSubscribeStatus");
        if (kafkaSub instanceof Map) {
            Map<?, ?> ks = (Map<?, ?>) kafkaSub;
            Object groupsObj = first(ks, "consumerGroups", "ConsumerGroups");
            String topicName = text(first(ks, "topic", "Topic"));
            if (groupsObj instanceof List) {
                List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
                for (Object item : (List<?>) groupsObj) {
                    String grp = text(item);
                    if (blank(grp)) {
                        continue;
                    }
                    Map<String, Object> row = new LinkedHashMap<String, Object>();
                    row.put("ConsumerGroup", grp);
                    rows.add(row);
                }
                Map<String, Object> info = new LinkedHashMap<String, Object>();
                putIfPresent(info, "TopicName", topicName);
                info.put("GroupCount", Integer.valueOf(rows.size()));
                if (!view.containsKey("topicInfo")) {
                    view.put("topicInfo", info);
                }
                view.put("subscriptions", rows);
                if (!view.containsKey("groups")) {
                    view.put("groups", rows);
                }
                putGroupSummary(view, rows.size(), 0, 0, 0L);
                return;
            }
        }
        // 2) ONS OnsTopicSubDetail
        Object onsSubList = null;
        Object subDataList = first(response, "subscriptionDataList", "SubscriptionDataList");
        if (subDataList == null && response.get("data") instanceof Map) {
            subDataList = first((Map<?, ?>) response.get("data"), "subscriptionDataList", "SubscriptionDataList");
        }
        if (subDataList == null && response.get("Data") instanceof Map) {
            subDataList = first((Map<?, ?>) response.get("Data"), "SubscriptionDataList", "subscriptionDataList");
        }
        if (subDataList instanceof Map) {
            onsSubList = first((Map<?, ?>) subDataList, "subscriptionDataList", "SubscriptionDataList");
        } else if (subDataList instanceof List) {
            onsSubList = subDataList;
        }
        if (onsSubList instanceof List) {
            List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
            int onlineCount = 0;
            int offlineCount = 0;
            for (Object item : (List<?>) onsSubList) {
                if (!(item instanceof Map)) {
                    continue;
                }
                Map<?, ?> m = (Map<?, ?>) item;
                Object grp = first(m, "groupId", "GroupId", "consumerGroupId", "ConsumerGroup");
                if (grp == null) {
                    continue;
                }
                Map<String, Object> row = new LinkedHashMap<String, Object>();
                row.put("ConsumerGroup", grp);
                Boolean online = asBoolean(first(m, "online", "Online"));
                if (online != null) {
                    row.put("IsOnline", online);
                    row.put("OnlineStatus", online.booleanValue() ? "ONLINE" : "OFFLINE");
                    if (online.booleanValue()) {
                        onlineCount++;
                    } else {
                        offlineCount++;
                    }
                }
                putIfPresent(row, "ConsumeModel", first(m, "messageModel", "MessageModel"));
                putIfPresent(row, "SubString", first(m, "subString", "SubString"));
                rows.add(row);
            }
            if (!rows.isEmpty()) {
                view.put("subscriptions", rows);
                if (!view.containsKey("groups")) {
                    view.put("groups", rows);
                }
                putGroupSummary(view, rows.size(), onlineCount, offlineCount, 0L);
            }
            return;
        }
        // 3) RocketMQ5 ListTopicSubscriptions / ListConsumerGroupSubscriptions: data[]
        Object dataList = response.get("data");
        if (dataList instanceof List && !((List<?>) dataList).isEmpty()
                && ((List<?>) dataList).get(0) instanceof Map) {
            Map<?, ?> sample = (Map<?, ?>) ((List<?>) dataList).get(0);
            if (sample.get("consumerGroupId") == null && sample.get("topicName") == null) {
                return;
            }
            boolean isGroupSubQuery = !blank(requestedGroup) || sample.containsKey("topicCreated");
            if (isGroupSubQuery) {
                List<Map<String, Object>> subTopics = new ArrayList<Map<String, Object>>();
                for (Object item : (List<?>) dataList) {
                    if (!(item instanceof Map)) {
                        continue;
                    }
                    Map<?, ?> m = (Map<?, ?>) item;
                    Object tName = first(m, "topicName", "TopicName");
                    if (tName == null) {
                        continue;
                    }
                    Map<String, Object> row = new LinkedHashMap<String, Object>();
                    row.put("TopicName", tName);
                    putIfPresent(row, "SubString", first(m, "filterExpression", "subString"));
                    putIfPresent(row, "ExpressionType", first(m, "filterExpressionType", "expressionType"));
                    putIfPresent(row, "ConsumeModel", first(m, "messageModel", "MessageModel"));
                    putIfPresent(row, "SubscriptionStatus", first(m, "subscriptionStatus", "status"));
                    putIfPresent(row, "Consistency", m.get("consistency"));
                    subTopics.add(row);
                }
                if (!subTopics.isEmpty()) {
                    view.put("subscribedTopics", subTopics);
                }
            } else {
                List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
                int onlineCount = 0;
                int offlineCount = 0;
                for (Object item : (List<?>) dataList) {
                    if (!(item instanceof Map)) {
                        continue;
                    }
                    Map<?, ?> m = (Map<?, ?>) item;
                    Object grp = first(m, "consumerGroupId", "ConsumerGroup", "groupId");
                    if (grp == null) {
                        continue;
                    }
                    Map<String, Object> row = new LinkedHashMap<String, Object>();
                    row.put("ConsumerGroup", grp);
                    String status = text(first(m, "subscriptionStatus", "status"));
                    putIfPresent(row, "Status", status);
                    if ("ONLINE".equalsIgnoreCase(status)) {
                        row.put("IsOnline", Boolean.TRUE);
                        row.put("OnlineStatus", "ONLINE");
                        onlineCount++;
                    } else if ("OFFLINE".equalsIgnoreCase(status)) {
                        row.put("IsOnline", Boolean.FALSE);
                        row.put("OnlineStatus", "OFFLINE");
                        offlineCount++;
                    }
                    putIfPresent(row, "ConsumeModel", first(m, "messageModel", "MessageModel"));
                    putIfPresent(row, "SubString", first(m, "filterExpression", "subString"));
                    putIfPresent(row, "ExpressionType", first(m, "filterExpressionType", "expressionType"));
                    putIfPresent(row, "Consistency", m.get("consistency"));
                    rows.add(row);
                }
                if (!rows.isEmpty()) {
                    view.put("subscriptions", rows);
                    if (!view.containsKey("groups")) {
                        view.put("groups", rows);
                    }
                    putGroupSummary(view, rows.size(), onlineCount, offlineCount, 0L);
                }
            }
        }
    }

    private static void putGroupSummary(Map<String, Object> view, int total, int online, int offline, long totalLag) {
        Map<String, Object> summary = new LinkedHashMap<String, Object>();
        summary.put("TotalCount", Integer.valueOf(total));
        summary.put("OnlineCount", Integer.valueOf(online));
        summary.put("OfflineCount", Integer.valueOf(offline));
        summary.put("TotalLag", Long.valueOf(totalLag));
        view.put("groupSummary", summary);
    }

    private static boolean hasResourceIdentity(Map<?, ?> node) {
        return first(node, "Topic", "TopicName", "topicName",
                "ConsumerGroup", "ConsumerGroupName", "consumerGroupId",
                "GroupList", "GroupListForMonitor") != null;
    }

    /** TOPIC：基础信息 + 订阅 Group 表（TROCKET SubscriptionData / CKAFKA 按 TopicList[0] 下钻）。 */
    private static void attachTopicView(Map<?, ?> source, Map<String, Object> view) {
        Map<?, ?> response = source;
        Object topicList = response.get("TopicList");
        if (first(response, "Topic", "TopicName", "topicName") == null
                && topicList instanceof List && !((List<?>) topicList).isEmpty()
                && ((List<?>) topicList).get(0) instanceof Map) {
            // CKAFKA DescribeTopicDetail：Topic 字段在 Result.TopicList[0]
            response = (Map<?, ?>) ((List<?>) topicList).get(0);
        }
        Object name = first(response, "Topic", "TopicName", "topicName");
        if (name == null) {
            return;
        }
        Map<String, Object> info = new LinkedHashMap<String, Object>();
        putIfPresent(info, "TopicName", name);
        putIfPresent(info, "TopicType", first(response, "TopicType", "messageType"));
        putIfPresent(info, "QueueNum", first(response, "QueueNum", "TopicQueueNum", "queueNum"));
        putIfPresent(info, "PartitionNum", first(response, "PartitionNum", "partitionNum"));
        putIfPresent(info, "ReplicaNum", first(response, "ReplicaNum", "replicaNum"));
        putIfPresent(info, "MsgTTL", first(response, "MsgTTL", "msgTTL"));
        putIfPresent(info, "MaxSendTps", first(response, "MaxSendTps", "maxSendTps"));
        putIfPresent(info, "LiteTopicExpiration", first(response, "LiteTopicExpiration", "liteTopicExpiration"));
        putIfPresent(info, "SubscriptionCount", first(response, "SubscriptionCount", "SubscribeTopicNum"));
        putIfPresent(info, "Status", first(response, "Status", "status"));
        putIfPresent(info, "CreatedTime", first(response, "CreatedTime", "CreateTime", "createTime"));
        putIfPresent(info, "LastUpdateTime", first(response, "LastUpdateTime", "updateTime"));
        putIfPresent(info, "Remark", first(response, "Remark", "remark", "Note", "note"));
        putIfPresent(info, "InstanceId", first(response, "InstanceId", "instanceId"));
        putIfPresent(info, "RegionId", first(response, "RegionId", "regionId"));
        view.put("topicInfo", info);
        Object subs = response.get("SubscriptionData");
        if (subs instanceof List) {
            List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
            int onlineCount = 0;
            long totalLag = 0L;
            for (Object item : (List<?>) subs) {
                if (!(item instanceof Map)) {
                    continue;
                }
                Map<?, ?> m = (Map<?, ?>) item;
                Map<String, Object> row = new LinkedHashMap<String, Object>();
                for (String key : new String[]{"ConsumerGroup", "IsOnline", "ConsumeType",
                        "ConsumeModel", "SubString", "ExpressionType", "ConsumerLag",
                        "MaxRetryTimes", "ConsumeMessageOrderly"}) {
                    putIfPresent(row, key, m.get(key));
                }
                Boolean online = asBoolean(m.get("IsOnline"));
                if (online != null) {
                    row.put("OnlineStatus", online.booleanValue() ? "ONLINE" : "OFFLINE");
                    if (online.booleanValue()) {
                        onlineCount++;
                    }
                }
                long lagVal = number(m.get("ConsumerLag"));
                if (lagVal > 0L) {
                    totalLag += lagVal;
                }
                rows.add(row);
            }
            view.put("subscriptions", rows);
            if (!view.containsKey("groups")) {
                view.put("groups", rows);
            }
            info.put("GroupCount", Integer.valueOf(rows.size()));
            info.put("OnlineGroupCount", Integer.valueOf(onlineCount));
            info.put("TotalConsumerLag", Long.valueOf(totalLag));
        }
    }

    /**
     * topic-groups / consumer-groups 列表标准化视图：当云 API 已返回在线态、堆积量、消费类型等字段时，
     * 规范化输出 {@code view.groups} 与 {@code view.groupSummary}，前端打开即见实时健康摘要。
     */
    private static void attachConsumerGroupsView(Map<?, ?> response, Map<String, Object> view) {
        if (view.containsKey("groups")) {
            return;
        }
        Object rawList = null;
        if (response.get("list") instanceof List) {
            rawList = response.get("list");
        } else if (response.get("Data") instanceof List) {
            rawList = response.get("Data");
        } else if (response.get("GroupList") instanceof List) {
            rawList = response.get("GroupList");
        } else if (nested(response, "consumerList", "consumerVO") instanceof List) {
            rawList = nested(response, "consumerList", "consumerVO");
        } else if (nested(response, "Data", "SubscribeInfoDo") instanceof List) {
            rawList = nested(response, "Data", "SubscribeInfoDo");
        }
        if (!(rawList instanceof List) || ((List<?>) rawList).isEmpty()) {
            return;
        }
        // CKafka DescribeConsumerGroup（单组详情）的 GroupList 含 ConsumerGroupName/SubscribedInfo，留给 attachGroupView
        Object firstElem = ((List<?>) rawList).get(0);
        if (firstElem instanceof Map) {
            Map<?, ?> firstMap = (Map<?, ?>) firstElem;
            if (firstMap.get("ConsumerGroupName") != null || firstMap.get("SubscribedInfo") != null
                    || firstMap.get("ClientId") != null || firstMap.get("clientId") != null) {
                return;
            }
        }
        List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
        int onlineCount = 0;
        int offlineCount = 0;
        long totalLag = 0L;
        for (Object item : (List<?>) rawList) {
            if (!(item instanceof Map)) {
                continue;
            }
            Map<?, ?> m = (Map<?, ?>) item;
            Object groupName = first(m, "ConsumerGroup", "consumerGroupId", "Group", "GroupId", "consumerId");
            if (groupName == null) {
                continue;
            }
            Map<String, Object> row = new LinkedHashMap<String, Object>();
            row.put("ConsumerGroup", groupName);
            Boolean online = inferGroupOnline(m);
            if (online != null) {
                row.put("IsOnline", online);
                row.put("OnlineStatus", online.booleanValue() ? "ONLINE" : "OFFLINE");
                if (online.booleanValue()) {
                    onlineCount++;
                } else {
                    offlineCount++;
                }
            }
            Object lag = first(m, "ConsumerLag", "consumerLag", "readyCount", "totalDiff");
            putIfPresent(row, "ConsumerLag", lag);
            long lagNum = number(lag);
            if (lagNum > 0L) {
                totalLag += lagNum;
            }
            putIfPresent(row, "ConsumerNum", first(m, "ConsumerNum", "consumerNum"));
            putIfPresent(row, "ConsumeType", first(m, "ConsumeType", "consumeType",
                    "deliveryOrderType", "GroupType", "Protocol"));
            putIfPresent(row, "ConsumeModel", first(m, "ConsumeModel", "MessageModel", "messageModel"));
            putIfPresent(row, "Status", first(m, "Status", "status", "State", "state"));
            putIfPresent(row, "Tps", first(m, "Tps", "tps"));
            putIfPresent(row, "SubString", first(m, "SubString", "subString"));
            putIfPresent(row, "ExpressionType", first(m, "ExpressionType", "expressionType"));
            putIfPresent(row, "Remark", first(m, "Remark", "remark"));
            rows.add(row);
        }
        if (rows.isEmpty()) {
            return;
        }
        view.put("groups", rows);
        Map<String, Object> summary = new LinkedHashMap<String, Object>();
        summary.put("TotalCount", Integer.valueOf(rows.size()));
        summary.put("OnlineCount", Integer.valueOf(onlineCount));
        summary.put("OfflineCount", Integer.valueOf(offlineCount));
        summary.put("TotalLag", Long.valueOf(totalLag));
        view.put("groupSummary", summary);
    }

    private static Boolean inferGroupOnline(Map<?, ?> group) {
        Boolean explicit = asBoolean(first(group, "IsOnline", "isOnline", "Online", "online"));
        if (explicit != null) {
            return explicit;
        }
        Object consumerNum = first(group, "ConsumerNum", "consumerNum");
        long num = number(consumerNum);
        if (num >= 0L) {
            return Boolean.valueOf(num > 0L);
        }
        String state = text(first(group, "State", "state"));
        if (state != null) {
            if ("STABLE".equalsIgnoreCase(state) || "ONLINE".equalsIgnoreCase(state)) {
                return Boolean.TRUE;
            }
            if ("EMPTY".equalsIgnoreCase(state) || "DEAD".equalsIgnoreCase(state)
                    || "OFFLINE".equalsIgnoreCase(state)) {
                return Boolean.FALSE;
            }
        }
        return null;
    }

    private static Boolean asBoolean(Object value) {
        if (value instanceof Boolean) {
            return (Boolean) value;
        }
        if (value instanceof String) {
            String s = ((String) value).trim();
            if ("true".equalsIgnoreCase(s)) {
                return Boolean.TRUE;
            }
            if ("false".equalsIgnoreCase(s)) {
                return Boolean.FALSE;
            }
        }
        return null;
    }

    /**
     * ALIKAFKA GetTopicStatus：顶层 {@code topicStatus.offsetTable.offsetTable[]}，
     * 每分区 minOffset/maxOffset（控制台 Topic 详情的「分区位点」同源）。
     */
    private static void attachKafkaTopicStatusView(Map<?, ?> response, Map<String, Object> view) {
        Object statusNode = response.get("topicStatus");
        if (!(statusNode instanceof Map)) {
            return;
        }
        Map<?, ?> status = (Map<?, ?>) statusNode;
        Object rowsNode = nested(status, "offsetTable", "offsetTable");
        if (!(rowsNode instanceof List)) {
            return;
        }
        List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
        for (Object node : (List<?>) rowsNode) {
            if (!(node instanceof Map)) {
                continue;
            }
            Map<?, ?> item = (Map<?, ?>) node;
            long min = number(item.get("minOffset"));
            long max = number(item.get("maxOffset"));
            Map<String, Object> row = new LinkedHashMap<String, Object>();
            putIfPresent(row, "TopicName", item.get("topic"));
            putIfPresent(row, "Partition", item.get("partition"));
            putIfPresent(row, "MinOffset", min >= 0 ? Long.valueOf(min) : null);
            putIfPresent(row, "MaxOffset", max >= 0 ? Long.valueOf(max) : null);
            if (min >= 0 && max >= 0) {
                row.put("MessageCount", max - min);
            }
            long updated = number(item.get("lastUpdateTimestamp"));
            putIfPresent(row, "LastUpdateTimestamp", updated > 0 ? Long.valueOf(updated) : null);
            rows.add(row);
        }
        if (rows.isEmpty()) {
            return;
        }
        Map<String, Object> info = new LinkedHashMap<String, Object>();
        putIfPresent(info, "TopicName", rows.get(0).get("TopicName"));
        info.put("PartitionCount", rows.size());
        if (!view.containsKey("topicInfo")) {
            view.put("topicInfo", info);
        }
        view.put("topicPartitions", rows);
    }

    /** CONSUMER_GROUP：Group 概要 + 订阅 Topic 表（RocketMQ5 data 驼峰键一并识别）。 */
    private static void attachGroupView(Map<?, ?> source, Map<String, Object> view, String requestedGroup) {
        Map<?, ?> response = source;
        if (view.containsKey("groups") && response.get("GroupList") instanceof List
                && first(response, "ConsumerGroup", "ConsumerGroupName", "consumerGroupId") == null) {
            // consumer-groups 列表响应已由 attachConsumerGroupsView 规范化，不误识别成单组 groupInfo
            return;
        }
        boolean groupLike = first(response, "ConsumerGroup", "ConsumerGroupName", "consumerGroupId",
                "GroupList", "GroupListForMonitor") != null;
        if (!groupLike && requestedGroup != null
                && first(response, "ConsumerNum", "ConsumerLag", "Tps", "ConsumeType", "ConsumeEnable") != null
                && first(response, "Topic", "TopicName", "topicName") == null) {
            // 腾讯 TROCKET DescribeConsumerGroup 不回组名，但回 ConsumerNum/Tps/ConsumeType
            // 等只有组才有的字段；配合请求里的 groupId 判成组，别让视图恒空。
            groupLike = true;
        }
        if (!groupLike) {
            return;
        }
        // CKAFKA 的组字段在 GroupList[0]（ConsumerGroupName），顶层只有计数；
        // TROCKET 的组字段在 Response 顶层。先顶层、后 GroupList[0] 兜底。
        Map<?, ?> groupSource = response;
        Object groups = response.get("GroupList");
        if (groups instanceof List && !((List<?>) groups).isEmpty()
                && ((List<?>) groups).get(0) instanceof Map) {
            Map<?, ?> firstGroup = (Map<?, ?>) ((List<?>) groups).get(0);
            if (firstGroup.get("ConsumerGroupName") != null || firstGroup.get("ConsumerGroup") != null) {
                groupSource = firstGroup;
            }
        }
        Map<String, Object> info = new LinkedHashMap<String, Object>();
        putKeys(info, "ConsumerGroupName", groupSource, response,
                "ConsumerGroup", "ConsumerGroupName", "consumerGroupId");
        putKeys(info, "ConsumerNum", groupSource, response, "ConsumerNum");
        putKeys(info, "Tps", groupSource, response, "Tps");
        putKeys(info, "ConsumerLag", groupSource, response, "ConsumerLag");
        putKeys(info, "ConsumeType", groupSource, response, "ConsumeType");
        putKeys(info, "ConsumeModel", groupSource, response, "ConsumeModel", "MessageModel", "messageModel");
        putKeys(info, "DeliveryOrderType", groupSource, response, "deliveryOrderType");
        putKeys(info, "ConsumeEnable", groupSource, response, "ConsumeEnable");
        putKeys(info, "ConsumeMessageOrderly", groupSource, response, "ConsumeMessageOrderly");
        putKeys(info, "MaxReceiveTps", groupSource, response, "MaxReceiveTps", "maxReceiveTps");
        putKeys(info, "Status", groupSource, response, "Status", "status");
        putKeys(info, "SubString", groupSource, response, "SubString");
        putKeys(info, "TotalTopic", groupSource, response, "TotalTopic");
        putKeys(info, "TotalPartition", groupSource, response, "TotalPartition");
        putKeys(info, "CreatedTime", groupSource, response, "CreatedTime", "CreateTime", "createTime");
        putKeys(info, "LastUpdateTime", groupSource, response, "LastUpdateTime", "updateTime");
        putKeys(info, "Remark", groupSource, response, "Remark", "remark");
        putKeys(info, "MaxRetryTimes", groupSource, response, "MaxRetryTimes");
        putKeys(info, "DeadLetterTargetTopic", groupSource, response, "DeadLetterTargetTopic");
        // RocketMQ5 consumer-detail 的重试策略是嵌套对象
        Object retry = groupSource.get("consumeRetryPolicy");
        if (retry instanceof Map) {
            Map<?, ?> r = (Map<?, ?>) retry;
            putIfPresent(info, "RetryPolicy", r.get("retryPolicy"));
            if (info.get("MaxRetryTimes") == null) {
                putIfPresent(info, "MaxRetryTimes", r.get("maxRetryTimes"));
            }
            putIfPresent(info, "FixedIntervalRetryTime", r.get("fixedIntervalRetryTime"));
            if (info.get("DeadLetterTargetTopic") == null) {
                putIfPresent(info, "DeadLetterTargetTopic", r.get("deadLetterTargetTopic"));
            }
        }
        // 腾讯 TROCKET 的重试策略同样是嵌套对象：{PolicyType, RetryInterval}
        Object trocketRetry = groupSource.get("RetryPolicy");
        if (trocketRetry instanceof Map) {
            Map<?, ?> r = (Map<?, ?>) trocketRetry;
            putIfPresent(info, "RetryPolicy", r.get("PolicyType"));
            putIfPresent(info, "RetryInterval", r.get("RetryInterval"));
        } else if (trocketRetry != null) {
            putIfPresent(info, "RetryPolicy", trocketRetry);
        }
        view.put("groupInfo", info);
        List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
        List<Map<String, Object>> partitionRows = new ArrayList<Map<String, Object>>();
        collectKafkaSubscribed(response, rows, partitionRows);
        if (!rows.isEmpty()) {
            view.put("subscribedTopics", rows);
        } else if (groupSource != response) {
            // 2026-11-30 生产实测：CKafka DescribeConsumerGroup 对多数组不返回
            // SubscribedInfo（列表里有该组，按组查只回计数/空订阅）。这是云侧限制，
            // 不是加载失败；如实标注，避免用户以为面板坏了。
            view.put("subscriptionsNote",
                    "云侧未返回订阅明细（DescribeConsumerGroup 只回了组计数）；"
                            + "订阅 Topic 可在实例的 Topic 列表里按组反查");
        }
        if (!partitionRows.isEmpty() && !view.containsKey("partitionLag")) {
            view.put("partitionLag", partitionRows);
        }
    }

    /**
     * ALIKAFKA GetConsumerProgress：顶层 {@code consumerProgress}，按 topic/分区回
     * brokerOffset（最新位点）/consumerOffset（提交位点）/clientId——与控制台消费组详情同源。
     */
    private static void attachKafkaProgressView(Map<?, ?> response, Map<String, Object> view) {
        Object progressNode = response.get("consumerProgress");
        if (!(progressNode instanceof Map)) {
            return;
        }
        Map<?, ?> progress = (Map<?, ?>) progressNode;
        Map<String, Object> info = groupInfo(view);
        putIfPresent(info, "State", progress.get("state"));
        putIfPresent(info, "TotalLag", progress.get("totalDiff"));
        putIfPresent(info, "LastConsumeTimestamp", progress.get("lastTimestamp"));
        List<Map<String, Object>> topicRows = new ArrayList<Map<String, Object>>();
        List<Map<String, Object>> partitionRows = new ArrayList<Map<String, Object>>();
        Map<String, Map<String, Object>> members = new LinkedHashMap<String, Map<String, Object>>();
        Object topicList = nested(progress, "topicList", "topicList");
        if (topicList instanceof List) {
            for (Object topicNode : (List<?>) topicList) {
                if (!(topicNode instanceof Map)) {
                    continue;
                }
                Map<?, ?> topic = (Map<?, ?>) topicNode;
                long lagSum = 0;
                int partitions = 0;
                Object offsets = nested(topic, "offsetList", "offsetList");
                if (offsets instanceof List) {
                    for (Object offsetNode : (List<?>) offsets) {
                        if (!(offsetNode instanceof Map)) {
                            continue;
                        }
                        Map<?, ?> offset = (Map<?, ?>) offsetNode;
                        long broker = number(offset.get("brokerOffset"));
                        long consumed = number(offset.get("consumerOffset"));
                        Map<String, Object> row = new LinkedHashMap<String, Object>();
                        putIfPresent(row, "TopicName", topic.get("topic"));
                        putIfPresent(row, "Partition", offset.get("partition"));
                        putIfPresent(row, "BrokerOffset", broker >= 0 ? Long.valueOf(broker) : null);
                        putIfPresent(row, "ConsumerOffset", consumed >= 0 ? Long.valueOf(consumed) : null);
                        if (broker >= 0 && consumed >= 0) {
                            row.put("ConsumerLag", broker - consumed);
                            lagSum += Math.max(0, broker - consumed);
                        }
                        putIfPresent(row, "ClientId", offset.get("clientId"));
                        String ip = text(offset.get("clientIp"));
                        if (ip != null && ip.startsWith("/")) {
                            ip = ip.substring(1);
                        }
                        putIfPresent(row, "ClientIp", ip);
                        putIfPresent(row, "MemberId", offset.get("memberId"));
                        partitionRows.add(row);
                        partitions++;
                        String clientId = text(offset.get("clientId"));
                        if (clientId != null && !members.containsKey(clientId)) {
                            Map<String, Object> member = new LinkedHashMap<String, Object>();
                            member.put("ClientId", clientId);
                            putIfPresent(member, "ClientHost", ip);
                            putIfPresent(member, "ClientAddr", ip);
                            putIfPresent(member, "MemberId", offset.get("memberId"));
                            members.put(clientId, member);
                        }
                    }
                }
                Map<String, Object> topicRow = new LinkedHashMap<String, Object>();
                putIfPresent(topicRow, "TopicName", topic.get("topic"));
                topicRow.put("PartitionCount", partitions);
                Object topicDiff = topic.get("totalDiff");
                topicRow.put("ConsumerLag", topicDiff != null ? topicDiff : lagSum);
                if (progress.get("lastTimestamp") != null) {
                    topicRow.put("LastConsumeTimestamp", progress.get("lastTimestamp"));
                }
                topicRows.add(topicRow);
            }
        }
        if (!topicRows.isEmpty()) {
            view.put("topicLag", topicRows);
        }
        if (!partitionRows.isEmpty()) {
            view.put("partitionLag", partitionRows);
        }
        if (!members.isEmpty()) {
            view.put("members", new ArrayList<Map<String, Object>>(members.values()));
        }
    }

    /** RocketMQ5 GetConsumerGroupLag：{@code totalLag} 总览 + {@code topicLagMap} 按 Topic 明细。 */
    private static void attachRocketMqLagView(Map<?, ?> response, Map<String, Object> view) {
        Object totalNode = response.get("totalLag");
        Object topicMapNode = response.get("topicLagMap");
        boolean hasTotal = totalNode instanceof Map;
        boolean hasTopics = topicMapNode instanceof Map;
        if (!hasTotal && !hasTopics) {
            return;
        }
        if (hasTotal) {
            Map<?, ?> total = (Map<?, ?>) totalNode;
            Map<String, Object> info = groupInfo(view);
            putIfPresent(info, "TotalReadyCount", total.get("readyCount"));
            putIfPresent(info, "TotalInflightCount", total.get("inflightCount"));
            putIfPresent(info, "DeliveryDuration", total.get("deliveryDuration"));
            putIfPresent(info, "LastConsumeTimestamp", total.get("lastConsumeTimestamp"));
        }
        if (hasTopics) {
            List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
            for (Map.Entry<?, ?> entry : ((Map<?, ?>) topicMapNode).entrySet()) {
                if (!(entry.getValue() instanceof Map)) {
                    continue;
                }
                Map<?, ?> lag = (Map<?, ?>) entry.getValue();
                Map<String, Object> row = new LinkedHashMap<String, Object>();
                putIfPresent(row, "TopicName", entry.getKey());
                putIfPresent(row, "ReadyCount", lag.get("readyCount"));
                putIfPresent(row, "ConsumerLag", lag.get("readyCount"));
                putIfPresent(row, "InflightCount", lag.get("inflightCount"));
                putIfPresent(row, "DeliveryDuration", lag.get("deliveryDuration"));
                putIfPresent(row, "LastConsumeTimestamp", lag.get("lastConsumeTimestamp"));
                rows.add(row);
            }
            if (!rows.isEmpty()) {
                view.put("topicLag", rows);
            }
        }
    }

    /**
     * ONS OnsConsumerAccumulate：同时兼容 PascalCase ({@code Data.{Online,TotalDiff,ConsumeTps,LastTimestamp,DetailInTopicList}})
     * 与 Jackson camelCase ({@code data.{online,totalDiff,consumeTps,lastTimestamp,detailInTopicList}}) 及 {@code payloadOf} 解包后的直出结构，
     * 并展开 {@code DetailInTopicDo}（若含队列位点/堆积字段亦展开至 {@code partitionLag}）。
     */
    private static void attachOnsAccumulateView(Map<?, ?> response, Map<String, Object> view) {
        Map<?, ?> data = null;
        if (response.get("Data") instanceof Map) {
            data = (Map<?, ?>) response.get("Data");
        } else if (response.get("data") instanceof Map) {
            data = (Map<?, ?>) response.get("data");
        } else if (first(response, "TotalDiff", "totalDiff", "DetailInTopicList", "detailInTopicList") != null) {
            data = response;
        }
        if (data == null) {
            return;
        }
        if (first(data, "TotalDiff", "totalDiff", "DetailInTopicList", "detailInTopicList") == null) {
            return;
        }
        Map<String, Object> info = groupInfo(view);
        putIfPresent(info, "IsOnline", first(data, "Online", "online"));
        putIfPresent(info, "TotalLag", first(data, "TotalDiff", "totalDiff"));
        putIfPresent(info, "Tps", first(data, "ConsumeTps", "consumeTps"));
        putIfPresent(info, "DelayTime", first(data, "DelayTime", "delayTime"));
        putIfPresent(info, "LastConsumeTimestamp", first(data, "LastTimestamp", "lastTimestamp"));
        Object detailList = nested(data, "DetailInTopicList", "DetailInTopicDo");
        if (!(detailList instanceof List)) {
            detailList = nested(data, "detailInTopicList", "detailInTopicDo");
        }
        if (detailList instanceof List) {
            List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
            List<Map<String, Object>> queueRows = new ArrayList<Map<String, Object>>();
            for (Object item : (List<?>) detailList) {
                if (!(item instanceof Map)) {
                    continue;
                }
                Map<?, ?> t = (Map<?, ?>) item;
                Object topicName = first(t, "Topic", "topic", "TopicName", "topicName");
                Map<String, Object> row = new LinkedHashMap<String, Object>();
                putIfPresent(row, "TopicName", topicName);
                putIfPresent(row, "ConsumerLag", first(t, "TotalDiff", "totalDiff", "Lag", "lag"));
                putIfPresent(row, "DelayTime", first(t, "DelayTime", "delayTime"));
                putIfPresent(row, "LastConsumeTimestamp", first(t, "LastTimestamp", "lastTimestamp"));
                rows.add(row);

                // 若 DetailInTopicDo 携带单队列堆积明细，同步展开至 partitionLag
                Object nestedQueues = first(t, "QueueStatInfoList", "queueStatInfoList",
                        "OffsetTable", "offsetTable", "QueueList", "queueList");
                if (nestedQueues instanceof Map) {
                    nestedQueues = first((Map<?, ?>) nestedQueues, "QueueStatInfoDo", "queueStatInfoDo",
                            "OffsetTable", "offsetTable", "Queue", "queue");
                }
                if (nestedQueues instanceof List) {
                    for (Object qObj : (List<?>) nestedQueues) {
                        if (!(qObj instanceof Map)) {
                            continue;
                        }
                        Map<?, ?> qm = (Map<?, ?>) qObj;
                        Map<String, Object> qRow = new LinkedHashMap<String, Object>();
                        putIfPresent(qRow, "TopicName", topicName);
                        putIfPresent(qRow, "BrokerName", first(qm, "BrokerName", "brokerName"));
                        putIfPresent(qRow, "Partition", first(qm, "QueueId", "queueId", "Partition", "partition"));
                        long brokerOff = number(first(qm, "BrokerOffset", "brokerOffset", "MaxOffset", "maxOffset"));
                        long consOff = number(first(qm, "ConsumerOffset", "consumerOffset"));
                        if (brokerOff >= 0L) {
                            qRow.put("BrokerOffset", Long.valueOf(brokerOff));
                        }
                        if (consOff >= 0L) {
                            qRow.put("ConsumerOffset", Long.valueOf(consOff));
                        }
                        Object qLag = first(qm, "Diff", "diff", "TotalDiff", "totalDiff", "ConsumerLag", "consumerLag");
                        if (qLag != null) {
                            qRow.put("ConsumerLag", qLag);
                        } else if (brokerOff >= 0L && consOff >= 0L) {
                            qRow.put("ConsumerLag", Long.valueOf(Math.max(0L, brokerOff - consOff)));
                        }
                        putIfPresent(qRow, "ClientIp", stripLeadingSlash(text(first(qm, "ClientInfo", "clientInfo", "ClientIp", "clientIp"))));
                        queueRows.add(qRow);
                    }
                } else if (first(t, "QueueId", "queueId", "BrokerOffset", "brokerOffset") != null) {
                    Map<String, Object> qRow = new LinkedHashMap<String, Object>();
                    putIfPresent(qRow, "TopicName", topicName);
                    putIfPresent(qRow, "BrokerName", first(t, "BrokerName", "brokerName"));
                    putIfPresent(qRow, "Partition", first(t, "QueueId", "queueId"));
                    putIfPresent(qRow, "BrokerOffset", first(t, "BrokerOffset", "brokerOffset"));
                    putIfPresent(qRow, "ConsumerOffset", first(t, "ConsumerOffset", "consumerOffset"));
                    putIfPresent(qRow, "ConsumerLag", first(t, "TotalDiff", "totalDiff", "Diff", "diff"));
                    queueRows.add(qRow);
                }
            }
            if (!rows.isEmpty()) {
                view.put("topicLag", rows);
            }
            if (!queueRows.isEmpty() && !view.containsKey("partitionLag")) {
                view.put("partitionLag", queueRows);
            }
        }
    }

    private static String requestedQueueName(Map<String, Object> out) {
        if (out == null) {
            return null;
        }
        String topic = text(out.get("topic"));
        if (!blank(topic)) {
            return topic;
        }
        Object locObj = out.get("location");
        if (locObj instanceof Map) {
            String physical = text(((Map<?, ?>) locObj).get("physicalResourceName"));
            if (!blank(physical)) {
                return physical;
            }
        }
        Object resObj = out.get("resource");
        if (resObj instanceof Map) {
            return text(((Map<?, ?>) resObj).get("resourceName"));
        }
        return null;
    }

    /** QUEUE（Tencent TRABBIT/TDMQ QueueInfoList[] 与 Aliyun AMQP Data.Queues[]）：按队列名匹配并填充 queueInfo。 */
    private static void attachQueueView(Map<?, ?> response, Map<String, Object> view, String requestedQueueName) {
        List<?> queueList = null;
        if (response.get("QueueInfoList") instanceof List) {
            queueList = (List<?>) response.get("QueueInfoList");
        } else if (response.get("Queues") instanceof List) {
            queueList = (List<?>) response.get("Queues");
        } else if (response.get("queues") instanceof List) {
            queueList = (List<?>) response.get("queues");
        } else if (response.get("Data") instanceof Map) {
            Object q = first((Map<?, ?>) response.get("Data"), "Queues", "queues");
            if (q instanceof List) {
                queueList = (List<?>) q;
            }
        } else if (response.get("data") instanceof Map) {
            Object q = first((Map<?, ?>) response.get("data"), "queues", "Queues");
            if (q instanceof List) {
                queueList = (List<?>) q;
            }
        }
        Map<?, ?> targetQueue = null;
        if (response.get("QueueName") != null) {
            targetQueue = response;
        } else if (queueList != null && !queueList.isEmpty()) {
            targetQueue = matchQueueByName(queueList, requestedQueueName);
            if (targetQueue == null && queueList.size() == 1 && queueList.get(0) instanceof Map) {
                targetQueue = (Map<?, ?>) queueList.get(0);
            }
        }
        if (targetQueue == null && queueList == null) {
            return;
        }
        Map<String, Object> info = new LinkedHashMap<String, Object>();
        if (targetQueue != null) {
            putIfPresent(info, "QueueName", first(targetQueue, "QueueName", "Name", "name"));
            putIfPresent(info, "QueueType", first(targetQueue, "QueueType", "queueType"));
            putIfPresent(info, "MessageHeapCount", first(targetQueue, "MessageHeapCount", "messageHeapCount"));
            putIfPresent(info, "MessageRateIn", first(targetQueue, "MessageRateIn", "messageRateIn"));
            putIfPresent(info, "MessageRateOut", first(targetQueue, "MessageRateOut", "messageRateOut"));
            putIfPresent(info, "Consumers", first(targetQueue, "Consumers", "consumers", "ConsumerCount"));
            putIfPresent(info, "Durable", first(targetQueue, "Durable", "durable"));
            putIfPresent(info, "AutoDelete", first(targetQueue, "AutoDelete", "AutoDeleteState", "autoDeleteState"));
            putIfPresent(info, "Exclusive", first(targetQueue, "Exclusive", "ExclusiveState", "exclusiveState"));
            putIfPresent(info, "Policy", first(targetQueue, "Policy", "policy"));
            putIfPresent(info, "VirtualHost", first(targetQueue, "VirtualHost", "VHostName", "vHostName", "virtualHost"));
            putIfPresent(info, "CreateTime", first(targetQueue, "CreateTime", "createTime"));
            putIfPresent(info, "ModifyTime", first(targetQueue, "ModifyTime", "modifyTime", "LastConsumeTime", "lastConsumeTime"));
            putIfPresent(info, "Remark", first(targetQueue, "Remark", "remark"));
        }
        if (queueList != null) {
            info.put("MatchedQueueCount", Integer.valueOf(queueList.size()));
        }
        if (!info.isEmpty()) {
            view.put("queueInfo", info);
        }
    }

    private static Map<?, ?> matchQueueByName(List<?> queueList, String requestedQueueName) {
        if (blank(requestedQueueName)) {
            return null;
        }
        String needle = requestedQueueName.trim();
        Map<?, ?> caseInsensitiveMatch = null;
        for (Object item : queueList) {
            if (!(item instanceof Map)) {
                continue;
            }
            Map<?, ?> q = (Map<?, ?>) item;
            String name = text(first(q, "QueueName", "Name", "name"));
            if (name == null) {
                continue;
            }
            if (needle.equals(name)) {
                return q;
            }
            if (caseInsensitiveMatch == null && needle.equalsIgnoreCase(name)) {
                caseInsensitiveMatch = q;
            }
        }
        return caseInsensitiveMatch;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> groupInfo(Map<String, Object> view) {
        Object existing = view.get("groupInfo");
        if (existing instanceof Map) {
            return (Map<String, Object>) existing;
        }
        Map<String, Object> info = new LinkedHashMap<String, Object>();
        view.put("groupInfo", info);
        return info;
    }

    private static Object nested(Map<?, ?> node, String outer, String inner) {
        Object value = node.get(outer);
        if (value instanceof Map) {
            return ((Map<?, ?>) value).get(inner);
        }
        return value;
    }

    private static long number(Object value) {
        if (value instanceof Number) {
            return ((Number) value).longValue();
        }
        if (value != null) {
            try {
                return Long.parseLong(String.valueOf(value).trim());
            } catch (NumberFormatException ignored) {
                return -1;
            }
        }
        return -1;
    }

    private static String text(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static Object first(Map<?, ?> node, String... keys) {
        if (node == null) {
            return null;
        }
        for (String key : keys) {
            Object value = node.get(key);
            if (value != null && !"".equals(value)) {
                return value;
            }
        }
        return null;
    }

    private static void putKeys(Map<String, Object> target, String targetKey,
                                Map<?, ?> primary, Map<?, ?> fallback, String... keys) {
        Object value = first(primary, keys);
        if (value == null && fallback != null) {
            value = first(fallback, keys);
        }
        putIfPresent(target, targetKey, value);
    }

    private static void collectKafkaSubscribed(
            Map<?, ?> response,
            List<Map<String, Object>> rows,
            List<Map<String, Object>> partitionRows) {
        Object groups = response.get("GroupList");
        if (!(groups instanceof List)) {
            return;
        }
        for (Object group : (List<?>) groups) {
            if (!(group instanceof Map)) {
                continue;
            }
            Object subscribed = ((Map<?, ?>) group).get("SubscribedInfo");
            if (!(subscribed instanceof List)) {
                continue;
            }
            for (Object info : (List<?>) subscribed) {
                if (!(info instanceof Map)) {
                    continue;
                }
                Map<?, ?> m = (Map<?, ?>) info;
                Map<String, Object> row = new LinkedHashMap<String, Object>();
                putIfPresent(row, "TopicName", m.get("TopicName"));
                putIfPresent(row, "TopicId", m.get("TopicId"));
                putIfPresent(row, "Partition", m.get("Partition"));
                Object offsets = m.get("PartitionOffset");
                if (offsets instanceof List && !((List<?>) offsets).isEmpty()) {
                    if (((List<?>) offsets).get(0) instanceof Map) {
                        putIfPresent(row, "Offset", ((Map<?, ?>) ((List<?>) offsets).get(0)).get("Offset"));
                    }
                    long lagSum = 0L;
                    boolean hasLag = false;
                    for (Object offsetObj : (List<?>) offsets) {
                        if (!(offsetObj instanceof Map)) {
                            continue;
                        }
                        Map<?, ?> om = (Map<?, ?>) offsetObj;
                        Map<String, Object> partRow = new LinkedHashMap<String, Object>();
                        putIfPresent(partRow, "TopicName", m.get("TopicName"));
                        putIfPresent(partRow, "Partition", om.get("Partition"));
                        putIfPresent(partRow, "ConsumerOffset", om.get("Offset"));
                        putIfPresent(partRow, "BrokerOffset", first(om, "EndOffset", "BrokerOffset", "LogEndOffset"));
                        Object partLag = first(om, "Lag", "ConsumerLag");
                        long lagNum = number(partLag);
                        if (lagNum < 0L) {
                            long broker = number(partRow.get("BrokerOffset"));
                            long consumed = number(partRow.get("ConsumerOffset"));
                            if (broker >= 0L && consumed >= 0L) {
                                lagNum = Math.max(0L, broker - consumed);
                                partLag = Long.valueOf(lagNum);
                            }
                        }
                        if (partLag != null) {
                            partRow.put("ConsumerLag", partLag);
                            if (lagNum >= 0L) {
                                lagSum += lagNum;
                                hasLag = true;
                            }
                        }
                        putIfPresent(partRow, "ClientId", first(om, "ClientId", "clientId"));
                        putIfPresent(partRow, "ClientIp", stripLeadingSlash(text(first(om, "ClientIp", "ClientHost", "clientIp"))));
                        partitionRows.add(partRow);
                    }
                    if (hasLag) {
                        row.put("ConsumerLag", Long.valueOf(lagSum));
                    }
                }
                rows.add(row);
            }
        }
    }

    private static void putIfPresent(Map<String, Object> target, String key, Object value) {
        if (value != null && !"".equals(value)) {
            target.put(key, value);
        }
    }

    /**
     * 2026-11-29 2.0.378：实时位点的 topic 解析。CONSUMER_GROUP 未显式带 topic 时返回 null
     * ——把组名当 topic 传给 GetConsumerGroupLag 会静默回 totalLag=0（产线实测组名≠topic 名）。
     * 其它类型仍按物理名/资源名回退（TOPIC 面板依赖它）。
     */
    static String resolveTopic(String resourceType, String explicitTopic,
                               String resourceName, String physicalName) {
        if (!blank(explicitTopic)) {
            return explicitTopic;
        }
        if ("CONSUMER_GROUP".equals(resourceType)) {
            return null;
        }
        return blank(physicalName) ? resourceName : physicalName;
    }

    private static String defaultOperation(String resourceType) {
        if ("CONSUMER_GROUP".equals(resourceType)) {
            return "consumer-lag";
        }
        if ("QUEUE".equals(resourceType)) {
            // 2026-11-28：RabbitMQ 的 QUEUE 此前落到 topic-detail——AMQP/TRABBIT 都没有该操作，
            // 必然全候选失败，等于「RabbitMQ 资源永远打不开实时面板」。队列自身用 queues 列举。
            return "queues";
        }
        return "topic-detail";
    }

    private static List<String[]> candidates(String provider, String product) {
        if (!blank(provider) && !blank(product)) {
            return java.util.Collections.singletonList(new String[]{provider.toLowerCase(), product.toUpperCase()});
        }
        List<String[]> picked = new ArrayList<String[]>();
        for (String[] candidate : ALL_CANDIDATES) {
            if (!blank(provider) && !candidate[0].equalsIgnoreCase(provider)) {
                continue;
            }
            picked.add(candidate);
        }
        return picked;
    }

    /**
     * 腾讯云错误体是 {@code {"Response":{"Error":{...}}}}（无顶层 code）；阿里云 tea 错误通常带顶层 code。
     * {@code cloud.query} 把厂商原始 JSON 放在外层 {@code result} 键下，故要往下一层找。
     * 两者都算失败，避免「假成功」。
     */
    static boolean hasErrorEnvelope(Map<String, Object> result) {
        if (result == null) {
            return false;
        }
        if (envelopeHasError(result)) {
            return true;
        }
        Object nested = result.get("result");
        return nested instanceof Map && envelopeHasError((Map<?, ?>) nested);
    }

    private static boolean envelopeHasError(Map<?, ?> map) {
        Object response = map.get("Response");
        if (response instanceof Map) {
            Object error = ((Map<?, ?>) response).get("Error");
            if (error instanceof Map && !((Map<?, ?>) error).isEmpty()) {
                return true;
            }
        }
        Object error = map.get("Error");
        return error instanceof Map && !((Map<?, ?>) error).isEmpty();
    }

    /** 按实例前缀把最可能的产品排前（rmq-*→TROCKET/CKAFKA 变体、amqp-*、MQ_INST_*、alikafka_*、ckafka-*、mse-*）。 */
    private static List<String[]> orderedByInstance(List<String[]> base, String instanceId) {
        if (blank(instanceId)) {
            return base;
        }
        String id = instanceId.toLowerCase();
        String first = null;
        if (id.startsWith("ckafka-")) {
            first = "CKAFKA";
        } else if (id.startsWith("amqp-")) {
            first = "AMQP";
        } else if (id.startsWith("mq_inst_")) {
            first = "ONS";
        } else if (id.startsWith("alikafka_") || id.startsWith("alikafka-")) {
            first = "ALIKAFKA";
        } else if (id.startsWith("rmq-cn-")) {
            // 阿里云 RocketMQ 实例 id 形如 rmq-cn-xxxx；腾讯 TDMQ 是 rmq-xxxx 不带地域段。
            // 不区分会把阿里云实例先拿去调腾讯 TROCKET（生产实测跨厂商空跑）。
            first = "ROCKETMQ5";
        } else if (id.startsWith("rmq-")) {
            first = "TROCKET";
        }
        if (first == null) {
            return base;
        }
        List<String[]> ordered = new ArrayList<String[]>();
        for (String[] candidate : base) {
            if (first.equals(candidate[1])) {
                ordered.add(candidate);
            }
        }
        for (String[] candidate : base) {
            if (!first.equals(candidate[1])) {
                ordered.add(candidate);
            }
        }
        return ordered;
    }

    /**
     * 云调用实际使用的 (instanceId, regionId)（2026-11-28）。
     *
     * <p>RabbitMQ 队列等「云承载」资源的 location 记的是配置中心实例（mse-*），
     * 真实云 MQ 实例在 {@code safeAttributes.carrierInstanceId}。只有原 id **不像**
     * 云实例时才采用承载坐标——真实坐标（rmq-/amqp-/ckafka-…）永远优先，不被覆盖。</p>
     */
    static String[] resolveCloudCoords(InfrastructureResourceLocationVO loc) {
        String instanceId = loc.getInstanceId();
        String regionId = loc.getRegionId();
        if (looksLikeCloudInstance(instanceId)) {
            return new String[]{instanceId, regionId};
        }
        Map<String, String> carrier = loc.getSafeAttributes();
        if (carrier == null) {
            return new String[]{instanceId, regionId};
        }
        String carriedInstance = carrier.get("carrierInstanceId");
        if (blank(carriedInstance) || !looksLikeCloudInstance(carriedInstance)) {
            return new String[]{instanceId, regionId};
        }
        String carriedRegion = carrier.get("carrierRegionId");
        return new String[]{carriedInstance, blank(carriedRegion) ? regionId : carriedRegion};
    }

    /** 云 MQ 实例 id 的已知形态（阿里云/腾讯云）。不匹配的多半是 Nacos/MSE 等非 MQ 承载面。 */
    static boolean looksLikeCloudInstance(String instanceId) {
        if (blank(instanceId)) {
            return false;
        }
        String id = instanceId.trim().toLowerCase(java.util.Locale.ROOT);
        return id.startsWith("rmq-") || id.startsWith("amqp-") || id.startsWith("mq_inst_")
                || id.startsWith("alikafka_") || id.startsWith("alikafka-") || id.startsWith("ckafka-");
    }

    /**
     * 2026-11-30 生产缺陷（用户截图）：Kafka 消费组同时有 NACOS(mse-*) 与 ALIYUN(alikafka_*)
     * 两个 location，旧实现只按环境取第一个 → 选中 mse-* → 无云坐标 → 走「按名字反查云实例」
     * 兜底，反查一失败整张实时卡报 CLOUD_TOPIC_LOCATE_FAILED。
     *
     * <p>口径：**云实例 location 优先**（provider 为云且 instanceId 是云形态/或带承载实例），
     * 同环境内按原顺序取第一个云 location；没有任何云 location 才回落 Nacos 位置。</p>
     */
    /**
     * 候选是否存在**真实可选差异**（2026-11-30）：同环境同 provider 的重复 Nacos 行
     * （配置中心同实例多条目）不是歧义；只有环境或厂商不同才需要调用方选择。
     */
    static boolean ambiguousCandidates(List<InfrastructureResourceLocationVO> locations) {
        LinkedHashSet<String> keys = new LinkedHashSet<String>();
        for (InfrastructureResourceLocationVO location : locations) {
            String effectiveEnv = InfrastructureCloudEnvironmentResolver.effectiveEnvironment(location);
            String envKey = !blank(effectiveEnv) ? effectiveEnv
                    : (location.getEnvironment() == null ? "" : location.getEnvironment());
            String providerKey = location.getProviderType() == null ? "" : location.getProviderType().name();
            keys.add(envKey + "|" + providerKey);
        }
        return keys.size() > 1;
    }

    /** 兼容入口：不带 provider/候选（既有单测与内部调用）。 */
    static InfrastructureResourceLocationVO pickLocation(
            List<InfrastructureResourceLocationVO> locations, String environment) {
        return pickLocation(locations, environment, null, null);
    }

    /**
     * 环境内选位置（2026-11-30 修复「prod/qa 混用」）：
     * - environment 非空时**只**接受该环境的位置，绝不跨环境回退；
     * - provider 非空时只接受该厂商的云位置（同环境多云时必选）；
     * - outCandidates 回填环境内候选（云位置优先），供 UI/MCP 选择与诊断。
     */
    static InfrastructureResourceLocationVO pickLocation(
            List<InfrastructureResourceLocationVO> locations, String environment, String provider,
            List<InfrastructureResourceLocationVO> outCandidates) {
        if (locations == null || locations.isEmpty()) {
            return null;
        }
        List<InfrastructureResourceLocationVO> envMatching = new ArrayList<InfrastructureResourceLocationVO>();
        for (InfrastructureResourceLocationVO location : locations) {
            if (blank(location.getInstanceId()) || blank(location.getRegionId())) {
                continue;
            }
            if (blank(environment)) {
                envMatching.add(location);
                continue;
            }
            // 2026-11-30 用户裁决：来源侧把 uat2-*/qa2-* 实例登记成 prod（生产实报）。
            // 实例名是第一手环境证据——登记环境与请求一致、但实例名判定为别的环境时，
            // 以实例名判定的环境为准；只有登记与实例名都不指向请求环境才排除。
            String hint = InfrastructureCloudEnvironmentResolver.inferredEnvironment(
                    location.getInstanceName(), location.getSafeAttributes());
            String requested = normalizeEnvironment(environment);
            if (hint != null) {
                if (hint.equalsIgnoreCase(requested)) {
                    envMatching.add(location);
                }
                continue;
            }
            if (requested.equalsIgnoreCase(normalizeEnvironment(location.getEnvironment()))) {
                envMatching.add(location);
            }
        }
        List<InfrastructureResourceLocationVO> clouds = new ArrayList<InfrastructureResourceLocationVO>();
        for (InfrastructureResourceLocationVO location : envMatching) {
            if (isCloudLocation(location)) {
                clouds.add(location);
            }
        }
        List<InfrastructureResourceLocationVO> pool = clouds.isEmpty() ? envMatching : clouds;
        if (outCandidates != null) {
            outCandidates.addAll(pool);
        }
        if (pool.isEmpty()) {
            return null;
        }
        // provider 只过滤「云位置」：Nacos/直连位置仍走既有名字反查链（topic-locator），
        // 不能被 MCP 传来的 provider 误杀。
        if (!blank(provider) && !clouds.isEmpty()) {
            for (InfrastructureResourceLocationVO location : pool) {
                if (location.getProviderType() != null
                        && provider.equalsIgnoreCase(location.getProviderType().name())) {
                    return location;
                }
            }
            return null;
        }
        return pool.get(0);
    }

    /** 位置候选（不含凭据；environment/effectiveEnvironment/cloudAccountEnv/provider/product/region/instance/physicalName）。 */
    static List<Map<String, Object>> describeLocations(List<InfrastructureResourceLocationVO> locations) {
        List<Map<String, Object>> out = new ArrayList<Map<String, Object>>();
        if (locations == null) {
            return out;
        }
        for (InfrastructureResourceLocationVO location : locations) {
            Map<String, Object> item = new LinkedHashMap<String, Object>();
            String effectiveEnv = InfrastructureCloudEnvironmentResolver.effectiveEnvironment(location);
            if (blank(effectiveEnv)) {
                effectiveEnv = location.getEnvironment();
            }
            String accountEnv = InfrastructureCloudEnvironmentResolver.credentialEnvironment(location);
            item.put("environment", effectiveEnv);
            item.put("effectiveEnvironment", effectiveEnv);
            if (!blank(accountEnv)) {
                item.put("cloudAccountEnv", accountEnv);
            }
            item.put("providerType", location.getProviderType() == null ? null : location.getProviderType().name());
            item.put("productType", location.getProductType() == null ? null : location.getProductType().name());
            item.put("regionId", location.getRegionId());
            item.put("instanceId", location.getInstanceId());
            item.put("instanceName", location.getInstanceName());
            item.put("physicalResourceName", location.getPhysicalResourceName());
            String hint = environmentHintOf(location.getInstanceName());
            if (hint != null) {
                item.put("environmentHint", hint);
            }
            item.put("environmentConflict", isEnvironmentConflict(location, effectiveEnv, hint));
            out.add(item);
        }
        return out;
    }

    /**
     * 多环境云账号（ALIYUN/TENCENT）单凭据域同时托管 dev/qa/uat/prod 实例属于正常架构，
     * 展示环境已统一为 {@code effectiveEnvironment}，绝不再误报 {@code environmentConflict=true}。
     */
    private static boolean isEnvironmentConflict(
            InfrastructureResourceLocationVO location, String effectiveEnv, String hint) {
        if (location == null || hint == null || isCloudLocation(location)) {
            return false;
        }
        return !hint.equals(normalizeEnvironment(effectiveEnv));
    }

    /** 目录真实生效的环境集合（去重，保持出现顺序；用于跨环境提示）。 */
    static List<String> environmentNames(List<InfrastructureResourceLocationVO> locations) {
        List<String> out = new ArrayList<String>();
        if (locations == null) {
            return out;
        }
        for (InfrastructureResourceLocationVO location : locations) {
            String env = InfrastructureCloudEnvironmentResolver.effectiveEnvironment(location);
            if (blank(env)) {
                env = location.getEnvironment();
            }
            if (!blank(env) && !out.contains(env)) {
                out.add(env);
            }
        }
        return out;
    }

    /** 云承载 location：provider 是云厂商，或 instanceId 本身就是云 MQ 实例形态。 */
    private static boolean isCloudLocation(InfrastructureResourceLocationVO location) {
        if (location == null) {
            return false;
        }
        String provider = location.getProviderType() == null ? ""
                : location.getProviderType().name();
        return "ALIYUN".equals(provider) || "TENCENT".equals(provider)
                || looksLikeCloudInstance(location.getInstanceId());
    }

    private static boolean blank(String value) {
        return value == null || value.trim().isEmpty();
    }
}
