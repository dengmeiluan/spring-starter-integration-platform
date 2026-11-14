package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.model.SourceLocator;
import io.github.dengmeiluan.infra.parser.ConnectionDisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class ConnectionDisplayNameTest {

    @Test
    void namesConnectionsByConfigSoSiblingsUnderOneInstanceStayDistinguishable() {
        String mysql = ConnectionDisplayName.of(source("mysql_innodealing_conn.properties"));
        String redis = ConnectionDisplayName.of(source("redis_price_conn.properties"));

        assertEquals("mysql_innodealing_conn", mysql);
        assertEquals("redis_price_conn", redis);
        assertNotEquals(mysql, redis);
    }

    @Test
    void stripsOnlyKnownConfigSuffixes() {
        assertEquals("orders", ConnectionDisplayName.of(source("orders.yaml")));
        assertEquals("orders", ConnectionDisplayName.of(source("orders.YML")));
        assertEquals("orders_conn", ConnectionDisplayName.of(source("orders_conn")));
        assertEquals(".properties", ConnectionDisplayName.of(source(".properties")));
    }

    @Test
    void fallsBackToTheInstanceNameOnlyWhenTheConfigNameIsMissing() {
        assertEquals("prd-config-nacos", ConnectionDisplayName.of(source("   ")));
        assertNull(ConnectionDisplayName.of(source(null, null)));
    }

    private SourceLocator source(String dataId) {
        return source(dataId, "prd-config-nacos");
    }

    private SourceLocator source(String dataId, String instanceName) {
        return new SourceLocator(
                "infra-synthetic", "synthetic-source", "cn-test", "mse-test",
                instanceName, "namespace-id", "prd", "DEFAULT_GROUP",
                dataId, "properties", "DATABASE", "MYSQL");
    }
}
