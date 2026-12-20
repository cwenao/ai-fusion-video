package com.stonewu.fusion.service.editor;

import com.stonewu.fusion.common.BusinessException;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.*;

class TrumanSceneTests {
    private static final String SCENE = """
            {"version":1,"gridVisible":true,"film":{"format":"9:16"},
            "view":{"position":{"x":0,"y":2,"z":8},"target":{"x":0,"y":1,"z":0}},
            "objects":[{"name":"角色","id":"a","asset":{"id":"p","name":"人物","kind":"primitive","shape":"person"},
            "position":{"x":1.25E-3,"y":0,"z":4},"scale":{"x":1,"y":1,"z":1},"color":"#afc0ee",
            "rotation":{"x":10,"y":0,"z":30},"visible":true}],
            "cameras":[{"id":"c","name":"特写","frame":{"position":{"x":0,"y":2,"z":9},
            "target":{"x":0,"y":1,"z":0},"focalLength":55.1},"shots":[{"id":"s","start":0,"end":2,
            "frame":{"position":{"x":0,"y":2,"z":9},"target":{"x":0,"y":1,"z":0},"focalLength":55.1},
            "shake":0.2,"keys":[{"id":"k","at":0.8,"tilt":90,"pan":5,"roll":360,"focal":42}],
            "path":[{"x":0,"y":2,"z":9},{"x":1,"y":2,"z":9}]}]}],
            "life":{"actions":[{"pose":[0.1234567890123456789012,0,1]}]},"weather":{"lighting":{"exposure":0.7123456789012345678}}}
            """;

    // 修改相机默认焦距不能连带修改镜头段，也不能重排或舍入尚未开放编辑的动作和光照字段。
    @Test
    void patchesOnlySelectedNumbers() throws Exception {
        byte[] source = SCENE.getBytes(StandardCharsets.UTF_8);
        TrumanScene.inspect(source);
        var changes = TrumanScene.parse("""
                {"edits":[{"index":0,"axis":"x","value":-2.5},{"index":0,"axis":"focalLength","value":75}]}
                """.getBytes(StandardCharsets.UTF_8));
        assertThat(new String(TrumanScene.export(source, changes), StandardCharsets.UTF_8))
                .isEqualTo(SCENE.replace("1.25E-3", "-2.5").replace("55.1},\"shots\"", "75},\"shots\""));
        assertThat(new String(TrumanScene.export(source, TrumanScene.parse("{\"edits\":[]}".getBytes(StandardCharsets.UTF_8))), StandardCharsets.UTF_8))
                .isEqualTo(SCENE);
    }

    private static byte[] export(String scene, String motion) throws Exception {
        var pack = TrumanScene.parse(("{\"edits\":[],\"motion\":" + motion + "}").getBytes(StandardCharsets.UTF_8));
        return TrumanScene.export(scene.getBytes(StandardCharsets.UTF_8), pack);
    }

    // 多轨运动在同一修订生效，逐点事件、显式片段和带高精度的相邻字段必须各自保留。
    @Test
    void exportsMotionWithoutRewritingTheSource() throws Exception {
        String scene = SCENE.replace("\"actions\":", """
                "tracks":[{"points":[[1,2,3],[4,5,6]],"events":[{"motion":{"keyframes":[
                {"rotations":{"rightUpperArm":[0,0,15]}}]}}]},
                {"clips":[{"kind":"move","points":[[1,2,3],[4,5,6]]}]},
                {"clips":[{"kind":"transform","keyframes":[{"scale":[1,1,1]}]}]}],"actions":
                """);
        String edits = """
                {"/cameras/0/shots/0/keys/0/roll":-45,"/cameras/0/shots/0/path/1/y":3.5,
                 "/life/tracks/0/points/1/2":1,"/life/tracks/1/clips/0/points/0/1":8,
                 "/life/tracks/0/events/0/motion/keyframes/0/rotations/rightUpperArm/2":-40,
                 "/life/tracks/2/clips/0/keyframes/0/scale/1":0.7,
                 "/weather/lighting/sunElevation":45,"/weather/lighting/sunIntensity":1.5}
                """;
        var output = export(scene, edits);
        TrumanScene.inspect(output);
        assertThat(new String(output, StandardCharsets.UTF_8)).isEqualTo(scene.replace("\"roll\":360", "\"roll\":-45")
                .replace("\"x\":1,\"y\":2,\"z\":9", "\"x\":1,\"y\":3.5,\"z\":9")
                .replace("[4,5,6]],\"events\"", "[4,5,1]],\"events\"")
                .replace("[1,2,3],[4,5,6]", "[1,8,3],[4,5,6]")
                .replace("[0,0,15]", "[0,0,-40]").replace("[1,1,1]", "[1,0.7,1]")
                .replace("5678}", "5678,\"sunElevation\":45,\"sunIntensity\":1.5}"));
    }

