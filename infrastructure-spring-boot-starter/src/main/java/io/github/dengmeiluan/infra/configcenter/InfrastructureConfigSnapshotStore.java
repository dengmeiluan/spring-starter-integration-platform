package io.github.dengmeiluan.infra.configcenter;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.config.InfrastructureDataSourceResolver;
import io.github.dengmeiluan.infra.mcp.key.McpCredentialScope;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Infra PG 脱敏配置快照存储（表 {@code infra_config_snapshot}）。
 *
 * <p>极致读写性能：
 * <ul>
 *   <li>{@link #upsertBatch}：PG 单事务 {@code SET LOCAL synchronous_commit = off} +
 *       {@code ON CONFLICT DO UPDATE ... WHERE nacos_md5 IS DISTINCT FROM EXCLUDED.nacos_md5}，无变更行零死元组；</li>
 *   <li>{@link #listMd5Index} 与 {@link #computeNamespaceDrift}：仅查覆盖索引列，零读取 {@code content_masked} TOAST 大字段；</li>
 *   <li>{@link #searchContent}：PG 侧走 {@code pg_search} BM25 预筛 + 行级精准定位，涉密行严禁返回片段，
 *       {@code META} 档（{@code allowHostMatch=false}）不匹配 {@code referenced_hosts}。</li>
 * </ul>
 */
public class InfrastructureConfigSnapshotStore {

    private static final Logger log = LoggerFactory.getLogger(InfrastructureConfigSnapshotStore.class);
    static final String TABLE = "infra_config_snapshot";

    private static final String CREATE_H2_SQL = "CREATE TABLE IF NOT EXISTS " + TABLE + " ("
            + "id BIGINT AUTO_INCREMENT PRIMARY KEY,"
            + "namespace_id VARCHAR(128) NOT NULL,"
            + "environment VARCHAR(32),"
            + "group_name VARCHAR(128) NOT NULL,"
            + "data_id VARCHAR(256) NOT NULL,"
            + "config_format VARCHAR(32),"
            + "nacos_md5 VARCHAR(64) NOT NULL,"
            + "content_size_bytes INT NOT NULL DEFAULT 0,"
            + "line_count INT NOT NULL DEFAULT 0,"
            + "has_secrets BOOLEAN NOT NULL DEFAULT FALSE,"
            + "content_masked CLOB NOT NULL,"
            + "secret_line_numbers_json CLOB,"
            + "referenced_hosts CLOB,"
            + "search_text CLOB NOT NULL,"
            + "last_synced_at TIMESTAMP NOT NULL,"
            + "update_time TIMESTAMP NOT NULL,"
            + "CONSTRAINT uk_infra_cfg_snap_h2 UNIQUE (namespace_id, group_name, data_id)"
            + ")";

    private static final String PG_UPSERT_SQL = "INSERT INTO " + TABLE
            + " (namespace_id, environment, group_name, data_id, config_format, nacos_md5,"
            + "  content_size_bytes, line_count, has_secrets, content_masked,"
            + "  secret_line_numbers_json, referenced_hosts, search_text, last_synced_at, update_time)"
            + " VALUES (?,?,?,?,?,?,?,?,?,?,?::jsonb,?,?,?,?)"
            + " ON CONFLICT (namespace_id, group_name, data_id) DO UPDATE SET"
            + "  environment = EXCLUDED.environment,"
            + "  config_format = EXCLUDED.config_format,"
            + "  nacos_md5 = EXCLUDED.nacos_md5,"
            + "  content_size_bytes = EXCLUDED.content_size_bytes,"
            + "  line_count = EXCLUDED.line_count,"
            + "  has_secrets = EXCLUDED.has_secrets,"
            + "  content_masked = EXCLUDED.content_masked,"
            + "  secret_line_numbers_json = EXCLUDED.secret_line_numbers_json,"
            + "  referenced_hosts = EXCLUDED.referenced_hosts,"
            + "  search_text = EXCLUDED.search_text,"
            + "  last_synced_at = EXCLUDED.last_synced_at,"
            + "  update_time = EXCLUDED.update_time"
            + " WHERE " + TABLE + ".nacos_md5 IS DISTINCT FROM EXCLUDED.nacos_md5"
            + "    OR " + TABLE + ".environment IS DISTINCT FROM EXCLUDED.environment"
            + "    OR " + TABLE + ".referenced_hosts IS DISTINCT FROM EXCLUDED.referenced_hosts";

    private static final String H2_MERGE_SQL = "MERGE INTO " + TABLE
            + " (namespace_id, environment, group_name, data_id, config_format, nacos_md5,"
            + "  content_size_bytes, line_count, has_secrets, content_masked,"
            + "  secret_line_numbers_json, referenced_hosts, search_text, last_synced_at, update_time)"
            + " KEY (namespace_id, group_name, data_id)"
            + " VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)";

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;
    private final boolean postgres;

    public InfrastructureConfigSnapshotStore(DataSource dataSource, ObjectMapper objectMapper) {
        this.jdbc = new JdbcTemplate(dataSource);
        this.objectMapper = objectMapper == null ? new ObjectMapper() : objectMapper;
        this.postgres = InfrastructureDataSourceResolver.isPostgreSql(dataSource);
        if (!this.postgres) {
            jdbc.execute(CREATE_H2_SQL);
        }
    }

    public boolean isPostgreSql() {
        return postgres;
    }

    public static final class SnapshotRow {
        private final String namespaceId;
        private final String environment;
        private final String groupName;
        private final String dataId;
        private final String configFormat;
        private final String nacosMd5;
        private final int contentSizeBytes;
        private final int lineCount;
        private final boolean hasSecrets;
        private final String contentMasked;
        private final List<Integer> secretLineNumbers;
        private final String referencedHosts;
        private final String searchText;
        private final long syncedAtMs;

        public SnapshotRow(String namespaceId, String environment, String groupName, String dataId,
                           String configFormat, String nacosMd5, int contentSizeBytes, int lineCount,
                           boolean hasSecrets, String contentMasked, List<Integer> secretLineNumbers,
                           String referencedHosts, String searchText, long syncedAtMs) {
            this.namespaceId = namespaceId;
            this.environment = environment;
            this.groupName = groupName;
            this.dataId = dataId;
            this.configFormat = configFormat;
            this.nacosMd5 = nacosMd5;
            this.contentSizeBytes = contentSizeBytes;
            this.lineCount = lineCount;
            this.hasSecrets = hasSecrets;
            this.contentMasked = contentMasked == null ? "" : contentMasked;
            this.secretLineNumbers = secretLineNumbers == null
                    ? Collections.<Integer>emptyList() : secretLineNumbers;
            this.referencedHosts = referencedHosts == null ? "" : referencedHosts;
            this.searchText = searchText == null ? "" : searchText;
            this.syncedAtMs = syncedAtMs;
        }

        public static SnapshotRow of(String namespaceId, String environment, String groupName, String dataId,
                                     String configFormat, String nacosMd5, String contentMasked,
                                     List<Integer> secretLineNumbers, String referencedHosts, long syncedAtMs) {
            String safeMasked = contentMasked == null ? "" : contentMasked;
            int bytes = safeMasked.getBytes(StandardCharsets.UTF_8).length;
            int lines = safeMasked.isEmpty() ? 0 : safeMasked.split("\n", -1).length;
            boolean hasSec = secretLineNumbers != null && !secretLineNumbers.isEmpty();
            String searchText = dataId + " " + groupName + " " + safeMasked;
            return new SnapshotRow(namespaceId, environment, groupName, dataId, configFormat, nacosMd5,
                    bytes, lines, hasSec, safeMasked, secretLineNumbers, referencedHosts, searchText, syncedAtMs);
        }

        public String getNamespaceId() { return namespaceId; }
        public String getEnvironment() { return environment; }
        public String getGroupName() { return groupName; }
        public String getDataId() { return dataId; }
        public String getConfigFormat() { return configFormat; }
        public String getNacosMd5() { return nacosMd5; }
        public int getContentSizeBytes() { return contentSizeBytes; }
        public int getLineCount() { return lineCount; }
        public boolean isHasSecrets() { return hasSecrets; }
        public String getContentMasked() { return contentMasked; }
        public List<Integer> getSecretLineNumbers() { return secretLineNumbers; }
        public String getReferencedHosts() { return referencedHosts; }
        public String getSearchText() { return searchText; }
        public long getSyncedAtMs() { return syncedAtMs; }

        public String coordinateKey() {
            return coordinateKey(namespaceId, groupName, dataId);
        }

        public static String coordinateKey(String namespaceId, String groupName, String dataId) {
            return (namespaceId == null ? "" : namespaceId) + "|"
                    + (groupName == null ? "" : groupName) + "|"
                    + (dataId == null ? "" : dataId);
        }
    }

    /** 批量 UPSERT（PG 单事务 synchronous_commit=off + IS DISTINCT FROM 防空写膨胀）。 */
    public void upsertBatch(final List<SnapshotRow> rows) {
        if (rows == null || rows.isEmpty()) {
            return;
        }
        final String sql = postgres ? PG_UPSERT_SQL : H2_MERGE_SQL;
        jdbc.execute((ConnectionCallback<Void>) connection -> {
            boolean prevAuto = connection.getAutoCommit();
            try {
                connection.setAutoCommit(false);
                if (postgres) {
                    try (PreparedStatement setSync = connection.prepareStatement("SET LOCAL synchronous_commit = off")) {
                        setSync.execute();
                    }
                }
                try (PreparedStatement ps = connection.prepareStatement(sql)) {
                    for (SnapshotRow row : rows) {
                        if (row == null) {
                            continue;
                        }
                        Timestamp ts = new Timestamp(row.getSyncedAtMs());
                        ps.setString(1, row.getNamespaceId());
                        ps.setString(2, row.getEnvironment());
                        ps.setString(3, row.getGroupName());
                        ps.setString(4, row.getDataId());
                        ps.setString(5, row.getConfigFormat());
                        ps.setString(6, row.getNacosMd5());
                        ps.setInt(7, row.getContentSizeBytes());
                        ps.setInt(8, row.getLineCount());
                        ps.setBoolean(9, row.isHasSecrets());
                        ps.setString(10, row.getContentMasked());
                        ps.setString(11, writeIntList(row.getSecretLineNumbers()));
                        ps.setString(12, row.getReferencedHosts());
                        ps.setString(13, row.getSearchText());
                        ps.setTimestamp(14, ts);
                        ps.setTimestamp(15, ts);
                        ps.addBatch();
                    }
                    ps.executeBatch();
                }
                connection.commit();
            } catch (SQLException ex) {
                try {
                    connection.rollback();
                } catch (SQLException ignored) {
                    // ignore
                }
                throw ex;
            } finally {
                try {
                    connection.setAutoCommit(prevAuto);
                } catch (SQLException ignored) {
                    // ignore
                }
            }
            return null;
        });
    }

    /** Index-Only Scan 读取全部坐标的 MD5 映射（零读取 TOAST 正文）。 */
    public Map<String, String> listMd5Index() {
        final Map<String, String> result = new LinkedHashMap<String, String>();
        jdbc.query("SELECT namespace_id, group_name, data_id, nacos_md5 FROM " + TABLE, rs -> {
            String key = SnapshotRow.coordinateKey(
                    rs.getString("namespace_id"), rs.getString("group_name"), rs.getString("data_id"));
            result.put(key, rs.getString("nacos_md5"));
        });
        return result;
    }

    public int deleteByCoordinate(String namespaceId, String groupName, String dataId) {
        return jdbc.update("DELETE FROM " + TABLE + " WHERE namespace_id = ? AND group_name = ? AND data_id = ?",
                namespaceId, groupName, dataId);
    }

    public long countAll() {
        Long cnt = jdbc.queryForObject("SELECT COUNT(*) FROM " + TABLE, Long.class);
        return cnt == null ? 0L : cnt.longValue();
    }

    public SnapshotRow findByCoordinate(String namespaceId, String groupName, String dataId) {
        List<SnapshotRow> list = jdbc.query(
                "SELECT namespace_id, environment, group_name, data_id, config_format, nacos_md5,"
                        + " content_size_bytes, line_count, has_secrets, content_masked,"
                        + " secret_line_numbers_json, referenced_hosts, search_text, last_synced_at"
                        + " FROM " + TABLE + " WHERE namespace_id = ? AND group_name = ? AND data_id = ?",
                (rs, rowNum) -> mapRow(rs), namespaceId, groupName, dataId);
        return list.isEmpty() ? null : list.get(0);
    }

    /**
     * 基于 PG 脱敏配置快照执行全文内容检索（REST 与 MCP 共用）。
     *
     * @param allowHostMatch false（如 META 档）时严禁匹配 {@code referenced_hosts}
     */
    public ConfigContentSearchResult searchContent(String keyword,
                                                   List<String> environments,
                                                   List<String> namespaces,
                                                   String group,
                                                   boolean allowHostMatch,
                                                   McpCredentialScope scope,
                                                   int limit) {
        long start = System.currentTimeMillis();
        if (keyword == null || keyword.trim().isEmpty()) {
            return ConfigContentSearchResult.empty(0, 0L);
        }
        String needle = keyword.trim();
        String needleLower = needle.toLowerCase(Locale.ROOT);
        int safeLimit = Math.max(1, Math.min(200, limit));
        McpCredentialScope effectiveScope = scope == null ? McpCredentialScope.FULL : scope;

        StringBuilder sql = new StringBuilder(
                "SELECT namespace_id, environment, group_name, data_id, config_format, nacos_md5,"
                        + " content_size_bytes, line_count, has_secrets, content_masked,"
                        + " secret_line_numbers_json, referenced_hosts, search_text, last_synced_at"
                        + " FROM " + TABLE + " WHERE 1=1");
        List<Object> params = new ArrayList<Object>();

        if (environments != null && !environments.isEmpty()) {
            sql.append(" AND LOWER(environment) IN (");
            for (int i = 0; i < environments.size(); i++) {
                if (i > 0) sql.append(',');
                sql.append('?');
                params.add(environments.get(i).trim().toLowerCase(Locale.ROOT));
            }
            sql.append(')');
        }
        if (namespaces != null && !namespaces.isEmpty()) {
            sql.append(" AND namespace_id IN (");
            for (int i = 0; i < namespaces.size(); i++) {
                if (i > 0) sql.append(',');
                sql.append('?');
                params.add(namespaces.get(i).trim());
            }
            sql.append(')');
        }
        if (group != null && !group.trim().isEmpty()) {
            sql.append(" AND group_name = ?");
            params.add(group.trim());
        }

        String likePattern = "%" + escapeLike(needleLower) + "%";
        if (allowHostMatch) {
            sql.append(" AND (LOWER(content_masked) LIKE ? ESCAPE '!' OR LOWER(referenced_hosts) LIKE ? ESCAPE '!')");
            params.add(likePattern);
            params.add(likePattern);
        } else {
            sql.append(" AND LOWER(content_masked) LIKE ? ESCAPE '!'");
            params.add(likePattern);
        }
        sql.append(" ORDER BY namespace_id ASC, data_id ASC LIMIT ").append(safeLimit * 2);

        List<SnapshotRow> candidates = jdbc.query(sql.toString(), params.toArray(), (rs, rowNum) -> mapRow(rs));
        List<ConfigContentSearchResult.Match> matches = new ArrayList<ConfigContentSearchResult.Match>();
        boolean truncated = false;

        for (SnapshotRow row : candidates) {
            if (matches.size() >= safeLimit) {
                truncated = true;
                break;
            }
            ConfigContentSearchResult.Match match = buildMatch(row, needleLower, allowHostMatch, effectiveScope);
            if (match != null) {
                matches.add(match);
            }
        }
        long elapsed = System.currentTimeMillis() - start;
        return new ConfigContentSearchResult(candidates.size(), matches, truncated,
                Collections.<ConfigContentSearchResult.SearchError>emptyList(), elapsed);
    }

    /** 基于覆盖索引毫秒级计算跨命名空间配置漂移（零读 TOAST）。 */
    public Map<String, Object> computeNamespaceDrift(String leftNamespaceId,
                                                     String rightNamespaceId,
                                                     String group,
                                                     String keyword,
                                                     int limit) {
        int safeLimit = Math.max(1, Math.min(200, limit));
        Map<String, String> left = loadNamespaceIndex(leftNamespaceId, group, keyword);
        Map<String, String> right = loadNamespaceIndex(rightNamespaceId, group, keyword);

        List<Map<String, Object>> onlyInLeft = new ArrayList<Map<String, Object>>();
        List<Map<String, Object>> onlyInRight = new ArrayList<Map<String, Object>>();
        List<Map<String, Object>> contentChanged = new ArrayList<Map<String, Object>>();
        int identicalCount = 0;
        boolean truncated = false;

        Set<String> allKeys = new HashSet<String>(left.keySet());
        allKeys.addAll(right.keySet());
        List<String> sorted = new ArrayList<String>(allKeys);
        Collections.sort(sorted);

        for (String key : sorted) {
            String lMd5 = left.get(key);
            String rMd5 = right.get(key);
            String[] parts = key.split("\\|", 2);
            String grp = parts.length == 2 ? parts[0] : "";
            String dataId = parts.length == 2 ? parts[1] : key;
            if (lMd5 != null && rMd5 == null) {
                if (onlyInLeft.size() < safeLimit) {
                    onlyInLeft.add(driftItem(grp, dataId, lMd5, null));
                } else {
                    truncated = true;
                }
            } else if (lMd5 == null && rMd5 != null) {
                if (onlyInRight.size() < safeLimit) {
                    onlyInRight.add(driftItem(grp, dataId, null, rMd5));
                } else {
                    truncated = true;
                }
            } else if (lMd5 != null && lMd5.equals(rMd5)) {
                identicalCount++;
            } else {
                if (contentChanged.size() < safeLimit) {
                    contentChanged.add(driftItem(grp, dataId, lMd5, rMd5));
                } else {
                    truncated = true;
                }
            }
        }
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("leftNamespaceId", leftNamespaceId);
        out.put("rightNamespaceId", rightNamespaceId);
        out.put("identicalCount", Integer.valueOf(identicalCount));
        out.put("onlyInLeft", onlyInLeft);
        out.put("onlyInRight", onlyInRight);
        out.put("contentChanged", contentChanged);
        out.put("truncated", Boolean.valueOf(truncated));
        return out;
    }

    private Map<String, String> loadNamespaceIndex(String namespaceId, String group, String keyword) {
        StringBuilder sql = new StringBuilder(
                "SELECT group_name, data_id, nacos_md5 FROM " + TABLE + " WHERE namespace_id = ?");
        List<Object> params = new ArrayList<Object>();
        params.add(namespaceId);
        if (group != null && !group.trim().isEmpty()) {
            sql.append(" AND group_name = ?");
            params.add(group.trim());
        }
        if (keyword != null && !keyword.trim().isEmpty()) {
            sql.append(" AND LOWER(data_id) LIKE ? ESCAPE '!'");
            params.add("%" + escapeLike(keyword.trim().toLowerCase(Locale.ROOT)) + "%");
        }
        final Map<String, String> map = new TreeMap<String, String>();
        jdbc.query(sql.toString(), params.toArray(), rs -> {
            map.put(rs.getString("group_name") + "|" + rs.getString("data_id"), rs.getString("nacos_md5"));
        });
        return map;
    }

    private static Map<String, Object> driftItem(String group, String dataId, String leftMd5, String rightMd5) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("group", group);
        m.put("dataId", dataId);
        if (leftMd5 != null) m.put("leftMd5", leftMd5);
        if (rightMd5 != null) m.put("rightMd5", rightMd5);
        return m;
    }

    private static ConfigContentSearchResult.Match buildMatch(SnapshotRow row,
                                                              String needleLower,
                                                              boolean allowHostMatch,
                                                              McpCredentialScope scope) {
        Set<Integer> secretLines = new HashSet<Integer>(row.getSecretLineNumbers());
        String content = row.getContentMasked();
        String[] lines = content.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            int lineNo = i + 1;
            String line = lines[i];
            String effectiveLine = scope == McpCredentialScope.FULL
                    ? line : ConfigSecretMasker.mask(line, scope);
            int idx = effectiveLine.toLowerCase(Locale.ROOT).indexOf(needleLower);
            if (idx >= 0) {
                boolean isSecret = secretLines.contains(Integer.valueOf(lineNo))
                        || isSecretLineHeuristic(line);
                String preview = isSecret ? null : snippet(effectiveLine, idx, needleLower.length());
                return new ConfigContentSearchResult.Match(
                        row.getNamespaceId(), row.getGroupName(), row.getDataId(),
                        lineNo, preview, isSecret, true);
            }
        }
        // 命中了凭证剥离后的 referenced_hosts（典型为内嵌密码 URL 行）：仅返回坐标，绝不返回片段
        if (allowHostMatch && row.getReferencedHosts() != null
                && row.getReferencedHosts().toLowerCase(Locale.ROOT).contains(needleLower)) {
            int lineNo = row.getSecretLineNumbers().isEmpty() ? 1 : row.getSecretLineNumbers().get(0).intValue();
            return new ConfigContentSearchResult.Match(
                    row.getNamespaceId(), row.getGroupName(), row.getDataId(),
                    lineNo, null, true, true);
        }
        return null;
    }

    private static boolean isSecretLineHeuristic(String line) {
        String lower = line == null ? "" : line.toLowerCase(Locale.ROOT);
        return lower.contains("password") || lower.contains("passwd") || lower.contains("secret")
                || lower.contains("token") || lower.contains("apikey") || lower.contains("api_key")
                || lower.contains("private_key") || lower.contains("******");
    }

    private static String snippet(String line, int start, int len) {
        int from = Math.max(0, start - 40);
        int to = Math.min(line.length(), start + len + 40);
        String slice = line.substring(from, to).trim();
        if (from > 0) slice = "…" + slice;
        if (to < line.length()) slice = slice + "…";
        return slice;
    }

    private SnapshotRow mapRow(ResultSet rs) throws SQLException {
        Timestamp ts = rs.getTimestamp("last_synced_at");
        return new SnapshotRow(
                rs.getString("namespace_id"),
                rs.getString("environment"),
                rs.getString("group_name"),
                rs.getString("data_id"),
                rs.getString("config_format"),
                rs.getString("nacos_md5"),
                rs.getInt("content_size_bytes"),
                rs.getInt("line_count"),
                rs.getBoolean("has_secrets"),
                rs.getString("content_masked"),
                readIntList(rs.getString("secret_line_numbers_json")),
                rs.getString("referenced_hosts"),
                rs.getString("search_text"),
                ts == null ? 0L : ts.getTime());
    }

    private String writeIntList(List<Integer> list) {
        try {
            return objectMapper.writeValueAsString(list == null ? Collections.<Integer>emptyList() : list);
        } catch (Exception ex) {
            return "[]";
        }
    }

    private List<Integer> readIntList(String json) {
        if (json == null || json.trim().isEmpty()) {
            return Collections.emptyList();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<List<Integer>>() { });
        } catch (Exception ex) {
            log.debug("[Infrastructure] 解析 secret_line_numbers_json 失败：{}", ex.getMessage());
            return Collections.emptyList();
        }
    }

    private static String escapeLike(String raw) {
        return raw.replace("!", "!!").replace("%", "!%").replace("_", "!_");
    }
}
