package io.github.dengmeiluan.infra.provider;

import org.junit.platform.suite.api.SelectClasses;
import org.junit.platform.suite.api.Suite;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.github.dengmeiluan.infra.config.SelfHostedRocketMqClusterRegistration;
import io.github.dengmeiluan.infra.config.InfrastructureSelfHostedRocketMqProperties;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;
import org.slf4j.LoggerFactory;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.test.web.client.ExpectedCount.once;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureScanScope;
import io.github.dengmeiluan.infra.catalog.InfrastructureScanStatus;
import io.github.dengmeiluan.infra.catalog.InfrastructureSource;
import io.github.dengmeiluan.infra.catalog.InfrastructureSourceDiscovery;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * SelfHostedRocketMqProviderTests 域套件容器：成员为原有测试类，原样收录为静态嵌套类。
 * 容器经 @SelectClasses 显式选中嵌套成员，由 platform suite 引擎逐类执行；
 * 每个嵌套类由 surefire 按 *Test.class 模式独立发现、独立生命周期——
 * jupiter 与 vintage 各按自身注解执行，互不干扰。
 * @see DefaultInfrastructureSelfHostedRocketMqGatewayTest
 * @see InfrastructureSelfHostedRocketMqProviderTest
 * @see InfrastructureSelfHostedRocketMqCredentialGuardTest
 */
@Suite
@SelectClasses({SelfHostedRocketMqProviderTests.DefaultInfrastructureSelfHostedRocketMqGatewayTest.class, SelfHostedRocketMqProviderTests.InfrastructureSelfHostedRocketMqProviderTest.class, SelfHostedRocketMqProviderTests.InfrastructureSelfHostedRocketMqCredentialGuardTest.class})
public final class SelfHostedRocketMqProviderTests {
    private SelfHostedRocketMqProviderTests() {
    }

    // ──── DefaultInfrastructureSelfHostedRocketMqGatewayTest ────

    static class DefaultInfrastructureSelfHostedRocketMqGatewayTest {

        /** LEVEL-GUARD：捕获前的 logger 级别，供 teardown 还原（字段而非局部——teardown 在别的作用域）。 */
        private ch.qos.logback.classic.Level __prevLevel;

        private static final String USERNAME = "synthetic-readonly-user";
        private static final String PASSWORD = "synthetic-readonly-password";

        private InfrastructureSelfHostedRocketMqProperties properties;
        private RestTemplate restTemplate;
        private MockRestServiceServer server;
        private DefaultInfrastructureSelfHostedRocketMqGateway gateway;

        @BeforeEach
        void setUp() {
            properties = properties("https://rocket.invalid:9443/dashboard");
            restTemplate = new RestTemplate();
            server = MockRestServiceServer.bindTo(restTemplate).build();
            gateway = new DefaultInfrastructureSelfHostedRocketMqGateway(
                    properties, new InfrastructureSelfHostedRocketMqCredentialGuard(properties), restTemplate);
        }

        @Test
        void publicGatewayBoundaryOnlyExposesTypedReadOperations() {
            List<String> signatures = Arrays.stream(SelfHostedRocketMqGateway.class.getDeclaredMethods())
                    .filter(method -> Modifier.isPublic(method.getModifiers()))
                    .map(DefaultInfrastructureSelfHostedRocketMqGatewayTest::signature)
                    .sorted()
                    .collect(Collectors.toList());

            assertEquals(Arrays.asList(
                    "java.util.List listConsumerGroups(java.lang.String)",
                    "java.util.List listTopics(java.lang.String)"), signatures);
        }

        @Test
        void requestFactoryUsesFiniteTimeoutsAndDisablesRedirects() throws Exception {
            DefaultInfrastructureSelfHostedRocketMqGateway.NoRedirectRequestFactory factory =
                    new DefaultInfrastructureSelfHostedRocketMqGateway.NoRedirectRequestFactory();
            FakeHttpURLConnection connection = new FakeHttpURLConnection(
                    new URL("https://rocket.invalid/dashboard"));

            factory.prepareConnection(connection, "GET");

            assertTrue(connection.getConnectTimeout() > 0);
            assertTrue(connection.getReadTimeout() > 0);
            assertFalse(connection.getInstanceFollowRedirects());
        }

        @Test
        void nonOkResponseIsRejectedBeforeReadingItsBody() {
            server.expect(once(), requestTo(
                            "https://rocket.invalid:9443/dashboard/topic/list.query"))
                    .andRespond(request -> new ThrowingBodyResponse());

            InfrastructureCatalogException exception = assertThrows(
                    InfrastructureCatalogException.class,
                    () -> gateway.listTopics("rocket-a"));

            assertSafe(exception, InfrastructureCatalogErrorCode.SOURCE_DISCOVERY_FAILED);
            server.verify();
        }

