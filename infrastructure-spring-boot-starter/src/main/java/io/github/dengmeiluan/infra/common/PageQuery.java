package io.github.dengmeiluan.infra.common;

import lombok.Data;

@Data
public class PageQuery {

    private int pageNum = 1;
    private int pageSize = 10;

    public int getOffset() {
        return (Math.max(pageNum, 1) - 1) * Math.max(pageSize, 1);
    }
}
