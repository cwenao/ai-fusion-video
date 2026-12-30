package com.stonewu.fusion.service.supervision;

import java.util.regex.Pattern;

public final class OverrideRedaction {
    private static final Pattern PRIVATE = Pattern.compile("(?i)(?:grant-[0-9a-f]{32}|b?ovr-[0-9a-f-]{32,36}|x-fusion-override-token)");

    private OverrideRedaction() {
    }

    public static String clean(String input) {
        return input == null ? null : PRIVATE.matcher(input).replaceAll("[已脱敏]");
    }
}
