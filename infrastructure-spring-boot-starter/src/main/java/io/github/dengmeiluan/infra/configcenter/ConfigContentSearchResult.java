package io.github.dengmeiluan.infra.configcenter;

import lombok.Value;

import java.util.Collections;
import java.util.List;

/**
 * 配置内容全文搜索（search-content，2026-11-20 REST 化下沉）的结果载体：
 * 「按内容找配置」——用户改了个密码/域名，想知道哪些配置文件里有。
 *
 * <p>本类只承载**完整扫描事实**，不做任何按页裁剪——分页是调用方（REST / MCP）的
 * 投影职责：不同面有不同的页护栏（REST 默认 20 上限 50），把 pageSize 下沉进服务层
 * 会让两个面被迫共享同一份裁剪，或长出第二份实现（正是这次下沉要消灭的东西）。
 * 调用方按 {@code matches.size() > 页上限} 判定截断。
 *
 * <p>安全口径（语义与原 MCP 实现逐字一致）：命中只回坐标 + 行号 + 前后 40 字符片段，
 * <b>不整份返回原文</b>；疑似密钥行（key 名或整行含标记词）连片段都不回
 * （{@code secretLine=true}、{@code preview=null}）——片段会流进模型上下文与审计日志，
 * 明文密码一旦带出就无法收回。
 */
@Value
public class ConfigContentSearchResult {

    /** 实际参与扫描的配置份数（≤ 扫描上限 500；超上限时只扫前 500 份并置 scanLimited）。 */
    int scannedConfigs;
    /** 命中清单（扫描序，未按页裁剪；每份配置最多一条=第一个命中行）。 */
    List<Match> matches;
    /** 候选集超出单次扫描上限 500 份、只扫了前 500 份（matches 不是全集口径）。 */
    boolean scanLimited;
    /** 单份读取失败清单（dataId + 错误短码；单份失败不连坐，其余照扫）。 */
    List<SearchError> errors;
    /** 扫描耗时毫秒（逐份拉原文是重扫，让调用方如实呈现代价）。 */
    long durationMs;

    /**
     * 一条命中：坐标（namespaceId/group/dataId）+ 第一个命中行号 + 行内片段。
     * 密钥行只回坐标（secretLine=true 时 preview 为 null）。
     */
    @Value
    public static class Match {
        String namespaceId;
        String group;
        String dataId;
        /** 第一个命中行号（从 1 起；基于返回原文——超长截断的配置尾部搜不到）。 */
        int lineNumber;
        /** 命中点前后 40 字符的行内片段；密钥行为 null（绝不回片段）。 */
        String preview;
        /** 命中行是否疑似密钥行（key 名或整行含 password/secret/token/tokenKey/apiKey）。 */
        boolean secretLine;
        /** 该份原文是否已被服务端脱敏（生产命名空间）——密钥值已打码，按明文密钥搜索会漏。 */
        boolean masked;
    }

    /** 单份读取失败：dataId + 错误短码（与 get-configs 逐项隔离同判例的短码口径）。 */
    @Value
    public static class SearchError {
        String dataId;
        String error;
    }

    /** 空结果常量形态的工厂（无命中无错误时用，避免调用方各自 new 空集合）。 */
    public static ConfigContentSearchResult empty(int scannedConfigs, long durationMs) {
        return new ConfigContentSearchResult(scannedConfigs,
                Collections.<Match>emptyList(), false,
                Collections.<SearchError>emptyList(), durationMs);
    }
}
