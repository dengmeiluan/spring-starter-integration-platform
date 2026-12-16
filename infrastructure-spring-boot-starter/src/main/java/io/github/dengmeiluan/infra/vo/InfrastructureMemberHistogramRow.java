package io.github.dengmeiluan.infra.vo;

/**
 * 2026-11-21 波7 K4：逻辑组成员规模直方图桶行（catalog-stats 扩维的 mapper 行）。
 * bucket 是 1 起的桶序（1=1 / 2=2-4 / 3=5-16 / 4=17-64 / 5=65-256 / 6=257+），
 * 展示 label 由服务层常量统一给出（桶序即排序键，SQL order by bucket 即桶序）。
 */
public class InfrastructureMemberHistogramRow {
    private int bucket;
    private long groupCount;
    private long memberSum;

    public int getBucket() { return bucket; }
    public void setBucket(int bucket) { this.bucket = bucket; }
    public long getGroupCount() { return groupCount; }
    public void setGroupCount(long groupCount) { this.groupCount = groupCount; }
    public long getMemberSum() { return memberSum; }
    public void setMemberSum(long memberSum) { this.memberSum = memberSum; }
}
