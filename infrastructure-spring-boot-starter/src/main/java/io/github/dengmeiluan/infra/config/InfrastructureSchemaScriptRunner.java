package io.github.dengmeiluan.infra.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.jdbc.core.JdbcTemplate;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/**
 * flyway 缺席宿主的可选自动建表执行器（infrastructure.schema.auto-ddl=true 时调用）。
 * 按文件名版本序执行 locations 下 V*.sql；语句按「行尾分号」切分（脚本 COMMENT 内
 * 无分号，已实证），剔除 -- 注释行与空行；任一语句失败即抛含文件名与序号的启动异常。
 */
class InfrastructureSchemaScriptRunner {

    private static final Logger log = LoggerFactory.getLogger(InfrastructureSchemaScriptRunner.class);

    void run(JdbcTemplate jdbcTemplate, String locations) {
        Resource[] resources = resolve(locations);
        for (Resource resource : resources) {
            List<String> statements = splitStatements(read(resource));
            long startedAt = System.currentTimeMillis();
            for (int i = 0; i < statements.size(); i++) {
                try {
                    jdbcTemplate.execute(statements.get(i));
                } catch (RuntimeException ex) {
                    throw new IllegalStateException("[Infrastructure] auto-ddl 执行失败："
                            + resource.getFilename() + " 第 " + (i + 1) + " 条语句；原因："
                            + ex.getMessage(), ex);
                }
            }
            log.info("[Infrastructure] auto-ddl 完成 {}：{} 条语句，耗时 {}ms",
                    resource.getFilename(), statements.size(), System.currentTimeMillis() - startedAt);
        }
    }

    private Resource[] resolve(String locations) {
        String base = locations.replace("classpath:", "");
        String pattern = "classpath:" + (base.endsWith("/") ? base : base + "/") + "V*.sql";
        try {
            Resource[] resources = new PathMatchingResourcePatternResolver().getResources(pattern);
            Arrays.sort(resources, Comparator.comparing(Resource::getFilename));
            return resources;
        } catch (Exception ex) {
            throw new IllegalStateException("[Infrastructure] auto-ddl 无法加载迁移脚本：" + pattern, ex);
        }
    }

    private String read(Resource resource) {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                resource.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                sb.append(line).append('\n');
            }
        } catch (Exception ex) {
            throw new IllegalStateException("[Infrastructure] auto-ddl 读取脚本失败："
                    + resource.getFilename(), ex);
        }
        return sb.toString();
    }

    private List<String> splitStatements(String sql) {
        List<String> statements = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (String line : sql.split("\n")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("--")) {
                continue;
            }
            boolean ends = trimmed.endsWith(";");
            current.append(line);
            if (ends) {
                current.setLength(current.length() - (line.length() - line.lastIndexOf(';')));
                String statement = current.toString().trim();
                if (!statement.isEmpty()) {
                    statements.add(statement);
                }
                current.setLength(0);
            } else {
                current.append('\n');
            }
        }
        return statements;
    }
}