        @Test
        void sendsExactGetWithBasicAuthAndAcceptsOnlyExpectedTopicShape() {
            server.expect(once(), requestTo(
                            "https://rocket.invalid:9443/dashboard/topic/list.query"))
                    .andExpect(method(HttpMethod.GET))
                    .andExpect(header(HttpHeaders.AUTHORIZATION,
                            "Basic c3ludGhldGljLXJlYWRvbmx5LXVzZXI6c3ludGhldGljLXJlYWRvbmx5LXBhc3N3b3Jk"))
                    .andRespond(withSuccess(
                            "{\"data\":{\"topicList\":[\"order-events\"]}}",
                            MediaType.APPLICATION_JSON));

            assertEquals(Collections.singletonList("order-events"), gateway.listTopics("rocket-a"));
            server.verify();
        }

        @Test
        void sendsExactGetWithBasicAuthAndAcceptsOnlyExpectedConsumerShape() {
            server.expect(once(), requestTo(
                            "https://rocket.invalid:9443/dashboard/consumer/group.query"))
                    .andExpect(method(HttpMethod.GET))
                    .andExpect(header(HttpHeaders.AUTHORIZATION,
                            "Basic c3ludGhldGljLXJlYWRvbmx5LXVzZXI6c3ludGhldGljLXJlYWRvbmx5LXBhc3N3b3Jk"))
                    .andRespond(withSuccess(
                            "{\"data\":{\"groupList\":[\"order-consumer\"]}}",
                            MediaType.APPLICATION_JSON));

            assertEquals(Collections.singletonList("order-consumer"),
                    gateway.listConsumerGroups("rocket-a"));
            server.verify();
        }

        @ParameterizedTest
        @MethodSource("environments")
        void validCredentialsReachExactGetInEveryEnvironment(String environment) {
            properties.getClusters().get("rocket-a").setEnvironment(environment);
            server.expect(once(), requestTo(
                            "https://rocket.invalid:9443/dashboard/topic/list.query"))
                    .andExpect(method(HttpMethod.GET))
                    .andExpect(header(HttpHeaders.AUTHORIZATION,
                            "Basic c3ludGhldGljLXJlYWRvbmx5LXVzZXI6c3ludGhldGljLXJlYWRvbmx5LXBhc3N3b3Jk"))
                    .andRespond(withSuccess(
                            "{\"data\":{\"topicList\":[\"order-events\"]}}",
                            MediaType.APPLICATION_JSON));

            assertEquals(Collections.singletonList("order-events"),
                    gateway.listTopics("rocket-a"));
            server.verify();
        }

        @ParameterizedTest(name = "{0} - {1}")
        @MethodSource("invalidCredentialsForEveryEnvironment")
        void invalidCredentialsFailBeforeRequestInEveryEnvironment(
                String environment,
                String description,
                Consumer<InfrastructureSelfHostedRocketMqProperties> mutation) {
            properties.getClusters().get("rocket-a").setEnvironment(environment);
            mutation.accept(properties);

            InfrastructureCatalogException exception = assertThrows(
                    InfrastructureCatalogException.class,
                    () -> gateway.listTopics("rocket-a"));

            assertSafe(exception, InfrastructureCatalogErrorCode.READONLY_CREDENTIAL_REQUIRED);
            server.verify();
        }

        @Test
        void redirectFailsClosedWithoutFollowingOrReturningTarget() {
            server.expect(once(), requestTo(
                            "https://rocket.invalid:9443/dashboard/topic/list.query"))
                    .andExpect(method(HttpMethod.GET))
                    .andRespond(withStatus(HttpStatus.FOUND)
                            .location(java.net.URI.create("https://redirect.invalid/stolen")));

            InfrastructureCatalogException exception = assertThrows(
                    InfrastructureCatalogException.class,
                    () -> gateway.listTopics("rocket-a"));

            assertSafe(exception, InfrastructureCatalogErrorCode.SOURCE_DISCOVERY_FAILED);
            server.verify();
        }

        @ParameterizedTest
        @MethodSource("invalidResponses")
        void rejectsOversizedOrUnexpectedGatewayResponses(String response) {
            server.expect(once(), requestTo(
                            "https://rocket.invalid:9443/dashboard/topic/list.query"))
                    .andRespond(withSuccess(response, MediaType.APPLICATION_JSON));

            InfrastructureCatalogException exception = assertThrows(
                    InfrastructureCatalogException.class,
                    () -> gateway.listTopics("rocket-a"));

            assertSafe(exception, InfrastructureCatalogErrorCode.SOURCE_DISCOVERY_FAILED);
            server.verify();
        }

        @ParameterizedTest
        @MethodSource("unsafeBaseUris")
        void rejectsUnsafeRegistrationBeforeAnyRequest(String baseUri) {
            properties.getClusters().get("rocket-a").setBaseUri(baseUri);

            InfrastructureCatalogException exception = assertThrows(
                    InfrastructureCatalogException.class,
                    () -> gateway.listTopics("rocket-a"));

            assertSafe(exception, InfrastructureCatalogErrorCode.SOURCE_REGISTRATION_INVALID);
            server.verify();
        }

        @Test
        void credentialsFailBeforeAnyRequestAndAreNeverExposed() {
            properties.setPassword(" ");

            InfrastructureCatalogException exception = assertThrows(
                    InfrastructureCatalogException.class,
                    () -> gateway.listTopics("rocket-a"));

            assertSafe(exception, InfrastructureCatalogErrorCode.READONLY_CREDENTIAL_REQUIRED);
            assertSafeText(gateway.toString());
            assertSafeText(properties.toString());
            server.verify();
        }

