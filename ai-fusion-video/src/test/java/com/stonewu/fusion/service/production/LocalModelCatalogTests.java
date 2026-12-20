package com.stonewu.fusion.service.production;

import com.stonewu.fusion.service.production.LocalModelCatalog.Tool;
import com.stonewu.fusion.service.production.PixelRepair.Key;
import com.stonewu.fusion.service.production.ProductionProtocol.Version;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.exc.MismatchedInputException;
import com.stonewu.fusion.service.editor.MediaIndex;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.util.List;
import java.util.Random;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LocalModelCatalogTests {
    @Test
    void approvalCannotBeTransferredToAnotherToolOrArbitraryFile() {
        var spec = "team/weights@a31:2048:" + "b".repeat(64);
        var language = LocalModelCatalog.external(spec, Tool.CAPTION);
        assertThat(language.file()).isEqualTo("chi_sim.traineddata");
        assertThatThrownBy(() -> LocalModelCatalog.external(spec.replace("2048", "536870913"), Tool.INPAINT))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> LocalModelCatalog.external("team@dev:500:latest", Tool.INPAINT))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Tool.STEM.check("REMOVE")).hasMessageContaining("处理方式");
        assertThatThrownBy(() -> Tool.MASK.check("7")).hasMessageContaining("处理方式");
        Tool.MASK.check("CUTOUT6");
        assertThatThrownBy(() -> Tool.MASK.check("CUTOUT17")).hasMessageContaining("处理方式");
    }

    private RegionTracking.Suggestion track(byte[] frames, List<Key> anchors) throws IOException {
        var input = new RegionTracking.Request(new Version("cuts", 1), "A", 10, 13, 16, 16, anchors, null);
        try (var data = new DataInputStream(new ByteArrayInputStream(frames))) {
            return RegionTracking.estimate(input, 64, 64, data, () -> {
            });
        }
    }

    // 片段从非零帧开始。位置压缩须保留人工锚点，纯色或丢失目标时不能提交猜测的轨迹。
    @Test
    void trackerKeepsManualAnchorsAndStopsOnUncertainFrames() throws IOException {
        var pixels = new byte[64 * 64 * 3];
        var first = new Key(10, 16, 16);
        assertThat(track(pixels, List.of(first))).isEqualTo(new RegionTracking.Suggestion("UNCERTAIN", 11, List.of()));
        var pattern = new byte[256];
        new Random(15).nextBytes(pattern);
        for (int i = 0; i < 3; i++) {
            for (int row = 0; row < 16; row++) {
                System.arraycopy(pattern, row * 16, pixels, i * 4096 + (16 + 2 * i + row) * 64 + 16 + i * 6, 16);
            }
        }
        var middle = new Key(11, 22, 18);
        var last = new Key(12, 28, 20);
        assertThat(track(pixels, List.of(first)).keys()).containsExactly(first, last);
        assertThat(track(pixels, List.of(first, middle)).keys()).containsExactly(first, middle, last);
        assertThatThrownBy(() -> track(new byte[4096], List.of(first))).isInstanceOf(IOException.class);
    }


    // 本机找不到视频工具时基础编辑仍可启动，不能将去闪烁列为可用。
    @Test
    void missingVideoToolDoesNotBlockTheCatalog(@TempDir Path root) {
        assertThat(LocalModelCatalog.probe(root.resolve("missing").toString())).isFalse();
    }

    @Test
    void fractionalFrameNumbersMustNotBeSilentlyRoundedIntoARepair() {
        var mapper = new ObjectMapper();
        for (String field : Set.of("deflickerFrames", "start", "end", "sourceStart")) {
            var body = mapper.createObjectNode().put(field, 12.5);
            assertThatThrownBy(() -> mapper.treeToValue(body, TakeRepairs.Replace.class))
                    .isInstanceOf(MismatchedInputException.class).hasMessageContaining("整数帧号");
        }
    }

    // 审批只对指定权重和许可文件的组合有效。同名同大小替换、软链接和许可变更均须重新检查。
    @Test
    void bindsApprovalToBothFilesAndRejectsSubstitutions(@TempDir Path root) throws IOException {
        Path model = root.resolve("test.onnx");
        Path license = root.resolve("test.onnx.license");
        Files.writeString(model, "sample");
        String digest = MediaIndex.hash(model);
        var asset = new LocalModelCatalog.Weight("id", "测试", "test", "1", "test.onnx", 6, digest,
                "test", "v1", "1×3", "1×1");
        String dir = root.toString();
        assertThat(LocalModelCatalog.inspect(asset, dir, Set.of()).licenseStatus()).isEqualTo("MISSING");
        Files.writeString(license, "approved");
        var approvals = Set.of(digest + "=" + MediaIndex.hash(license));
        var approved = LocalModelCatalog.inspect(asset, dir, approvals);
        assertThat(approved.licenseStatus()).isEqualTo("APPROVED");
        assertThat(approved.fileStatus()).isEqualTo("VERIFIED");
        Files.writeString(model, "change");
        assertThat(LocalModelCatalog.inspect(asset, dir, approvals).fileStatus()).isEqualTo("MISMATCH");
        Files.writeString(license, "revised");
        assertThat(LocalModelCatalog.inspect(asset, dir, approvals).licenseStatus()).isEqualTo("PENDING");
        Files.delete(model);
        assertThat(LocalModelCatalog.inspect(asset, dir, approvals).fileStatus()).isEqualTo("MISSING");
        Files.createSymbolicLink(model, license);
        assertThat(LocalModelCatalog.inspect(asset, dir, approvals).fileStatus()).isEqualTo("UNREADABLE");
    }
}
