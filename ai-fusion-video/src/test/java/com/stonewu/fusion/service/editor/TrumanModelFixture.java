package com.stonewu.fusion.service.editor;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

public final class TrumanModelFixture {
    private TrumanModelFixture() {
    }

    public static byte[] glb(String image, int vertexCount) {
        String content = """
                {"asset":{"version":"2.0"},"buffers":[{"byteLength":36}],"bufferViews":[{"buffer":0,"byteLength":36}],
                "accessors":[{"bufferView":0,"count":%d,"componentType":5126,"type":"VEC3"}],
                "meshes":[{"primitives":[{"attributes":{"POSITION":0}}]}],"nodes":[{"mesh":0}],
                "scenes":[{"nodes":[0]}],"images":[%s]}
                """.formatted(vertexCount, image);
        byte[] json = (content + " ".repeat((4 - content.length() % 4) % 4)).getBytes(StandardCharsets.UTF_8);
        var buffer = ByteBuffer.allocate(28 + json.length + 36).order(ByteOrder.LITTLE_ENDIAN);
        return buffer.putInt(0x46546c67).putInt(2).putInt(buffer.capacity()).putInt(json.length).putInt(0x4e4f534a)
                .put(json).putInt(36).putInt(0x004e4942)
                .putFloat(0).putFloat(0).putFloat(0)
                .putFloat(1).putFloat(0).putFloat(0)
                .putFloat(0).putFloat(1).putFloat(0).array();
    }
}
