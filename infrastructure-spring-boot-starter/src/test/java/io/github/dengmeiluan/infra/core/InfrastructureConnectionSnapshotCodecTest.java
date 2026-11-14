package io.github.dengmeiluan.infra.core;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.model.SecretState;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionOptionsVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Requirements: EXEC-06, SAFE-10, SAFE-11, SAFE-13, SAFE-15, SNAP-09, DB-03.
 *
 * The codec is the only serialization boundary between masked connection
 * facts and the durable snapshot tables. It must round-trip safe masked
 * data and fail closed on any secret-bearing or raw-configuration payload
 * without echoing the rejected value.
 */
class InfrastructureConnectionSnapshotCodecTest {

    private final InfrastructureConnectionSnapshotCodec codec =
            new InfrastructureConnectionSnapshotCodec(new ObjectMapper());

    @Test
    void maskedRecordRoundTripPreservesStructure() {
        InfrastructureConnectionVO record = maskedRecord(safeDetails());

        String json = codec.encodeRecord(record);
        InfrastructureConnectionVO decoded = codec.decodeRecord(json);

        assertEquals(record, decoded);
    }

    @Test
    void roundTripPreservesDualProfilesAndProofStatus() {
        InfrastructureConnectionVO record = maskedRecord(safeDetails());

        InfrastructureConnectionVO decoded = codec.decodeRecord(codec.encodeRecord(record));

        assertEquals("PROVEN_OBSERVE_ONLY", decoded.getPermissionProofStatus());
        assertEquals("OBSERVE_ONLY", decoded.getPlatformActionProfile());
        assertEquals("PROD_OBSERVE_PROVEN", decoded.getCredentialHandoffProfile());
    }

    @Test
    void minimalRecordRoundTripPreservesNullAndEmptyFields() {
        InfrastructureConnectionVO record = InfrastructureConnectionVO.builder()
                .connectionId("minimal")
                .productType("OSS")
                .category("OBJECT_STORAGE")
                .secretState(SecretState.MISSING)
                .parseStatus("ERROR")
                .reasonCode("OSS_ENDPOINT_EMPTY")
                .stale(true)
                .build();

        InfrastructureConnectionVO decoded = codec.decodeRecord(codec.encodeRecord(record));

        // SAFE-07: the platform profile is re-asserted on decode, so every other
        // null and empty field must survive untouched alongside that one constant.
        assertEquals(record.toBuilder()
                .platformActionProfile(
                        InfrastructureConnectionCapabilities.PLATFORM_ACTION_PROFILE_OBSERVE_ONLY)
                .build(), decoded);
    }

    @Test
    void decodeReassertsConstantPlatformActionProfile() {
        // SAFE-07: a row persisted by an older build, or edited outside the platform,
        // must never let the API emit a writable or absent platform action profile.
        InfrastructureConnectionVO drifted = maskedRecord(safeDetails()).toBuilder()
                .platformActionProfile("READ_WRITE")
                .build();
        InfrastructureConnectionVO absent = maskedRecord(safeDetails()).toBuilder()
                .platformActionProfile(null)
                .build();

        assertEquals(InfrastructureConnectionCapabilities.PLATFORM_ACTION_PROFILE_OBSERVE_ONLY,
                codec.decodeRecord(codec.encodeRecord(drifted)).getPlatformActionProfile());
        assertEquals(InfrastructureConnectionCapabilities.PLATFORM_ACTION_PROFILE_OBSERVE_ONLY,
                codec.decodeRecord(codec.encodeRecord(absent)).getPlatformActionProfile());
    }

    @Test
    void optionsRoundTripPreservesEveryDimension() {
        InfrastructureConnectionOptionsVO options = new InfrastructureConnectionOptionsVO(
                Arrays.asList("cn-test"), Arrays.asList("mse-test"),
                Arrays.asList("qa", "intl-qa"), Arrays.asList("public"),
                Arrays.asList("DATABASE"), Arrays.asList("MYSQL"),
                Arrays.asList("qa"), Arrays.asList("ALIYUN"),
                Arrays.asList("STANDALONE"), Arrays.asList("OBSERVE_ONLY"),
                Arrays.asList("SUCCESS"), Arrays.asList("REACHABLE"),
                Arrays.asList("SPRING_BOOT_2312_PROPERTIES"));

        InfrastructureConnectionOptionsVO decoded =
                codec.decodeOptions(codec.encodeOptions(options));

        assertEquals(options, decoded);
    }