        @Test
        void requestLogsNeverContainCredentialMaterial() {
            Logger logger = (Logger) LoggerFactory.getLogger(RestTemplate.class);
            ListAppender<ILoggingEvent> appender = new ListAppender<>();
            appender.start();
            logger.addAppender(appender);
            // LEVEL-GUARD：级别过滤发生在源头——root 被别的测试抬到 WARN 时，
            // 只挂 appender 会捕获到空（实测「全量红、单跑绿」）。这里显式设级别并记录原值。
            __prevLevel = logger.getLevel();
            logger.setLevel(ch.qos.logback.classic.Level.TRACE);
            // LEVEL-RESTORE 由下方 teardown 负责（若缺失将在守卫中报出）。
            server.expect(once(), requestTo(
                            "https://rocket.invalid:9443/dashboard/topic/list.query"))
                    .andRespond(withSuccess(
                            "{\"data\":{\"topicList\":[\"order-events\"]}}",
                            MediaType.APPLICATION_JSON));
            try {
                gateway.listTopics("rocket-a");
                for (ILoggingEvent event : appender.list) {
                    assertCredentialSafeText(event.getFormattedMessage());
                }
                server.verify();
            } finally {
                logger.detachAppender(appender);
                // LEVEL-RESTORE applied：还原捕获前的级别，避免把 TRACE 留给后面的测试
                logger.setLevel(__prevLevel);
                appender.stop();
            }
        }

        @Test
        void rejectsUnknownNonCanonicalAndMutatedRegistrationsBeforeRequest() {
            assertSafe(assertThrows(InfrastructureCatalogException.class,
                    () -> gateway.listTopics("unknown")),
                    InfrastructureCatalogErrorCode.SOURCE_REGISTRATION_INVALID);
            assertSafe(assertThrows(InfrastructureCatalogException.class,
                    () -> gateway.listTopics(" Rocket-A ")),
                    InfrastructureCatalogErrorCode.SOURCE_REGISTRATION_INVALID);

            properties.getClusters().get("rocket-a").setEnvironment("PROD");
            assertSafe(assertThrows(InfrastructureCatalogException.class,
                    () -> gateway.listTopics("rocket-a")),
                    InfrastructureCatalogErrorCode.SOURCE_REGISTRATION_INVALID);
            server.verify();
        }

        private static Stream<String> invalidResponses() {
            String tooManyItems = IntStream.range(0, 1001)
                    .mapToObj(index -> "\"topic-" + index + "\"")
                    .collect(Collectors.joining(",", "{\"data\":{\"topicList\":[", "]}}"));
            String oversized = "{\"data\":{\"topicList\":[\""
                    + repeat('a', 70_000) + "\"]}}";
            return Stream.of(
                    "{}",
                    "{\"data\":{\"topics\":[\"order-events\"]}}",
                    "{\"data\":{\"topicList\":null}}",
                    "{\"data\":{\"topicList\":[1]}}",
                    "{\"data\":{\"topicList\":[\"../secret\"]}}",
                    "{\"data\":{\"topicList\":[\"" + repeat('x', 257) + "\"]}}",
                    "{\"data\":{\"topicList\":[\"order-events\"],\"extra\":true}}",
                    "{\"data\":{\"topicList\":[\"order-events\"]},\"extra\":true}",
                    "{\"data\":{},\"data\":{\"topicList\":[\"order-events\"]}}",
                    "{\"data\":{\"topicList\":[],\"topicList\":[\"order-events\"]}}",
                    "{\"data\":{\"topicList\":[\"order-events\"]}} {\"second\":true}",
                    tooManyItems,
                    oversized);
        }

        private static Stream<Arguments> invalidCredentialsForEveryEnvironment() {
            return environments().flatMap(environment -> Stream.of(
                    Arguments.of(environment, "global disabled",
                            (Consumer<InfrastructureSelfHostedRocketMqProperties>) value -> value.setEnabled(false)),
                    Arguments.of(environment, "blank username",
                            (Consumer<InfrastructureSelfHostedRocketMqProperties>) value -> value.setUsername(" ")),
                    Arguments.of(environment, "blank password",
                            (Consumer<InfrastructureSelfHostedRocketMqProperties>) value -> value.setPassword(" "))));
        }

        private static Stream<String> environments() {
            return Stream.of("dev", "qa", "uat", "prod");
        }

        private static Stream<String> unsafeBaseUris() {
            return Stream.of(
                    "http://rocket.invalid/dashboard",
                    "https://synthetic-readonly-user:synthetic-readonly-password@rocket.invalid/dashboard",
                    "https://rocket.invalid%2eevil.invalid/dashboard",
                    "https://rocket.invalid/dashboard?next=/topic/list.query",
                    "https://rocket.invalid/dashboard#fragment",
                    "https://rocket.invalid/dashboard/../admin",
                    "https://rocket.invalid/dashboard/%2fadmin",
                    "https://rocket.invalid/dashboard/%252fadmin",
                    "https://rocket.invalid/dashboard%0d%0aX-Test:injected",
                    "https://ROCKET.invalid/dashboard",
                    "https://rocket.invalid:0/dashboard",
                    "https://rocket.invalid:65536/dashboard",
                    "https://rocket.invalid//dashboard",
                    "https://rocket.invalid/dashboard/");
        }

