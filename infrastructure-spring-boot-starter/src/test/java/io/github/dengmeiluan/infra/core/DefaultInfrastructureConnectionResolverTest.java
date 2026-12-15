package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.common.BizException;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionService;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.model.MseCluster;
import io.github.dengmeiluan.infra.model.MseNamespace;
import io.github.dengmeiluan.infra.model.NacosConfigMetadata;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.model.SecretState;
import io.github.dengmeiluan.infra.model.SourceLocator;
import io.github.dengmeiluan.infra.security.AliyunCredentialDomain;
import io.github.dengmeiluan.infra.security.InfrastructurePermissionProofService;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import io.github.dengmeiluan.infra.parser.DatabaseConnectionParser;
import io.github.dengmeiluan.infra.parser.ElasticsearchConnectionParser;
import io.github.dengmeiluan.infra.parser.InfrastructureConnectionParser;
import io.github.dengmeiluan.infra.parser.InfrastructureConnectionParserRegistry;
import io.github.dengmeiluan.infra.parser.KafkaConnectionParser;
import io.github.dengmeiluan.infra.parser.MilvusConnectionParser;
import io.github.dengmeiluan.infra.parser.RabbitMqConnectionParser;
import io.github.dengmeiluan.infra.parser.RedisConnectionParser;
import io.github.dengmeiluan.infra.parser.RocketMqConnectionParser;
import io.github.dengmeiluan.infra.parser.ServiceIntegrationConnectionParser;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

class DefaultInfrastructureConnectionResolverTest {

    @Test
    void discoveryPagesAllowlistedInstancesAndMapsDisplayNamespaceToCloudId() {
        InfrastructureModuleProperties properties = properties();
        FakeGateway gateway = new FakeGateway();
        DefaultInfrastructureConnectionResolver resolver = resolver(gateway, properties);

        List<SourceLocator> sources = resolver.discoverSources(new InfrastructureConnectionQuery());

        assertEquals(Arrays.asList("mysql_conn.properties", "custom_conn.yaml", "redis_conn.properties"),
                sources.stream().map(SourceLocator::getDataId).collect(Collectors.toList()));
        assertTrue(sources.stream().allMatch(source -> "mse-allowed".equals(source.getInstanceName())));
        assertTrue(sources.stream().allMatch(source -> "namespace-uat-id".equals(source.getNamespaceId())));
        assertTrue(sources.stream().allMatch(source -> "uat".equals(source.getNamespace())));
        assertEquals(Arrays.asList("MYSQL", "UNKNOWN", "REDIS"),
                sources.stream().map(SourceLocator::getProductType).collect(Collectors.toList()));
        assertEquals(Arrays.asList("DATABASE", "UNKNOWN", "CACHE"),
                sources.stream().map(SourceLocator::getCategory).collect(Collectors.toList()));
        assertEquals(Arrays.asList(1, 2), gateway.clusterPages);
        assertEquals(Arrays.asList(1, 2), gateway.configPages);
        assertEquals(Collections.singletonList("namespace-uat-id"), gateway.configNamespaceIds);
        assertEquals(0, gateway.contentReadCount);
        assertEquals(3, sources.stream().map(SourceLocator::getConnectionSourceKey).distinct().count());
        assertTrue(sources.stream().allMatch(source -> source.getConnectionSourceKey().matches("[0-9a-f]{64}")));
        assertTrue(sources.stream().allMatch(source -> source.getConnectionId().matches("infra-[0-9a-f]{64}")));
        assertFalse(sources.toString().contains("fake-secret"));
    }

    @Test
    void discoversIndependentNamespacesConcurrentlyWithinTheConfiguredBound() {
        InfrastructureModuleProperties properties = properties();
        CountDownLatch allNamespacesStarted = new CountDownLatch(4);
        AtomicInteger activeNamespaces = new AtomicInteger();
        AtomicInteger maximumConcurrency = new AtomicInteger();
        FakeGateway gateway = new FakeGateway() {
            @Override
            public List<MseNamespace> listNamespaces(
                    AliyunCredentialDomain domain, String regionId, String instanceId) {
                return Arrays.asList(
                        new MseNamespace("ns-1", "uat"),
                        new MseNamespace("ns-2", "uat"),
                        new MseNamespace("ns-3", "uat"),
                        new MseNamespace("ns-4", "uat"));
            }

            @Override
            public List<NacosConfigMetadata> listConfigs(
                    AliyunCredentialDomain domain, String regionId, String instanceId,
                    String namespaceId, String group, int pageNum, int pageSize) {
                if (pageNum != 1) {
                    return Collections.emptyList();
                }
                int active = activeNamespaces.incrementAndGet();
                maximumConcurrency.accumulateAndGet(active, Math::max);
                allNamespacesStarted.countDown();
                try {
                    if (!allNamespacesStarted.await(2, TimeUnit.SECONDS)) {
                        throw new AssertionError("namespace requests were not dispatched concurrently");
                    }
                    return Collections.singletonList(new NacosConfigMetadata(
                            namespaceId + "_mysql_conn.properties", group, "properties"));
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError("namespace discovery was interrupted", interrupted);
                } finally {
                    activeNamespaces.decrementAndGet();
                }
            }
        };

        List<SourceLocator> sources = resolver(gateway, properties)
                .discoverSources(new InfrastructureConnectionQuery());

        assertEquals(4, sources.size());
        assertEquals(4, maximumConcurrency.get());
        assertEquals(Arrays.asList("ns-1", "ns-2", "ns-3", "ns-4"),
                sources.stream().map(SourceLocator::getNamespaceId).collect(Collectors.toList()));
    }

    @Test
    void wildcardDiscoveryKeepsActualGroupsForDuplicateDataIdsAndExactReads() {
        InfrastructureModuleProperties properties = properties();
        properties.setGroups(Collections.singletonList("*"));
        AtomicReference<String> contentGroup = new AtomicReference<>();
        FakeGateway gateway = new FakeGateway() {
            @Override
            public List<NacosConfigMetadata> listConfigs(
                    AliyunCredentialDomain domain, String regionId, String instanceId,
                    String namespaceId, String group, int pageNum, int pageSize) {
                configPages.add(pageNum);
                configPageSizes.add(pageSize);
                if (pageNum == 1) {
                    return Arrays.asList(
                            new NacosConfigMetadata(
                                    "mysql_conn.properties", "team-a", "properties"),
                            new NacosConfigMetadata(
                                    "mysql_conn.properties", "team-b", "properties"));
                }
                return Collections.emptyList();
            }

            @Override
            public String getConfigContent(
                    AliyunCredentialDomain domain, String regionId, String instanceId,
                    String namespaceId, String group, String dataId) {
                contentGroup.set(group);
                return "url=jdbc:mysql://mysql.test:3306/demo\n"
                        + "username=fake-user\npassword=fake-secret\n";
            }
        };
        DefaultInfrastructureConnectionResolver resolver = resolver(gateway, properties);

        List<SourceLocator> sources = resolver.discoverSources(new InfrastructureConnectionQuery());

        assertEquals(Arrays.asList("team-a", "team-b"),
                sources.stream().map(SourceLocator::getGroup).collect(Collectors.toList()));
        assertEquals(2, sources.stream().map(SourceLocator::getConnectionSourceKey).distinct().count());
        resolver.withResolvedConnection(sources.get(1), resolved -> null);
        assertEquals("team-b", contentGroup.get());
    }

    @Test
    void wildcardDiscoveryCanFilterByAnActualDiscoveredGroup() {
        InfrastructureModuleProperties properties = properties();
        properties.setGroups(Collections.singletonList("*"));
        FakeGateway gateway = new FakeGateway() {
            @Override
            public List<NacosConfigMetadata> listConfigs(
                    AliyunCredentialDomain domain, String regionId, String instanceId,
                    String namespaceId, String group, int pageNum, int pageSize) {
                if (pageNum == 1) {
                    return Arrays.asList(
                            new NacosConfigMetadata(
                                    "mysql_conn.properties", "team-a", "properties"),
                            new NacosConfigMetadata(
                                    "redis_conn.properties", "team-b", "properties"));
                }
                return Collections.emptyList();
            }
        };
        InfrastructureConnectionQuery query = new InfrastructureConnectionQuery();
        query.setGroups(Collections.singletonList("team-b"));

        List<SourceLocator> sources = resolver(gateway, properties).discoverSources(query);

        assertEquals(Collections.singletonList("team-b"),
                sources.stream().map(SourceLocator::getGroup).collect(Collectors.toList()));
        assertEquals(Collections.singletonList("redis_conn.properties"),
                sources.stream().map(SourceLocator::getDataId).collect(Collectors.toList()));
    }

