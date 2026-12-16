package io.github.dengmeiluan.infra.parser;

import io.github.dengmeiluan.infra.model.SourceLocator;

import java.util.Locale;

/**
 * displayName 是列表 sticky 主标识列、详情抽屉标题和导出预检明细表共用的
 * “这是哪条连接”文案。
 *
 * <p>原来每个解析器都优先取 Nacos 实例名，但一个实例下挂着上百条配置：当前快照
 * 实测 483 条连接只有 17 个不同的 displayName，其中 5 个值覆盖 459 条，于是列表首屏
 * 20 行的连接名称完全一样，用户必须横向滚动到第 9 列的 Data ID 才知道自己在看哪条
 * 连接；导出预检明细表里没有 Data ID 列，连横向滚动这条退路都没有，等于让人在无法
 * 分辨的行上确认导出生产凭据。
 *
 * <p>因此命名规则统一为“配置维度”：优先使用去掉配置后缀的 dataId（逐条不同），
 * 只有 dataId 缺失时才回退到实例名。实例名仍由 instanceName 字段单独返回，
 * 前端在标识列的次行补充来源上下文。
 */
public final class ConnectionDisplayName {

    private static final String[] CONFIG_SUFFIXES = {
            ".properties", ".yaml", ".yml", ".json", ".xml", ".txt"
    };

    private ConnectionDisplayName() {
    }

    public static String of(SourceLocator source) {
        if (source == null) {
            return null;
        }
        String fromConfig = stripConfigSuffix(source.getDataId());
        if (!fromConfig.isEmpty()) {
            return fromConfig;
        }
        String instanceName = source.getInstanceName() == null
                ? "" : source.getInstanceName().trim();
        return instanceName.isEmpty() ? null : instanceName;
    }

    private static String stripConfigSuffix(String dataId) {
        String value = dataId == null ? "" : dataId.trim();
        String lowered = value.toLowerCase(Locale.ROOT);
        for (String suffix : CONFIG_SUFFIXES) {
            if (lowered.length() > suffix.length() && lowered.endsWith(suffix)) {
                return value.substring(0, value.length() - suffix.length());
            }
        }
        return value;
    }
}
