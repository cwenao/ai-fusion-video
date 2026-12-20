package com.stonewu.fusion.service.production;

import com.stonewu.fusion.service.production.ProductionProtocol.Source;
import com.stonewu.fusion.service.production.ProductionTimelines.Assembly;
import com.stonewu.fusion.service.production.ProductionTimelines.Delivery;

import java.util.*;

import static com.stonewu.fusion.service.editor.EditorProtocol.invalid;

/**
 * 参考 Toonflow shotList.ts 的 CMX 3600 画面事件。原片时间码从首帧起算，记录时间码从一小时起算。
 * 片段按未合并的签署顺序处理，不能用减少重复解码后的连续区间代替剪辑点。
 */
final class PictureEdl {
    private PictureEdl() {
    }

    record Event(Source media, int inFrame, int outFrame) {
    }

    record Listing(int rate, Source master, List<Event> events) {
    }

    static Listing prepare(Assembly assembly, Source master) {
        var first = assembly.edits().getFirst();
        int rate = first.fpsNum() / first.fpsDen();
        if (rate * first.fpsDen() != first.fpsNum() || !Set.of(24, 25, 30).contains(rate)) {
            throw invalid("画面剪辑表仅支持每秒 24、25 或 30 帧的整数帧率");
        }
        if (master == null && (assembly.manifest().fades() != null && !assembly.manifest().fades().isEmpty()
                || assembly.edits().stream().anyMatch(item -> item.still() != null || item.speed() != null))) {
            throw invalid("静帧、转场或变速请使用签收母版套剪");
        }
        var events = new ArrayList<Event>();
        int position = 0;
        for (var edit : assembly.edits()) {
            int end = Math.addExact(position, edit.frames());
            var event = master == null ? new Event(edit.source(), edit.start(), edit.end())
                    : new Event(master, position, end);
            if (event.outFrame() >= 24 * 3600 * rate || end >= 23 * 3600 * rate) {
                throw invalid("画面剪辑表时码不能跨日");
            }
            events.add(event);
            position = end;
        }
        return new Listing(rate, master, events);
    }

    private static String time(int frame, int fps) {
        int seconds = frame / fps;
        return String.format(Locale.ROOT, "%02d:%02d:%02d:%02d", seconds / 3600, seconds / 60 % 60,
                seconds % 60, frame % fps);
    }

    static String render(Delivery delivery) {
        var list = delivery.listing();
        var lines = new ArrayList<String>();
        lines.add("TITLE: FUSION " + delivery.request().format() + " V" + delivery.request().timeline().version());
        lines.add("FCM: NON-DROP FRAME");
        lines.add("");
        int rate = list.rate();
        int record = 3600 * rate;
        var reels = new LinkedHashMap<Source, String>();
        for (int i = 0; i < list.events().size(); i++) {
            var event = list.events().get(i);
            var clip = delivery.manifest().input().videoSequence().get(i);
            var source = event.media();
            var reel = reels.computeIfAbsent(source, key -> String.format(Locale.ROOT, "R%07d", reels.size() + 1));
            int end = record + event.outFrame() - event.inFrame();
            lines.add(String.format(Locale.ROOT, "%03d  %s V     C        %s %s %s %s", i + 1, reel,
                    time(event.inFrame(), rate), time(event.outFrame(), rate), time(record, rate), time(end, rate)));
            lines.add("* FROM CLIP NAME: " + source.mediaId());
            lines.add("* SOURCE VERSION: " + source.mediaVersion() + " SHA256 " + source.sha256());
            lines.add("* LOC: " + time(record, rate) + " YELLOW  " + clip.regionId());
            lines.add("* SELECTION: " + clip.selection().id() + " V" + clip.selection().version());
            lines.add("");
            record = end;
        }
        lines.add("* PICTURE ONLY: " + rate + " FPS");
        lines.add("* MANIFEST SHA256: " + delivery.request().manifestDigest());
        return String.join("\r\n", lines) + "\r\n";
    }
}
