package com.stonewu.fusion.service.supervision;

import java.util.Locale;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.project.Project;
import com.stonewu.fusion.entity.script.Script;
import com.stonewu.fusion.entity.script.ScriptEpisode;
import com.stonewu.fusion.entity.script.ScriptSceneItem;
import com.stonewu.fusion.mapper.project.ProjectMapper;
import com.stonewu.fusion.mapper.script.ScriptEpisodeMapper;
import com.stonewu.fusion.mapper.script.ScriptMapper;
import com.stonewu.fusion.mapper.script.ScriptSceneItemMapper;
import com.stonewu.fusion.repository.resource.ResourceReadRepository;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.resource.ResourceMutationObserver;
import com.stonewu.fusion.service.resource.model.ResourceCommandContext;
import com.stonewu.fusion.service.resource.model.ResourceMutation;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.text.Normalizer;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static com.stonewu.fusion.service.canvas.model.CanvasValueType.*;

/** 与正文同事务单向升域。撤去字词、替换规则包或修改普通项目属性均不能撤销复签。 */
@Service
@RequiredArgsConstructor
public class HealthReviewBoundary implements ResourceMutationObserver {
    private static final List<String> TERMS = List.of("大健康", "医疗", "降糖", "降血糖", "降压", "降血压",
            "降脂", "降血脂", "治疗", "治愈", "根治", "抗癌", "防癌", "药效", "临床疗效", "保健功效",
            "替代药物", "滋补疗效", "调理内分泌", "保健食品", "包治百病", "疗效", "替代用药");
    private final ProjectMapper projects;
    private final ScriptMapper scripts;
    private final ScriptEpisodeMapper episodes;
    private final ScriptSceneItemMapper scenes;
    private final ResourceReadRepository resources;
    private final ComplianceLexicon lexicon;
    private final CanvasJson json;

    @Value("${fusion.extra-health-terms:}")
    private String extra;

    static boolean matches(String text, String extra) {
        String normalized = Normalizer.normalize(text, Normalizer.Form.NFKC).replaceAll("[\\p{Z}\\p{C}\\p{P}\\s]", "");
        return Stream.concat(TERMS.stream(), Arrays.stream(extra.split("[,，]")).map(String::strip))
                .filter(term -> !term.isEmpty()).anyMatch(normalized::contains);
    }

    @Override
    public void validateAndApply(ResourceMutation mutation, ResourceCommandContext context) {
        for (var change : mutation.changes()) {
            if (!change.deleted() && Set.of(SCRIPT, SCRIPT_EPISODE, SCRIPT_SCENE, STORYBOARD_EPISODE,
                    STORYBOARD_SCENE, SHOT).contains(change.resourceType())) {
                var row = resources.require(change.resourceType(), change.resourceId(), false);
                observe(row.projectId(), resources.data(row));
            }
        }
    }

    public void observe(long project, Object value) {
        if (!matches(json.write(value), extra)) {
            return;
        }
        mark(project);
    }

    private void mark(long project) {
        projects.update(null, Wrappers.<Project>lambdaUpdate().eq(Project::getId, project)
                .isNull(Project::getHealthReviewRequired).set(Project::getHealthReviewRequired, true));
    }

    public void requireBinding(long project, Object cut, boolean record) {
        boolean required = Boolean.TRUE.equals(projects.selectById(project).getHealthReviewRequired())
                || matches(json.write(cut), extra);
        if (!required) {
            for (var script : scripts.selectList(Wrappers.<Script>lambdaQuery().eq(Script::getProjectId, project))) {
                if (matches(json.write(script), extra)
                        || matches(json.write(episodes.selectList(Wrappers.<ScriptEpisode>lambdaQuery()
                        .eq(ScriptEpisode::getScriptId, script.getId()))), extra)
                        || matches(json.write(scenes.selectList(Wrappers.<ScriptSceneItem>lambdaQuery()
                        .eq(ScriptSceneItem::getScriptId, script.getId()))), extra)) {
                    required = true;
                    break;
                }
            }
        }
        if (!required) {
            return;
        }
        if (record) {
            mark(project);
        }
        var pack = lexicon.active(project);
        if (pack == null || !"BIOFOOD_CSO".equals(pack.getRoleCode())
                || !Set.of("food", "health", "biofood").contains(pack.getDomainCode().toLowerCase(Locale.ROOT))) {
            throw new SupervisionException(409, "DELIVERY_QC_BLOCKED", "请绑定大健康规则并由独立合规官复签",
                    Map.of("requiredRole", "BIOFOOD_CSO"));
        }
    }
}
