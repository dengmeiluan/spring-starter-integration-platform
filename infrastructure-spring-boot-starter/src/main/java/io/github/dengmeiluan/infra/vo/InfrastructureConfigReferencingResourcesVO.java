package io.github.dengmeiluan.infra.vo;

import java.util.Collections;
import java.util.List;

/**
 * 配置→资源位置反查（2026-11-22）：「这份配置被哪些资源位置引用」。
 *
 * <p><b>诚实降级三态（前端按此渲染，不得混同）</b>：
 * <ul>
 *   <li>{@code accessible=false}：调用方无资源读权限（infra:resource-locator:view 缺失）
 *       或宿主未装配资源目录上下文——与「没有资源引用」（accessible=true 空列表）必须可区分，
 *       前者渲染「无资源读权限」、后者渲染「无资源位置引用此配置」；</li>
 *   <li>{@code errorCode != null}：查询异常的 fail-closed 降级（不 500）——resources 为空
 *       但这不代表没有引用，前端按错误态呈现；</li>
 *   <li>{@code truncated=true}：命中超过 limit 上限被截断——「还有更多没列出」要如实标注。</li>
 * </ul>
 *
 * <p>行字段全 String（DB varchar 原值直出）：resourceKey 是跳转锚、resourceName 是
 * 名称检索锚；logicalFamilyKey / locationHealth 可空（null = 该行没有，不编造）。
 * locationHealth 不在目录行上（catalog 表无健康列），由 SQL 按行 dataId 关联
 * PUBLISHED 快照记录的最坏态派生（InfrastructureResourceLocationHealthVO 同判例）。
 */
public class InfrastructureConfigReferencingResourcesVO {

    /** 查询异常的 fail-closed 降级码（accessible=true 但结果不可得，前端按错误态呈现）。 */
    public static final String ERROR_LOOKUP_FAILED = "REFERENCING_LOOKUP_FAILED";

    /** 是否具备资源读可达性（权限 + 目录上下文装配齐备）。 */
    private boolean accessible;
    /** 命中超 limit 被截断（查询取 limit+1 判定）。 */
    private boolean truncated;
    /** 查询异常降级码（null = 正常路径）。 */
    private String errorCode;
    private List<Item> resources;

    public InfrastructureConfigReferencingResourcesVO() {
    }

    public InfrastructureConfigReferencingResourcesVO(
            boolean accessible, boolean truncated, String errorCode, List<Item> resources) {
        this.accessible = accessible;
        this.truncated = truncated;
        this.errorCode = errorCode;
        this.resources = resources;
    }

    /** 无资源读权限 / 目录上下文未装配：空列表 + accessible=false（诚实降级，不伪造空引用）。 */
    public static InfrastructureConfigReferencingResourcesVO inaccessible() {
        return new InfrastructureConfigReferencingResourcesVO(
                false, false, null, Collections.<Item>emptyList());
    }

    /** 查询异常 fail-closed：权限没问题（accessible=true）但结果不可得，带降级码不 500。 */
    public static InfrastructureConfigReferencingResourcesVO failed(String errorCode) {
        return new InfrastructureConfigReferencingResourcesVO(
                true, false, errorCode, Collections.<Item>emptyList());
    }

    public boolean isAccessible() {
        return accessible;
    }

    public void setAccessible(boolean accessible) {
        this.accessible = accessible;
    }

    public boolean isTruncated() {
        return truncated;
    }

    public void setTruncated(boolean truncated) {
        this.truncated = truncated;
    }

    public String getErrorCode() {
        return errorCode;
    }

    public void setErrorCode(String errorCode) {
        this.errorCode = errorCode;
    }

    public List<Item> getResources() {
        return resources;
    }

    public void setResources(List<Item> resources) {
        this.resources = resources;
    }

    /** 一条被引用的资源位置行（catalog 事实表投影；MyBatis resultType 直映，字段名=列别名）。 */
    public static class Item {
        private String resourceKey;
        private String resourceName;
        private String resourceType;
        private String environment;
        private String productType;
        /** 可空：该资源不在任何分片/重组族（独立物理资源）。 */
        private String logicalFamilyKey;
        /** 可空：该位置 dataId 上没有 PUBLISHED 快照记录（未做过连接验证）。 */
        private String locationHealth;

        public String getResourceKey() {
            return resourceKey;
        }

        public void setResourceKey(String resourceKey) {
            this.resourceKey = resourceKey;
        }

        public String getResourceName() {
            return resourceName;
        }

        public void setResourceName(String resourceName) {
            this.resourceName = resourceName;
        }

        public String getResourceType() {
            return resourceType;
        }

        public void setResourceType(String resourceType) {
            this.resourceType = resourceType;
        }

        public String getEnvironment() {
            return environment;
        }

        public void setEnvironment(String environment) {
            this.environment = environment;
        }

        public String getProductType() {
            return productType;
        }

        public void setProductType(String productType) {
            this.productType = productType;
        }

        public String getLogicalFamilyKey() {
            return logicalFamilyKey;
        }

        public void setLogicalFamilyKey(String logicalFamilyKey) {
            this.logicalFamilyKey = logicalFamilyKey;
        }

        public String getLocationHealth() {
            return locationHealth;
        }

        public void setLocationHealth(String locationHealth) {
            this.locationHealth = locationHealth;
        }
    }
}
