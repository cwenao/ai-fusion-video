package com.stonewu.fusion.integration;

import com.stonewu.fusion.entity.asset.Asset;
import com.stonewu.fusion.service.mcp.McpProjectCredentials;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class AssetBatchDeleteLeaseContractTest extends Wave71aSupport {
    @Test
    void batchDeleteRequiresTheIssuingPrincipalHolderAndLeaseTogether() throws Exception {
        var asset = Asset.builder().projectId(f.project()).userId(owner.getId()).ownerId(owner.getId())
                .ownerType(1).type("prop").name("道具").version(0).build();
        assetMapper.insert(asset);
        var lease = claim("asset", asset.getId());
        var fields = new HashMap<String, Object>();
        fields.put("targets", List.of(Map.of("id", asset.getId().toString(), "expectedVersion", 0)));
        fields.put("kind", "asset");
        fields.put("leaseToken", lease);
        fields.put("requestId", "delete");
        fields.put("holderId", "other");
        assertThat(call("asset_batch_delete", fields).at("/error/code").asText()).isEqualTo("LEASE_CONFLICT");
        fields.put("holderId", "worker");
        assertThat(invoke(issue(McpProjectCredentials.READ_WRITE), "asset_batch_delete", fields)
                .at("/error/code").asText()).isEqualTo("LEASE_CONFLICT");
        var deleted = call("asset_batch_delete", fields);
        assertThat(deleted.path("ok").asBoolean()).as(deleted.path("error").toString()).isTrue();
        assertThat(assetMapper.selectById(asset.getId())).isNull();
    }
}
