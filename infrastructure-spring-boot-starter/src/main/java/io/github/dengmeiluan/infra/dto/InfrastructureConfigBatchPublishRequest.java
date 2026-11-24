package io.github.dengmeiluan.infra.dto;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 配置批量发布请求（{@code POST /api/infrastructure/config-center/batch-publish}）。
 *
 * <p>逐条复用单条 {@link InfrastructureConfigPublishRequest}（含 baseMd5 CAS 与
 * 可选 betaIps）。批量只做编排，不复用任何写守卫：权限、public 红线、组白名单、
 * 生产开关仍由服务层逐条裁决。</p>
 */
@Data
public class InfrastructureConfigBatchPublishRequest extends StrictJsonBody {

    private List<InfrastructureConfigPublishRequest> items = new ArrayList<InfrastructureConfigPublishRequest>();
}
