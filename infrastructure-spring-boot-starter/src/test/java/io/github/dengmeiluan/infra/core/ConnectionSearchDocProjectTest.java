package io.github.dengmeiluan.infra.core;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 连接检索投影纯函数口径（Task 4）：
 * search_text 拼接坐标与 V5 存量初始化一致（payload 键名以 codec RecordPayload 为准，
 * config_group 列对应 payload 字段 group），状态列自 record_json 提升。
 */
class ConnectionSearchDocProjectTest {

    @Test
    void searchTextJoinsConnectionCoordinates() {
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("instanceName", "rm-bp1xxx");
        // 键选择锁：namespace（legacy 键）与 namespaceName 差异化——
        // search_text 只取 namespaceName，误读 legacy 键会拼入 ns-legacy。
        record.put("namespace", "ns-legacy");
        record.put("namespaceName", "qa");
        record.put("dataId", "bond-db.yaml");
        String searchText = InfrastructureConnectionSnapshotStoreImpl
                .buildConnectionSearchText("conn-1", record);
        assertEquals("conn-1 rm-bp1xxx qa bond-db.yaml", searchText);
        assertFalse(searchText.contains("ns-legacy"));
    }

    @Test
    void blankCoordinatesAreSkipped() {
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("instanceName", "");
        record.put("dataId", null);
        assertEquals("conn-2", InfrastructureConnectionSnapshotStoreImpl
                .buildConnectionSearchText("conn-2", record));
    }

    @Test
    void promotedStatusColumnsComeFromRecordJson() {
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("permissionProofStatus", "EXPIRED");
        record.put("architectureType", "STANDALONE");
        assertEquals("EXPIRED", InfrastructureConnectionSnapshotStoreImpl
                .promoteString(record, "permissionProofStatus"));
        assertEquals("STANDALONE", InfrastructureConnectionSnapshotStoreImpl
                .promoteString(record, "architectureType"));
        assertNull(InfrastructureConnectionSnapshotStoreImpl.promoteString(record, "missing"));
    }

    @Test
    void promoteStringStringifiesNonStringValues() {
        // record_json 提升（V5 record_json ->> 同义）：非 String 值直接字符串化。
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("num", 42L);
        assertEquals("42", InfrastructureConnectionSnapshotStoreImpl
                .promoteString(record, "num"));
    }
}
