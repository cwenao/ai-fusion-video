package com.stonewu.fusion.service.generation;

import com.stonewu.fusion.common.BusinessException;

import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** 按提示词中明确的图号排列素材，未指定位置的图按镜头绑定顺序填空。 */
final class StoryboardVideoPrompt {
    private static final Pattern NUMBERED_IMAGE = Pattern.compile("(?:(?i:\\bPicture)\\h+|图片?\\h*)([0-9０-９]+)");
    private static final Pattern CLAUSE_BOUNDARY = Pattern.compile("(?i:<Subject\\h+\\d+>)|[\\r\\n，,。！？!?；;]");
    private static final Pattern IMAGE_AFTER_NAME = Pattern.compile("(?:由|参见|见|(?i:\\bdefined by))\\h*<?\\h*$");
    private static final Pattern NAME_AFTER_IMAGE = Pattern.compile(
            "^>?\\h*(?:提供的|所示的?|中的|里的|内的|的|对应的?|作为|用作|是|为|[:：=])?\\h*[「“<]?");

    enum Origin {
        SCENE, CHARACTER, PROP, STYLE, SHOT
    }

    record Picture(String url, String assetName, String itemName, Origin origin) {
        boolean names(String phrase, boolean preceding) {
            return matches(phrase, assetName, preceding) || matches(phrase, itemName, preceding);
        }

        private static boolean matches(String phrase, String name, boolean preceding) {
            return name != null && !name.isBlank() && (preceding ? phrase.contains(name) : phrase.startsWith(name));
        }
    }

    private StoryboardVideoPrompt() {
    }

    static List<Picture> order(String prompt, List<Picture> pictures) {
        if (prompt == null || !NUMBERED_IMAGE.matcher(prompt).find()) {
            return pictures;
        }
        Map<Integer, Integer> slots = new HashMap<>();
        Set<Integer> assigned = new HashSet<>();
        String previous = "";
        var parts = CLAUSE_BOUNDARY.splitWithDelimiters(prompt, -1);
        for (int index = 0; index < parts.length; index += 2) {
            String clause = parts[index];
            collect(clause, previous, pictures, slots, assigned);
            if (index + 1 < parts.length) {
                String boundary = parts[index + 1];
                previous = boundary.equals("，") || boundary.equals(",") ? clause : "";
            }
        }

        var ordered = new Picture[pictures.size()];
        int next = 0;
        for (int slot = 0; slot < pictures.size(); slot++) {
            Integer index = slots.get(slot);
            if (index == null) {
                while (assigned.contains(next)) {
                    next++;
                }
                index = next++;
            }
            ordered[slot] = pictures.get(index);
        }
        return Arrays.asList(ordered);
    }

    private static void collect(String clause, String previous, List<Picture> pictures,
                                Map<Integer, Integer> slots, Set<Integer> assigned) {
        var tokens = NUMBERED_IMAGE.matcher(clause).results().toList();
        for (int index = 0; index < tokens.size(); index++) {
            var token = tokens.get(index);
            int beforeStart = index == 0 ? 0 : tokens.get(index - 1).end();
            int afterEnd = index + 1 == tokens.size() ? clause.length() : tokens.get(index + 1).start();
            String before = clause.substring(beforeStart, token.start());
            var backwards = IMAGE_AFTER_NAME.matcher(before);
            boolean preceding = backwards.find();
            String phrase;
            if (preceding) {
                String subject = before.substring(0, backwards.start()).strip();
                phrase = subject.isEmpty() && index == 0 ? previous : subject;
            } else {
                phrase = NAME_AFTER_IMAGE.matcher(clause.substring(token.end(), afterEnd)).replaceFirst("");
            }
            int number = parseNumber(token.group(1));
            if (number < 1 || number > pictures.size()) {
                throw invalid(number, "在本次实际参考图中不存在");
            }
            Integer source = identify(phrase, preceding, pictures, number);
            if (source == null) {
                continue;
            }
            Integer existing = slots.putIfAbsent(number - 1, source);
            if (existing != null && !existing.equals(source)) {
                throw invalid(number, "有多个资产定义，请检查图号");
            }
            if (existing == null && !assigned.add(source)) {
                throw invalid(number, "与其他图号指向同一素材，请检查图号");
            }
        }
    }

    private static Integer identify(String phrase, boolean preceding, List<Picture> pictures, int original) {
        Integer slot = null;
        for (int index = 0; index < pictures.size(); index++) {
            if (pictures.get(index).names(phrase, preceding)) {
                if (slot != null) {
                    throw invalid(original, "同时指向多个已绑定资产，请明确图号对应的素材");
                }
                slot = index;
            }
        }
        return slot;
    }

    private static int parseNumber(String token) {
        try {
            return Integer.parseInt(token);
        } catch (NumberFormatException failure) {
            throw new BusinessException(400, "提示词中的参考图编号超出范围");
        }
    }

    private static BusinessException invalid(int number, String reason) {
        return new BusinessException(400, "提示词中的图片 " + number + " " + reason);
    }
}
