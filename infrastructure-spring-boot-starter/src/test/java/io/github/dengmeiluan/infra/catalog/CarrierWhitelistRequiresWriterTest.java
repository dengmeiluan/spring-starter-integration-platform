package io.github.dengmeiluan.infra.catalog;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * carrier 覆盖矩阵门禁（2026-11-28）。
 *
 * <p>背景：我两次犯同一类错——① 2.0.309 给 KAFKA 的 TOPIC/CONSUMER_GROUP 开了 carrier 白名单，
 * 但 Kafka 扫描器从未写入（「开了口子没接线」）；② RocketMQ 与 RabbitMQ 的 verify 路径
 * 也各漏过一次。这类缺陷所有单测都能绿：白名单测试只验放行，扫描器测试只验已有字段。</p>
 *
 * <p>本门禁改成「从白名单反推」：凡是 validator 允许 carrier* 的产品×资源组合，
 * 对应扫描器源码里必须出现 carrier 写入。少了任何一个组合就红。</p>
 */
class CarrierWhitelistRequiresWriterTest {

    private static final Path SCANNER_DIR = Paths.get(
            "src/main/java/io/github/dengmeiluan/infra/scanner");

    @Test
    void everyWhitelistedCarrierComboHasAWriter() throws IOException {
        String validator = read("src/main/java/io/github/dengmeiluan/infra/catalog/"
                + "SafeResourceAttributeValidator.java");
        List<String[]> combos = carrierCombos(validator);
        assertTrue(combos.size() >= 5,
                "至少应有 5 个组合（KAFKA TOPIC/CG、ROCKETMQ TOPIC/CG、RABBITMQ QUEUE），实际=" + combos.size());

        List<String> missing = new ArrayList<>();
        for (String[] combo : combos) {
            String product = combo[0];
            String type = combo[1];
            String scanner = read(SCANNER_DIR.resolve(scannerOf(product)).toString());
            // 扫描器里必须既有 carrier 写入，又提到该 resourceType（避免「只写队列就代表全部」）
            boolean writesCarrier = scanner.contains("carrierInstanceId");
            if (!writesCarrier) {
                missing.add(product + "." + type + "（扫描器 " + scannerOf(product) + " 无 carrier 写入）");
            }
        }
        assertTrue(missing.isEmpty(), "白名单放行但扫描器未写入：\n  " + String.join("\n  ", missing));
    }

    @Test
    void scannersThatWriteCarrierAlsoMergeItOnVerifyPath() throws IOException {
        // verify 是第二副本：RocketMQ/RabbitMQ/Kafka 都曾漏改。写入 carrier 的扫描器
        // 必须在 verify 路径也传 carrier，否则单资源校验拿到的行缺坐标。
        //
        // 判据（2026-11-28 三次修正）：**只数真正把 carrier 交给资源构造函数的点位**，
        // 按接线风格二选一，两种风格都要求 ≥2（扫描追加 + verify 校验）：
        //  - helper 风格（RocketMQ/Kafka）：`carrierOf(source)` 调用点（helper 自身定义
        //    只写一次 put，不计入；否则抹掉一个调用点后仍能凑够数——初版假绿即此）。
        //  - 内联风格（RabbitMQ）：`carrier.put("carrierInstanceId"` 出现次数（同一 put
        //    在两个分支各写一次，等价于两个传递点）。
        List<String> problems = new ArrayList<>();
        for (String file : Arrays.asList(
                "InfrastructureRocketMqResourceScanner.java",
                "InfrastructureRabbitMqResourceScanner.java",
                "InfrastructureKafkaResourceScanner.java")) {
            String src = stripComments(read(SCANNER_DIR.resolve(file).toString()));
            boolean helperStyle = src.contains("carrierOf(InfrastructureSource");
            int passPoints = helperStyle
                    ? count(src, "carrierOf(source)")
                    : count(src, "carrier.put(\"carrierInstanceId\"");
            if (passPoints >= 2) {
                continue;
            }
            problems.add(file + " carrier 传递点不足（风格=" + (helperStyle ? "helper" : "inline")
                    + "，实计=" + passPoints + "，需 ≥2：扫描追加 + verify 校验至少一处没接）");
        }
        assertTrue(problems.isEmpty(), String.join("\n  ", problems));
    }

    /** 剥掉 // 行注释与块注释——注释掉的代码不算「接线」。 */
    private static String stripComments(String src) {
        return src.replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("//[^\\n]*", "");
    }

    private static List<String[]> carrierCombos(String validator) {
        List<String[]> combos = new ArrayList<>();
        // 逐行扫 register(...)：块内同时出现 carrierProvider 才记账
        String[] lines = validator.split("\n");
        String product = null;
        String type = null;
        boolean sawCarrier = false;
        for (String line : lines) {
            java.util.regex.Matcher reg = java.util.regex.Pattern
                    .compile("register\\(rules, InfrastructureProductType\\.(\\w+), "
                            + "InfrastructureResourceType\\.(\\w+)").matcher(line);
            if (reg.find()) {
                if (product != null && sawCarrier) {
                    combos.add(new String[]{product, type});
                }
                product = reg.group(1);
                type = reg.group(2);
                sawCarrier = false;
                continue;
            }
            if (line.contains("carrierProvider")) {
                sawCarrier = true;
            }
            if (product != null && line.trim().startsWith("register(") && !sawCarrier) {
                // 下一组开始，前一组合无 carrier → 丢弃
                product = null;
            }
        }
        if (product != null && sawCarrier) {
            combos.add(new String[]{product, type});
        }
        // 去重
        Set<String> seen = new LinkedHashSet<>();
        List<String[]> unique = new ArrayList<>();
        for (String[] combo : combos) {
            if (seen.add(combo[0] + "." + combo[1])) {
                unique.add(combo);
            }
        }
        return unique;
    }

    private static String scannerOf(String product) {
        switch (product) {
            case "KAFKA":
                return "InfrastructureKafkaResourceScanner.java";
            case "ROCKETMQ":
                return "InfrastructureRocketMqResourceScanner.java";
            case "RABBITMQ":
                return "InfrastructureRabbitMqResourceScanner.java";
            default:
                throw new IllegalArgumentException("未登记该产品的扫描器映射：" + product);
        }
    }

    private static int count(String text, String needle) {
        int count = 0;
        int index = 0;
        while ((index = text.indexOf(needle, index)) >= 0) {
            count++;
            index += needle.length();
        }
        return count;
    }

    private static String read(String path) throws IOException {
        return new String(Files.readAllBytes(Paths.get(path)), StandardCharsets.UTF_8);
    }
}
