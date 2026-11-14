package io.github.dengmeiluan.infra.provider;

import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.provider.model.CloudInfrastructureInstance;
import io.github.dengmeiluan.infra.provider.model.CloudNamedResource;

import java.util.List;
import java.util.Optional;

public interface AliyunCloudInventoryGateway {
    List<CloudInfrastructureInstance> listInstances(
            String environment, String regionId, InfrastructureProductType productType);

    Optional<CloudInfrastructureInstance> findInstance(
            String environment, String regionId,
            InfrastructureProductType productType, String instanceId);

    List<CloudNamedResource> listKafkaTopics(
            String environment, String regionId, String instanceId);

    List<CloudNamedResource> listKafkaConsumerGroups(
            String environment, String regionId, String instanceId);

    Optional<CloudNamedResource> findKafkaTopic(
            String environment, String regionId, String instanceId, String topicName);

    Optional<CloudNamedResource> findKafkaConsumerGroup(
            String environment, String regionId, String instanceId, String groupName);

    List<CloudNamedResource> listRocketMqTopics(
            String environment, String regionId, String instanceId);

    List<CloudNamedResource> listRocketMqConsumerGroups(
            String environment, String regionId, String instanceId);

    Optional<CloudNamedResource> findRocketMqTopic(
            String environment, String regionId, String instanceId, String topicName);

    Optional<CloudNamedResource> findRocketMqConsumerGroup(
            String environment, String regionId, String instanceId, String groupName);
}
