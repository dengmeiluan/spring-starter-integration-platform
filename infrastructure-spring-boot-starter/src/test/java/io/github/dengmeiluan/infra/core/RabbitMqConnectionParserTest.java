package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.model.SourceLocator;
import io.github.dengmeiluan.infra.parser.RabbitMqConnectionParser;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RabbitMqConnectionParserTest {

    private final InfrastructureSecretClassifier classifier =
            new InfrastructureSecretClassifier();

    @Test
    void parsesRabbitMqPropertiesAndKeepsCredentialsOutOfMaskedView() {
        RabbitMqConnectionParser parser = new RabbitMqConnectionParser(classifier);

        ResolvedInfrastructureConnection resolved = parser.parse(source(), values(
                "host", "rabbitmq.example.test",
                "port", "5672",
                "username", "synthetic-rabbit-user",
                "password", "synthetic-rabbit-secret",
                "virtual-host", "application"));

        assertEquals("rabbitmq.example.test:5672", resolved.getEndpointSummary());
        assertEquals("synthetic-rabbit-user", resolved.getPrincipalSummary());
        assertEquals("application", resolved.getSafeFields().get("virtualHost"));
        assertEquals("synthetic-rabbit-secret", resolved.reveal("password"));
        assertTrue(resolved.copy("CONNECTION_PROPERTIES").contains("synthetic-rabbit-secret"));

        InfrastructureConnectionVO view = resolved.toMaskedView();
        String rendered = resolved.getSafeFields() + String.valueOf(resolved)
                + view + String.valueOf(view.getDetailFields());
        assertFalse(rendered.contains("synthetic-rabbit-secret"));
    }

    @Test
    void acceptsSpringBootRabbitMqPropertyKeys() {
        RabbitMqConnectionParser parser = new RabbitMqConnectionParser(classifier);

        ResolvedInfrastructureConnection resolved = parser.parse(source(), values(
                "spring.rabbitmq.host", "rabbitmq.example.test",
                "spring.rabbitmq.port", "5671",
                "spring.rabbitmq.username", "synthetic-rabbit-user",
                "spring.rabbitmq.password", "synthetic-rabbit-secret",
                "spring.rabbitmq.virtual-host", "application",
                "spring.rabbitmq.ssl.enabled", "true"));

        assertEquals("rabbitmq.example.test:5671", resolved.getEndpointSummary());
        assertEquals("true", resolved.getSafeFields().get("ssl"));
    }

    @Test
    void acceptsStandardAddressesAndVirtualHostAliases() {
        RabbitMqConnectionParser parser = new RabbitMqConnectionParser(classifier);

        ResolvedInfrastructureConnection resolved = parser.parse(source(), values(
                "spring.rabbitmq.addresses", "rabbit-a.example.test:5672,rabbit-b.example.test:5672",
                "spring.rabbitmq.username", "synthetic-rabbit-user",
                "spring.rabbitmq.password", "synthetic-rabbit-secret",
                "virtualhost", "application"));

        assertEquals(
                "rabbit-a.example.test:5672,rabbit-b.example.test:5672",
                resolved.getEndpointSummary());
        assertEquals(
                "rabbit-a.example.test:5672,rabbit-b.example.test:5672",
                resolved.getSafeFields().get("addresses"));
        assertEquals("application", resolved.getSafeFields().get("virtualHost"));
        assertTrue(resolved.copy("CONNECTION_PROPERTIES")
                .contains("addresses=rabbit-a.example.test\\:5672,rabbit-b.example.test\\:5672"));
    }

    private SourceLocator source() {
        return new SourceLocator(
                "rabbitmq-connection", "rabbitmq-source", "cn-test", "mse-test",
                "Synthetic MSE", "namespace-id", "Synthetic namespace", "public",
                "rabbitmq_innodealing_conn.properties", "properties", "MESSAGE_QUEUE", "RABBITMQ");
    }

    private Map<String, String> values(String... entries) {
        Map<String, String> values = new LinkedHashMap<>();
        for (int index = 0; index < entries.length; index += 2) {
            values.put(entries[index], entries[index + 1]);
        }
        return values;
    }
}
