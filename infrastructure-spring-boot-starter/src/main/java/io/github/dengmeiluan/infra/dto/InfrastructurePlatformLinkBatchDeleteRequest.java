package io.github.dengmeiluan.infra.dto;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 平台链接批量删除（{@code POST /api/infrastructure/platform-links/batch-delete}）。
 * 逻辑删除与单条一致，逐条留痕；部分成功逐条返回，不连坐其他链接。
 */
@Data
public class InfrastructurePlatformLinkBatchDeleteRequest extends StrictJsonBody {

    private List<Long> ids = new ArrayList<Long>();
}