        private static InfrastructureSelfHostedRocketMqProperties properties(String baseUri) {
            SelfHostedRocketMqClusterRegistration registration = new SelfHostedRocketMqClusterRegistration();
            registration.setEnabled(true);
            registration.setEnvironment("prod");
            registration.setRegionId("on-premise");
            registration.setInstanceId("rocket-instance-a");
            registration.setBaseUri(baseUri);
            InfrastructureSelfHostedRocketMqProperties result = new InfrastructureSelfHostedRocketMqProperties();
            result.setEnabled(true);
            result.setUsername(USERNAME);
            result.setPassword(PASSWORD);
            result.setClusters(Collections.singletonMap("rocket-a", registration));
            return result;
        }

        private static String signature(Method method) {
            return method.getReturnType().getName() + " " + method.getName() + "("
                    + Arrays.stream(method.getParameterTypes())
                    .map(Class::getName)
                    .collect(Collectors.joining(",")) + ")";
        }

        private static void assertSafe(
                InfrastructureCatalogException exception,
                InfrastructureCatalogErrorCode expected) {
            assertEquals(expected, exception.getErrorCode());
            assertEquals(expected.getSafeMessage(), exception.getMessage());
            assertSafeText(exception.toString());
        }

        private static void assertSafeText(String value) {
            assertCredentialSafeText(value);
            assertFalse(value.contains("rocket.invalid"));
            assertFalse(value.contains("redirect.invalid"));
        }

        private static void assertCredentialSafeText(String value) {
            assertFalse(value.contains(USERNAME));
            assertFalse(value.contains(PASSWORD));
        }

        private static String repeat(char value, int length) {
            byte[] bytes = new byte[length];
            Arrays.fill(bytes, (byte) value);
            return new String(bytes, StandardCharsets.US_ASCII);
        }

        private static final class FakeHttpURLConnection extends HttpURLConnection {
            private FakeHttpURLConnection(URL url) {
                super(url);
            }

            @Override
            public void disconnect() {
            }

            @Override
            public boolean usingProxy() {
                return false;
            }

            @Override
            public void connect() {
            }
        }

        private static final class ThrowingBodyResponse implements ClientHttpResponse {
            @Override
            public HttpStatus getStatusCode() {
                return HttpStatus.INTERNAL_SERVER_ERROR;
            }

            @Override
            public int getRawStatusCode() {
                return HttpStatus.INTERNAL_SERVER_ERROR.value();
            }

            @Override
            public String getStatusText() {
                return "Internal Server Error";
            }

            @Override
            public void close() {
            }

            @Override
            public HttpHeaders getHeaders() {
                return new HttpHeaders();
            }

            @Override
            public java.io.InputStream getBody() {
                return new java.io.InputStream() {
                    @Override
                    public int read() {
                        throw new AssertionError("500 response body must not be read");
                    }
                };
            }
        }
    }


    // ──── InfrastructureSelfHostedRocketMqProviderTest ────

    static class InfrastructureSelfHostedRocketMqProviderTest {

        private static final Instant NOW = Instant.parse("2026-07-22T00:00:00Z");

        @ParameterizedTest
        @MethodSource("environments")
        void discoversSafeOfflineSourceInEveryEnvironment(String environment) {
            InfrastructureSelfHostedRocketMqProperties properties = properties(environment);
            InfrastructureSourceDiscovery result = provider(properties).discoverSources(scope(environment));

            assertEquals(InfrastructureProviderType.SELF_HOSTED, provider(properties).providerType());
            assertEquals(InfrastructureScanStatus.SUCCESS, result.getStatus());
            assertNull(result.getErrorCode());
            assertEquals(NOW, result.getAttemptedAt());
            assertEquals(1, result.getSources().size());
            InfrastructureSource source = result.getSources().get(0);
            assertEquals(InfrastructureProviderType.SELF_HOSTED, source.getProviderType());
            assertEquals(InfrastructureProductType.ROCKETMQ, source.getProductType());
            assertEquals(environment, source.getEnvironment());
            assertEquals("on-premise", source.getRegionId());
            assertEquals("rocket-a", source.getRegistrationAlias());
            assertEquals("rocket-a", source.getClusterAlias());
            assertEquals("rocket-instance-a", source.getInstanceId());
            assertEquals("rocket-instance-a", source.getInstanceName());
            assertNull(source.getConnectionLocator());
            assertTrue(source.getSafeAttributes().isEmpty());
            assertFalse(source.toString().contains("rocket.invalid"));
            assertFalse(source.toString().contains("synthetic-password"));
        }

