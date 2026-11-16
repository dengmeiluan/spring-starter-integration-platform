package io.github.dengmeiluan.infra.provider;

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

class DefaultInfrastructureSelfHostedRocketMqGatewayTest {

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
