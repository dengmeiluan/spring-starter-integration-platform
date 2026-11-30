package io.github.dengmeiluan.infra.host.config;

import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.jsontype.impl.LaissezFaireSubTypeValidator;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.serializer.Jackson2JsonRedisSerializer;
import org.springframework.data.redis.serializer.StringRedisSerializer;

/**
 * Redis 模板，与 QuoteHub 主站 {@code RedisConfig} 的序列化口径逐项对齐。
 *
 * <p><b>为什么必须对齐</b>：本服务要与主站共用同一个 Redis——</p>
 * <ul>
 *   <li>单点登录黑名单 {@code quotehub:blacklist:&lt;jti&gt;} 由主站在「新登录挤掉旧会话」时写入，
 *       本服务只做 {@code hasKey} 判断。key 必须走 {@link StringRedisSerializer}，
 *       否则 JDK 序列化前缀会让同一个逻辑 key 变成两个不同的字节串，黑名单静默失效。</li>
 *   <li>starter 的 {@code RedisInfrastructureCache} 检测到 {@code RedisTemplate<String,Object>}
 *       Bean 后自动启用 Redis 缓存（多实例部署时缓存不再各算各的）；
 *       它的泛型签名要求正是 {@code RedisTemplate<String, Object>}，用 Boot 默认的
 *       {@code RedisTemplate<Object,Object>} 匹配不上。</li>
 * </ul>
 *
 * <p>value 用 Jackson + 默认类型信息（与主站一致），保证两边写同一个 key 不会互相解不开。</p>
 */
@Configuration
public class HostRedisConfig {

    @Bean
    public RedisTemplate<String, Object> redisTemplate(RedisConnectionFactory connectionFactory) {
        RedisTemplate<String, Object> template = new RedisTemplate<>();
        template.setConnectionFactory(connectionFactory);

        Jackson2JsonRedisSerializer<Object> serializer =
                new Jackson2JsonRedisSerializer<>(Object.class);
        ObjectMapper mapper = new ObjectMapper();
        mapper.activateDefaultTyping(LaissezFaireSubTypeValidator.instance,
                ObjectMapper.DefaultTyping.NON_FINAL,
                JsonTypeInfo.As.PROPERTY);
        serializer.setObjectMapper(mapper);

        StringRedisSerializer stringSerializer = new StringRedisSerializer();
        template.setKeySerializer(stringSerializer);
        template.setHashKeySerializer(stringSerializer);
        template.setValueSerializer(serializer);
        template.setHashValueSerializer(serializer);
        template.afterPropertiesSet();
        return template;
    }
}
