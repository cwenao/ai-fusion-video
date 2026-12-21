package com.stonewu.fusion.service.production;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.editor.MediaIndex;
import com.stonewu.fusion.service.media.MediaIoBoundary;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import static com.stonewu.fusion.service.editor.EditorProtocol.conflict;
import static com.stonewu.fusion.service.editor.EditorProtocol.invalid;

/** 仅在试点实例启动时核对只读安装目录。文件完整、许可核准与推理可执行是三个不同的条件。 */
@Component
@Slf4j
public final class LocalModelCatalog {
    record Weight(String id, String tool, String name, String version, String file, long size, String sha256,
                  String repo, String revision, String inputs, String outputs) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Audit(Weight weight, String fileStatus, String licenseStatus, String licenseSha256) {
    }

    public enum Tool {
        LINE("teed"), MASK("animeFace"), HAND("palmDetection", "handPose"), STEM("demucs"), INPAINT("inpaint"), CAPTION("chi_sim");

        final List<String> weights;

        Tool(String... weights) {
            this.weights = List.of(weights);
        }

        void check(String option) {
            boolean valid = switch (this) {
                case LINE -> Set.of("BLACK", "WHITE").contains(option);
                case MASK -> option.matches("(?:CUTOUT)?[0-6]");
                case HAND -> option.equals("SKELETON");
                case STEM -> Set.of("VOICE", "MUSIC").contains(option);
                case INPAINT -> option.equals("REMOVE");
                case CAPTION -> option.equals("SINGLE");
            };
            if (!valid) {
                throw invalid("请选择工具对应的处理方式");
            }
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Capability(Tool tool, String status, List<Audit> assets, String runtime, String digest) {
    }

    public record Inventory(boolean deflicker, List<Audit> models, List<Capability> tools) {
    }

    private final Inventory inventory;

    // 只接受运维登记的固定文件和端口契约，来源仅作审计，不解析为下载地址。
    static Weight external(String spec, Tool tool) {
        var m = Pattern.compile("([a-zA-Z0-9_./-]{1,128})@([a-zA-Z0-9_.-]{1,80}):([1-9][0-9]{0,8}):([0-9a-f]{64})")
                .matcher(spec);
        if (!m.matches() || Long.parseLong(m.group(3)) > 512L * 1024 * 1024) {
            throw new IllegalArgumentException("请核对本地模型的来源、版本、字节数和 SHA-256");
        }
        if (tool == Tool.CAPTION) {
            return new Weight("chi_sim", "字幕识别", "Tesseract 简体中文", m.group(2), "chi_sim.traineddata",
                    Long.parseLong(m.group(3)), m.group(4), m.group(1), m.group(2),
                    "单行灰度图", "简体中文文本");
        }
        return new Weight("inpaint", "原生蒙版修补", "ONNX Inpaint", m.group(2), "inpaint.onnx",
                Long.parseLong(m.group(3)), m.group(4), m.group(1), m.group(2),
                "image RGB 1×3×512×512 + mask 1×1×512×512", "output RGB 1×3×512×512");
    }

    LocalModelCatalog(CanvasJson json, @Value("${app.editor.pilot-projects:}") Set<Long> pilots,
                      @Value("${video.compose.ffmpeg-path:ffmpeg}") String ffmpeg,
                      @Value("${app.editor.offline-directory:}") String directory,
                      @Value("${app.editor.offline-approvals:}") Set<String> approvals,
                      @Value("${app.editor.offline-enabled:}") Set<String> enabled,
                      @Value("${app.editor.inpaint-weight:}") String inpaint,
                      @Value("${app.editor.caption-weight:}") String caption,
                      OfflineEngine engine, CaptionEngine recognition) throws IOException {
        if (pilots.isEmpty()) {
            inventory = new Inventory(false, List.of(), List.of());
            return;
        }
        MediaIoBoundary.requireOutsideTransaction();
        String manifest = new ClassPathResource("editor-models.json").getContentAsString(StandardCharsets.UTF_8);
        var assets = new ArrayList<>(List.of(json.read(manifest, Weight[].class)));
        for (var entry : Map.of(Tool.INPAINT, inpaint, Tool.CAPTION, caption).entrySet()) {
            if (!entry.getValue().isBlank()) {
                try {
                    assets.add(external(entry.getValue(), entry.getKey()));
                } catch (IllegalArgumentException invalid) {
                    log.warn("模型登记无效，已停用 {}", entry.getKey(), invalid);
                }
            }
        }
        var audit = assets.stream().map(asset -> inspect(asset, directory, approvals)).toList();
        var tools = new ArrayList<Capability>();
        for (var tool : Tool.values()) {
            var weights = tool.weights.stream()
                    .flatMap(id -> audit.stream().filter(a -> a.weight().id().equals(id))).toList();
            if (!enabled.contains(tool.name())) {
                tools.add(new Capability(tool, "DISABLED", weights, null, null));
            } else if (weights.size() != tool.weights.size() || weights.stream().anyMatch(a -> !a.fileStatus().equals("VERIFIED") || !a.licenseStatus().equals("APPROVED"))) {
                tools.add(new Capability(tool, "UNAPPROVED", weights, null, null));
            } else {
                try {
                    String runtime = tool == Tool.CAPTION ? recognition.probe(weights.getFirst()) : engine.probe(weights);
                    String digest = json.hash(Map.of("tool", tool, "weights", weights, "runtime", runtime,
                            "adapter", tool == Tool.CAPTION ? CaptionEngine.ADAPTER : engine.script(), "protocol", 1));
                    tools.add(new Capability(tool, "READY", weights, runtime, digest));
                } catch (IOException error) {
                    log.warn("离线工具未通过启动检查 {}", tool, error);
                    tools.add(new Capability(tool, "UNAVAILABLE", weights, null, null));
                }
            }
        }
        inventory = new Inventory(probe(ffmpeg), audit, List.copyOf(tools));
    }

    Capability require(Tool tool, String digest) {
        return inventory.tools().stream().filter(item -> item.tool() == tool && item.status().equals("READY")
                        && item.digest().equals(digest)).findFirst()
                .orElseThrow(() -> conflict("离线工具不可用或版本已变化，请刷新后核对模型与许可"));
    }

    public Inventory inventory() {
        return inventory;
    }

    static Audit inspect(Weight asset, String directory, Set<String> approvals) {
        if (directory.isBlank()) {
            return new Audit(asset, "UNCONFIGURED", "UNCONFIGURED", null);
        }
        Path root = Path.of(directory);
        Path file = root.resolve(asset.file());
        Path notice = root.resolve(asset.file() + ".license");
        String status;
        try {
            if (Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) {
                status = "MISSING";
            } else if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
                status = "UNREADABLE";
            } else {
                status = Files.size(file) == asset.size() && MediaIndex.hash(file).equals(asset.sha256())
                        ? "VERIFIED" : "MISMATCH";
            }
        } catch (IOException error) {
            log.warn("无法核对离线权重 {}", asset.id(), error);
            status = "UNREADABLE";
        }
        try {
            if (Files.notExists(notice, LinkOption.NOFOLLOW_LINKS)) {
                return new Audit(asset, status, "MISSING", null);
            }
            if (!Files.isRegularFile(notice, LinkOption.NOFOLLOW_LINKS) || Files.size(notice) == 0
                    || Files.size(notice) > 1024 * 1024) {
                return new Audit(asset, status, "UNREADABLE", null);
            }
            String digest = MediaIndex.hash(notice);
            boolean approved = approvals.contains(asset.sha256() + "=" + digest);
            return new Audit(asset, status, approved ? "APPROVED" : "PENDING", digest);
        } catch (IOException error) {
            log.warn("无法核对模型许可 {}", asset.id(), error);
            return new Audit(asset, status, "UNREADABLE", null);
        }
    }

    // 实际编码六帧，避免把只安装 ffprobe、缺滤镜或缺无损编码器的节点列为可用。
    static boolean probe(String ffmpeg) {
        Process process = null;
        try {
            process = new ProcessBuilder(ffmpeg, "-nostdin", "-v", "error", "-xerror", "-f", "lavfi",
                    "-i", "color=s=16x16:r=24:d=0.25", "-vf", "deflicker=size=5:mode=am",
                    "-c:v", "libx264", "-crf", "0", "-f", "null", "-")
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD).start();
            if (process.waitFor(5, TimeUnit.SECONDS) && process.exitValue() == 0) {
                return true;
            }
            log.warn("本机未通过 FFmpeg 去闪烁试运行");
        } catch (IOException error) {
            log.warn("无法启动 FFmpeg 去闪烁试运行", error);
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("已停止离线工具核验", error);
        } finally {
            if (process != null && process.isAlive()) {
                process.destroyForcibly();
            }
        }
        return false;
    }
}
