package com.stonewu.fusion.ops;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.regex.Pattern;

@Component
public final class OpsRedactor {
    private static final String MASK = "[已脱敏]";
    private static final String KEYS = "api[-_]?key|x-api-key|secret(?:[-_]?key)?|app[-_]?secret|password|passwd|pwd"
            + "|(?:access[-_]?|refresh[-_]?)?token|signature|sig|access[-_]?key(?:[-_]?id)?|authorization"
            + "|private[-_]?key|master[-_]?key|otp|x-amz-(?:signature|credential|security-token)";
    private static final String OTP = "验证码|校验码|动态码|\\botp\\b(?:[ _-]+code)?|verification[ _-]+code|verify[ _-]+code"
            + "|sms[ _-]+code|captcha";
    private static final String SEPARATOR = "[\\s\"'：:=,，\\-【\\[（(]*+";
    private static final String CODE = "(?=[a-z0-9]{0,11}[0-9])[a-z0-9]{4,12}(?![a-z0-9])";
    private static final List<Pattern> SECRETS = List.of(
            sensitive("ovr-[0-9a-f]{32}|x-fusion-override-token"),
            sensitive("\\b(?:Bearer|Basic)\\s+[^\\s\"',;<>]+"),
            sensitive("://[^\\s/?#@]+@"),
            sensitive("[?&](?:" + KEYS + "|key|code)=[^\\s&#\"']*"),
            sensitive("(?<![a-z0-9_])(?:\"|')?(?:" + KEYS + ")(?:\"|')?\\s*[:=]\\s*"
                    + "(?:\"[^\"\\\\]*+(?:\\\\.[^\"\\\\]*+)*+\"|'[^']*+'|[^\\s,;&}\\]]+)"),
            sensitive("(?:eyJ[\\w-]+\\.[\\w-]+(?:\\.[\\w-]*)?|enc:v1:[^\\s,;\"'<>]+"
                    + "|(?<![a-z0-9])(?:sk-|AIza|AKIA|ASIA|LTAI|ghp_|github_pat_|xox[bp]-)[a-z0-9_./+=-]+)"),
            sensitive("(?:" + OTP + ")" + SEPARATOR + "(?:是|为|is)?" + SEPARATOR + CODE),
            sensitive("(?<![a-z0-9])" + CODE + "\\s*+(?:是|为|is)?\\s*+(?:您的|your)?\\s*+(?:" + OTP + ")"),
            sensitive("(?<![a-z0-9._%+-])[a-z0-9._%+-]++@[a-z0-9.-]+"),
            sensitive("(?<!\\d)(?:\\+?86[ -]?)?1[3-9]\\d[ -]?\\d{4}[ -]?\\d{4}(?!\\d)"
                    + "|(?<!\\d)\\+\\d(?:[ ()-]?\\d){7,14}(?!\\d)"));
    private static final Pattern SPACING = Pattern.compile("[\\p{C}\\p{Z}\\s]+");
    private final String serviceToken;

    public OpsRedactor(@Value("${afv.ops.readonly-token:}") String serviceToken) {
        this.serviceToken = serviceToken;
    }

    private static Pattern sensitive(String pattern) {
        return Pattern.compile(pattern, Pattern.CASE_INSENSITIVE);
    }

    public String clean(String input) {
        if (input == null) {
            return "";
        }
        String safe = serviceToken.isEmpty() ? input : input.replace(serviceToken, MASK);
        for (Pattern secret : SECRETS) {
            safe = secret.matcher(safe).replaceAll(MASK);
        }
        safe = SPACING.matcher(safe).replaceAll(" ").strip();
        if (safe.codePointCount(0, safe.length()) > 256) {
            return safe.substring(0, safe.offsetByCodePoints(0, 256));
        }
        return safe;
    }
}
