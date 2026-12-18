package com.stonewu.fusion.service.generation;

import cn.hutool.json.JSONObject;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.entity.project.Project;
import com.stonewu.fusion.mapper.project.ProjectMapper;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.canvas.model.CanvasValueType;
import com.stonewu.fusion.service.generation.GenerationModelCapabilityService.VideoModelCapability;
import com.stonewu.fusion.service.generation.StoryboardVideoPrompt.Origin;
import com.stonewu.fusion.service.generation.StoryboardVideoPrompt.Picture;
import com.stonewu.fusion.service.project.ProjectArtStyleInfo;
import com.stonewu.fusion.service.resource.model.ResourceHeader;
import com.stonewu.fusion.service.resource.model.ResourceSnapshot;
import com.stonewu.fusion.service.storyboard.StoryboardAssetReferences;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class StoryboardVideoPromptTests {
    private static final List<Picture> PICTURES = List.of(new Picture("role", "旅人", "斗篷造型", Origin.CHARACTER),
            new Picture("prop", "石案", "带刻字", Origin.PROP), new Picture("scene", "古庙", "雨夜内景", Origin.SCENE));

    @Test
    void keepsSavedPictureNumbersAndMovesTheActualFilesIncludingTheStyleReference() {
        var assets = mock(StoryboardAssetReferences.class);
        var projects = mock(ProjectMapper.class);
        var styles = mock(ProjectArtStyleInfo.class);
        var project = new Project();
        var actor = new CanvasActor(42, null);
        var shot = new ResourceSnapshot(new ResourceHeader(CanvasValueType.SHOT, 2, 5L, 1, false),
                JsonNodeFactory.instance.objectNode());
        var items = PICTURES.stream().map(picture -> JsonNodeFactory.instance.objectNode()
                .put("assetType", picture.origin().name().toLowerCase())
                .put("imageUrl", picture.url()).put("assetName", picture.assetName()).put("name", picture.itemName())).toList();
        when(projects.selectById(5L)).thenReturn(project);
        when(styles.describe(project)).thenReturn(new JSONObject().set("referenceImageUrl", "style"));
        when(assets.resolve(eq(shot.data()), eq(5L), eq(actor), anyMap())).thenReturn(
                new StoryboardAssetReferences.References(List.of(items.get(0)), List.of(items.get(1)), items.get(2)));
        when(assets.mediaSource(anyString())).thenAnswer(call -> call.getArgument(0));
        var model = mock(VideoModelCapability.class);
        when(model.supportsReferenceImages()).thenReturn(true);
        String prompt = "图1：古庙。石案，由 <Picture ３> 定义。图片4提供的画风。\n沿用图1。";
        var references = new StoryboardVideoReferences(assets, projects, styles);
        var result = references.resolve(shot, actor, model, false, prompt);
        assertThat(result.prompt()).isEqualTo(prompt);
        assertThat(result.references()).containsExactly("scene", "role", "prop", "style");

        // 两个绑定共用文件时仍有各自的图号，镜头上传图与绑定重合则无需再占一位。
        items.get(1).put("imageUrl", "role");
        shot.data().put("videoPrompt", prompt).put("referenceImageUrl", "role").put("imageUrl", "shot");
        assertThat(references.resolve(shot, actor, model, false, prompt).references())
                .containsExactly("scene", "role", "role", "style");
        assertThat(references.draft(shot, actor).referenceImages())
                .containsExactly("scene", "role", "role", "style", "shot");
    }

    @Test
    void h3KeepsTheSceneInPictureOneWhenEnglishDefinitionsDoNotMatchChineseAssetNames() {
        // 画布里的英文主体标签和项目资产名可能不一致，不能让画风或道具占用场景及人物的图号。
        var data = JsonNodeFactory.instance.objectNode().put("videoPrompt", """
                <Campus setting> is defined by <Picture 1>.
                <First visitor (S1)> is defined by <Picture 2>.
                <Second visitor (S2)> is defined by <Picture 3>.
                <Third visitor (S3)> is defined by <Picture 4>.
                """);
        var shot = new ResourceSnapshot(new ResourceHeader(CanvasValueType.SHOT, 2, 5L, 1, false), data);
        var actor = new CanvasActor(42, null);
        var assets = mock(StoryboardAssetReferences.class);
        var characters = List.of("旅客甲", "旅客乙", "旅客丙").stream().map(name -> JsonNodeFactory.instance.objectNode()
                .put("assetType", "character").put("assetName", name).put("imageUrl", name + ".png")).toList();
        var prop = JsonNodeFactory.instance.objectNode().put("assetType", "prop").put("assetName", "书").put("imageUrl", "book");
        var scene = JsonNodeFactory.instance.objectNode().put("assetType", "scene").put("assetName", "校园").put("imageUrl", "scene");
        when(assets.resolve(eq(data), eq(5L), eq(actor), anyMap()))
                .thenReturn(new StoryboardAssetReferences.References(characters, List.of(prop), scene));
        when(assets.mediaSource(anyString())).thenAnswer(call -> call.getArgument(0));
        var projects = mock(ProjectMapper.class);
        var project = new Project();
        when(projects.selectById(5L)).thenReturn(project);
        var styles = mock(ProjectArtStyleInfo.class);
        when(styles.describe(project)).thenReturn(new JSONObject().set("referenceImageUrl", "style"));
        var references = new StoryboardVideoReferences(assets, projects, styles);
        var model = mock(VideoModelCapability.class);
        when(model.supportsReferenceImages()).thenReturn(true);
        when(model.comfyuiH3References()).thenReturn(true);
        var draft = references.draft(shot, actor);
        assertThat(draft.referenceImages()).containsExactly("style", "旅客甲.png", "旅客乙.png", "旅客丙.png", "book", "scene");
        assertThat(draft.h3ReferenceImages()).containsExactly("scene", "旅客甲.png", "旅客乙.png", "旅客丙.png", "book", "style");
        var batch = references.resolve(shot, actor, model, false, data.path("videoPrompt").textValue());
        assertThat(batch.references()).isEqualTo(draft.h3ReferenceImages());
        var custom = references.resolve(shot, actor, model, false, "图1：画风。图6：校园。图2：旅客丙。");
        assertThat(custom.references()).containsExactly("style", "旅客丙.png", "旅客甲.png", "旅客乙.png", "book", "scene");
    }

    @Test
    void preservesPositionalReferencesAndTextAlreadyUsingTheActualOrder() {
        String prompt = "图片1：今晚下雨。<Subject 2> 石案，由 <Picture 2> 定义。图片3提供的古庙。";
        assertThat(StoryboardVideoPrompt.order(prompt, PICTURES)).isEqualTo(PICTURES);
    }

    @Test
    void realignsNamedReferencesAndTheirLaterUsesWithAStyleImageInFront() {
        var pictures = List.of(new Picture("style", "画面风格", "画风", Origin.STYLE),
                PICTURES.get(0), PICTURES.get(1), PICTURES.get(2));
        String prompt = "参考图片1的画面风格。<Subject 1> 旅人，由 <Picture 2> 定义。"
                + "<Subject 2> 石案，由 <Picture 4> 定义。<Subject 3> 图片3提供的古庙。\n古庙布景沿用图3。";
        assertThat(StoryboardVideoPrompt.order(prompt, pictures)).extracting(Picture::url)
                .containsExactly("style", "role", "scene", "prop");
    }

    @Test
    void rejectsAnUnqualifiedReferenceWithMultipleDefinitionsOrNoActualSlot() {
        assertThatThrownBy(() -> StoryboardVideoPrompt.order("图片1中的旅人。图片1中的石案。沿用图片1。", PICTURES))
                .isInstanceOf(BusinessException.class).hasMessageContaining("多个资产定义");
        assertThatThrownBy(() -> StoryboardVideoPrompt.order("图1：旅人。图2：旅人。", PICTURES))
                .isInstanceOf(BusinessException.class).hasMessageContaining("同一素材");
        assertThatThrownBy(() -> StoryboardVideoPrompt.order("保留图片2。", List.of()))
                .isInstanceOf(BusinessException.class).hasMessageContaining("实际参考图中不存在");
    }
}