        @Test
        void providerConstructorAndFieldsHaveNoGatewayOrHttpDependency() {
            Constructor<?>[] constructors = InfrastructureSelfHostedRocketMqProvider.class.getDeclaredConstructors();
            assertEquals(1, constructors.length);
            assertEquals(Arrays.asList(
                    InfrastructureSelfHostedRocketMqProperties.class,
                    InfrastructureSelfHostedRocketMqCredentialGuard.class,
                    Clock.class), Arrays.asList(constructors[0].getParameterTypes()));
            for (Field field : InfrastructureSelfHostedRocketMqProvider.class.getDeclaredFields()) {
                assertFalse(SelfHostedRocketMqGateway.class.isAssignableFrom(field.getType()));
                assertFalse(RestTemplate.class.isAssignableFrom(field.getType()));
            }
        }

        @Test
        void providerProductAndResourceFiltersAreStrictAndOffline() {
            InfrastructureSelfHostedRocketMqProperties properties = properties("qa");
            InfrastructureSelfHostedRocketMqProvider provider = provider(properties);

            assertTrue(provider.discoverSources(scope("qa", set(InfrastructureProviderType.ALIYUN),
                    Collections.emptySet(), set(InfrastructureResourceType.INSTANCE),
                    Collections.emptySet(), Collections.emptySet())).getSources().isEmpty());
            assertTrue(provider.discoverSources(scope("qa", Collections.emptySet(),
                    set(InfrastructureProductType.REDIS), set(InfrastructureResourceType.INSTANCE),
                    Collections.emptySet(), Collections.emptySet())).getSources().isEmpty());

            InfrastructureCatalogException exception = assertThrows(
                    InfrastructureCatalogException.class,
                    () -> provider.discoverSources(scope("qa", Collections.emptySet(),
                            set(InfrastructureProductType.ROCKETMQ),
                            set(InfrastructureResourceType.TABLE),
                            Collections.emptySet(), Collections.emptySet())));
            assertEquals(InfrastructureCatalogErrorCode.INVALID_REQUEST, exception.getErrorCode());
        }

        @Test
        void foreignProviderAndProductReturnEmptyBeforeCheckingSelfHostedAlias() {
            InfrastructureSelfHostedRocketMqProperties properties = properties("qa");

            InfrastructureSourceDiscovery result = provider(properties).discoverSources(scope(
                    "qa", set(InfrastructureProviderType.ALIYUN),
                    set(InfrastructureProductType.RDS),
                    set(InfrastructureResourceType.INSTANCE),
                    Collections.emptySet(), set("unknown-alias")));

            assertEquals(InfrastructureScanStatus.SUCCESS, result.getStatus());
            assertTrue(result.getSources().isEmpty());
            assertNull(result.getErrorCode());
        }

        @Test
        void exactCanonicalRegionAndAliasFiltersSelectRegistration() {
            InfrastructureSelfHostedRocketMqProperties properties = properties("uat");
            InfrastructureSelfHostedRocketMqProvider provider = provider(properties);

            InfrastructureSourceDiscovery result = provider.discoverSources(scope(
                    "uat", Collections.emptySet(), Collections.emptySet(),
                    set(InfrastructureResourceType.TOPIC, InfrastructureResourceType.CONSUMER_GROUP),
                    set("on-premise"), set("rocket-a")));

            assertEquals(1, result.getSources().size());
            assertThrows(InfrastructureCatalogException.class, () -> provider.discoverSources(scope(
                    "uat", Collections.emptySet(), Collections.emptySet(),
                    set(InfrastructureResourceType.TOPIC), set(" On-Premise "), set("rocket-a"))));
            assertThrows(InfrastructureCatalogException.class, () -> provider.discoverSources(scope(
                    "uat", Collections.emptySet(), Collections.emptySet(),
                    set(InfrastructureResourceType.TOPIC), set("on-premise"), set("Rocket-A"))));
        }

        @Test
        void keepsValidRegistrationWhenAnotherIsInvalidAndFailsWhenAllAreInvalid() {
            InfrastructureSelfHostedRocketMqProperties properties = properties("dev");
            Map<String, SelfHostedRocketMqClusterRegistration> registrations = new LinkedHashMap<>();
            registrations.put("rocket-a", properties.getClusters().get("rocket-a"));
            registrations.put("rocket-b", registration("dev", "https://rocket-b.invalid", "rocket-instance-b"));
            registrations.get("rocket-b").setBaseUri("http://rocket-b.invalid");
            properties.setClusters(registrations);

            InfrastructureSourceDiscovery partial = provider(properties).discoverSources(scope("dev"));
            assertEquals(InfrastructureScanStatus.PARTIAL, partial.getStatus());
            assertEquals(InfrastructureCatalogErrorCode.SOURCE_PARTIAL, partial.getErrorCode());
            assertEquals(Collections.singletonList("rocket-a"),
                    Collections.singletonList(partial.getSources().get(0).getRegistrationAlias()));

            registrations.get("rocket-a").setBaseUri("http://rocket.invalid");
            InfrastructureSourceDiscovery failed = provider(properties).discoverSources(scope("dev"));
            assertEquals(InfrastructureScanStatus.FAILED, failed.getStatus());
            assertEquals(InfrastructureCatalogErrorCode.SOURCE_DISCOVERY_FAILED, failed.getErrorCode());
            assertTrue(failed.getSources().isEmpty());
        }