    @Test
    void fixedRuntimeUsesConfiguredWildcardAndKeepsActualGroup() {
        InfrastructureModuleProperties properties = properties();
        properties.setGroups(Collections.singletonList("*"));
        registerFixedRuntime(properties, "mse-allowed");
        AtomicReference<String> requestedGroup = new AtomicReference<>();
        FakeGateway gateway = new FakeGateway() {
            @Override
            public List<NacosConfigMetadata> listConfigs(
                    AliyunCredentialDomain domain, String regionId, String instanceId,
                    String namespaceId, String group, int pageNum, int pageSize) {
                requestedGroup.set(group);
                return pageNum == 1
                        ? Collections.singletonList(new NacosConfigMetadata(
                        "mysql_conn.properties", "team-a", "properties"))
                        : Collections.emptyList();
            }
        };

        InfrastructureConnectionQuery query = new InfrastructureConnectionQuery();
        query.setGroups(Collections.singletonList("*"));

        List<SourceLocator> sources = resolver(gateway, properties)
                .discoverSources(query);

        assertEquals("*", requestedGroup.get());
        assertEquals(Collections.singletonList("team-a"), sources.stream()
                .map(SourceLocator::getGroup)
                .collect(Collectors.toList()));
    }

    @Test
    void fixedRuntimeUsesInstanceGroupsBeforeGlobalWildcard() {
        InfrastructureModuleProperties properties = properties();
        properties.setGroups(Collections.singletonList("*"));
        registerFixedRuntime(properties, "mse-allowed");
        properties.getNacosDataPlaneInstances().get("fixed-runtime")
                .setGroups(Collections.singletonList("public"));
        AtomicReference<String> requestedGroup = new AtomicReference<>();
        FakeGateway gateway = new FakeGateway() {
            @Override
            public List<NacosConfigMetadata> listConfigs(
                    AliyunCredentialDomain domain, String regionId, String instanceId,
                    String namespaceId, String group, int pageNum, int pageSize) {
                requestedGroup.set(group);
                return pageNum == 1
                        ? Collections.singletonList(new NacosConfigMetadata(
                        "mysql_conn.properties", "public", "properties"))
                        : Collections.emptyList();
            }
        };

        List<SourceLocator> sources = resolver(gateway, properties)
                .discoverSources(new InfrastructureConnectionQuery());

        assertEquals("public", requestedGroup.get());
        assertEquals(Collections.singletonList("public"), sources.stream()
                .map(SourceLocator::getGroup)
                .collect(Collectors.toList()));
    }

    @Test
    void fixedRuntimeDoesNotAllowCallerToWidenTrustedGroup() {
        InfrastructureModuleProperties properties = properties();
        properties.setGroups(Collections.singletonList("public"));
        registerFixedRuntime(properties, "mse-allowed");
        FakeGateway gateway = new FakeGateway();
        InfrastructureConnectionQuery query = new InfrastructureConnectionQuery();
        query.setGroups(Collections.singletonList("private"));

        List<SourceLocator> sources = resolver(gateway, properties).discoverSources(query);

        assertTrue(sources.isEmpty());
        assertTrue(gateway.configPages.isEmpty());
    }

    @Test
    void discoveryKeepsSuccessfulSourcesWhenOneRegisteredSourceFails() {
        InfrastructureModuleProperties properties = properties();
        properties.setInstances(Arrays.asList("mse-unavailable", "mse-allowed"));
        FakeGateway gateway = new FakeGateway() {
            @Override
            public List<MseCluster> listClusters(
                    AliyunCredentialDomain domain,
                    String regionId,
                    int pageNum,
                    int pageSize) {
                if (pageNum == 1) {
                    return Arrays.asList(
                            new MseCluster("instance-unavailable-id", "mse-unavailable", regionId),
                            new MseCluster("instance-allowed-id", "mse-allowed", regionId));
                }
                return Collections.emptyList();
            }

            @Override
            public List<MseNamespace> listNamespaces(
                    AliyunCredentialDomain domain, String regionId, String instanceId) {
                return Collections.singletonList(
                        new MseNamespace("namespace-uat-id", "uat"));
            }

            @Override
            public List<NacosConfigMetadata> listConfigs(
                    AliyunCredentialDomain domain,
                    String regionId,
                    String instanceId,
                    String namespaceId,
                    String group,
                    int pageNum,
                    int pageSize) {
                if ("instance-unavailable-id".equals(instanceId)) {
                    throw new InfrastructureCatalogException(
                            InfrastructureCatalogErrorCode.SOURCE_DISCOVERY_FAILED);
                }
                return pageNum == 1
                        ? Collections.singletonList(new NacosConfigMetadata(
                        "mysql_conn.properties", group, "properties"))
                        : Collections.emptyList();
            }
        };

        List<String> warnings = new ArrayList<>();
        List<SourceLocator> sources = resolver(gateway, properties)
                .discoverSources(new InfrastructureConnectionQuery(), warnings::add);

        assertEquals(Collections.singletonList("mse-allowed"), sources.stream()
                .map(SourceLocator::getInstanceName)
                .collect(Collectors.toList()));
        assertEquals(Collections.singletonList("mysql_conn.properties"), sources.stream()
                .map(SourceLocator::getDataId)
                .collect(Collectors.toList()));
        assertEquals(Collections.singletonList(
                "Nacos 源 mse-unavailable 暂不可用，已保留其他来源结果"), warnings);
    }

    @Test
    void discoveryStillFailsWhenEverySelectedSourceFails() {
        FakeGateway gateway = new FakeGateway() {
            @Override
            public List<NacosConfigMetadata> listConfigs(
                    AliyunCredentialDomain domain,
                    String regionId,
                    String instanceId,
                    String namespaceId,
                    String group,
                    int pageNum,
                    int pageSize) {
                throw new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.SOURCE_DISCOVERY_FAILED);
            }
        };

        InfrastructureCatalogException exception = assertThrows(
                InfrastructureCatalogException.class,
                () -> resolver(gateway, properties())
                        .discoverSources(new InfrastructureConnectionQuery()));

