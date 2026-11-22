package io.github.dengmeiluan.infra.mapper;

import io.github.dengmeiluan.infra.entity.InfrastructureResourceNote;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 「资源 owner/备注标签」mapper（V21 infra_resource_note）。
 *
 * <p><b>SQL 全在 XML，不用注解</b>（与 {@code InfrastructureSavedViewMapper} 同源两条
 * 硬理由）：{@code infrastructureSqlSessionFactory} 未开启 {@code mapUnderscoreToCamelCase}，
 * {@code @Select} + resultType 会让 snake_case 列静默落 null；XML 只从
 * {@code classpath*:mapper/infrastructure/*.xml} 扫描，落错目录静默不装载。</p>
 *
 * <p><b>不加 {@code @Transactional}</b>：本模块 PG 数据源与宿主 {@code @Primary}
 * 事务管理器不同源（2.0.5 事故判例），加了只会得到名存实亡的事务；三条语句各自
 * 单条自提交，之间无原子性组合。</p>
 *
 * <p><b>本 mapper 没有跨用户边界</b>：note 挂在资源上、对能看该资源的人全体可见，
 * 不需要 SavedViewMapper 那类 user_id 下推；数据门禁在服务层（requirePersisted +
 * access scope）完成——mapper 层不再重复。</p>
 */
public interface InfrastructureResourceNoteMapper {

    /**
     * 读单条标注（detail 装配 / GET note 端点）。
     *
     * @return 行不存在时 null——「没标注」与「标注为空」统一由调用方按 null 语义处理
     *         （detail 出参 owner/note 缺席 = null，不造默认）。
     */
    InfrastructureResourceNote getByKey(@Param("resourceKey") String resourceKey);

    /**
     * 批量读（search 列装配：一页 ≤ pageSize 个 resourceKey 一次 IN 批查，
     * 防 N+1）。主键 IN 探针，无二级索引需求。
     */
    List<InfrastructureResourceNote> getByKeys(@Param("resourceKeys") List<String> resourceKeys);

    /**
     * 保存标注：ON CONFLICT (resource_key) DO UPDATE 整行重写——owner/note/
     * updated_by/updated_at 一并覆盖，语义 =「当前提交的就是这份标注」。
     * owner 与 note 同时为 null 的行也合法写入（用户清空标注），不删行——
     * 删行是另一个语义（连编辑痕迹一起抹掉），本模块不做。
     *
     * <p>{@code updated_at} 显式写 CURRENT_TIMESTAMP(3)：PG 无列级自动刷新
     * （V21 文件头），本表会真的 UPDATE 单行。</p>
     */
    int upsert(InfrastructureResourceNote note);
}
