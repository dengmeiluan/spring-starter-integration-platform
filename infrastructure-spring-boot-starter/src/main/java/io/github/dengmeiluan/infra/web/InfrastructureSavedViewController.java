package io.github.dengmeiluan.infra.web;

import io.github.dengmeiluan.infra.common.Result;
import io.github.dengmeiluan.infra.core.InfrastructureSavedViewCodec;
import io.github.dengmeiluan.infra.core.InfrastructureSavedViewService;
import io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery;
import io.github.dengmeiluan.infra.vo.InfrastructureSavedViewVO;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 「常用视图」端点（Task 10 接通）——存、列、删一组命名的筛选条件。
 *
 * <h3>🔴 权限：与「视图所收窄的那份数据」同一个权限串，这是刻意的耦合</h3>
 * <p>三个端点全部用 {@code infra:connection:view}，与
 * {@code InfrastructureConnectionController.list}（视图被套用时真正取数的那个端点）
 * <b>逐字相同</b>。由 {@code InfrastructureSavedViewControllerTest} 反射比对两处注解，
 * 一处被改动就变红。</p>
 *
 * <p>为什么这条耦合值得机械守卫：它是「权限被回收时视图会不会越权」这个问题的
 * <b>全部答案</b>。今天连接列表没有行级授权（{@code InfrastructureConnectionService.list(query)}
 * 的签名里没有用户参数），所以「权限被回收」只有一种形态——丢掉
 * {@code infra:connection:view}；而丢掉它的人同时也读不到视图列表。
 * 两处一致，则「能存的人一定能看，不能看的人一定存不了」；两处漂移，
 * 立刻出现一类用户能枚举另一类东西——Task 7 记过的同款失效模式。</p>
 *
 * <p><b>写操作也只要 {@code view} 而不是 {@code config}</b>：写进去的是调用者
 * <b>自己的私有 UI 状态</b>，内容全部来自他本就有权看到的筛选条件。
 * 一个只读用户必须能给自己的筛选加书签，那是这个功能存在的理由之一。
 * 代价（读级权限可以写行）由
 * {@link InfrastructureSavedViewService#MAX_VIEWS_PER_SCOPE} 封顶补掉。</p>
 *
 * <h3>为什么是独立控制器</h3>
 * <p>三个端点是对「视图」这个自有生命周期资源的 REST 操作（{@code POST} /
 * {@code GET} / {@code DELETE /{id}}），而 {@code InfrastructureConnectionController}
 * 的其余端点全部作用在<b>连接行</b>上。把 {@code DELETE /connections/saved-views/{id}}
 * 挂进去，读的人第一眼会以为在删连接。独立落位还让上面那段
 * 「一个权限，因为今天只有一个页面域」的理由成为读者看到的第一件事。</p>
 *
 * <p><b>URL 前缀是 {@code /api/infrastructure/}</b>，不是 {@code /api/infra/}——
 * 后者在全模块不存在（账本记过一次照抄简报踩这个坑）。</p>
 *
 * <p>{@code no-store}：视图里装的是环境、实例名、命名空间这些坐标值本身，
 * 与本模块其余读端点同款，不进任何缓存。</p>
 */
@RestController
@RequestMapping("/api/infrastructure/saved-views")
public class InfrastructureSavedViewController {

    private final InfrastructureSavedViewService savedViewService;

    public InfrastructureSavedViewController(InfrastructureSavedViewService savedViewService) {
        this.savedViewService = savedViewService;
    }

    /**
     * 当前用户在某个页面域下的全部视图，按名升序。
     *
     * <p><b>没有 userId 参数，也不会有</b>：身份一律由服务层从
     * {@code InfrastructureSecurityContext} 取。带 userId 参数等于让调用者自称是谁。</p>
     */
    @GetMapping
    @PreAuthorize("hasAuthority('infra:connection:view')")
    public ResponseEntity<Result<List<InfrastructureSavedViewVO>>> list(
            @RequestParam(value = "scope", required = false,
                    defaultValue = InfrastructureSavedViewCodec.SCOPE_CONNECTIONS) String scope) {
        return noStore(Result.ok(savedViewService.list(scope)));
    }

    /**
     * 把当前筛选条件存成一个命名视图。同名即覆盖条件。
     *
     * <p><b>筛选条件按请求参数绑定</b>（与 {@code InfrastructureConnectionController.list}
     * 完全同一个参数形状），不用 {@code @RequestBody}：这样「保存我现在看的这一屏」
     * 就是把刚才那次列表请求的参数原样再发一遍加上一个名字，前端无需维护第二套
     * 序列化。顺带的好处是长度上界不是新引入的——同一份参数集在列表端点
     * 已经以 GET 发出去过了，能在那里放下就能在这里放下。</p>
     *
     * <p>🔴 <b>为什么挡掉 {@code application/json}</b>：本方法没有
     * {@code @RequestBody}，筛选条件按请求参数绑定。若放任 JSON 请求体进来，
     * Spring MVC <b>不报错、整个忽略它</b>——结果是存下一个条件为空的视图
     * （{@code {}}），而那恰好是一个合法的「全部连接」视图，所以连事后也看不出
     * 哪里错了。这是最难排查的一类失效：调用成功、数据合法、内容是错的。
     * 故用否定式 {@code consumes} 让这种调用拿到 415 而不是一个假的成功。
     * 用否定式而非正向限定（如只允许 form-urlencoded）是因为：无请求体的 POST
     * 通常不带 {@code Content-Type}，正向限定会把「条件全走 query string」这种
     * 完全正确的调用也挡成 415。
     * 条件必须走 query string 或 {@code application/x-www-form-urlencoded}。</p>
     *
     * @param name  视图名；两端空白会被 trim，空名与超过 128 字符一律 400
     * @param scope 页面域，默认 {@code connections}；无编解码器的域一律 400
     * @param query 筛选条件；分页与排序<b>不会</b>被存下来（编解码器的契约）
     */
    @PostMapping(consumes = "!" + MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAuthority('infra:connection:view')")
    public ResponseEntity<Result<InfrastructureSavedViewVO>> save(
            @RequestParam("name") String name,
            @RequestParam(value = "scope", required = false,
                    defaultValue = InfrastructureSavedViewCodec.SCOPE_CONNECTIONS) String scope,
            InfrastructureConnectionQuery query) {
        return noStore(Result.ok(savedViewService.save(scope, name, query)));
    }

    /**
     * 删除自己的一个视图。
     *
     * <p>返回的 {@code false} <b>刻意同时覆盖</b>「这个 id 不存在」与
     * 「这个 id 不是你的」——区分开就等于给出一个探测他人视图 id 是否存在的口子。
     * 也因此这里返回 200 + false 而不是 404：404 与 403 的差别本身就是信息。</p>
     */
    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('infra:connection:view')")
    public ResponseEntity<Result<Boolean>> delete(@PathVariable("id") Long id) {
        return noStore(Result.ok(savedViewService.delete(id)));
    }

    private <T> ResponseEntity<Result<T>> noStore(Result<T> body) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .header("Pragma", "no-cache")
                .body(body);
    }
}
