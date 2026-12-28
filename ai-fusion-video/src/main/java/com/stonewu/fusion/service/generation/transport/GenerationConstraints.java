package com.stonewu.fusion.service.generation.transport;

import com.stonewu.fusion.common.BusinessException;
import java.util.List;

public final class GenerationConstraints {
    private GenerationConstraints() {
    }

    public static String negative(String configured, String prompt) {
        int index = prompt == null ? -1 : prompt.indexOf("【强制禁止画面】");
        if (index < 0) {
            return configured;
        }
        String required = prompt.substring(index);
        return configured == null || configured.isBlank() ? required : configured + "\n" + required;
    }

    public static String singleImage(String first, List<String> refs) {
        boolean frame = first != null && !first.isBlank();
        if (refs.size() + (frame ? 1 : 0) > 1) {
            throw new BusinessException("当前模型只能传入一张参考图，请更换多图参考模型");
        }
        if (frame) {
            return first;
        }
        return refs.isEmpty() ? null : refs.getFirst();
    }
}
