package io.github.dengmeiluan.infra.vo;

import lombok.Value;

/**
 * 资源定位详情页动作能力位（缺陷 F）。与动作执行路径同源判定：consoleLink/verify
 * 的权限、运行时 origin、登记范围、生产策略、provider 支持度逐道干跑，把「点了才报错」
 * 前移为「渲染即禁用」。blockReason 为稳定机器码（NO_PERMISSION / PROD_RESTRICTED /
 * PROVIDER_UNSUPPORTED / SOURCE_DISABLED），放行时为 null；文案归前端翻译。
 * 1.0.6 增补 definitionKind：定义区能力位（TOPIC_CONFIG / INDEX_MAPPING / null），
 * 前端据此渲染「配置定义 / Mapping 定义」Tab——null 时不出 Tab，杜绝死 Tab
 * （ROCKETMQ TOPIC 点了才 500 的实测教训）。
 * 2026-09-04 增补 panelSupported：元信息面板能力位（ResourceDetailPanelProvider
 * 注册表静态判定），false 时抽屉不出「元信息」Tab，同样杜绝死 Tab。
 */
@Value
public class InfrastructureResourceActionCapabilitiesVO {

    boolean consoleLinkAllowed;
    String consoleLinkBlockReason;
    boolean verifyAllowed;
    String verifyBlockReason;
    String definitionKind;
    boolean panelSupported;
}
