package com.stonewu.fusion.service.editor;

import com.fasterxml.jackson.databind.JsonNode;

import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.*;

import static com.stonewu.fusion.service.editor.EditorProtocol.invalid;

/** 自包含 GLB 2.0。只接纳内嵌缓冲区和受限的位图，场景不能触发外部下载。 */
final class TrumanGlb {
    private TrumanGlb() {
    }

    private static void require(boolean ok) {
        if (!ok) {
            throw invalid("请检查 GLB 的结构、资源大小和内嵌贴图");
        }
    }

    private static int size(ByteBuffer input, int kind) {
        require(input.remaining() >= 8);
        int length = input.getInt();
        require(input.getInt() == kind && length > 0 && length % 4 == 0 && length <= input.remaining());
        return length;
    }

    // 数量和字节数不是同一单位。交错顶点需按步幅核算最后一个元素占用的空间。
    private static void extent(JsonNode accessor, JsonNode view) {
        var component = accessor.path("componentType");
        require(component.isInt());
        int width = switch (component.intValue()) {
            case 5120, 5121 -> 1;
            case 5122, 5123 -> 2;
            case 5125, 5126 -> 4;
            default -> 0;
        };
        int size = switch (accessor.path("type").asText()) {
            case "SCALAR" -> width;
            case "VEC2" -> 2 * width;
            case "VEC3" -> 3 * width;
            case "VEC4" -> 4 * width;
            case "MAT2" -> 2 * Math.max(4, 2 * width);
            case "MAT3" -> 3 * ((3 * width + 3) / 4 * 4);
            case "MAT4" -> 16 * width;
            default -> 0;
        };
        var offset = accessor.path("byteOffset");
        var stride = view.path("byteStride");
        require(width > 0 && size > 0 && (offset.isMissingNode() || offset.isInt() && offset.intValue() >= 0)
                && (stride.isMissingNode() || stride.isInt() && stride.intValue() >= size && stride.intValue() <= 252
                && stride.intValue() % 4 == 0));
        long start = offset.asInt(0);
        long end = start + (accessor.get("count").intValue() - 1L) * stride.asInt(size) + size;
        require((view.path("byteOffset").asInt(0) + start) % width == 0 && end <= view.get("byteLength").intValue());
    }

