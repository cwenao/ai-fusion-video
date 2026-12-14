package com.stonewu.fusion.service.ai;

import cn.hutool.json.JSONUtil;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.controller.ai.AiModelController;
import com.stonewu.fusion.controller.ai.vo.AiModelConnectivityRespVO;
import com.stonewu.fusion.controller.ai.vo.AiModelPageReqVO;
import com.stonewu.fusion.controller.ai.vo.AiModelUpdateReqVO;
import com.stonewu.fusion.entity.ai.AiModel;
import com.stonewu.fusion.entity.ai.ApiConfig;
import com.stonewu.fusion.mapper.ai.AiModelMapper;
import com.stonewu.fusion.service.ai.codex.CodexCliRuntime;
import com.stonewu.fusion.service.ai.comfyui.ComfyUiWorkflowService;
import com.stonewu.fusion.service.ai.model.AiModelMetadataResolver;
import com.stonewu.fusion.service.generation.GenerationModelCapabilityService;
import com.stonewu.fusion.service.system.SystemConfigService;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AiModelServiceTests {

    @BeforeAll
    static void initMybatisPlusTableInfo() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), AiModel.class);
    }

    @Mock
    private AiModelMapper aiModelMapper;

    @Mock
    private ApiConfigService apiConfigService;

    @Mock
    private ModelPresetService modelPresetService;

    @Mock
    private ChatModelFactory chatModelFactory;

    @Mock
    private ComfyUiWorkflowService comfyUiWorkflowService;

    @Mock
    private GenerationModelCapabilityService generationCapabilities;

    @Mock
    private SystemConfigService settings;

    private AiModelService aiModelService;

    @BeforeEach
    void setUp() {
        aiModelService = new AiModelService(
                aiModelMapper,
                apiConfigService,
                modelPresetService,
                new AiModelMetadataResolver(apiConfigService),
                chatModelFactory,
                comfyUiWorkflowService,
                generationCapabilities,
                new CodexCliRuntime(settings, "")
        );
    }

    private AiModelController controller(AiModelService service) {
        return new AiModelController(service, modelPresetService, generationCapabilities, new ObjectMapper());
    }

    private AiModel localCodex(boolean defaultModel) {
        return AiModel.builder().id(81L).apiConfigId(8L).code("codex")
                .modelProtocol("codex_cli").modelType(1).defaultModel(defaultModel).build();
    }

    /** 管理员保存开关后，同一后端应立即更新目录和默认模型，同名云端模型不受影响。 */
    @Test
    void codexDeploymentControlsCatalogAndDefaultWithoutChangingSavedModels() {
        var local = localCodex(true);
        var remote = AiModel.builder().id(91L).apiConfigId(9L).code("codex")
                .modelProtocol("openai_compatible").modelType(1).build();
        when(aiModelMapper.selectList(any())).thenReturn(List.of(local, remote));
        var defaultPage = new Page<AiModel>(1, 1, 1).setRecords(List.of(local));
        when(aiModelMapper.selectPage(any(), any())).thenReturn(defaultPage);

        assertThat(aiModelService.getEnabledList()).containsExactly(remote);
        assertThat(aiModelService.getListByType(1)).containsExactly(remote);
        assertThat(aiModelService.getDefaultByType(1)).isNull();

        when(settings.isLocalAgentEnabled()).thenReturn(true);
        var config = ApiConfig.builder().id(8L).providerId("codex_cli").build();
        when(apiConfigService.getById(8L)).thenReturn(config);
        assertThat(aiModelService.getListByType(1)).containsExactly(local, remote);
        assertThat(aiModelService.getDefaultByType(1).getId()).isEqualTo(local.getId());

        when(settings.isLocalAgentEnabled()).thenReturn(false);
        assertThat(aiModelService.getEnabledList()).containsExactly(remote);
        assertThat(aiModelService.getDefaultByType(1)).isNull();

        when(settings.isLocalAgentEnabled()).thenReturn(true);
        config.setStatus(0);
        assertThat(aiModelService.getEnabledList()).containsExactly(remote);
        assertThat(aiModelService.getDefaultByType(1)).isNull();
    }

    /** 设置页从管理分页构建默认模型选择器，需要区分已保存的默认值与当前部署的可用性。 */
    @Test
    void managementPageKeepsSavedDefaultAndReportsDeploymentState() {
        var page = new Page<AiModel>(1, 10, 1).setRecords(List.of(localCodex(true)));
        when(aiModelMapper.selectPage(any(), any())).thenReturn(page);
        var request = new AiModelPageReqVO();

        var saved = controller(aiModelService).page(request).getData().getList().getFirst();
        assertThat(saved.isDisabledByDeployment()).isTrue();
        assertThat(saved.getStatus()).isEqualTo(1);
        assertThat(saved.getDefaultModel()).isTrue();
        when(settings.isLocalAgentEnabled()).thenReturn(true);
        var restored = controller(aiModelService).page(request).getData().getList().getFirst();
        assertThat(restored.isDisabledByDeployment()).isFalse();
        assertThat(restored.getDefaultModel()).isTrue();
    }

    /** 旧页面提交的默认模型变更不能覆盖当前有效的默认选择。 */
    @Test
    void settingCodexAsDefaultAfterDeploymentDisabledIsRejected() {
        when(aiModelMapper.selectById(81L)).thenReturn(localCodex(false));
        when(apiConfigService.getById(8L)).thenReturn(ApiConfig.builder()
                .id(8L).providerId("codex_cli").platform("codex_cli").textProtocol("codex_cli").build());
        var controller = controller(aiModelService);
        var request = new AiModelUpdateReqVO();
        request.setId(81L);
        request.setDefaultModel(true);

        var failure = assertThrows(BusinessException.class, () -> controller.update(request));
        assertThat(failure.getCode()).isEqualTo(409);
        verify(aiModelMapper, never()).updateById(any(AiModel.class));
        verify(aiModelMapper, never()).update(isNull(), any());
    }

    @Test
    void createAiModelShouldClearOtherDefaultsWhenSavedAsDefault() {
        AiModel model = AiModel.builder()
                .name("Flux Kontext")
                .code("flux-kontext")
                .modelType(2)
                .apiConfigId(1L)
                .defaultModel(true)
                .build();
        when(apiConfigService.getById(1L)).thenReturn(ApiConfig.builder()
                .id(1L)
                .name("OpenAI Compatible")
                .imageProtocol("openai")
                .build());
        doAnswer(invocation -> {
            AiModel inserted = invocation.getArgument(0);
            inserted.setId(101L);
            return 1;
        }).when(aiModelMapper).insert(model);

        Long id = aiModelService.createAiModel(model);

        assertEquals(101L, id);
        verifyClearOtherDefaults(2, 101L);
    }

    @Test
    void updateAiModelShouldClearOtherDefaultsWhenMarkedAsDefault() {
        AiModel existing = AiModel.builder()
                .id(202L)
                .name("Wan 2.2")
                .code("wan-2.2")
                .modelType(3)
                .apiConfigId(1L)
                .defaultModel(false)
                .build();
        when(aiModelMapper.selectById(202L)).thenReturn(existing);
        when(apiConfigService.getById(1L)).thenReturn(ApiConfig.builder()
                .id(1L)
                .videoProtocol("dashscope")
                .build());

        aiModelService.updateAiModel(
                202L,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                true,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null
        );

        assertTrue(existing.getDefaultModel());
        verify(aiModelMapper).updateById(existing);
        verify(chatModelFactory).evict(202L);
        verifyClearOtherDefaults(3, 202L);
    }

    @Test
    void createAiModelShouldNormalizeReasoningEffortLevelsInDeclaredOrder() {
        AiModel model = AiModel.builder()
                .name("Reasoning model")
                .code("reasoning-model")
                .modelType(1)
                .apiConfigId(1L)
                .supportReasoning(true)
                .reasoningEffortLevels(List.of(" max ", "", "high", "max", "low"))
                .build();
        when(apiConfigService.getById(1L)).thenReturn(ApiConfig.builder()
                .id(1L)
                .textProtocol("openai_compatible")
                .build());

        aiModelService.createAiModel(model);

        assertEquals(List.of("max", "high", "low"), model.getReasoningEffortLevels());
    }

    @Test
    void testTextModelConnectivityShouldReturnResponseText() {
        AiModel model = AiModel.builder()
                .id(303L)
                .name("Gemini Flash")
                .code("gemini-2.5-flash")
                .modelType(1)
                .build();
        when(aiModelMapper.selectById(303L)).thenReturn(model);
        when(chatModelFactory.checkConnectivity(model, "Connectivity test. Reply with OK only.")).thenReturn("OK");

        AiModelConnectivityRespVO result = aiModelService.testTextModelConnectivity(303L);

        assertEquals(303L, result.getModelId());
        assertEquals("Gemini Flash", result.getModelName());
        assertEquals("OK", result.getResponseText());
        assertThat(result.getDurationMs()).isNotNull().isGreaterThanOrEqualTo(0L);
        assertThat(result.getTestedAt()).isNotNull();
    }

    @Test
    void testTextModelConnectivityShouldRejectNonTextModel() {
        AiModel model = AiModel.builder()
                .id(304L)
                .name("Flux Kontext")
                .code("flux-kontext")
                .modelType(2)
                .build();
        when(aiModelMapper.selectById(304L)).thenReturn(model);

        BusinessException exception = assertThrows(BusinessException.class,
                () -> aiModelService.testTextModelConnectivity(304L));

        assertEquals(400, exception.getCode());
        assertEquals("仅支持文本模型连通性检测", exception.getMessage());
    }

    @Test
    void createAiModelShouldNotSelectCapabilityPresetFromModelCode() {
        AiModel model = AiModel.builder()
                .name("GPT Image 1")
                .code("gpt-image-1")
                .modelProtocol("openai")
                .modelType(2)
                .apiConfigId(1L)
                .build();
        when(apiConfigService.getById(1L)).thenReturn(ApiConfig.builder()
                .id(1L)
                .platform("openai_compatible")
                .imageProtocol("openai")
                .build());
        doAnswer(invocation -> {
            AiModel inserted = invocation.getArgument(0);
            inserted.setId(500L);
            return 1;
        }).when(aiModelMapper).insert(model);

        aiModelService.createAiModel(model);

        assertNull(model.getCapabilityPresetCode());
    }

        @Test
        void createAiModelShouldNormalizeExplicitMetadata() {
                AiModel model = AiModel.builder()
                                .name("Kling via NewAPI")
                                .code("kling-v1")
                                .capabilityPresetCode(" agnes-video-v2.0 ")
                                .modelProtocol(" Sora ")
                                .modelType(3)
                                .apiConfigId(1L)
                                .build();

                when(apiConfigService.getById(1L)).thenReturn(ApiConfig.builder().id(1L).platform("newapi").build());
                when(modelPresetService.getPreset("agnes-video-v2.0")).thenReturn(JSONUtil.createObj()
                                .set("modelType", 3)
                                .set("modelProtocol", "sora"));
                doAnswer(invocation -> {
                        AiModel inserted = invocation.getArgument(0);
                        inserted.setId(501L);
                        return 1;
                }).when(aiModelMapper).insert(model);

                aiModelService.createAiModel(model);

                assertEquals("agnes-video-v2.0", model.getCapabilityPresetCode());
                assertEquals("sora", model.getModelProtocol());
        }

    private void verifyClearOtherDefaults(int expectedModelType, long excludeId) {
        @SuppressWarnings("rawtypes")
        ArgumentCaptor<LambdaUpdateWrapper> wrapperCaptor = ArgumentCaptor.forClass(LambdaUpdateWrapper.class);

        verify(aiModelMapper).update(isNull(), wrapperCaptor.capture());

        LambdaUpdateWrapper<?> wrapper = wrapperCaptor.getValue();
        assertThat(wrapper.getSqlSet()).contains("default_model");
        assertThat(wrapper.getSqlSegment()).contains("default_model")
                .contains("model_type")
                .contains("id");
        assertThat(wrapper.getParamNameValuePairs().values())
                .contains(expectedModelType, excludeId, true, false);
    }

    @Test
    void conflictingWorkflowLimitsCannotBeSavedEvenWithoutFrontendValidation() {
        var model = AiModel.builder().name("工作流").code("local").modelType(2).apiConfigId(1L)
                .comfyuiWorkflowId(2L).config("{\"maxReferenceImages\":2}").build();
        when(apiConfigService.getById(1L)).thenReturn(ApiConfig.builder().id(1L).platform("comfyui")
                .imageProtocol("comfyui").build());
        when(generationCapabilities.getMergedModelConfig(model)).thenThrow(new BusinessException(400, "使用上限与工作流冲突"));
        assertThrows(BusinessException.class, () -> aiModelService.createAiModel(model));
        verify(aiModelMapper, never()).insert(model);
    }
}