        @Test
        void canonicalDuplicateAliasesDistrustBothInsteadOfFirstWins() {
            InfrastructureSelfHostedRocketMqProperties properties = properties("dev");
            Map<String, SelfHostedRocketMqClusterRegistration> registrations = new LinkedHashMap<>();
            registrations.put("rocket-a", registration("dev", "https://rocket.invalid", "instance-a"));
            registrations.put("ROCKET-A", registration("dev", "https://rocket-copy.invalid", "instance-copy"));
            registrations.put("rocket-safe", registration("dev", "https://rocket-safe.invalid", "instance-safe"));
            properties.setClusters(registrations);

            InfrastructureSourceDiscovery result = provider(properties).discoverSources(scope("dev"));

            assertEquals(InfrastructureScanStatus.PARTIAL, result.getStatus());
            assertEquals(1, result.getSources().size());
            assertEquals("rocket-safe", result.getSources().get(0).getRegistrationAlias());
        }

        @Test
        void sourceKeyDependsOnlyOnStableCanonicalAliasButCurrentMetadataIsRevalidated() {
            InfrastructureSelfHostedRocketMqProperties properties = properties("dev");
            InfrastructureSelfHostedRocketMqProvider provider = provider(properties);
            String originalKey = provider.discoverSources(scope("dev")).getSources().get(0).getSourceKey();

            SelfHostedRocketMqClusterRegistration current = properties.getClusters().get("rocket-a");
            current.setEnvironment("prod");
            current.setRegionId("secondary");
            current.setInstanceId("rocket-instance-renamed");
            InfrastructureSource changed = provider.discoverSources(scope("prod")).getSources().get(0);
            assertEquals(originalKey, changed.getSourceKey());
            assertEquals("secondary", changed.getRegionId());
            assertEquals("rocket-instance-renamed", changed.getInstanceId());

            current.setInstanceId("../stale");
            InfrastructureSourceDiscovery invalid = provider.discoverSources(scope("prod"));
            assertEquals(InfrastructureScanStatus.FAILED, invalid.getStatus());

            InfrastructureSelfHostedRocketMqProperties other = properties("prod");
            Map<String, SelfHostedRocketMqClusterRegistration> renamed = new LinkedHashMap<>();
            renamed.put("rocket-b", other.getClusters().get("rocket-a"));
            other.setClusters(renamed);
            String otherKey = provider(other).discoverSources(scope("prod")).getSources().get(0).getSourceKey();
            assertFalse(originalKey.equals(otherKey));
        }

        @Test
        void explicitUnknownOrDisabledAliasIsRejected() {
            InfrastructureSelfHostedRocketMqProperties properties = properties("dev");
            SelfHostedRocketMqClusterRegistration disabled = registration(
                    "dev", "https://disabled.invalid", "disabled-instance");
            disabled.setEnabled(false);
            Map<String, SelfHostedRocketMqClusterRegistration> registrations = new LinkedHashMap<>(properties.getClusters());
            registrations.put("disabled", disabled);
            properties.setClusters(registrations);
            InfrastructureSelfHostedRocketMqProvider provider = provider(properties);

            assertEquals(InfrastructureCatalogErrorCode.SOURCE_DISABLED,
                    assertThrows(InfrastructureCatalogException.class,
                            () -> provider.discoverSources(scopeWithAlias("dev", "disabled")))
                            .getErrorCode());
            assertEquals(InfrastructureCatalogErrorCode.SOURCE_DISABLED,
                    assertThrows(InfrastructureCatalogException.class,
                            () -> provider.discoverSources(scopeWithAlias("dev", "unknown")))
                            .getErrorCode());
        }

        @ParameterizedTest
        @MethodSource("environments")
        void invalidGlobalCredentialSwitchFailsBeforeDiscoveryForEveryEnvironment(String environment) {
            InfrastructureSelfHostedRocketMqProperties properties = properties(environment);
            properties.setUsername(" ");

            InfrastructureCatalogException exception = assertThrows(
                    InfrastructureCatalogException.class,
                    () -> provider(properties).discoverSources(scope(environment)));

            assertEquals(InfrastructureCatalogErrorCode.READONLY_CREDENTIAL_REQUIRED,
                    exception.getErrorCode());
            assertEquals(exception.getErrorCode().getSafeMessage(), exception.getMessage());
        }

        @Test
        void credentialGuardIsTheFirstObservableDependencyCall() {
            InfrastructureSelfHostedRocketMqProperties properties = properties("dev");
            properties.setPassword(" ");
            AtomicInteger clockCalls = new AtomicInteger();
            Clock throwingClock = new Clock() {
                @Override
                public ZoneId getZone() {
                    return ZoneOffset.UTC;
                }

                @Override
                public Clock withZone(ZoneId zone) {
                    return this;
                }

                @Override
                public Instant instant() {
                    clockCalls.incrementAndGet();
                    throw new AssertionError("Clock must not be called before credential guard");
                }
            };
            InfrastructureSelfHostedRocketMqProvider provider = new InfrastructureSelfHostedRocketMqProvider(
                    properties, new InfrastructureSelfHostedRocketMqCredentialGuard(properties), throwingClock);

            InfrastructureCatalogException exception = assertThrows(
                    InfrastructureCatalogException.class,
                    () -> provider.discoverSources(scope("dev")));

            assertEquals(InfrastructureCatalogErrorCode.READONLY_CREDENTIAL_REQUIRED,
                    exception.getErrorCode());
            assertEquals(0, clockCalls.get());
        }

