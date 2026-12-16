package io.github.dengmeiluan.infra.dto;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 配置批量删除请求（{@code POST /api/infrastructure/config-center/batch-delete}）。
 *
 * <p>逐条复用单条 {@link InfrastructureConfigDeleteRequest}——每条都带自己的
 * {@code expectedMd5} 乐观锁，批量不是“跳过锁”的旁路。控制器限制条目上限，
 * 防止一次请求把数据面拖成分钟级；单条失败不影响其余条目，结果逐条返回。</p>
 */
@Data
public class InfrastructureConfigBatchDeleteRequest extends StrictJsonBody {

    private List<InfrastructureConfigDeleteRequest> items = new ArrayList<InfrastructureConfigDeleteRequest>();
}