    @Test
    void warningsRoundTripAllowsSafeMultilineWarningText() {
        List<String> warnings = Arrays.asList(
                "safe warning",
                "来源部分失败\n继续使用上次成功结果");

        List<String> decoded = codec.decodeWarnings(codec.encodeWarnings(warnings));

        assertEquals(warnings, decoded);
    }

    @Test
    void rejectsUriUserInfoInDetailFieldValues() {
        String malicious = "jdbc:mysql://user:password@host/db";
        Map<String, String> details = safeDetails();
        details.put("url", malicious);

        assertRejectedWithoutEcho(maskedRecord(details), malicious);
    }

    @Test
    void rejectsSecretAssignmentValues() {
        String malicious = "secretKey=abc";
        Map<String, String> details = safeDetails();
        details.put("addresses", malicious);

        assertRejectedWithoutEcho(maskedRecord(details), malicious);
    }

    @Test
    void rejectsSecretAssignmentInSummaryFields() {
        String malicious = "password: hunter2";
        InfrastructureConnectionVO record = maskedRecord(safeDetails())
                .toBuilder().endpointSummary(malicious).build();

        assertRejectedWithoutEcho(record, malicious);
    }

    @Test
    void rejectsRawMultilineConfigurationBody() {
        String malicious = "spring.datasource.url=jdbc:mysql://db:3306/demo\n"
                + "spring.datasource.username=root\n"
                + "spring.datasource.password=changeit";
        Map<String, String> details = safeDetails();
        details.put("url", malicious);

        assertRejectedWithoutEcho(maskedRecord(details), malicious);
    }

    @Test
    void rejectsPemMarkers() {
        String malicious = "-----BEGIN RSA PRIVATE KEY-----";
        Map<String, String> details = safeDetails();
        details.put("addresses", malicious);

        assertRejectedWithoutEcho(maskedRecord(details), malicious);
    }

    @Test
    void allowsMessagingParserDetailKeysFromTheSafeMaskedContract() {
        Map<String, String> details = new LinkedHashMap<>();
        details.put("bootstrap.servers", "kafka-1.internal:9092,kafka-2.internal:9092");
        details.put("security.protocol", "SASL_PLAINTEXT");
        details.put("sasl.mechanism", "PLAIN");
        details.put("username", "kafka_user");
        details.put("namesrvaddr", "mq-1.internal:9876;mq-2.internal:9876");
        details.put("namespace", "MQ_INST_DEMO");
        details.put("accesskey", "demo-access-id");
        details.put("virtualHost", "demo-vhost");
        details.put("attuPort", "8000");
        details.put("collectionName", "demo_collection");
        details.put("partitionName", "demo_partition");

        InfrastructureConnectionVO record = maskedRecord(details);

        assertEquals(record, codec.decodeRecord(codec.encodeRecord(record)));
    }

