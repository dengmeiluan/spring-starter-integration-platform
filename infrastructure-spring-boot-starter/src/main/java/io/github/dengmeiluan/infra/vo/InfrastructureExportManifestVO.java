package io.github.dengmeiluan.infra.vo;

import lombok.Value;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Value
public class InfrastructureExportManifestVO {
    String auditReceiptId;
    String snapshotVersion;
    String selectionDigest;
    List<Item> items;
    Map<String, Integer> counts;

    public InfrastructureExportManifestVO(
            String auditReceiptId,
            String snapshotVersion,
            String selectionDigest,
            List<Item> items,
            Map<String, Integer> counts) {
        this.auditReceiptId = auditReceiptId;
        this.snapshotVersion = snapshotVersion;
        this.selectionDigest = selectionDigest;
        this.items = Collections.unmodifiableList(new ArrayList<>(items));
        this.counts = Collections.unmodifiableMap(new LinkedHashMap<>(counts));
    }

    @Value
    public static class Item {
        String connectionId;
        String environment;
        String productType;
        String status;
        String reasonCode;
        List<String> files;

        public Item(String connectionId,
                    String environment,
                    String productType,
                    String status,
                    String reasonCode,
                    List<String> files) {
            this.connectionId = connectionId;
            this.environment = environment;
            this.productType = productType;
            this.status = status;
            this.reasonCode = reasonCode;
            this.files = Collections.unmodifiableList(new ArrayList<>(files));
        }
    }
}
