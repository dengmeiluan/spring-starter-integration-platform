package io.github.dengmeiluan.infra.provider;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.github.dengmeiluan.infra.config.SelfHostedRocketMqClusterRegistration;
import io.github.dengmeiluan.infra.config.InfrastructureSelfHostedRocketMqProperties;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

class InfrastructureSelfHostedRocketMqCredentialGuardTest {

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
