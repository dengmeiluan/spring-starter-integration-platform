package io.github.dengmeiluan.infra.vo;

public class InfrastructureResourceSuggestVO {
    private String resourceName;
    private String resourceType;
    private long memberCount;

    public String getResourceName() { return resourceName; }
    public void setResourceName(String resourceName) { this.resourceName = resourceName; }
    public String getResourceType() { return resourceType; }
    public void setResourceType(String resourceType) { this.resourceType = resourceType; }
    public long getMemberCount() { return memberCount; }
    public void setMemberCount(long memberCount) { this.memberCount = memberCount; }
}
