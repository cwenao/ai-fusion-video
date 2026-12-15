package com.stonewu.fusion.service.storyboard.retake;

import com.stonewu.fusion.common.BusinessException;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

public final class RetakeTimeline {
    private RetakeTimeline() {
    }

    public record Range(int start, int end) {
        public Range {
            if (start < 0 || end <= start) {
                throw new BusinessException("请设置有效的入点和出点，出点不包含在选区内");
            }
        }

        int length() {
            return end - start;
        }

        void within(Range outer) {
            if (start < outer.start || end > outer.end) {
                throw new BusinessException("选区超出可用帧范围");
            }
        }
    }

    public record Rate(int numerator, int denominator) {
        public Rate {
            if (numerator <= 0 || denominator <= 0) {
                throw new BusinessException("无法确定素材帧率，请使用固定帧率原件");
            }
        }

        long ticks(int frames, int timescale) {
            long units = Math.multiplyExact((long) frames * denominator, timescale);
            if (units % numerator != 0) {
                throw new BusinessException("原声采样点与工作区间无法精确对齐，请调整边界");
            }
            return units / numerator;
        }

        int seconds(int frames) {
            return Math.toIntExact(Math.ceilDiv((long) frames * denominator, numerator));
        }
    }

    public record Audio(String codec, int timescale, long start, long duration) {
    }

    public record Format(int width, int height, String pixels, String aspect, String range, String space,
                         String primaries, String transfer, Rate rate) {
    }

    public record Index(Format format, int frames, int timescale, Audio audio) {
        void compatible(Index other) {
            if (!format.equals(other.format)) {
                throw new BusinessException("候选尺寸、画幅、像素格式、色彩或帧率与底片不符，请换用对齐好的素材");
            }
        }

        void validateWork(Range work) {
            work.within(new Range(0, frames));
            if (audio != null) {
                long start = format.rate.ticks(work.start, audio.timescale);
                long end = format.rate.ticks(work.end, audio.timescale);
                if (!"aac".equals(audio.codec) || audio.start != 0 || audio.duration < end
                        || work.end == frames && audio.duration != end) {
                    throw new BusinessException("原声起点、长度或编码无法与画面对齐，请检查 AAC 原声和工作区间");
                }
                if (start != 0) {
                    throw new BusinessException("带原声的底片须从第 0 帧开始，以保留音频起始包");
                }
            }
        }
    }

    public record Edit(String candidateId, Range target, int inFrame) {
    }

    record Piece(String source, int start, int end) {
    }

    static List<Integer> cuts(Range work, List<Integer> cuts) {
        int last = work.start;
        for (int cut : cuts) {
            if (cut <= last || cut >= work.end) {
                throw new BusinessException("实际切点须在工作区间内递增，不能重复或包含首尾边界");
            }
            last = cut;
        }
        return List.copyOf(cuts);
    }

    static List<Range> split(Range work, List<Integer> cuts, Range selected) {
        selected.within(work);
        var pieces = new ArrayList<Range>();
        int start = selected.start;
        for (int cut : cuts) {
            if (cut > start && cut < selected.end) {
                pieces.add(new Range(start, cut));
                start = cut;
            }
        }
        pieces.add(new Range(start, selected.end));
        return pieces;
    }

    // 底片和候选均按原件帧号取样，拼接列表不含中间转码结果。
    static List<Piece> layout(String base, Range work, List<Integer> cuts, List<Edit> edits,
                              Map<String, Integer> lengths) {
        var ordered = edits.stream().sorted(Comparator.comparingInt(e -> e.target.start)).toList();
        var pieces = new ArrayList<Piece>();
        int cursor = work.start;
        for (var edit : ordered) {
            var target = edit.target;
            if (split(work, cuts, target).size() != 1) {
                throw new BusinessException("选区跨越实际切点，请按镜头拆分后分别选择候选");
            }
            if (target.start < cursor) {
                throw new BusinessException("修订区间重叠，请调整入点或出点");
            }
            Integer frames = lengths.get(edit.candidateId);
            if (frames == null || edit.inFrame < 0 || edit.inFrame > frames - target.length()) {
                throw new BusinessException("候选不可用或剩余帧数不足，请前移素材入点或更换候选");
            }
            if (cursor < target.start) {
                pieces.add(new Piece(base, cursor, target.start));
            }
            pieces.add(new Piece(edit.candidateId, edit.inFrame, edit.inFrame + target.length()));
            cursor = target.end;
        }
        if (cursor < work.end) {
            pieces.add(new Piece(base, cursor, work.end));
        }
        return pieces;
    }
}