    @Test
    void rejectsDetailKeysOutsideTheSafeMaskedContract() {
        String malicious = "some-unexpected-content";
        Map<String, String> details = safeDetails();
        details.put("rawContent", malicious);

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> codec.encodeRecord(maskedRecord(details)));
        assertTrue(error.getMessage().contains("detailFields.rawContent"));
        assertFalse(error.getMessage().contains(malicious));
    }

    @Test
    void rejectedDetailKeyLabelIsSanitizedAndTruncated() {
        Map<String, String> details = safeDetails();
        details.put("weird key=secretHint!0123456789012345678901234567890123456789", "x");

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> codec.encodeRecord(maskedRecord(details)));
        assertFalse(error.getMessage().contains("weird key=secretHint"));
        assertFalse(error.getMessage().contains("="));
        assertFalse(error.getMessage().contains(" key"));
    }

    @Test
    void allowsUnknownDetailKeyWithEmptyValue() {
        Map<String, String> details = safeDetails();
        details.put("legacyPlaceholder", "");

        InfrastructureConnectionVO record = maskedRecord(details);

        assertEquals(record, codec.decodeRecord(codec.encodeRecord(record)));
    }

    @Test
    void rejectsOversizedRecordPayload() {
        StringBuilder value = new StringBuilder();
        for (int i = 0; i < 70 * 1024; i++) {
            value.append('a');
        }
        Map<String, String> details = safeDetails();
        details.put("addresses", value.toString());

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> codec.encodeRecord(maskedRecord(details)));
        assertFalse(error.getMessage().contains("aaaa"));
    }

    @Test
    void rejectsOversizedWarningsPayload() {
        StringBuilder warning = new StringBuilder();
        for (int i = 0; i < 300 * 1024; i++) {
            warning.append('w');
        }

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> codec.encodeWarnings(Collections.singletonList(warning.toString())));
        assertFalse(error.getMessage().contains("wwww"));
    }

    @Test
    void rejectsSecretPatternsInsideWarnings() {
        String malicious = "accessKey=LTAIfake";

        assertThrowsWithoutEcho(malicious,
                () -> codec.encodeWarnings(Collections.singletonList(malicious)));
    }

    @Test
    void rejectsSecretPatternsInsideOptions() {
        String malicious = "token=deadbeef";
        InfrastructureConnectionOptionsVO options = new InfrastructureConnectionOptionsVO(
                Collections.singletonList(malicious), Collections.emptyList(),
                Collections.emptyList(), Collections.emptyList(),
                Collections.emptyList(), Collections.emptyList());

        assertThrowsWithoutEcho(malicious, () -> codec.encodeOptions(options));
    }

    @Test
    void malformedPersistedJsonFailsWithFixedSafeMessage() {
        IllegalStateException recordError = assertThrows(IllegalStateException.class,
                () -> codec.decodeRecord("{not-json"));
        assertEquals("Infrastructure snapshot serialization failed", recordError.getMessage());

        IllegalStateException optionsError = assertThrows(IllegalStateException.class,
                () -> codec.decodeOptions("{not-json"));
        assertEquals("Infrastructure snapshot serialization failed", optionsError.getMessage());

        IllegalStateException warningsError = assertThrows(IllegalStateException.class,
                () -> codec.decodeWarnings("{not-json"));
        assertEquals("Infrastructure snapshot serialization failed", warningsError.getMessage());
    }

    private void assertRejectedWithoutEcho(InfrastructureConnectionVO record, String malicious) {
        assertThrowsWithoutEcho(malicious, () -> codec.encodeRecord(record));
    }

    private void assertThrowsWithoutEcho(String malicious, Runnable action) {
        IllegalArgumentException error =
                assertThrows(IllegalArgumentException.class, action::run);
        assertTrue(error.getMessage() != null && !error.getMessage().isEmpty());
        assertFalse(error.getMessage().contains(malicious));
        assertFalse(error.toString().contains(malicious));
        assertFalse(String.valueOf(error.getCause()).contains(malicious));
    }

    private Map<String, String> safeDetails() {
        Map<String, String> details = new LinkedHashMap<>();
        details.put("url", "jdbc:mysql://db.internal:3306/demo");
        details.put("host", "db.internal");
        details.put("port", "3306");
        details.put("username", "demo_user");
        details.put("database", "demo");
        details.put("credentialMode", "STANDARD_HOST_PORT");
        return details;
    }

    private InfrastructureConnectionVO maskedRecord(Map<String, String> details) {
        return InfrastructureConnectionVO.builder()
                .connectionId("conn-1")
                .regionId("cn-test")
                .instanceId("mse-id")
                .instanceName("mse-test")
                .namespace("qa")
                .group("public")
                .dataId("mysql_conn.properties")
                .configFormat("properties")
                .category("DATABASE")
                .productType("MYSQL")
                .displayName("demo mysql")
                .endpointSummary("db.internal:3306")
                .principalSummary("demo_user")
                .secretState(SecretState.AVAILABLE)
                .parseStatus("SUCCESS")
                .warning(null)
                .parserType("DATABASE")
                .observedFieldNames(Arrays.asList("url", "username"))
                .detailFields(details)
                .allowedRevealFields(Collections.singletonList("password"))
                .allowedCopyFormats(Collections.singletonList("JDBC_URL"))
                .environment("qa")
                .providerType("ALIYUN")
                .nacosServerAddress("mse.internal:8848")
                .namespaceId("ns-id")
                .namespaceName("qa")
                .architectureType("STANDALONE")
                .accessMode("OBSERVE_ONLY")
                .connectivityStatus("REACHABLE")
                .permissionProofStatus("PROVEN_OBSERVE_ONLY")
                .platformActionProfile("OBSERVE_ONLY")
                .credentialHandoffProfile("PROD_OBSERVE_PROVEN")
                .reasonCode("OK")
                .lastVerifiedAt(Instant.parse("2026-07-31T01:02:03.123Z"))
                .latencyMs(42L)
                .verificationOrigin("LIVE")
                .verificationReusableUntil(Instant.parse("2026-07-31T02:02:03.123Z"))
                .snapshotVersion("v-20260731")
                .sourceUpdatedAt(Instant.parse("2026-07-30T23:59:59Z"))
                .stale(false)
                .allowedExportFormats(new ArrayList<>(
                        Collections.singletonList("SPRING_BOOT_2312_PROPERTIES")))
                .allowedActions(Arrays.asList("VERIFY_CONNECTION", "COPY_CONNECTION"))
                .build();
    }
}