        assertEquals(InfrastructureCatalogErrorCode.SOURCE_DISCOVERY_FAILED,
                exception.getErrorCode());
    }

    @ParameterizedTest(name = "configured={0}, expected={1}")
    @MethodSource("pageSizeCases")
    void pageSizeIsClampedBeforeEveryPagedGatewayRequest(int configured, int expected) {
        InfrastructureModuleProperties properties = properties();
        properties.setPageSize(configured);
        FakeGateway gateway = new FakeGateway();

        resolver(gateway, properties).discoverSources(new InfrastructureConnectionQuery());

        assertTrue(gateway.clusterPageSizes.stream().allMatch(size -> size == expected));
        assertTrue(gateway.configPageSizes.stream().allMatch(size -> size == expected));
    }

    @Test
    void repeatedFullClusterOrConfigPageFailsWithFixedError() {
        InfrastructureModuleProperties properties = properties();
        properties.setPageSize(1);
        FakeGateway repeatedCluster = new FakeGateway() {
            @Override
            public List<MseCluster> listClusters(AliyunCredentialDomain domain, String regionId, int pageNum, int pageSize) {
                clusterPages.add(pageNum);
                if (pageNum <= 2) {
                    return Collections.singletonList(
                            new MseCluster("instance-allowed-id", "mse-allowed", regionId));
                }
                return Collections.emptyList();
            }
        };

        assertDiscoveryFailure(resolver(repeatedCluster, properties));

        FakeGateway repeatedConfig = new FakeGateway() {
            @Override
            public List<MseCluster> listClusters(AliyunCredentialDomain domain, String regionId, int pageNum, int pageSize) {
                return pageNum == 1
                        ? Collections.singletonList(
                        new MseCluster("instance-allowed-id", "mse-allowed", regionId))
                        : Collections.emptyList();
            }

            @Override
            public List<NacosConfigMetadata> listConfigs(AliyunCredentialDomain domain, String regionId, String instanceId,
                                                          String namespaceId, String group,
                                                          int pageNum, int pageSize) {
                configPages.add(pageNum);
                if (pageNum <= 2) {
                    return Collections.singletonList(
                            new NacosConfigMetadata("mysql_conn.properties", group, "properties"));
                }
                return Collections.emptyList();
            }
        };

        assertDiscoveryFailure(resolver(repeatedConfig, properties));
    }

    @Test
    void identicalDuplicatesAcrossPagesAndWithinPageAreKeptOnceInOrder() {
        InfrastructureModuleProperties properties = properties();
        properties.setPageSize(2);
        FakeGateway gateway = new FakeGateway() {
            @Override
            public List<MseCluster> listClusters(AliyunCredentialDomain domain, String regionId, int pageNum, int pageSize) {
                MseCluster cluster = new MseCluster(
                        "instance-allowed-id", "mse-allowed", regionId);
                return pageNum == 1 ? Arrays.asList(cluster, cluster)
                        : pageNum == 2 ? Collections.singletonList(cluster)
                        : Collections.emptyList();
            }

            @Override
            public List<MseNamespace> listNamespaces(AliyunCredentialDomain domain, String regionId, String instanceId) {
                MseNamespace namespace = new MseNamespace("namespace-uat-id", "uat");
                return Arrays.asList(namespace, namespace);
            }

            @Override
            public List<NacosConfigMetadata> listConfigs(AliyunCredentialDomain domain, String regionId, String instanceId,
                                                          String namespaceId, String group,
                                                          int pageNum, int pageSize) {
                NacosConfigMetadata config = new NacosConfigMetadata(
                        "mysql_conn.properties", group, "properties");
                return pageNum == 1 ? Arrays.asList(config, config)
                        : pageNum == 2 ? Collections.singletonList(config)
                        : Collections.emptyList();
            }
        };

        List<SourceLocator> sources = resolver(gateway, properties)
                .discoverSources(new InfrastructureConnectionQuery());

        assertEquals(1, sources.size());
        assertEquals("mysql_conn.properties", sources.get(0).getDataId());
    }

    @Test
    void inconsistentDuplicateClusterNamespaceOrConfigFailsWithFixedError() {
        InfrastructureModuleProperties properties = properties();
        FakeGateway clusterConflict = new FakeGateway() {
            @Override
            public List<MseCluster> listClusters(AliyunCredentialDomain domain, String regionId, int pageNum, int pageSize) {
                return pageNum == 1 ? Arrays.asList(
                        new MseCluster("same-id", "mse-allowed", regionId),
                        new MseCluster("same-id", "renamed", regionId))
                        : Collections.emptyList();
            }
        };
        assertDiscoveryFailure(resolver(clusterConflict, properties));

        FakeGateway namespaceConflict = new FakeGateway() {
            @Override
            public List<MseNamespace> listNamespaces(AliyunCredentialDomain domain, String regionId, String instanceId) {
                return Arrays.asList(
                        new MseNamespace("same-id", "uat"),
                        new MseNamespace("same-id", "renamed"));
            }
        };
        assertDiscoveryFailure(resolver(namespaceConflict, properties));

        FakeGateway configConflict = new FakeGateway() {
            @Override
            public List<NacosConfigMetadata> listConfigs(AliyunCredentialDomain domain, String regionId, String instanceId,
                                                          String namespaceId, String group,
                                                          int pageNum, int pageSize) {
                return pageNum == 1 ? Arrays.asList(
                        new NacosConfigMetadata("mysql_conn.properties", group, "properties"),
                        new NacosConfigMetadata("mysql_conn.properties", group, "yaml"))
                        : Collections.emptyList();
            }
        };
        assertDiscoveryFailure(resolver(configConflict, properties));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidGatewayResponseCases")
    void nullOrBlankGatewayDiscoveryDataFailsWithFixedError(InvalidGatewayResponse response) {
        InfrastructureModuleProperties properties = properties();
        InvalidGateway gateway = new InvalidGateway(response);

        assertDiscoveryFailure(resolver(gateway, properties));

        assertEquals(0, gateway.contentReadCount);
    }

    @Test
    void clusterAndConfigPaginationStopAtFixedThresholds() {
        InfrastructureModuleProperties properties = properties();
        properties.setPageSize(1);
        FakeGateway clusterLimit = new FakeGateway() {
            @Override
            public List<MseCluster> listClusters(AliyunCredentialDomain domain, String regionId, int pageNum, int pageSize) {
                clusterPages.add(pageNum);
                if (pageNum <= 100) {
                    return Collections.singletonList(new MseCluster(
                            "instance-" + pageNum, "mse-allowed", regionId));
                }
                return Collections.emptyList();
            }

            @Override
            public List<MseNamespace> listNamespaces(AliyunCredentialDomain domain, String regionId, String instanceId) {
                return Collections.emptyList();
            }
        };
        assertDiscoveryFailure(resolver(clusterLimit, properties));
        assertEquals(100, clusterLimit.clusterPages.size());

        FakeGateway configLimit = new FakeGateway() {
            @Override
            public List<MseCluster> listClusters(AliyunCredentialDomain domain, String regionId, int pageNum, int pageSize) {
                return pageNum == 1
                        ? Collections.singletonList(
                        new MseCluster("instance-allowed-id", "mse-allowed", regionId))
                        : Collections.emptyList();
            }

            @Override
            public List<NacosConfigMetadata> listConfigs(AliyunCredentialDomain domain, String regionId, String instanceId,
                                                          String namespaceId, String group,
                                                          int pageNum, int pageSize) {
                configPages.add(pageNum);
                if (pageNum <= 100) {
                    return Collections.singletonList(new NacosConfigMetadata(
                            "mysql_" + pageNum + "_conn.properties", group, "properties"));
                }
                return Collections.emptyList();
            }
        };
        assertDiscoveryFailure(resolver(configLimit, properties));
        assertEquals(100, configLimit.configPages.size());
    }

    @Test
    void queryFiltersTrimAndIgnoreCaseButOnlyNarrowApprovedDiscovery() {
        InfrastructureModuleProperties properties = properties();
        FakeGateway gateway = new FakeGateway();
        DefaultInfrastructureConnectionResolver resolver = resolver(gateway, properties);
        InfrastructureConnectionQuery query = new InfrastructureConnectionQuery();
        query.setRegions(Collections.singletonList(" CN-TEST "));
        query.setInstances(Collections.singletonList(" MSE-ALLOWED "));
        query.setNamespaces(Collections.singletonList(" UAT "));
        query.setGroups(Collections.singletonList(" PUBLIC "));
        query.setCategories(Collections.singletonList(" DATABASE "));
        query.setProductTypes(Collections.singletonList(" MYSQL "));
        query.setKeyword(" MYSQL_CONN ");

        List<SourceLocator> sources = resolver.discoverSources(query);

        assertEquals(1, sources.size());
        assertEquals("mysql_conn.properties", sources.get(0).getDataId());

        InfrastructureConnectionQuery unauthorized = new InfrastructureConnectionQuery();
        unauthorized.setInstances(Collections.singletonList("mse-allowed-prefix"));
        assertTrue(resolver.discoverSources(unauthorized).isEmpty());

        InfrastructureConnectionQuery production = new InfrastructureConnectionQuery();
        production.setNamespaces(Collections.singletonList("prd"));
        assertTrue(resolver.discoverSources(production).isEmpty());
        assertEquals(0, gateway.contentReadCount);
    }

    @Test
    void independentResolverTreatsNullAndBlankOnlyQueryAsNoFilterWithoutMutation() {
        InfrastructureModuleProperties properties = properties();
        FakeGateway gateway = new FakeGateway();
        DefaultInfrastructureConnectionResolver resolver = resolver(gateway, properties);
        List<String> invalidValues = new ArrayList<>(Arrays.asList(null, " ", "\t", " "));
        InfrastructureConnectionQuery invalid = new InfrastructureConnectionQuery();
        invalid.setRegions(invalidValues);
        invalid.setInstances(invalidValues);
        invalid.setNamespaces(invalidValues);
        invalid.setGroups(invalidValues);
        invalid.setCategories(invalidValues);
        invalid.setProductTypes(invalidValues);
        invalid.setKeyword(" \t ");

        List<String> noFilterDataIds = resolver.discoverSources(null).stream()
                .map(SourceLocator::getDataId).collect(Collectors.toList());
        List<String> invalidDataIds = resolver.discoverSources(invalid).stream()
                .map(SourceLocator::getDataId).collect(Collectors.toList());

        assertEquals(noFilterDataIds, invalidDataIds);
        assertEquals(Arrays.asList(null, " ", "\t", " "), invalidValues);
        assertEquals(" \t ", invalid.getKeyword());
    }

    @Test
    void resolvedCallbackFetchesExactlyOnceAndAlwaysClearsSecretBuffers() {
        InfrastructureModuleProperties properties = properties();
        FakeGateway gateway = new FakeGateway();
        DefaultInfrastructureConnectionResolver resolver = resolver(gateway, properties);
        SourceLocator source = resolver.discoverSources(new InfrastructureConnectionQuery()).get(0);
        AtomicReference<ResolvedInfrastructureConnection> captured = new AtomicReference<>();

        String revealed = resolver.withResolvedConnection(source, resolved -> {
            captured.set(resolved);
            return resolved.reveal("password");
        });

        assertEquals("fake-secret", revealed);
        assertEquals(1, gateway.contentReadCount);
        assertEquals(Collections.singletonList("namespace-uat-id"), gateway.contentNamespaceIds);
        assertThrows(BizException.class, () -> captured.get().reveal("password"));
        assertThrows(BizException.class, () -> captured.get().copy("USERNAME_PASSWORD"));

        AtomicReference<ResolvedInfrastructureConnection> failed = new AtomicReference<>();
        IllegalStateException callbackError = assertThrows(IllegalStateException.class,
                () -> resolver.withResolvedConnection(source, resolved -> {
                    failed.set(resolved);
                    assertEquals("fake-secret", resolved.reveal("password"));
                    throw new IllegalStateException("synthetic callback failure");
                }));
        assertEquals("synthetic callback failure", callbackError.getMessage());
        assertEquals(2, gateway.contentReadCount);
        assertThrows(BizException.class, () -> failed.get().reveal("password"));
        assertThrows(BizException.class, () -> failed.get().copy("USERNAME_PASSWORD"));
    }

    @ParameterizedTest(name = "real scoped config {1}")
    @MethodSource("realScopedConfigCases")
    void resolvedConnectionNormalizesRealMseScopedKeys(
            String group,
            String dataId,
            String content,
            String expectedEndpoint,
            SecretState expectedSecretState) {
        InfrastructureModuleProperties properties = properties();
        properties.setGroups(Collections.singletonList(group));
        FakeGateway gateway = new FakeGateway() {
            @Override
            public List<NacosConfigMetadata> listConfigs(
                    AliyunCredentialDomain domain, String regionId, String instanceId,
                    String namespaceId, String requestedGroup, int pageNum, int pageSize) {
                return pageNum == 1
                        ? Collections.singletonList(new NacosConfigMetadata(
                        dataId, requestedGroup, "properties"))
                        : Collections.emptyList();
            }

            @Override
            public String getConfigContent(
                    AliyunCredentialDomain domain, String regionId, String instanceId,
                    String namespaceId, String requestedGroup, String requestedDataId) {
                return content;
            }
        };
        DefaultInfrastructureConnectionResolver resolver = resolver(gateway, properties);
        SourceLocator source = resolver.discoverSources(
                new InfrastructureConnectionQuery()).get(0);

        InfrastructureConnectionVO resolved = resolver.withResolvedConnection(
                source, ResolvedInfrastructureConnection::toMaskedView);

        assertEquals(expectedEndpoint, resolved.getEndpointSummary());
        assertEquals(expectedSecretState, resolved.getSecretState());
        assertEquals("SUCCESS", resolved.getParseStatus());
    }

    @Test
    void conflictingScopedAndUnscopedKeysFailInsteadOfSilentlyOverwriting() {
        FakeGateway gateway = new FakeGateway() {
            @Override
            public String getConfigContent(
                    AliyunCredentialDomain domain, String regionId, String instanceId,
                    String namespaceId, String group, String dataId) {
                return "url=jdbc:mysql://one.test:3306/demo\n"
                        + "public.mysql_conn.url=jdbc:mysql://two.test:3306/demo\n";
            }
        };
        DefaultInfrastructureConnectionResolver resolver = resolver(gateway, properties());
        SourceLocator source = resolver.discoverSources(
                new InfrastructureConnectionQuery()).get(0);

        assertThrows(BizException.class, () -> resolver.withResolvedConnection(
                source, ResolvedInfrastructureConnection::toMaskedView));
    }

    @Test
    void physicalSourceKeyIgnoresClassificationDisplayAndFormatButConnectionIdTracksCurrentRow() {
        InfrastructureModuleProperties properties = properties();
        FakeGateway gateway = new FakeGateway();
        MutableTypeDetector detector = new MutableTypeDetector();
        DefaultInfrastructureConnectionResolver resolver = resolver(gateway, properties, detector);
        SourceLocator unknown = sourceByDataId(
                resolver.discoverSources(new InfrastructureConnectionQuery()), "custom_conn.yaml");

        detector.productType = "MYSQL";
        SourceLocator reclassified = sourceByDataId(
                resolver.discoverSources(new InfrastructureConnectionQuery()), "custom_conn.yaml");

        gateway.instanceName = "mse-renamed";
        gateway.namespace = "uat-renamed";
        gateway.customConfigFormat = "json";
        properties.setInstances(Collections.singletonList(gateway.instanceName));
        properties.setNamespaces(Collections.singletonList(gateway.namespace));
        SourceLocator renamed = sourceByDataId(
                resolver.discoverSources(new InfrastructureConnectionQuery()), "custom_conn.yaml");

        assertEquals(unknown.getConnectionSourceKey(), reclassified.getConnectionSourceKey());
        assertEquals(unknown.getConnectionSourceKey(), renamed.getConnectionSourceKey());
        assertNotEquals(unknown.getConnectionId(), reclassified.getConnectionId());
        assertNotEquals(reclassified.getConnectionId(), renamed.getConnectionId());
        assertEquals("UNKNOWN", unknown.getProductType());
        assertEquals("MYSQL", reclassified.getProductType());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("locatorTamperingMutations")
    void tamperingAnyLocatorFieldFailsClosedBeforeContentFetch(
            String description, int fieldIndex, String replacement) {
        InfrastructureModuleProperties properties = properties();
        properties.setRegions(Arrays.asList("cn-test", "cn-other"));
        properties.setInstances(Arrays.asList("mse-allowed", "mse-other"));
        properties.setNamespaces(Arrays.asList("uat", "qa"));
        properties.setGroups(Arrays.asList("public", "private"));
        FakeGateway gateway = new FakeGateway();
        DefaultInfrastructureConnectionResolver resolver = resolver(gateway, properties);
        SourceLocator source = resolver.discoverSources(new InfrastructureConnectionQuery()).get(0);

        BizException exception = assertThrows(BizException.class,
                () -> resolver.withResolvedConnection(
                        tamperedLocator(source, fieldIndex, replacement), resolved -> "unused"));

        assertEquals("连接定位信息无效", exception.getMessage());
        assertEquals(0, gateway.contentReadCount);
    }

    @Test
    void unknownAndTamperedSourcesFailClosedWithoutReadingContent() {
        InfrastructureModuleProperties properties = properties();
        FakeGateway gateway = new FakeGateway();
        DefaultInfrastructureConnectionResolver resolver = resolver(gateway, properties);
        List<SourceLocator> sources = resolver.discoverSources(new InfrastructureConnectionQuery());
        SourceLocator unknown = sources.get(1);

        BizException unsupported = assertThrows(BizException.class,
                () -> resolver.withResolvedConnection(unknown, resolved -> "unused"));
        assertEquals("该基础设施类型尚未适配", unsupported.getMessage());
        assertEquals(0, gateway.contentReadCount);

        SourceLocator known = sources.get(0);
        SourceLocator tampered = new SourceLocator(
                known.getConnectionId(), known.getConnectionSourceKey(), known.getRegionId(),
                known.getInstanceId(), "mse-prd", known.getNamespaceId(), known.getNamespace(),
                known.getGroup(), known.getDataId(), known.getConfigFormat(),
                known.getCategory(), known.getProductType());
        BizException forbidden = assertThrows(BizException.class,
                () -> resolver.withResolvedConnection(tampered, resolved -> "unused"));
        assertEquals("禁止访问生产环境基础设施", forbidden.getMessage());
        assertEquals(0, gateway.contentReadCount);

        SourceLocator cloudIdTampered = new SourceLocator(
                known.getConnectionId(), known.getConnectionSourceKey(), known.getRegionId(),
                known.getInstanceId(), known.getInstanceName(), "namespace-prd-id",
                known.getNamespace(), known.getGroup(), known.getDataId(), known.getConfigFormat(),
                known.getCategory(), known.getProductType());
        BizException invalidLocator = assertThrows(BizException.class,
                () -> resolver.withResolvedConnection(cloudIdTampered, resolved -> "unused"));
        assertEquals("连接定位信息无效", invalidLocator.getMessage());
        assertEquals(0, gateway.contentReadCount);
    }

    @Test
    void featureDisabledFailsBeforeGatewayDiscovery() {
        InfrastructureModuleProperties properties = properties();
        properties.setEnabled(false);
        FakeGateway gateway = new FakeGateway();

        BizException exception = assertThrows(BizException.class,
                () -> resolver(gateway, properties).discoverSources(new InfrastructureConnectionQuery()));

        assertEquals("基础设施连接功能未启用", exception.getMessage());
        assertTrue(gateway.clusterPages.isEmpty());
    }

    @Test
    void productionValuesInConfiguredAllowlistsFailBeforeGatewayDiscovery() {
        InfrastructureModuleProperties properties = properties();
        properties.setRegions(Collections.singletonList("cn-prd"));
        FakeGateway gateway = new FakeGateway();

        BizException exception = assertThrows(BizException.class,
                () -> resolver(gateway, properties).discoverSources(new InfrastructureConnectionQuery()));

        assertEquals("禁止访问生产环境基础设施", exception.getMessage());
        assertTrue(gateway.clusterPages.isEmpty());
    }

    @Test
    void productionRegistrationIsDiscoveredAndResolvedOnlyWithTheProductionDomain() {
        InfrastructureModuleProperties properties = properties();
        properties.setRegions(Collections.emptyList());
        properties.setInstances(Collections.emptyList());
        properties.setNamespaces(Collections.emptyList());
        properties.setGroups(Collections.emptyList());
        InfrastructureModuleProperties.NacosDataPlaneInstance production =
                new InfrastructureModuleProperties.NacosDataPlaneInstance();
        production.setEnabled(true);
        production.setEnvironment("production");
        production.setProviderType("ALIYUN");
        production.setRegionId("cn-production-safe");
        production.setInstanceId("mse-aaaaaaaa");
        production.setInstanceName("production-nacos");
        production.setServerAddress("mse-aaaaaaaa-nacos-ans.mse.aliyuncs.com");
        production.setNamespaceIds(Collections.singletonList("production-namespace"));
        production.setGroups(Collections.singletonList("public"));
        properties.setNacosDataPlaneInstances(
                Collections.singletonMap("production-registration", production));
        List<AliyunCredentialDomain> clusterDomains = new ArrayList<>();
        List<AliyunCredentialDomain> namespaceDomains = new ArrayList<>();
        List<AliyunCredentialDomain> configDomains = new ArrayList<>();
        List<AliyunCredentialDomain> contentDomains = new ArrayList<>();
        FakeGateway gateway = new FakeGateway() {
            @Override
            public List<MseCluster> listClusters(
                    AliyunCredentialDomain domain, String regionId, int pageNum, int pageSize) {
                clusterDomains.add(domain);
                return pageNum == 1
                        ? Collections.singletonList(new MseCluster(
                        "mse-aaaaaaaa", "production-nacos", regionId))
                        : Collections.emptyList();
            }

            @Override
            public List<MseNamespace> listNamespaces(
                    AliyunCredentialDomain domain, String regionId, String instanceId) {
                namespaceDomains.add(domain);
                return Collections.singletonList(
                        new MseNamespace("production-namespace", "production-namespace"));
            }

            @Override
            public List<NacosConfigMetadata> listConfigs(
                    AliyunCredentialDomain domain, String regionId, String instanceId,
                    String namespaceId, String group, int pageNum, int pageSize) {
                configDomains.add(domain);
                return pageNum == 1
                        ? Collections.singletonList(new NacosConfigMetadata(
                        "mysql_conn.properties", group, "properties"))
                        : Collections.emptyList();
            }

            @Override
            public String getConfigContent(
                    AliyunCredentialDomain domain, String regionId, String instanceId,
                    String namespaceId, String group, String dataId) {
                contentDomains.add(domain);
                return "url=jdbc:mysql://production-safe.invalid:3306/demo\n"
                        + "username=readonly-user\npassword=readonly-secret\n";
            }
        };
        DefaultInfrastructureConnectionResolver resolver = resolver(gateway, properties);

        List<SourceLocator> sources = resolver.discoverSources(new InfrastructureConnectionQuery());

        assertEquals(1, sources.size());
        assertEquals(Collections.singletonList(AliyunCredentialDomain.PROD), clusterDomains);
        assertEquals(Collections.singletonList(AliyunCredentialDomain.PROD), namespaceDomains);
        assertEquals(Collections.singletonList(AliyunCredentialDomain.PROD), configDomains);
        assertTrue(contentDomains.isEmpty());

        InfrastructureConnectionVO resolved = resolver.withResolvedConnection(
                sources.get(0), ResolvedInfrastructureConnection::toMaskedView);

        assertEquals("jdbc:mysql://production-safe.invalid:3306/demo",
                resolved.getEndpointSummary());
        assertEquals(Collections.singletonList(AliyunCredentialDomain.PROD), contentDomains);
    }

    @Test
    void productionAliasesWithoutTrustedRegistrationsReturnNoResultsWithoutContentReads() {
        for (String alias : Arrays.asList(
                "prd", "prod", "production", "PRD-CONFIG-NACOS", "prod-config-nacos",
                "prod1", "prd2-config", "production01")) {
            InfrastructureModuleProperties properties = properties();
            FakeGateway gateway = new FakeGateway();
            InfrastructureConnectionQuery query = new InfrastructureConnectionQuery();
            query.setNamespaces(Collections.singletonList(alias));

            assertTrue(resolver(gateway, properties).discoverSources(query).isEmpty());
            assertEquals(0, gateway.contentReadCount);

            InfrastructureConnectionQuery keywordQuery = new InfrastructureConnectionQuery();
            keywordQuery.setKeyword(alias);
            assertTrue(resolver(gateway, properties)
                    .discoverSources(keywordQuery).isEmpty());
            assertEquals(0, gateway.contentReadCount);
        }
    }

    @Test
    void productionAliasesInConfiguredAllowlistsFailBeforeAnyGatewayCall() {
        for (String alias : Arrays.asList(
                "prod", "production", "PRD-CONFIG-NACOS", "prod-config-nacos",
                "prod1", "prd2-config", "production01")) {
            InfrastructureModuleProperties properties = properties();
            properties.setNamespaces(Collections.singletonList(alias));
            FakeGateway gateway = new FakeGateway();

            BizException exception = assertThrows(BizException.class,
                    () -> resolver(gateway, properties)
                            .discoverSources(new InfrastructureConnectionQuery()));

            assertEquals("禁止访问生产环境基础设施", exception.getMessage());
            assertEquals(0, gateway.gatewayReadCount());
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidConfiguredAllowlistMutations")
    void invalidConfiguredAllowlistsFailBeforeAnyDiscoveryGatewayCall(
            String description, Consumer<InfrastructureModuleProperties> mutation) {
        InfrastructureModuleProperties properties = properties();
        FakeGateway gateway = new FakeGateway();
        mutation.accept(properties);

        BizException exception = assertThrows(BizException.class,
                () -> resolver(gateway, properties)
                        .discoverSources(new InfrastructureConnectionQuery()));

        assertEquals("基础设施白名单配置无效", exception.getMessage());
        assertEquals(0, gateway.gatewayReadCount());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("duplicateConfiguredAllowlistMutations")
    void resolvedConnectionRechecksConfiguredAllowlistStructureBeforeContentFetch(
            String description, Consumer<InfrastructureModuleProperties> mutation) {
        InfrastructureModuleProperties properties = properties();
        FakeGateway gateway = new FakeGateway();
        DefaultInfrastructureConnectionResolver resolver = resolver(gateway, properties);
        SourceLocator source = resolver.discoverSources(new InfrastructureConnectionQuery()).get(0);
        mutation.accept(properties);

        BizException exception = assertThrows(BizException.class,
                () -> resolver.withResolvedConnection(source, resolved -> "unused"));

        assertEquals("基础设施白名单配置无效", exception.getMessage());
        assertEquals(0, gateway.contentReadCount);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("productionAllowlistMutations")
    void resolvedConnectionRechecksConfiguredAllowlistsBeforeContentFetch(
            String description, Consumer<InfrastructureModuleProperties> mutation) {
        InfrastructureModuleProperties properties = properties();
        FakeGateway gateway = new FakeGateway();
        DefaultInfrastructureConnectionResolver resolver = resolver(gateway, properties);
        SourceLocator source = resolver.discoverSources(new InfrastructureConnectionQuery()).get(0);
        mutation.accept(properties);

        BizException exception = assertThrows(BizException.class,
                () -> resolver.withResolvedConnection(source, resolved -> "unused"));

        assertEquals("禁止访问生产环境基础设施", exception.getMessage());
        assertEquals(0, gateway.contentReadCount);
    }

    @Test
    void configurationWiresCompleteServiceGraphExactlyOnce() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            InfrastructureModuleProperties properties = properties();
            context.registerBean(InfrastructureModuleProperties.class, () -> properties);
            context.registerBean(MseNacosGateway.class, FakeGateway::new);
            context.registerBean(InfrastructureConnectionPolicy.class,
                    () -> new InfrastructureConnectionPolicy(properties));
            context.registerBean(InfrastructureConnectionSnapshotStore.class,
                    InfrastructureConnectionSnapshotStore::noOp);
            context.registerBean(InfrastructureConnectionSnapshotCache.class,
                    () -> new InfrastructureConnectionSnapshotCache(
                            InfrastructureConnectionSnapshotStore.noOp()));
            context.registerBean(InfrastructureVerificationAuditService.class,
                    () -> mock(InfrastructureVerificationAuditService.class));
            context.registerBean(InfrastructurePermissionProofService.class,
                    () -> mock(InfrastructurePermissionProofService.class));
            context.registerBean(InfrastructureConnectionAuditService.class,
                    () -> mock(InfrastructureConnectionAuditService.class));
            context.registerBean(InfrastructureSecurityContext.class,
                    () -> mock(InfrastructureSecurityContext.class));
            // Task 8：list/refresh 投影检索依赖（生产由 MapperScan 提供，手工上下文注册 mock）
            context.registerBean(
                    io.github.dengmeiluan.infra.mapper.InfrastructureConnectionSearchDocMapper.class,
                    () -> mock(
                            io.github.dengmeiluan.infra.mapper
                                    .InfrastructureConnectionSearchDocMapper.class));
            // Task 8：detail_json 唯一序列化边界（生产为 @Component，手工上下文补注册）
            context.registerBean(InfrastructureConnectionSnapshotCodec.class,
                    () -> new InfrastructureConnectionSnapshotCodec(
                            new com.fasterxml.jackson.databind.ObjectMapper()));
            // Task 11：归属资源计数读侧（生产为 @Service，其自身依赖 MapperScan 的
            // InfrastructureConnectionResourceCountMapper + @Component 的
            // InfrastructureCatalogRuntime，手工上下文直接注册 mock）
            context.registerBean(InfrastructureConnectionResourceCountService.class,
                    () -> mock(InfrastructureConnectionResourceCountService.class));
            context.register(InfrastructureConnectionConfiguration.class,
                    DefaultInfrastructureConnectionResolver.class,
                    InfrastructureSourceMetadataEnricher.class,
                    io.github.dengmeiluan.infra.registry
                            .InfrastructureProductCapabilityRegistry.class,
                    InfrastructureConnectionCapabilityClassifier.class,
                    InfrastructureConnectionServiceImpl.class);
            context.refresh();

            assertEquals(1, context.getBeansOfType(ConfigDocumentDecoder.class).size());
            assertEquals(1, context.getBeansOfType(InfrastructureSecretClassifier.class).size());
            assertEquals(1, context.getBeansOfType(InfrastructureTypeDetector.class).size());
            assertEquals(1, context.getBeansOfType(DatabaseConnectionParser.class).size());
            assertEquals(1, context.getBeansOfType(RedisConnectionParser.class).size());
            assertEquals(1, context.getBeansOfType(ElasticsearchConnectionParser.class).size());
            assertEquals(1, context.getBeansOfType(KafkaConnectionParser.class).size());
            assertEquals(1, context.getBeansOfType(RocketMqConnectionParser.class).size());
            assertEquals(1, context.getBeansOfType(RabbitMqConnectionParser.class).size());
            assertEquals(1, context.getBeansOfType(MilvusConnectionParser.class).size());
            assertEquals(1,
                    context.getBeansOfType(ServiceIntegrationConnectionParser.class).size());
            assertEquals(8, context.getBeansOfType(InfrastructureConnectionParser.class).size());
            assertEquals(1, context.getBeansOfType(InfrastructureConnectionParserRegistry.class).size());
            assertEquals(1, context.getBeansOfType(Clock.class).size());
            assertEquals(1, context.getBeansOfType(MseNacosGateway.class).size());
            assertEquals(1, context.getBeansOfType(InfrastructureModuleProperties.class).size());
            assertEquals(1, context.getBeansOfType(InfrastructureConnectionPolicy.class).size());
            assertEquals(1, context.getBeansOfType(InfrastructureConnectionSnapshotCache.class).size());
            assertEquals(1, context.getBeansOfType(InfrastructureConnectionSnapshotStore.class).size());
            assertEquals(1, context.getBeansOfType(InfrastructureVerificationAuditService.class).size());
            assertEquals(1, context.getBeansOfType(InfrastructureSecurityContext.class).size());
            assertEquals(1, context.getBeansOfType(DefaultInfrastructureConnectionResolver.class).size());
            assertEquals(1, context.getBeansOfType(InfrastructureConnectionResolver.class).size());
            assertEquals(1, context.getBeansOfType(InfrastructureConnectionServiceImpl.class).size());
            assertEquals(1, context.getBeansOfType(InfrastructureConnectionService.class).size());
            assertSame(context.getBean(DefaultInfrastructureConnectionResolver.class),
                    context.getBean(InfrastructureConnectionResolver.class));
            assertSame(context.getBean(InfrastructureConnectionServiceImpl.class),
                    context.getBean(InfrastructureConnectionService.class));
        }
    }

    private DefaultInfrastructureConnectionResolver resolver(FakeGateway gateway,
                                                             InfrastructureModuleProperties properties) {
        return resolver(gateway, properties, new InfrastructureTypeDetector());
    }

    private DefaultInfrastructureConnectionResolver resolver(FakeGateway gateway,
                                                             InfrastructureModuleProperties properties,
                                                             InfrastructureTypeDetector typeDetector) {
        InfrastructureSecretClassifier classifier = new InfrastructureSecretClassifier();
        InfrastructureConnectionParserRegistry registry = new InfrastructureConnectionParserRegistry(
                Arrays.asList(
                        new DatabaseConnectionParser(classifier),
                        new RedisConnectionParser(classifier),
                        new ElasticsearchConnectionParser(classifier),
                        new KafkaConnectionParser(classifier),
                        new RocketMqConnectionParser(classifier)));
        return new DefaultInfrastructureConnectionResolver(
                gateway,
                new InfrastructureConnectionPolicy(properties),
                properties,
                new ConfigDocumentDecoder(),
                typeDetector,
                registry);
    }

    private void assertDiscoveryFailure(DefaultInfrastructureConnectionResolver resolver) {
        BizException exception = assertThrows(BizException.class,
                () -> resolver.discoverSources(new InfrastructureConnectionQuery()));
        assertEquals("基础设施发现结果异常", exception.getMessage());
    }

    private SourceLocator sourceByDataId(List<SourceLocator> sources, String dataId) {
        return sources.stream()
                .filter(source -> dataId.equals(source.getDataId()))
                .findFirst()
                .orElseThrow(AssertionError::new);
    }

    private InfrastructureModuleProperties properties() {
        InfrastructureModuleProperties properties = new InfrastructureModuleProperties();
        properties.setEnabled(true);
        properties.setRegions(Collections.singletonList("cn-test"));
        properties.setInstances(Collections.singletonList("mse-allowed"));
        properties.setNamespaces(Collections.singletonList("uat"));
        properties.setGroups(Collections.singletonList("public"));
        properties.setPageSize(2);
        return properties;
    }

    private void registerFixedRuntime(InfrastructureModuleProperties properties, String instanceName) {
        InfrastructureModuleProperties.NacosDataPlaneInstance runtime =
                new InfrastructureModuleProperties.NacosDataPlaneInstance();
        runtime.setEnabled(true);
        runtime.setInstanceName(instanceName);
        Map<String, InfrastructureModuleProperties.NacosDataPlaneInstance> runtimes =
                new LinkedHashMap<>();
        runtimes.put("fixed-runtime", runtime);
        properties.setNacosDataPlaneInstances(runtimes);
    }

    private static Stream<Arguments> realScopedConfigCases() {
        return Stream.of(
                Arguments.of(
                        "intl-public",
                        "mysql_intl_conn.properties",
                        "intl_public.mysql_intl_conn.ro_host=readonly-db.test\n"
                                + "intl_public.mysql_intl_conn.ro_user=readonly-user\n"
                                + "intl_public.mysql_intl_conn.ro_passwd=readonly-secret\n",
                        "readonly-db.test:3306",
                        SecretState.AVAILABLE),
                Arguments.of(
                        "public",
                        "redis_onshore_conn.properties",
                        "public.redis_onshore_conn.host=redis.test\n"
                                + "public.redis_onshore_conn.port=6379\n"
                                + "public.redis_onshore_conn.passwd=redis-secret\n",
                        "redis://redis.test:6379/0",
                        SecretState.AVAILABLE),
                Arguments.of(
                        "public",
                        "es_innodealing_conn.properties",
                        "public.es_innodealing_conn.resturis=http://es.test:9200\n",
                        "http://es.test:9200",
                        SecretState.NONE),
                Arguments.of(
                        "public",
                        "es7_intl_conn.properties",
                        "public.es_intl_conn.resturis=http://legacy-es.test:9200\n",
                        "http://legacy-es.test:9200",
                        SecretState.NONE),
                Arguments.of(
                        "public",
                        "kafka_datapush_conn.properties",
                        "public.kafka_datapush_conn.servers=kafka.test:9092\n",
                        "kafka.test:9092",
                        SecretState.NONE),
                Arguments.of(
                        "public",
                        "rocketmq_trade_conn.properties",
                        "public.rocketmq_trade_conn.nameserver=rocketmq.test:9876\n"
                                + "public.rocketmq_trade_conn.accesskey=readonly-key\n"
                                + "public.rocketmq_trade_conn.secretkey=readonly-secret\n",
                        "rocketmq.test:9876",
                        SecretState.AVAILABLE));
    }

    private static Stream<Arguments> productionAllowlistMutations() {
        return Stream.of(
                Arguments.of("region", (Consumer<InfrastructureModuleProperties>) properties ->
                        properties.setRegions(Arrays.asList("cn-test", "cn-prd"))),
                Arguments.of("instance", (Consumer<InfrastructureModuleProperties>) properties ->
                        properties.setInstances(Arrays.asList("mse-allowed", "mse-prd"))),
                Arguments.of("namespace", (Consumer<InfrastructureModuleProperties>) properties ->
                        properties.setNamespaces(Arrays.asList("uat", "prd"))),
                Arguments.of("group", (Consumer<InfrastructureModuleProperties>) properties ->
                        properties.setGroups(Arrays.asList("public", "prd-group"))));
    }

    private static Stream<Arguments> invalidConfiguredAllowlistMutations() {
        return Stream.of(
                configuredAllowlistCases("regions", "cn-test", InfrastructureModuleProperties::setRegions),
                configuredAllowlistCases("instances", "mse-allowed", InfrastructureModuleProperties::setInstances),
                configuredAllowlistCases("namespaces", "uat", InfrastructureModuleProperties::setNamespaces),
                configuredAllowlistCases("groups", "public", InfrastructureModuleProperties::setGroups))
                .flatMap(stream -> stream);
    }

    private static Stream<Arguments> configuredAllowlistCases(
            String name,
            String valid,
            BiConsumer<InfrastructureModuleProperties, List<String>> setter) {
        return Stream.of(
                Arguments.of(name + " null list",
                        (Consumer<InfrastructureModuleProperties>) properties -> setter.accept(properties, null)),
                Arguments.of(name + " null element",
                        (Consumer<InfrastructureModuleProperties>) properties ->
                                setter.accept(properties, Collections.singletonList(null))),
                Arguments.of(name + " blank",
                        (Consumer<InfrastructureModuleProperties>) properties ->
                                setter.accept(properties, Collections.singletonList(" "))),
                Arguments.of(name + " untrimmed",
                        (Consumer<InfrastructureModuleProperties>) properties ->
                                setter.accept(properties, Collections.singletonList(" " + valid + " "))),
                Arguments.of(name + " duplicate",
                        (Consumer<InfrastructureModuleProperties>) properties ->
                                setter.accept(properties, Arrays.asList(valid, valid))));
    }

    private static Stream<Arguments> duplicateConfiguredAllowlistMutations() {
        return Stream.of(
                Arguments.of("regions", (Consumer<InfrastructureModuleProperties>) properties ->
                        properties.setRegions(Arrays.asList("cn-test", "cn-test"))),
                Arguments.of("instances", (Consumer<InfrastructureModuleProperties>) properties ->
                        properties.setInstances(Arrays.asList("mse-allowed", "mse-allowed"))),
                Arguments.of("namespaces", (Consumer<InfrastructureModuleProperties>) properties ->
                        properties.setNamespaces(Arrays.asList("uat", "uat"))),
                Arguments.of("groups", (Consumer<InfrastructureModuleProperties>) properties ->
                        properties.setGroups(Arrays.asList("public", "public"))));
    }

    private static Stream<Arguments> pageSizeCases() {
        return Stream.of(
                Arguments.of(0, 1),
                Arguments.of(Integer.MAX_VALUE, 100));
    }

    private static Stream<Arguments> invalidGatewayResponseCases() {
        return Arrays.stream(InvalidGatewayResponse.values()).map(Arguments::of);
    }

    private static Stream<Arguments> locatorTamperingMutations() {
        return Stream.of(
                Arguments.of("connectionId", 0, "other"),
                Arguments.of("connectionSourceKey", 1, "other"),
                Arguments.of("regionId", 2, "cn-other"),
                Arguments.of("instanceId", 3, "instance-other-id"),
                Arguments.of("instanceName", 4, "mse-other"),
                Arguments.of("namespaceId", 5, "namespace-other-id"),
                Arguments.of("namespace", 6, "qa"),
                Arguments.of("group", 7, "private"),
                Arguments.of("dataId", 8, "redis_conn.properties"),
                Arguments.of("configFormat", 9, "yaml"),
                Arguments.of("category", 10, "CACHE"),
                Arguments.of("productType", 11, "REDIS"));
    }

    private static SourceLocator tamperedLocator(
            SourceLocator source, int fieldIndex, String replacement) {
        String[] fields = {
                source.getConnectionId(), source.getConnectionSourceKey(), source.getRegionId(),
                source.getInstanceId(), source.getInstanceName(), source.getNamespaceId(),
                source.getNamespace(), source.getGroup(), source.getDataId(),
                source.getConfigFormat(), source.getCategory(), source.getProductType()
        };
        fields[fieldIndex] = replacement;
        return new SourceLocator(
                fields[0], fields[1], fields[2], fields[3], fields[4], fields[5],
                fields[6], fields[7], fields[8], fields[9], fields[10], fields[11]);
    }

    private static final class MutableTypeDetector extends InfrastructureTypeDetector {
        private String productType;

        @Override
        public Optional<String> detect(String dataId) {
            return Optional.ofNullable(productType);
        }
    }

    private enum InvalidGatewayResponse {
        NULL_CLUSTER_PAGE,
        NULL_CLUSTER_ELEMENT,
        BLANK_INSTANCE_ID,
        BLANK_INSTANCE_NAME,
        BLANK_CLUSTER_REGION,
        NULL_NAMESPACE_PAGE,
        NULL_NAMESPACE_ELEMENT,
        BLANK_NAMESPACE_ID,
        BLANK_NAMESPACE_NAME,
        NULL_CONFIG_PAGE,
        NULL_CONFIG_ELEMENT,
        BLANK_CONFIG_DATA_ID,
        BLANK_CONFIG_GROUP,
        BLANK_CONFIG_FORMAT
    }

    private static final class InvalidGateway extends FakeGateway {
        private final InvalidGatewayResponse response;

        private InvalidGateway(InvalidGatewayResponse response) {
            this.response = response;
        }

        @Override
        public List<MseCluster> listClusters(AliyunCredentialDomain domain, String regionId, int pageNum, int pageSize) {
            if (response == InvalidGatewayResponse.NULL_CLUSTER_PAGE) {
                return null;
            }
            if (response == InvalidGatewayResponse.NULL_CLUSTER_ELEMENT) {
                return Collections.singletonList(null);
            }
            if (response == InvalidGatewayResponse.BLANK_INSTANCE_ID) {
                return Collections.singletonList(new MseCluster(" ", "mse-allowed", regionId));
            }
            if (response == InvalidGatewayResponse.BLANK_INSTANCE_NAME) {
                return Collections.singletonList(new MseCluster("instance-allowed-id", " ", regionId));
            }
            if (response == InvalidGatewayResponse.BLANK_CLUSTER_REGION) {
                return Collections.singletonList(
                        new MseCluster("instance-allowed-id", "mse-allowed", " "));
            }
            return super.listClusters(domain, regionId, pageNum, pageSize);
        }

        @Override
        public List<MseNamespace> listNamespaces(AliyunCredentialDomain domain, String regionId, String instanceId) {
            if (response == InvalidGatewayResponse.NULL_NAMESPACE_PAGE) {
                return null;
            }
            if (response == InvalidGatewayResponse.NULL_NAMESPACE_ELEMENT) {
                return Collections.singletonList(null);
            }
            if (response == InvalidGatewayResponse.BLANK_NAMESPACE_ID) {
                return Collections.singletonList(new MseNamespace(" ", "uat"));
            }
            if (response == InvalidGatewayResponse.BLANK_NAMESPACE_NAME) {
                return Collections.singletonList(new MseNamespace("namespace-uat-id", " "));
            }
            return super.listNamespaces(domain, regionId, instanceId);
        }

        @Override
        public List<NacosConfigMetadata> listConfigs(AliyunCredentialDomain domain, String regionId, String instanceId,
                                                      String namespaceId, String group,
                                                      int pageNum, int pageSize) {
            if (response == InvalidGatewayResponse.NULL_CONFIG_PAGE) {
                return null;
            }
            if (response == InvalidGatewayResponse.NULL_CONFIG_ELEMENT) {
                return Collections.singletonList(null);
            }
            if (response == InvalidGatewayResponse.BLANK_CONFIG_DATA_ID) {
                return Collections.singletonList(new NacosConfigMetadata(" ", group, "properties"));
            }
            if (response == InvalidGatewayResponse.BLANK_CONFIG_GROUP) {
                return Collections.singletonList(
                        new NacosConfigMetadata("mysql_conn.properties", " ", "properties"));
            }
            if (response == InvalidGatewayResponse.BLANK_CONFIG_FORMAT) {
                return Collections.singletonList(
                        new NacosConfigMetadata("mysql_conn.properties", group, " "));
            }
            return super.listConfigs(
                    domain, regionId, instanceId, namespaceId, group, pageNum, pageSize);
        }
    }

    private static class FakeGateway implements MseNacosGateway {
        final List<Integer> clusterPages = new ArrayList<>();
        final List<Integer> clusterPageSizes = new ArrayList<>();
        final List<Integer> configPages = new ArrayList<>();
        final List<Integer> configPageSizes = new ArrayList<>();
        private final List<String> configNamespaceIds = new ArrayList<>();
        private final List<String> contentNamespaceIds = new ArrayList<>();
        int namespaceReadCount;
        int contentReadCount;
        private String instanceName = "mse-allowed";
        private String namespace = "uat";
        private String customConfigFormat = "yaml";

        @Override
        public List<MseCluster> listClusters(AliyunCredentialDomain domain, String regionId, int pageNum, int pageSize) {
            clusterPages.add(pageNum);
            clusterPageSizes.add(pageSize);
            if (pageNum == 1) {
                return Arrays.asList(
                        new MseCluster("instance-allowed-id", instanceName, regionId),
                        new MseCluster("instance-prefix-id", "mse-allowed-prefix", regionId));
            }
            return Collections.emptyList();
        }

        @Override
        public List<MseNamespace> listNamespaces(AliyunCredentialDomain domain, String regionId, String instanceId) {
            namespaceReadCount++;
            if (!"instance-allowed-id".equals(instanceId)) {
                throw new AssertionError("non-allowlisted cluster reached namespace discovery");
            }
            return Arrays.asList(
                    new MseNamespace("namespace-uat-id", namespace),
                    new MseNamespace("namespace-case-id", "UAT"),
                    new MseNamespace("namespace-prd-id", "prd"));
        }

        @Override
        public List<NacosConfigMetadata> listConfigs(AliyunCredentialDomain domain, String regionId, String instanceId,
                                                      String namespaceId, String group,
                                                      int pageNum, int pageSize) {
            configPages.add(pageNum);
            configPageSizes.add(pageSize);
            if (pageNum == 1) {
                configNamespaceIds.add(namespaceId);
                return Arrays.asList(
                        new NacosConfigMetadata("mysql_conn.properties", group, "properties"),
                        new NacosConfigMetadata("custom_conn.yaml", group, customConfigFormat));
            }
            if (pageNum == 2) {
                return Collections.singletonList(
                        new NacosConfigMetadata("redis_conn.properties", group, "properties"));
            }
            return Collections.emptyList();
        }

        @Override
        public String getConfigContent(AliyunCredentialDomain domain, String regionId, String instanceId, String namespaceId,
                                       String group, String dataId) {
            contentReadCount++;
            contentNamespaceIds.add(namespaceId);
            Map<String, String> content = new LinkedHashMap<>();
            content.put("mysql_conn.properties",
                    "url=jdbc:mysql://mysql.test:3306/demo\nusername=fake-user\npassword=fake-secret\n");
            content.put("redis_conn.properties", "host=redis.test\npassword=fake-secret\n");
            return content.get(dataId);
        }

        private int gatewayReadCount() {
            return clusterPages.size() + namespaceReadCount
                    + configPages.size() + contentReadCount;
        }
    }
}
