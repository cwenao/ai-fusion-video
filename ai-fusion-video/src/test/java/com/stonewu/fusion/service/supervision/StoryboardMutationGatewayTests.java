package com.stonewu.fusion.service.supervision;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

class StoryboardMutationGatewayTests {
    // 新增入口改名为 shots、items 等也必须被发现，否则会跳过版本、血缘与缓存同步。
    @Test
    void onlyGatewayMayPersistShots() throws IOException {
        var mapper = Pattern.compile("\\bStoryboardItemMapper\\s+(\\w+)");
        var mutation = "\\s*\\.\\s*(?:insert|update|delete)\\w*\\s*\\(";
        var violations = new ArrayList<Path>();
        try (var sources = Files.walk(Path.of("src/main/java"))) {
            for (Path file : sources.filter(path -> path.toString().endsWith(".java")).toList()) {
                if (file.endsWith("StoryboardMutationGateway.java")) {
                    continue;
                }
                var source = Files.readString(file);
                var names = mapper.matcher(source);
                while (names.find()) {
                    if (Pattern.compile("\\b" + names.group(1) + mutation).matcher(source).find()) {
                        violations.add(file);
                    }
                }
                if (Pattern.compile("\\.patch\\s*\\(\\s*(?:CanvasValueType\\.)?SHOT\\s*,").matcher(source).find()
                        || file.endsWith("StoryboardMutationRepository.java")
                        && Pattern.compile("mutations\\.(patch|insert)\\(").matcher(source).find()) {
                    violations.add(file);
                }
            }
        }
        var directWrite = Pattern.compile("(?i)\\b(?:update|insert\\s+into|delete\\s+from)\\s+`?afv_storyboard_item\\b");
        try (var mappings = Files.walk(Path.of("src/main/resources/mapper"))) {
            for (Path file : mappings.filter(path -> path.toString().endsWith(".xml")).toList()) {
                if (directWrite.matcher(Files.readString(file)).find()) {
                    violations.add(file);
                }
            }
        }
        assertThat(violations).as("绕过统一写镜网关的生产代码").isEmpty();
    }
}
