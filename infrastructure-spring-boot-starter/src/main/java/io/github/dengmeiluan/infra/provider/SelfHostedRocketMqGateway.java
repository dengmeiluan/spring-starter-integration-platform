package io.github.dengmeiluan.infra.provider;

import java.util.List;

public interface SelfHostedRocketMqGateway {
    List<String> listTopics(String clusterAlias);

    List<String> listConsumerGroups(String clusterAlias);
}
