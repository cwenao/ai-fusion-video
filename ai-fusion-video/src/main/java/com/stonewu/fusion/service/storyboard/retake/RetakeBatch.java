package com.stonewu.fusion.service.storyboard.retake;

import com.fasterxml.jackson.databind.JsonNode;
import com.stonewu.fusion.common.BusinessException;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import static com.stonewu.fusion.service.storyboard.retake.RetakeTimeline.*;

/** 先确定整批不可取样的画面，再为每个实际镜头选衔接帧。 */
record RetakeBatch(List<Part> parts, List<Range> excluded) {
    record Part(Range target, JsonNode input) {
    }

    static RetakeBatch from(RetakeDraft draft, JsonNode input) {
        var parts = new ArrayList<Part>();
        Iterable<JsonNode> segments = input.has("segments") ? input.get("segments") : List.of(input);
        for (var segment : segments) {
            var selection = RetakeGeneration.range(segment.get("target"));
            for (var target : split(draft.work, draft.cuts, selection)) {
                parts.add(new Part(target, segment));
            }
            if (parts.size() > RetakeOperation.MAX_PARTS) {
                throw new BusinessException("按切点拆分后超过 " + RetakeOperation.MAX_PARTS + " 段，请分批补拍");
            }
        }
        parts.sort(Comparator.comparingInt(part -> part.target.start()));
        var excluded = new ArrayList<Range>();
        draft.edits.forEach(edit -> excluded.add(edit.target()));
        int cursor = draft.work.start();
        for (var part : parts) {
            var target = part.target;
            if (target.start() < cursor) {
                throw new BusinessException("第 " + target.start() + " 帧与其他补拍区间重叠，请调整边界");
            }
            for (var edit : draft.edits) {
                var used = edit.target();
                if (!used.equals(target) && used.start() < target.end() && target.start() < used.end()) {
                    throw new BusinessException("选区与已有修订重叠，请调整边界");
                }
            }
            excluded.add(target);
            cursor = target.end();
        }
        return new RetakeBatch(parts, excluded);
    }

    List<Integer> guides(RetakeDraft draft, Part part) {
        var target = part.target;
        String choice = part.input.get("guides").textValue();
        var frames = new ArrayList<Integer>();
        if ((choice.equals("both") || choice.equals("before")) && target.start() > draft.work.start()
                && !draft.cuts.contains(target.start()) && usable(target.start() - 1)) {
            frames.add(target.start() - 1);
        }
        if ((choice.equals("both") || choice.equals("after")) && target.end() < draft.work.end()
                && !draft.cuts.contains(target.end()) && usable(target.end())) {
            frames.add(target.end());
        }
        return frames;
    }

    private boolean usable(int frame) {
        return excluded.stream().noneMatch(span -> span.start() <= frame && frame < span.end());
    }
}
