package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.entity.InfrastructureUnifiedSearchDoc;
import io.github.dengmeiluan.infra.mapper.InfrastructureUnifiedSearchDocMapper;
import io.github.dengmeiluan.infra.spi.InfraUser;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import io.github.dengmeiluan.infra.vo.InfrastructureUnifiedSearchGroupVO;
import io.github.dengmeiluan.infra.vo.InfrastructureUnifiedSearchVO;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 统一搜索的查询侧编排（Task 8b）——命令面板一次输入拿到多类对象的分组结果。
 *
 * <p>本类是 {@code InfrastructureUnifiedSearchService.groupByObjectType} 的**真实调用方**。
 * 在它出现之前，V11 那张表、它的 entity/mapper/XML、三条维护路径全部只写不读：
 * 账本里记过三次的「死资产累积」，这条链路的最后一环。</p>
 *
 * <h3>权限：按 object_type 下推，不是端点上一刀切</h3>
 * <p>三类对象分属两个权限域（{@code infra:connection:view} 与
 * {@code infra:resource-locator:view}），端点只能做「两权之一即可进门」的门禁；
 * 真正的裁剪在这里，由 {@link InfrastructureUnifiedSearchService#searchableObjectTypes}
 * 依调用者权限串产出白名单并下推进 SQL 的 {@code object_type in (...)}。
 * 若沿用单一 {@code @PreAuthorize}，只有资源定位权的用户就能枚举连接清单——
 * 与 Task 7 记录的失效模式同款。</p>
 *
 * <p><b>白名单为空即短路，不触 SQL</b>：空集合会生成 {@code in ()} 的非法 SQL
 * （mapper 的非空契约），且「无权 → 空结果」本就是 fail-closed 的正确语义。</p>
 *
 * <p><b>RESOURCE 当前不在白名单内</b>，理由是行级授权缺口而非权限串，
 * 详见 {@code searchableObjectTypes} 的 javadoc。后果如实记录：命令面板暂时
 * 搜不到资源，RESOURCE 分区仍是只写不读。**这是刻意的取舍**——让它可读需要先给
 * 该分区补上与资源侧 {@code TrustedLocationExists} 等价的授权判据。</p>
 *
 * <p><b>不加 {@code @Transactional}</b>：单次只读。本模块 PG 数据源与宿主
 * {@code @Primary} MySQL 事务管理器不同源（{@code InfrastructureConnectionSnapshotStoreImpl}
 * 记着 2.0.5 事故），加了只会得到一个名存实亡的事务。</p>
 *
 * <p>Java 8：无 {@code List.of} / {@code var} / {@code Stream.toList()}。</p>
 */
@Service
public class InfrastructureUnifiedSearchQueryService {

    private final InfrastructureUnifiedSearchDocMapper docMapper;
    private final InfrastructureSecurityContext securityContext;

    public InfrastructureUnifiedSearchQueryService(
            InfrastructureUnifiedSearchDocMapper docMapper,
            InfrastructureSecurityContext securityContext) {
        if (docMapper == null) {
            throw new IllegalArgumentException("Unified search doc mapper is required");
        }
        if (securityContext == null) {
            throw new IllegalArgumentException("Security context is required");
        }
        this.docMapper = docMapper;
        this.securityContext = securityContext;
    }

    /**
     * 跨对象检索并按类型分组。
     *
     * @param keyword 用户原始输入；空白/超长/含控制字符降级为空结果（命令面板边敲边搜，
     *                不该在粘贴长文本时弹错误）
     * @param limit   条目总数上限，收敛到 [1, 20]
     * @return 固定序的非空分组；无权限 / 无关键词 / 无命中均返回空列表
     */
    public List<InfrastructureUnifiedSearchGroupVO> search(String keyword, int limit) {
        String normalized = InfrastructureUnifiedSearchService.normalizeKeyword(keyword);
        if (normalized.isEmpty()) {
            return Collections.emptyList();
        }
        InfraUser user = securityContext.currentUser();
        List<String> objectTypes = InfrastructureUnifiedSearchService.searchableObjectTypes(
                user == null ? null : user.getPermissions());
        if (objectTypes.isEmpty()) {
            // fail-closed：无任何可检索类型就不查库（且空集合会生成 in () 的非法 SQL）
            return Collections.emptyList();
        }
        List<InfrastructureUnifiedSearchDoc> docs = docMapper.search(
                normalized,
                InfrastructureUnifiedSearchService.phrasePrefixTokens(normalized),
                objectTypes,
                InfrastructureUnifiedSearchService.clampLimit(limit));
        return toGroups(InfrastructureUnifiedSearchService.groupByObjectType(toVos(docs)));
    }

    /**
     * 行转 VO。**只搬 VO 上声明的那 7 个字段**——entity 的 {@code searchText} 是拼接出来的
     * 检索正文（连接侧含 connection_id/端点等原始串），{@code id} 是投影表自增主键、
     * 对前端无意义且会诱导它拿去当跳转键（真正的跳转键是 object_key）。两者都不出参。
     */
    private static List<InfrastructureUnifiedSearchVO> toVos(
            List<InfrastructureUnifiedSearchDoc> docs) {
        List<InfrastructureUnifiedSearchVO> vos = new ArrayList<InfrastructureUnifiedSearchVO>();
        if (docs == null) {
            // mapper 返回 null 视同无命中：命令面板的空态与「一条没搜到」是同一个界面
            return vos;
        }
        for (InfrastructureUnifiedSearchDoc doc : docs) {
            if (doc == null) {
                continue;
            }
            InfrastructureUnifiedSearchVO vo = new InfrastructureUnifiedSearchVO();
            vo.setObjectType(doc.getObjectType());
            vo.setObjectKey(doc.getObjectKey());
            vo.setTitle(doc.getTitle());
            vo.setSubtitle(doc.getSubtitle());
            vo.setEnvironment(doc.getEnvironment());
            vo.setProductType(doc.getProductType());
            vo.setHealthState(doc.getHealthState());
            vos.add(vo);
        }
        return vos;
    }

    private static List<InfrastructureUnifiedSearchGroupVO> toGroups(
            LinkedHashMap<String, List<InfrastructureUnifiedSearchVO>> grouped) {
        List<InfrastructureUnifiedSearchGroupVO> groups =
                new ArrayList<InfrastructureUnifiedSearchGroupVO>();
        for (Map.Entry<String, List<InfrastructureUnifiedSearchVO>> entry : grouped.entrySet()) {
            InfrastructureUnifiedSearchGroupVO group = new InfrastructureUnifiedSearchGroupVO();
            group.setObjectType(entry.getKey());
            group.setLabel(InfrastructureUnifiedSearchService.objectTypeLabel(entry.getKey()));
            group.setItems(entry.getValue());
            groups.add(group);
        }
        return groups;
    }
}