        private static InfrastructureSelfHostedRocketMqProvider provider(InfrastructureSelfHostedRocketMqProperties properties) {
            return new InfrastructureSelfHostedRocketMqProvider(
                    properties,
                    new InfrastructureSelfHostedRocketMqCredentialGuard(properties),
                    Clock.fixed(NOW, ZoneOffset.UTC));
        }

        private static InfrastructureSelfHostedRocketMqProperties properties(String environment) {
            InfrastructureSelfHostedRocketMqProperties result = new InfrastructureSelfHostedRocketMqProperties();
            result.setEnabled(true);
            result.setUsername("synthetic-user");
            result.setPassword("synthetic-password");
            result.setClusters(Collections.singletonMap("rocket-a",
                    registration(environment, "https://rocket.invalid", "rocket-instance-a")));
            return result;
        }

        private static SelfHostedRocketMqClusterRegistration registration(
                String environment, String baseUri, String instanceId) {
            SelfHostedRocketMqClusterRegistration result = new SelfHostedRocketMqClusterRegistration();
            result.setEnabled(true);
            result.setEnvironment(environment);
            result.setRegionId("on-premise");
            result.setInstanceId(instanceId);
            result.setBaseUri(baseUri);
            return result;
        }

        private static InfrastructureScanScope scope(String environment) {
            return scope(environment, set(InfrastructureProviderType.SELF_HOSTED),
                    set(InfrastructureProductType.ROCKETMQ),
                    set(InfrastructureResourceType.INSTANCE),
                    Collections.emptySet(), Collections.emptySet());
        }

        private static InfrastructureScanScope scopeWithAlias(String environment, String alias) {
            return scope(environment, set(InfrastructureProviderType.SELF_HOSTED),
                    set(InfrastructureProductType.ROCKETMQ),
                    set(InfrastructureResourceType.INSTANCE),
                    Collections.emptySet(), set(alias));
        }

        private static InfrastructureScanScope scope(
                String environment,
                Set<InfrastructureProviderType> providers,
                Set<InfrastructureProductType> products,
                Set<InfrastructureResourceType> resources,
                Set<String> regions,
                Set<String> aliases) {
            return InfrastructureScanScope.builder()
                    .environment(environment)
                    .providerTypes(providers)
                    .productTypes(products)
                    .requestedResourceTypes(resources)
                    .regionIds(regions)
                    .registrationAliases(aliases)
                    .build();
        }

        @SafeVarargs
        private static <T> Set<T> set(T... values) {
            return new LinkedHashSet<>(Arrays.asList(values));
        }

        private static Stream<String> environments() {
            return Stream.of("dev", "qa", "uat", "prod");
        }
    }


    // ──── InfrastructureSelfHostedRocketMqCredentialGuardTest ────

    static class InfrastructureSelfHostedRocketMqCredentialGuardTest {

        /** LEVEL-GUARD：捕获前的 logger 级别，供 teardown 还原（字段而非局部——teardown 在别的作用域）。 */
        private static ch.qos.logback.classic.Level __prevLevel;

        private static final String SYNTHETIC_USERNAME = "synthetic-readonly-user";
        private static final String SYNTHETIC_PASSWORD = "synthetic-readonly-password";

        @ParameterizedTest(name = "{0} - {1}")
        @MethodSource("invalidCasesForEveryEnvironment")
        void rejectsInvalidCredentialsBeforeCredentialCallback(
                String environment,
                String description,
                Consumer<InfrastructureSelfHostedRocketMqProperties> mutation) {
            InfrastructureSelfHostedRocketMqProperties properties = validProperties(environment);
            mutation.accept(properties);
            InfrastructureSelfHostedRocketMqCredentialGuard guard = new InfrastructureSelfHostedRocketMqCredentialGuard(properties);
            AtomicInteger downstreamCalls = new AtomicInteger();
            ListAppender<ILoggingEvent> logs = captureLogs();

            InfrastructureCatalogException exception = assertThrows(
                    InfrastructureCatalogException.class,
                    () -> guard.withCredentials((username, password) -> {
                        downstreamCalls.incrementAndGet();
                        return null;
                    }));

            assertEquals(0, downstreamCalls.get());
            assertEquals(InfrastructureCatalogErrorCode.READONLY_CREDENTIAL_REQUIRED, exception.getErrorCode());
            assertEquals(exception.getErrorCode().getSafeMessage(), exception.getMessage());
            assertSafeText(properties.toString());
            assertSafeText(guard.toString());
            assertSafeText(exception.toString());
            for (SelfHostedRocketMqClusterRegistration registration : properties.getClusters().values()) {
                assertSafeText(registration.toString());
            }
            for (ILoggingEvent log : logs.list) {
                assertSafeText(log.getFormattedMessage());
            }
            detachLogs(logs);
        }

