package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.parser.DatabaseConnectionParser;
import io.github.dengmeiluan.infra.parser.ElasticsearchConnectionParser;
import io.github.dengmeiluan.infra.parser.InfrastructureConnectionParser;
import io.github.dengmeiluan.infra.parser.InfrastructureConnectionParserRegistry;
import io.github.dengmeiluan.infra.parser.KafkaConnectionParser;
import io.github.dengmeiluan.infra.parser.MilvusConnectionParser;
import io.github.dengmeiluan.infra.parser.RabbitMqConnectionParser;
import io.github.dengmeiluan.infra.parser.RedisConnectionParser;
import io.github.dengmeiluan.infra.parser.RocketMqConnectionParser;
import io.github.dengmeiluan.infra.parser.ServiceIntegrationConnectionParser;
import io.github.dengmeiluan.infra.registry.InfrastructureProductCapabilityRegistry;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

@Configuration
public class InfrastructureConnectionConfiguration {

    @Bean("infrastructureConfigDocumentDecoder")
    public ConfigDocumentDecoder configDocumentDecoder() {
        return new ConfigDocumentDecoder();
    }

    @Bean
    public InfrastructureSecretClassifier infrastructureSecretClassifier() {
        return new InfrastructureSecretClassifier();
    }

    @Bean
    public InfrastructureTypeDetector infrastructureTypeDetector() {
        return new InfrastructureTypeDetector();
    }

    @Bean
    public Clock infrastructureClock() {
        return Clock.systemUTC();
    }

    @Bean(destroyMethod = "shutdown")
    public ExecutorService infrastructureJobExecutor() {
        return new ThreadPoolExecutor(
                2, 2, 0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(32),
                namedFactory("infra-job-"),
                new ThreadPoolExecutor.CallerRunsPolicy());
    }

    @Bean(name = "infrastructureVerificationExecutor", destroyMethod = "shutdown")
    public ExecutorService infrastructureVerificationExecutor(
            io.github.dengmeiluan.infra.config.InfrastructureModuleProperties properties) {
        int concurrency = properties.getVerification().getMaxConcurrency();
        if (concurrency < 1 || concurrency > 2) {
            throw new IllegalArgumentException(
                    "Infrastructure verification concurrency must be between 1 and 2");
        }
        return new ThreadPoolExecutor(
                concurrency, concurrency, 0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(concurrency * 4),
                namedFactory("infra-verification-"),
                new ThreadPoolExecutor.CallerRunsPolicy());
    }

    private static ThreadFactory namedFactory(String prefix) {
        return Thread.ofVirtual().name(prefix, 0).factory();
    }

    @Bean("infrastructureDatabaseConnectionParser")
    public DatabaseConnectionParser databaseConnectionParser(InfrastructureSecretClassifier classifier) {
        return new DatabaseConnectionParser(classifier);
    }

    @Bean("infrastructureRedisConnectionParser")
    public RedisConnectionParser redisConnectionParser(InfrastructureSecretClassifier classifier) {
        return new RedisConnectionParser(classifier);
    }

    @Bean("infrastructureElasticsearchConnectionParser")
    public ElasticsearchConnectionParser elasticsearchConnectionParser(
            InfrastructureSecretClassifier classifier) {
        return new ElasticsearchConnectionParser(classifier);
    }

    @Bean("infrastructureKafkaConnectionParser")
    public KafkaConnectionParser kafkaConnectionParser(InfrastructureSecretClassifier classifier) {
        return new KafkaConnectionParser(classifier);
    }

    @Bean("infrastructureRocketMqConnectionParser")
    public RocketMqConnectionParser rocketMqConnectionParser(InfrastructureSecretClassifier classifier) {
        return new RocketMqConnectionParser(classifier);
    }

    @Bean("infrastructureRabbitMqConnectionParser")
    public RabbitMqConnectionParser rabbitMqConnectionParser(InfrastructureSecretClassifier classifier) {
        return new RabbitMqConnectionParser(classifier);
    }

    @Bean("infrastructureMilvusConnectionParser")
    public MilvusConnectionParser milvusConnectionParser(
            InfrastructureSecretClassifier classifier) {
        return new MilvusConnectionParser(classifier);
    }

    @Bean("infrastructureServiceIntegrationConnectionParser")
    public ServiceIntegrationConnectionParser serviceIntegrationConnectionParser(
            InfrastructureSecretClassifier classifier) {
        return new ServiceIntegrationConnectionParser(classifier);
    }

    @Bean
    public InfrastructureConnectionParserRegistry infrastructureConnectionParserRegistry(
            List<InfrastructureConnectionParser> parsers) {
        return new InfrastructureConnectionParserRegistry(parsers);
    }

    @Bean
    public InfrastructureConnectionTemplateRegistry infrastructureConnectionTemplateRegistry(
            InfrastructureProductCapabilityRegistry productCapabilityRegistry) {
        List<InfrastructureConnectionTemplateRenderer> renderers = new ArrayList<>();
        renderers.add(new SpringBoot2312PropertiesTemplateRenderer());
        renderers.add(new SpringBoot24ConfigImportTemplateRenderer());
        renderers.add(new NacosCoordinatesTemplateRenderer());
        renderers.add(DeveloperClientTemplateRenderer.jdbcProperties());
        renderers.add(DeveloperClientTemplateRenderer.jdbcYaml());
        renderers.add(DeveloperClientTemplateRenderer.pythonSqlAlchemy());
        renderers.add(DeveloperClientTemplateRenderer.pythonRedis());
        renderers.add(DeveloperClientTemplateRenderer.pythonElasticsearch());
        renderers.add(DeveloperClientTemplateRenderer.pythonKafka());
        renderers.add(DeveloperClientTemplateRenderer.nodeEnv());
        renderers.add(DeveloperClientTemplateRenderer.nodeJson());
        renderers.add(DeveloperClientTemplateRenderer.redisUri());
        renderers.add(DeveloperClientTemplateRenderer.kafkaClientProperties());
        renderers.add(DeveloperClientTemplateRenderer.rocketMqClientProperties());
        renderers.add(DeveloperClientTemplateRenderer.dataGripAssistedCopy());
        renderers.add(DeveloperClientTemplateRenderer.dBeaverAssistedCopy());
        renderers.add(DeveloperClientTemplateRenderer.redisDesktopAssistedCopy());
        renderers.add(DeveloperClientTemplateRenderer.elasticsearchDesktopAssistedCopy());
        renderers.add(DeveloperClientTemplateRenderer.navicatAssistedCopy());
        return new InfrastructureConnectionTemplateRegistry(renderers,
                productCapabilityRegistry);
    }
}