    // 原件可能省略运动字段或显式写空关键帧，二者均可为静态镜头添加运镜。
    @Test
    void addsChannelsOnlyWhereAbsent() throws Exception {
        var source = SCENE.substring(0, SCENE.indexOf("\"shake\"")) + "\"note\":\"近景\"}]}]}";
        String edit = """
                {"/cameras/0/shots/0/path":[{"x":1,"y":2,"z":3},{"x":1,"y":2,"z":2}],
                 "/cameras/0/shots/0/keys":[{"id":"头","at":0,"pan":0,"tilt":0,"roll":0,"focal":26},
                 {"id":"尾","at":1,"pan":35,"tilt":0,"roll":0,"focal":52}],"/cameras/0/shots/0/shake":0.45}
                """;
        for (var original : List.of(source, source.replace("\"note\":", "\"keys\":[ ],\"note\":"))) {
            var shot = TrumanScene.inspect(export(original, edit)).at("/cameras/0/shots/0");
            assertThat(shot.at("/path/1/z").intValue()).isEqualTo(2);
            assertThat(shot.at("/keys/1/id").textValue()).isEqualTo("尾");
            assertThat(shot.get("note").textValue()).isEqualTo("近景");
            assertThat(shot.get("shake").doubleValue()).isEqualTo(0.45);
            assertThatThrownBy(() -> export(original, edit.replace("\"at\":1", "\"at\":0")))
                    .isInstanceOf(BusinessException.class);
        }
        assertThatThrownBy(() -> export(SCENE, edit)).isInstanceOf(BusinessException.class);
    }

    // 改完路径仍需能重开演绎。闭合标志不能吞掉末点事件，零长度走位不能让道具失去触发源。
    @Test
    void keepsWalkEventsAndTriggeredObjectsReachable() throws Exception {
        String scene = """
                {"life":{"tracks":[{"id":"actor","points":[[0,0,0],[2,0,0],[4,0,0]]},
                    {"clips":[{"kind":"transform","trigger":{"trackId":"actor","clipId":"move1"}}]}]}}
                """;
        assertThatThrownBy(() -> export(scene, "{\"/life/tracks/0/points/1/0\":0}")).hasMessageContaining("道具");
        assertThatThrownBy(() -> export(scene, "{\"/life/tracks/0/points/2/0\":0}")).hasMessageContaining("闭合");
        assertThat(TrumanScene.parse(export(scene, "{\"/life/tracks/0/points/1/0\":3}"))
                .at("/life/tracks/0/points/1/0").intValue()).isEqualTo(3);
    }

    // 不能借运动通道篡改身份、时间、模型路径或将相机移至注视点。
    @Test
    void rejectsEditsOutsideTheSelectedChannel() {
        for (var name : List.of("/cameras/0/shots/0/end", "/objects/0/asset/path", "/cameras/0/id",
                "/cameras/0/shots/0/path/2/z", "/cameras/0/shots/0/keys/0/at", "/cameras/0/shots/0/keys/0/focal",
                "/cameras/0/shots/0/shake", "/cameras/00/shots/0/shake", "/cameras/9/shots/0/shake",
                "/weather/lighting/sunIntensity", "/life/actions/0/pose/0")) {
            assertThatThrownBy(() -> export(SCENE, "{\"" + name + "\":-1}")).isInstanceOf(BusinessException.class);
        }
        assertThatThrownBy(() -> export(SCENE, """
                {"/cameras/0/frame/position/y":1,"/cameras/0/frame/target/z":9}
                """)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> export(SCENE, "{\"/cameras/0/shots/0/shake\":\"0.5\"}"))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void rejectsForeignPathsDuplicateKeysAndUnsupportedVersions() {
        String model = SCENE.replace("\"kind\":\"primitive\",\"shape\":\"person\"", "\"kind\":\"model\",\"path\":\"assets/a.glb\"");
        for (String invalid : List.of(model.replace("assets/a.glb", "assets/../a.glb"),
                model.replace("assets/a.glb", "https://invalid.example/a.glb"),
                SCENE.replace("\"version\":1", "\"version\":1,\"version\":1"),
                SCENE.replace("\"version\":1", "\"version\":2"), SCENE.replace("9:16", "bad"))) {
            assertThatThrownBy(() -> TrumanScene.inspect(invalid.getBytes(StandardCharsets.UTF_8)))
                    .isInstanceOf(BusinessException.class);
        }
    }

    // 播放前拦截轨迹缺点、非法焦段、越界时间及不可计算的旋转参数。
    @Test
    void rejectsUnplayableCameraPaths() {
        for (String invalid : List.of(SCENE.replace("{\"x\":1,\"y\":2,\"z\":9}", "{}"),
                SCENE.replace("\"at\":0.8", "\"at\":1.1"),
                SCENE.replace("\"focal\":42", "\"focal\":0"),
                SCENE.replace("\"roll\":360", "\"roll\":null"),
                SCENE.replace("\"shake\":0.2", "\"shake\":1.2"),
                SCENE.replace("\"end\":2", "\"end\":0.1"))) {
            assertThatThrownBy(() -> TrumanScene.inspect(invalid.getBytes(StandardCharsets.UTF_8)))
                    .isInstanceOf(BusinessException.class);
        }
    }

    // 即使 GLB 文件本身已通过摘要检查，外置贴图、假 PNG 和截断的缓冲区仍须拒绝。
    @Test
    void selfContainedGlbOnly() {
        var valid = TrumanModelFixture.glb("", 3);
        TrumanGlb.inspect(valid);
        for (byte[] invalid : List.of(TrumanModelFixture.glb("", 4),
                TrumanModelFixture.glb("{\"uri\":\"https://invalid.example/a.png\"}", 3),
                TrumanModelFixture.glb("{\"bufferView\":0,\"mimeType\":\"image/png\"}", 3), new byte[4],
                ByteBuffer.wrap(valid.clone()).order(ByteOrder.LITTLE_ENDIAN).putInt(12, Integer.MAX_VALUE).array())) {
            assertThatThrownBy(() -> TrumanGlb.inspect(invalid)).isInstanceOf(BusinessException.class);
        }
    }
}