        @ParameterizedTest
        @MethodSource("environments")
        void validCredentialsProveAvailabilityWithoutReturningValues(String environment) {
            InfrastructureSelfHostedRocketMqCredentialGuard guard =
                    new InfrastructureSelfHostedRocketMqCredentialGuard(validProperties(environment));

            guard.requireAvailable();
            assertSafeText(guard.toString());
        }

        @Test
        void revalidatesPropertiesOnEveryUse() {
            InfrastructureSelfHostedRocketMqProperties properties = validProperties("uat");
            InfrastructureSelfHostedRocketMqCredentialGuard guard = new InfrastructureSelfHostedRocketMqCredentialGuard(properties);
            guard.requireAvailable();

            properties.setPassword(" ");

            assertThrows(InfrastructureCatalogException.class, guard::requireAvailable);
        }

        @Test
        void publicBoundaryNeverReturnsCredentialMaterial() {
            for (Method method : InfrastructureSelfHostedRocketMqCredentialGuard.class.getDeclaredMethods()) {
                if (Modifier.isPublic(method.getModifiers())) {
                    assertEquals("requireAvailable", method.getName());
                    assertEquals(Void.TYPE, method.getReturnType());
                    assertEquals(0, method.getParameterCount());
                }
            }
        }

        private static Stream<Arguments> invalidCasesForEveryEnvironment() {
            return environments().flatMap(environment -> Stream.of(
                    Arguments.of(environment, "global disabled",
                            mutation(properties -> properties.setEnabled(false))),
                    Arguments.of(environment, "blank username",
                            mutation(properties -> properties.setUsername(" "))),
                    Arguments.of(environment, "blank password",
                            mutation(properties -> properties.setPassword(" "))),
                    Arguments.of(environment, "username too long",
                            mutation(properties -> properties.setUsername(repeat('u', 257)))),
                    Arguments.of(environment, "password too long",
                            mutation(properties -> properties.setPassword(repeat('p', 4097)))),
                    Arguments.of(environment, "username ISO control",
                            mutation(properties -> properties.setUsername("synthetic\u0001user"))),
                    Arguments.of(environment, "password ISO control",
                            mutation(properties -> properties.setPassword("synthetic\u0001password"))),
                    Arguments.of(environment, "username CRLF",
                            mutation(properties -> properties.setUsername("synthetic\r\nuser"))),
                    Arguments.of(environment, "password CRLF",
                            mutation(properties -> properties.setPassword("synthetic\r\npassword")))));
        }

        private static Stream<String> environments() {
            return Stream.of("dev", "qa", "uat", "prod");
        }

        private static Consumer<InfrastructureSelfHostedRocketMqProperties> mutation(
                Consumer<InfrastructureSelfHostedRocketMqProperties> mutation) {
            return mutation;
        }

        private static InfrastructureSelfHostedRocketMqProperties validProperties(String environment) {
            SelfHostedRocketMqClusterRegistration cluster = new SelfHostedRocketMqClusterRegistration();
            cluster.setEnabled(true);
            cluster.setEnvironment(environment);
            cluster.setRegionId("on-premise");
            cluster.setInstanceId("rocket-instance-a");
            cluster.setBaseUri("https://rocket.invalid");
            InfrastructureSelfHostedRocketMqProperties properties = new InfrastructureSelfHostedRocketMqProperties();
            properties.setEnabled(true);
            properties.setUsername(SYNTHETIC_USERNAME);
            properties.setPassword(SYNTHETIC_PASSWORD);
            properties.setClusters(Collections.singletonMap("rocket-a", cluster));
            return properties;
        }

        private static ListAppender<ILoggingEvent> captureLogs() {
            Logger logger = (Logger) LoggerFactory.getLogger(InfrastructureSelfHostedRocketMqCredentialGuard.class);
            ListAppender<ILoggingEvent> appender = new ListAppender<>();
            appender.start();
            logger.addAppender(appender);
            // LEVEL-GUARD：级别过滤发生在源头——root 被别的测试抬到 WARN 时，
            // 只挂 appender 会捕获到空（实测「全量红、单跑绿」）。这里显式设级别并记录原值。
            __prevLevel = logger.getLevel();
            logger.setLevel(ch.qos.logback.classic.Level.TRACE);
            // LEVEL-RESTORE 由下方 teardown 负责（若缺失将在守卫中报出）。
            return appender;
        }

        private static void detachLogs(ListAppender<ILoggingEvent> appender) {
            Logger logger = (Logger) LoggerFactory.getLogger(InfrastructureSelfHostedRocketMqCredentialGuard.class);
            logger.detachAppender(appender);
            // LEVEL-RESTORE applied：还原捕获前的级别，避免把 TRACE 留给后面的测试
            logger.setLevel(__prevLevel);
            appender.stop();
        }

        private static void assertSafeText(String value) {
            assertFalse(value.contains(SYNTHETIC_USERNAME));
            assertFalse(value.contains(SYNTHETIC_PASSWORD));
        }

        private static String repeat(char value, int length) {
            StringBuilder result = new StringBuilder(length);
            for (int index = 0; index < length; index++) {
                result.append(value);
            }
            return result.toString();
        }
    }

}
