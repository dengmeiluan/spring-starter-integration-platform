package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.entity.InfrastructureConnectionSnapshotRecord;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class ConnectionSnapshotHealthProjectionTest {

    private InfrastructureConnectionSnapshotRecord record(String parseStatus,
                                                          String connectivityStatus,
                                                          String secretState,
                                                          String proof,
                                                          String environment) {
        InfrastructureConnectionSnapshotRecord row = new InfrastructureConnectionSnapshotRecord();
        row.setParseStatus(parseStatus);
        row.setConnectivityStatus(connectivityStatus);
        row.setEnvironment(environment);
        InfrastructureConnectionSnapshotHealthProjector.project(row, secretState, proof);
        return row;
    }

    @Test
    void healthyRecordCarriesNoNarrative() {
        InfrastructureConnectionSnapshotRecord row =
                record("SUCCESS", "REACHABLE", "AVAILABLE", "PROVEN", "dev");

        assertEquals("HEALTHY", row.getHealthState());
        assertNull(row.getHealthReasonCode());
        assertNull(row.getHealthReasonText());
        assertEquals("NONE", row.getHealthNextAction());
    }

    @Test
    void blockedRecordCarriesPlainLanguageAndAction() {
        InfrastructureConnectionSnapshotRecord row =
                record("SUCCESS", "REACHABLE", "MISSING", "PROVEN", "dev");

        assertEquals("BLOCKED", row.getHealthState());
        assertEquals("CREDENTIAL_FIELD_MISSING", row.getHealthReasonCode());
        assertEquals("凭据里缺 password 字段，连接串拼不出来", row.getHealthReasonText());
        assertEquals("COMPLETE_CREDENTIAL", row.getHealthNextAction());
    }

    @Test
    void productionUnprovenRecordIsBlockedWithPrecheckAction() {
        InfrastructureConnectionSnapshotRecord row =
                record("SUCCESS", "REACHABLE", "AVAILABLE", "UNPROVEN", "prod");

        assertEquals("BLOCKED", row.getHealthState());
        assertEquals("READONLY_PRECHECK", row.getHealthNextAction());
    }

    @Test
    void reasonTextNeverExceedsColumnWidth() {
        InfrastructureConnectionSnapshotRecord row =
                record("ERROR", "REACHABLE", "AVAILABLE", "PROVEN", "dev");

        assertEquals(true, row.getHealthReasonText().length() <= 512);
    }
}
