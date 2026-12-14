package com.stonewu.fusion.service.media;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.mapper.media.AssetMediaMapper.LegacyAsset;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.canvas.model.CanvasValueType;
import com.stonewu.fusion.service.media.model.MediaSourceReference;
import com.stonewu.fusion.service.resource.AssetCommandSupport;
import com.stonewu.fusion.service.resource.AssetResourceQueryService;
import com.stonewu.fusion.service.resource.ResourceCommandService;
import com.stonewu.fusion.service.resource.model.ResourceCommandContext;
import com.stonewu.fusion.service.resource.model.ResourcePatchCommand;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.stonewu.fusion.service.canvas.model.CanvasValueType.ASSET;
import static com.stonewu.fusion.service.canvas.model.CanvasValueType.ASSET_ITEM;

/** 只从有权限的业务快照导入历史文件。按资产准备所有对象后，在一个短事务中按版本替换引用。 */
@Component
public class LegacyAssetMediaMigration {
    private final AssetCommandSupport access;
    private final AssetResourceQueryService assets;
    private final MediaSourceImportService imports;
    private final AssetMediaMigration migration;
    private final ResourceCommandService commands;
    private final TransactionTemplate writes;

    public LegacyAssetMediaMigration(AssetCommandSupport access, AssetResourceQueryService assets,
                                     MediaSourceImportService imports, AssetMediaMigration migration,
                                     ResourceCommandService commands, PlatformTransactionManager manager) {
        this.access = access;
        this.assets = assets;
        this.imports = imports;
        this.migration = migration;
        this.commands = commands;
        writes = new TransactionTemplate(manager);
        writes.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    private record Item(long id, int version, ObjectNode patch) {
    }

    public void migrate(LegacyAsset record) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        var actor = new CanvasActor(record.creator(), record.teamId());
        var context = new ResourceCommandContext(actor, "system", null, null, null, null, null);
        access.authorize(ASSET, record.id(), context, false);
        var root = assets.tree(record.id(), actor);
        var imported = new HashMap<String, String>();
        var master = prepare(ASSET, root, context, imported);
        var items = new ArrayList<Item>();
        for (var child : root.withArray("items")) {
            var item = prepare(ASSET_ITEM, (ObjectNode) child, context, imported);
            if (!item.patch().isEmpty()) {
                items.add(item);
            }
        }
        // 子资产修改图片时会自动同步主封面。迁移不能改变用户的手选封面或空封面。
        if (!master.patch().has("coverUrl") && items.stream().anyMatch(item -> item.patch().has("imageUrl"))) {
            master.patch().set("coverUrl", root.get("coverUrl"));
        }
        writes.executeWithoutResult(status -> bind(master, items, context));
    }

    private Item prepare(CanvasValueType type, ObjectNode data, ResourceCommandContext context,
                         Map<String, String> imported) throws IOException {
        long id = data.path("id").longValue();
        int version = data.path("version").intValue();
        ObjectNode patch = data.objectNode();
        for (var field : MediaSourceFields.fields(type).keySet().stream().sorted().toList()) {
            String uri = data.at("/" + field.replace('.', '/')).asText("");
            if (!uri.startsWith("/media/")) {
                continue;
            }
            String reference = imported.get(uri);
            if (reference == null) {
                var source = new MediaSourceReference(type, id, version, field);
                var media = imports.importSource(source, context);
                // 同一版本的来源可能已被其他功能导入到本地。
                migration.migrate(media.id());
                reference = MediaReference.of(media.id());
                imported.put(uri, reference);
            }
            if (field.startsWith("properties.")) {
                patch.withObjectProperty("propertyChanges").put(field.substring("properties.".length()), reference);
            } else {
                patch.put(field, reference);
            }
        }
        return new Item(id, version, patch);
    }

    private void bind(Item master, List<Item> items, ResourceCommandContext context) {
        int parent = master.version();
        for (var child : items) {
            var result = commands.patch(new ResourcePatchCommand(requestId(ASSET_ITEM, child, parent), ASSET_ITEM,
                    child.id(), child.version(), child.patch(), parent), context);
            parent = result.result().path("assetVersion").intValue();
        }
        if (!master.patch().isEmpty()) {
            commands.patch(new ResourcePatchCommand(requestId(ASSET, master, parent), ASSET, master.id(), parent,
                    master.patch()), context);
        }
    }

    private String requestId(CanvasValueType type, Item item, int parentVersion) {
        return "asset-storage:" + type.code() + ":" + item.id() + ":" + item.version() + ":" + parentVersion;
    }
}
