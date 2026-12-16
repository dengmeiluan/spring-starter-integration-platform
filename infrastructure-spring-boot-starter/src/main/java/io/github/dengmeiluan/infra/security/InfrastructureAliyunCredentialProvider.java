package io.github.dengmeiluan.infra.security;

public interface InfrastructureAliyunCredentialProvider {

    com.aliyun.credentials.Client create(AliyunCredentialDomain domain);
}