    static void inspect(byte[] bytes) {
        var data = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        require(data.remaining() >= 12 && data.getInt() == 0x46546c67 && data.getInt() == 2 && data.getInt() == bytes.length);
        byte[] json = new byte[size(data, 0x4e4f534a)];
        data.get(json);
        var root = TrumanScene.parse(json);
        if (!root.findValues("uri").isEmpty() || root.has("extensionsRequired")) {
            throw invalid("请使用不含外部引用和必需扩展的 GLB 模型");
        }
        int length = size(data, 0x004e4942);
        int declared = root.at("/buffers/0/byteLength").asInt(-1);
        require(length == data.remaining() && declared > 0 && length - declared >= 0 && length - declared <= 3
                && root.at("/asset/version").asText().equals("2.0") && root.path("buffers").size() == 1);
        var views = root.path("bufferViews");
        require(views.isArray() && !views.isEmpty() && views.size() <= 4096);
        for (var view : views) {
            var offset = view.path("byteOffset");
            var count = view.path("byteLength");
            require(view.path("buffer").isInt() && view.get("buffer").intValue() == 0
                    && (offset.isMissingNode() || offset.isInt() && offset.intValue() >= 0)
                    && count.isInt() && count.intValue() > 0 && count.intValue() <= declared - offset.asInt(0));
        }
        var accessors = root.path("accessors");
        require(accessors.isArray() && !accessors.isEmpty() && accessors.size() <= 4096);
        long elements = 0;
        for (var accessor : accessors) {
            var count = accessor.path("count");
            var view = accessor.path("bufferView");
            require(count.isInt() && count.asInt() > 0 && view.isInt() && views.has(view.asInt())
                    && !accessor.has("sparse"));
            extent(accessor, views.get(view.asInt()));
            elements += count.asInt();
        }
        require(elements <= 4000000 && root.path("meshes").isArray() && !root.get("meshes").isEmpty()
                && root.get("meshes").size() <= 512);
        for (var mesh : root.get("meshes")) {
            var primitives = mesh.path("primitives");
            require(primitives.isArray() && !primitives.isEmpty());
            for (var primitive : primitives) {
                var position = primitive.at("/attributes/POSITION");
                require(position.isInt() && accessors.has(position.intValue())
                        && accessors.get(position.intValue()).path("type").asText().equals("VEC3"));
                for (var ref : primitive.get("attributes")) {
                    require(ref.isInt() && accessors.has(ref.intValue()));
                }
                if (primitive.has("indices")) {
                    var index = primitive.get("indices");
                    require(index.isInt() && accessors.has(index.intValue())
                            && accessors.get(index.intValue()).path("type").asText().equals("SCALAR"));
                }
            }
        }
        var nodes = root.path("nodes");
        require(nodes.isArray() && !nodes.isEmpty() && nodes.size() <= 1024);
        int[] parents = new int[nodes.size()];
        Arrays.fill(parents, -1);
        for (int i = 0; i < nodes.size(); i++) {
            var node = nodes.get(i);
            require(!node.has("mesh") || node.get("mesh").isInt() && root.get("meshes").has(node.get("mesh").intValue()));
            require(!node.has("children") || node.get("children").isArray());
            for (var child : node.path("children")) {
                require(child.isInt() && nodes.has(child.asInt()) && parents[child.asInt()] == -1);
                parents[child.asInt()] = i;
            }
        }
        for (int i = 0; i < parents.length; i++) {
            int depth = 0;
            for (int p = i; p >= 0; p = parents[p]) {
                require(++depth <= 96);
            }
        }
        var scenes = root.path("scenes");
        var selected = root.path("scene");
        require(scenes.isArray() && !scenes.isEmpty() && (selected.isMissingNode() || selected.isInt())
                && scenes.has(selected.asInt(0)));
        for (var scene : scenes) {
            var roots = scene.path("nodes");
            require(roots.isArray() && !roots.isEmpty() && roots.size() <= nodes.size());
            var unique = new HashSet<Integer>();
            for (var ref : roots) {
                require(ref.isInt() && nodes.has(ref.intValue()) && parents[ref.intValue()] < 0 && unique.add(ref.intValue()));
            }
        }
        var images = root.path("images");
        require(images.isMissingNode() || images.isArray() && images.size() <= 32);
        long pixels = 0;
        for (var image : images) {
            String mime = image.path("mimeType").asText();
            var ref = image.path("bufferView");
            require(Set.of("image/png", "image/jpeg").contains(mime) && ref.isInt() && views.has(ref.asInt()));
            var view = views.get(ref.asInt());
            int start = data.position() + view.path("byteOffset").asInt(0);
            int count = view.get("byteLength").intValue();
            pixels += imageSize(bytes, start, count, mime);
            require(pixels <= 16777216);
        }
    }

    private static long imageSize(byte[] bytes, int start, int count, String mime) {
        try (var stream = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes, start, count))) {
            var readers = ImageIO.getImageReaders(stream);
            require(readers.hasNext());
            var reader = readers.next();
            try {
                require(mime.equalsIgnoreCase("image/" + reader.getFormatName()));
                reader.setInput(stream, true, true);
                int w = reader.getWidth(0);
                int h = reader.getHeight(0);
                require(w > 0 && h > 0 && w <= 4096 && h <= 4096);
                return (long) w * h;
            } finally {
                reader.dispose();
            }
        } catch (IOException error) {
            throw invalid("GLB 内嵌贴图损坏，请核对原件");
        }
    }
}
