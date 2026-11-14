package io.github.dengmeiluan.infra.scanner;

import lombok.Value;

@Value
public class InfrastructureScanProgress {
    String stage;
    String status;
    int processedResources;
    int totalResources;
}
