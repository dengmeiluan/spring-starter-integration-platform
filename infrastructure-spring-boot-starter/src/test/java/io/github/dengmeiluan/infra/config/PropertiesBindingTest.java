package io.github.dengmeiluan.infra.config;

import org.junit.Test;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.mock.env.MockEnvironment;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * R2 共存锁定：{@link InfrastructureProperties}（总开关，enabled 默认 true + flyway 嵌套）
 * 与 {@link InfrastructureModuleProperties}（业务版，enabled 默认 false）同前缀
 * infrastructure 宽松绑定——infrastructure.enabled 同键双绑联动（开 starter 即开业务）；
 * 业务键（cache-seconds 等）只进业务版，flyway.* 只进总开关版，互不串扰。
 */
public class PropertiesBindingTest {

    @Test
    public void enabledKeyBindsIntoBothProperties() {
        MockEnvironment environment = new MockEnvironment()
                .withProperty("infrastructure.enabled", "true");
        InfrastructureProperties master = new InfrastructureProperties();
        InfrastructureModuleProperties business = new InfrastructureModuleProperties();
        Binder binder = Binder.get(environment);
        binder.bind("infrastructure", Bindable.ofInstance(master));
        binder.bind("infrastructure", Bindable.ofInstance(business));

        assertTrue("总开关 enabled 应绑定为 true", master.isEnabled());
        assertTrue("业务版 enabled 应同键双绑联动为 true", business.isEnabled());
    }

    @Test
    public void absentEnabledKeyKeepsRespectiveDefaults() {
        MockEnvironment environment = new MockEnvironment();
        InfrastructureProperties master = new InfrastructureProperties();
        InfrastructureModuleProperties business = new InfrastructureModuleProperties();
        Binder binder = Binder.get(environment);
        binder.bind("infrastructure", Bindable.ofInstance(master));
        binder.bind("infrastructure", Bindable.ofInstance(business));

        assertTrue("不设该键时总开关 enabled 保持缺省 true", master.isEnabled());
        assertFalse("不设该键时业务版 enabled 保持缺省 false", business.isEnabled());
    }

    @Test
    public void moduleKeysAndFlywayKeysDoNotCrossBind() {
        MockEnvironment environment = new MockEnvironment()
                .withProperty("infrastructure.cache-seconds", "123")
                .withProperty("infrastructure.flyway.enabled", "false");
        InfrastructureProperties master = new InfrastructureProperties();
        InfrastructureModuleProperties business = new InfrastructureModuleProperties();
        Binder binder = Binder.get(environment);
        binder.bind("infrastructure", Bindable.ofInstance(master));
        binder.bind("infrastructure", Bindable.ofInstance(business));

        assertEquals("业务键 cache-seconds 只进业务版", 123, business.getCacheSeconds());
        assertFalse("flyway.enabled 只进总开关版", master.getFlyway().isEnabled());
        assertTrue("业务键不影响总开关 enabled 缺省值", master.isEnabled());
        assertFalse("flyway 键不影响业务版 enabled 缺省值", business.isEnabled());
    }

    @Test
    public void datasourceKeysBindIntoMasterProperties() {
        // 1.0.17：infra 存储底座强制 PG——独立数据源键（url/username/password/schema）
        MockEnvironment environment = new MockEnvironment()
                .withProperty("infrastructure.datasource.url", "jdbc:postgresql://pg.example.invalid:5432/qa")
                .withProperty("infrastructure.datasource.username", "infra_rw")
                .withProperty("infrastructure.datasource.password", "s3cret")
                .withProperty("infrastructure.datasource.schema", "infra");
        InfrastructureProperties master = new InfrastructureProperties();
        Binder.get(environment).bind("infrastructure", Bindable.ofInstance(master));

        assertEquals("jdbc:postgresql://pg.example.invalid:5432/qa",
                master.getDatasource().getUrl());
        assertEquals("infra_rw", master.getDatasource().getUsername());
        assertEquals("s3cret", master.getDatasource().getPassword());
        assertEquals("infra", master.getDatasource().getSchema());
    }

    @Test
    public void datasourceDefaultsWhenAbsent() {
        InfrastructureProperties master = new InfrastructureProperties();
        Binder.get(new MockEnvironment()).bind("infrastructure", Bindable.ofInstance(master));
        assertEquals("url 缺省 null（装配期校验强制配置）", null, master.getDatasource().getUrl());
        assertEquals("schema 缺省 infra", "infra", master.getDatasource().getSchema());
        assertEquals("driver 缺省 PG 驱动", "org.postgresql.Driver",
                master.getDatasource().getDriverClassName());
    }
}
