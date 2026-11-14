package io.github.dengmeiluan.infra.vo;

import lombok.Value;

/** 命名文本段（PG DDL 附加段：触发器/规则/RLS 等「名称 + 定义文本」对）。 */
@Value
public class NameText {
    String name;
    String text;
}
