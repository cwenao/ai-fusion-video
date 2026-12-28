package com.stonewu.fusion.service.supervision;

import java.util.ArrayList;
import java.util.List;

public record ModalityCheckPlan(List<Item> items, String dialogue) {
    public record Item(String code, String modality, String reason) {
        public boolean required() {
            return reason == null;
        }
    }

    public static ModalityCheckPlan plan(boolean video, boolean audio, String dialogue) {
        boolean spoken = dialogue != null && !dialogue.isBlank();
        String skipped = spoken ? null : !video ? "STILL_IMAGE" : !audio ? "SILENT_CLIP" : null;
        var items = new ArrayList<Item>();
        items.add(new Item("VISUAL", "VIDEO", null));
        items.add(new Item("AUDIO", "AUDIO", skipped));
        items.add(new Item("TRANSCRIPTION", "AUDIO", skipped));
        items.add(new Item("TIMBRE", "AUDIO", skipped));
        items.add(new Item("LIPSYNC", "VIDEO_AUDIO", skipped));
        items.add(new Item("VOCAL_DYNAMICS", "AUDIO", skipped));
        items.add(new Item("SUBTITLE", "VIDEO", video ? null : "STILL_IMAGE"));
        return new ModalityCheckPlan(List.copyOf(items), dialogue);
    }

    public List<String> required() {
        return items.stream().filter(Item::required).map(Item::code).toList();
    }
}
