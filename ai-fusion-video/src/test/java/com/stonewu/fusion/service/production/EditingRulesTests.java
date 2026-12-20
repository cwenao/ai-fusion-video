package com.stonewu.fusion.service.production;

import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.service.production.PixelRepair.Key;
import com.stonewu.fusion.service.production.ProductionProtocol.*;
import com.stonewu.fusion.service.production.ProductionTimelines.*;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EditingRulesTests {
    // 变速以第一帧为起点，奇数帧加速要保留末个偶数下标。转场和签收母版套剪都用播放帧数。
    @Test
    void retimeUsesOutputFramesAndNeverChangesApprovedSourceAudio() {
        var source = new Source("original", 1, "a".repeat(64));
        var original = new Span(source, 6, 11, 12000, 22000, 24, 1, false, null, null);
        var slow = original.retime("HALF");
        var fast = original.retime("DOUBLE");
        assertThat(slow.frames()).isEqualTo(10);
        assertThat(slow.samples()).isEqualTo(20000);
        assertThat(fast.frames()).isEqualTo(3);
        assertThat(fast.samples()).isEqualTo(6000);
        var next = new Span(source, 11, 15, 22000, 30000, 24, 1, false, null, null);
        assertThat(fast.adjacent(next)).isFalse();
        var assembly = new Assembly(new Manifest(null, List.of(), List.of(fast, next), null, null, null),
                List.of(fast, next));
        assertThatThrownBy(() -> PictureEdl.prepare(assembly, null)).hasMessageContaining("母版");
        var master = new Source("master", 1, "c".repeat(64));
        assertThat(PictureEdl.prepare(assembly, master).events()).containsExactly(
                new PictureEdl.Event(master, 0, 3), new PictureEdl.Event(master, 3, 7));
        var withAudio = new Span(source, 6, 11, 12000, 22000, 24, 1, true, null, null);
        assertThatThrownBy(() -> withAudio.retime("DOUBLE")).hasMessageContaining("独立配音");
    }


    @Test
    void subtitleAnchorsCorrectDriftWithoutDroppingLinesOrClippingTheHead() {
        var input = "\uFEFFWEBVTT\r\n\r\ntrain\r\n00:00.500 --> 00:01.500\r\n站台\r\n等我\r\n\r\n"
                + "00:01.500 --> 00:03.000\r\n来了";
        var cues = SubtitleTrack.parse(input, List.of(new SyncPoint(1000, 1200), new SyncPoint(3000, 4200)));
        assertThat(SubtitleTrack.srt(cues)).isEqualTo(
                "1\n00:00:00,450 --> 00:00:01,950\n站台\n等我\n\n2\n00:00:01,950 --> 00:00:04,200\n来了\n\n");
        assertThat(SubtitleTrack.parse(SubtitleTrack.srt(cues), List.of(new SyncPoint(450, 0))).getLast().endMs())
                .isEqualTo(3750);
        assertThatThrownBy(() -> SubtitleTrack.parse(input, List.of(new SyncPoint(501, 0))))
                .hasMessageContaining("超出");
        assertThatThrownBy(() -> SubtitleTrack.parse(input, List.of(new SyncPoint(0, 1), new SyncPoint(20, 1))))
                .hasMessageContaining("第二个锚点");
        assertThatThrownBy(() -> SubtitleTrack.parse(input.replace("00:01.500 -->", "00:01.499 -->"), null))
                .hasMessageContaining("重叠");
    }

    @Test
    void conformUsesTheApprovedPermutationAndKeepsCutsWhenAdjacentFramesShareOneDecodeSpan() {
        var first = new Version("selectionA", 2);
        var second = new Version("selectionB", 1);
        var a = new Clip(1, first, 1, "a");
        var b = new Clip(2, second, 1, "b");
        var clips = List.of(a, b);
        var source = new Source("video", 1, "a".repeat(64));
        var left = new Span(source, 48, 60, 96000, 120000, 24, 1, true, null, null);
        var right = new Span(source, 60, 84, 120000, 168000, 24, 1, true, null, null);
        var parts = Map.of("a", left, "b", right);
        var backwards = List.of(new Clip(1, second, 1, "b"), new Clip(2, first, 1, "a"));
        assertThat(ProductionTimelines.order(clips, parts, backwards)).containsExactly(right, left);
        for (var invalid : List.of(new Clip(2, first, 1, "a"), new Clip(2, second, 2, "b"),
                new Clip(2, new Version("selectionB", 2), 1, "b"))) {
            assertThatThrownBy(() -> ProductionTimelines.order(clips, parts, List.of(a, invalid)))
                    .isInstanceOf(BusinessException.class);
        }
        var timeline = new Timeline(new Version("episode", 1), 0, clips, List.of(), List.of(), "H264_720P_48K", null, null, 1);
        var manifest = new Manifest(timeline, List.of(first, second), List.of(left.through(right)), null, null, null);
        var assembly = new Assembly(manifest, List.of(left, right));
        var request = new Export(new Version("timeline", 3), "b".repeat(64), "CMX_SOURCE");
        var edl = PictureEdl.render(new Delivery(request, manifest, PictureEdl.prepare(assembly, null)));
        assertThat(edl).contains("00:00:02:00 00:00:02:12 01:00:00:00 01:00:00:12",
                "00:00:02:12 00:00:03:12 01:00:00:12 01:00:01:12", "* SELECTION: selectionB V1");
        var master = new Source("master", 3, "c".repeat(64));
        assertThat(PictureEdl.prepare(assembly, master).events()).containsExactly(
                new PictureEdl.Event(master, 0, 12), new PictureEdl.Event(master, 12, 36));
    }

    @Test
    void movingPatchChangesOnlyTheEvenAlignedAreaInAllThreePlanes() {
        var region = new Region(1, 4, 16, List.of("1"), null);
        var keys = List.of(new Key(6, 0, 0), new Key(8, 4, 4));
        var patch = new PixelRepair("PATCH", 4, 4, keys, 4);
        patch.validate(8, 8, 6, 12, region);
        var clean = new byte[96];
        Arrays.fill(clean, (byte) 255);
        var edited = new byte[96];
        patch.apply(edited, 8, 8, 7, clean);
        assertThat(Arrays.copyOfRange(edited, 16, 24)).containsExactly(0, 0, -1, -1, -1, -1, 0, 0);
        for (int offset : List.of(64, 80)) {
            assertThat(Arrays.copyOfRange(edited, offset, offset + 16))
                    .containsExactly(0, 0, 0, 0, 0, -1, -1, 0, 0, -1, -1, 0, 0, 0, 0, 0);
        }
        var mosaic = new PixelRepair("MOSAIC", 4, 4, keys, null);
        mosaic.apply(edited, 8, 8, 11, null);
        assertThat(edited[63]).isEqualTo((byte) 63);
        assertThat(edited[18]).isEqualTo((byte) -1);
        for (int frame : List.of(3, 6, 11, 16)) {
            assertThatThrownBy(() -> new PixelRepair("PATCH", 4, 4, keys, frame).validate(8, 8, 6, 12, region))
                    .hasMessageContaining("干净帧");
        }
        assertThatThrownBy(() -> new PixelRepair("MOSAIC", 4, 4, List.of(new Key(6, 1, 0)), null)
                .validate(8, 8, 6, 12, region)).hasMessageContaining("偶数");
    }
}
