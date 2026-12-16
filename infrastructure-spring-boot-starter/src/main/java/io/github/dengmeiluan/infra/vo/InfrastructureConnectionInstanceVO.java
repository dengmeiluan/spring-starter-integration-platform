package io.github.dengmeiluan.infra.vo;

import lombok.Builder;
import lombok.Value;

import java.util.List;

/**
 * 连接中心「实例视图」的一行：一个去重后的物理实例，附带其下全部连接配置条目。
 *
 * <p><b>instanceId 与 unassigned 的语义</b>：instanceId 来自来源声明；来源未提供
 * instanceId 的行**不合并**成一个「未知实例」大盘子——每行各自成组并标
 * {@code unassigned=true}。把互不相干的条目折进同一个假实例，会让「这个实例下
 * 到底有哪些配置」这个问题的答案变成假的。</p>
 *
 * <p>records 直接复用连接列表 VO：它已带 dataId/namespace/group/环境/健康/凭据状态，
 * 前端展开行据此既能看到「附属连接配置」，也能直接打开既有详情抽屉或跳配置中心，
 * 不需要再定义一个仅本视图可用的瘦孩子类型。</p>
 */
@Value
@Builder
public class InfrastructureConnectionInstanceVO {
    String instanceKey;
    String instanceId;
    String productType;
    String instanceName;
    String endpointSummary;
    List<String> environments;
    int connectionCount;
    int healthyCount;
    boolean unassigned;
    List<InfrastructureConnectionVO> records;
}
