package io.github.dengmeiluan.infra.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class InfrastructureConnectionHealthTest {

    private static Stream<Arguments> verdicts() {
        return Stream.of(
                Arguments.of("ERROR", "REACHABLE", "AVAILABLE", "PROVEN", "dev", "REQUIRED_FIELDS_MISSING",
                        InfrastructureConnectionHealthState.BLOCKED, "REQUIRED_FIELDS_MISSING", "VIEW_SOURCE_CONFIG"),
                Arguments.of("ERROR", "REACHABLE", "AVAILABLE", "PROVEN", "dev", null,
                        InfrastructureConnectionHealthState.BLOCKED, "REQUIRED_FIELDS_MISSING", "VIEW_SOURCE_CONFIG"),
                Arguments.of("UNKNOWN", "REACHABLE", "AVAILABLE", "PROVEN", "dev", null,
                        InfrastructureConnectionHealthState.UNKNOWN, "UNSUPPORTED_LAYOUT", "VIEW_SOURCE_CONFIG"),
                Arguments.of("SUCCESS", "REACHABLE", "MISSING", "PROVEN", "dev", null,
                        InfrastructureConnectionHealthState.BLOCKED, "CREDENTIAL_FIELD_MISSING", "COMPLETE_CREDENTIAL"),
                Arguments.of("SUCCESS", "POLICY_BLOCKED", "AVAILABLE", "PROVEN", "dev", null,
                        InfrastructureConnectionHealthState.BLOCKED, "VERIFICATION_POLICY_BLOCKED", "NONE"),
                Arguments.of("SUCCESS", "REACHABLE", "AVAILABLE", "UNPROVEN", "prod", null,
                        InfrastructureConnectionHealthState.BLOCKED, "PRODUCTION_READ_ONLY_APPROVAL_REQUIRED", "READONLY_PRECHECK"),
                Arguments.of("SUCCESS", "UNREACHABLE", "AVAILABLE", "PROVEN", "dev", null,
                        InfrastructureConnectionHealthState.DEGRADED, "TARGET_UNREACHABLE", "RETRY_VERIFY"),
                Arguments.of("SUCCESS", "AUTH_FAILED", "AVAILABLE", "PROVEN", "dev", null,
                        InfrastructureConnectionHealthState.DEGRADED, "AUTH_FAILED", "RETRY_VERIFY"),
                Arguments.of("SUCCESS", "PERMISSION_LIMITED", "AVAILABLE", "PROVEN", "dev", null,
                        InfrastructureConnectionHealthState.DEGRADED, "AUTH_PERMISSION_LIMITED", "RETRY_VERIFY"),
                Arguments.of("SUCCESS", "PERMISSION_LIMITED", "AVAILABLE", "PROVEN", "dev", "READONLY_CREDENTIAL_INCOMPLETE",
                        InfrastructureConnectionHealthState.DEGRADED, "READONLY_CREDENTIAL_INCOMPLETE", "RETRY_VERIFY"),
                Arguments.of("SUCCESS", "UNSUPPORTED", "AVAILABLE", "PROVEN", "dev", null,
                        InfrastructureConnectionHealthState.UNKNOWN, "VERIFICATION_PRODUCT_UNSUPPORTED", "NONE"),
                Arguments.of("SUCCESS", "NOT_VERIFIED", "AVAILABLE", "PROVEN", "dev", null,
                        InfrastructureConnectionHealthState.UNKNOWN, "VERIFICATION_NOT_APPLICABLE", "RUN_VERIFY"),
                Arguments.of("SUCCESS", "VERIFYING", "AVAILABLE", "PROVEN", "dev", null,
                        InfrastructureConnectionHealthState.UNKNOWN, "VERIFICATION_NOT_APPLICABLE", "RUN_VERIFY"),
                // METADATA_ONLY 不阻塞：连通即健康
                Arguments.of("METADATA_ONLY", "REACHABLE", "AVAILABLE", "PROVEN", "dev", null,
                        InfrastructureConnectionHealthState.HEALTHY, null, "NONE"),
                Arguments.of("SUCCESS", "REACHABLE", "AVAILABLE", "PROVEN", "dev", null,
                        InfrastructureConnectionHealthState.HEALTHY, null, "NONE"));
    }

    @ParameterizedTest
    @MethodSource("verdicts")
    void evaluateFollowsOrderedTruthTable(String parseStatus,
                                          String connectivityStatus,
                                          String secretState,
                                          String permissionProofStatus,
                                          String environment,
                                          String existingReasonCode,
                                          InfrastructureConnectionHealthState expectedState,
                                          String expectedReasonCode,
                                          String expectedNextAction) {
        InfrastructureHealthVerdict verdict = InfrastructureConnectionHealth.evaluate(
                parseStatus, connectivityStatus, secretState, permissionProofStatus, environment, existingReasonCode);

        assertEquals(expectedState, verdict.state());
        if (expectedReasonCode == null) {
            assertNull(verdict.reasonCode());
        } else {
            assertEquals(expectedReasonCode, verdict.reasonCode());
        }
        assertEquals(expectedNextAction, verdict.nextActionCode());
    }

    @Test
    void parseErrorOutranksProductionApprovalGate() {
        InfrastructureHealthVerdict verdict = InfrastructureConnectionHealth.evaluate(
                "ERROR", "REACHABLE", "AVAILABLE", "UNPROVEN", "prod", null);

        assertEquals(InfrastructureConnectionHealthState.BLOCKED, verdict.state());
        assertEquals("REQUIRED_FIELDS_MISSING", verdict.reasonCode());
    }

    @Test
    void productionAliasesAreAllRecognised() {
        for (String production : new String[] {"prd", "prod", "production", "PROD", " Production "}) {
            InfrastructureHealthVerdict verdict = InfrastructureConnectionHealth.evaluate(
                    "SUCCESS", "REACHABLE", "AVAILABLE", "UNPROVEN", production, null);
            assertEquals(InfrastructureConnectionHealthState.BLOCKED, verdict.state(), production);
        }
    }

    @Test
    void nullInputsDegradeToUnknownRatherThanThrow() {
        InfrastructureHealthVerdict verdict = InfrastructureConnectionHealth.evaluate(
                null, null, null, null, null, null);

        assertEquals(InfrastructureConnectionHealthState.UNKNOWN, verdict.state());
    }
}
