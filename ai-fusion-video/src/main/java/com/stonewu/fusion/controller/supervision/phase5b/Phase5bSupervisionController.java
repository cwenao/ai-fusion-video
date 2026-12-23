package com.stonewu.fusion.controller.supervision.phase5b;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.common.CommonResult;
import com.stonewu.fusion.entity.supervision.phase5b.RedShotZeroCostPreviewEntity;
import com.stonewu.fusion.entity.supervision.phase5b.StudioCanonLineageEntity;
import com.stonewu.fusion.service.canvas.CanvasAccessPolicy;
import com.stonewu.fusion.service.canvas.CanvasActorResolver;
import com.stonewu.fusion.controller.supervision.SupervisionExceptionHandler;
import com.stonewu.fusion.service.supervision.phase5b.AttentionTriageAndCanvasRedlineService;
import com.stonewu.fusion.service.supervision.phase5b.StudioIpVaultAndCanonHandoverService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import java.util.Map;
import org.springframework.web.bind.annotation.*;

import static com.stonewu.fusion.dto.supervision.phase5b.Phase5b.*;

@RestController
@RequestMapping("/api/projects/{projectId}/supervision/phase5b")
@RequiredArgsConstructor
public class Phase5bSupervisionController {
    private static final ObjectMapper REQUESTS = JsonMapper.builder()
            .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT, DeserializationFeature.READ_UNKNOWN_ENUM_VALUES_AS_NULL)
            .enable(DeserializationFeature.FAIL_ON_NUMBERS_FOR_ENUMS)
            .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS).build();

    private final CanvasActorResolver actors;
    private final SupervisionExceptionHandler errors;
    private final CanvasAccessPolicy access;
    private final AttentionTriageAndCanvasRedlineService attention;
    private final StudioIpVaultAndCanonHandoverService studio;

    private <T> T decode(ObjectNode body, Class<T> type) {
        try {
            return REQUESTS.convertValue(body, type);
        } catch (IllegalArgumentException ex) {
            throw bad("请检查编号、框选坐标和操作参数");
        }
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class})
    public ResponseEntity<CommonResult<Map<String, Object>>> malformed() {
        return errors.handleSupervisionException(bad("请检查请求格式和数值范围"));
    }

    @GetMapping("/overview")
    public CommonResult<Overview> overview(@PathVariable long projectId, @RequestParam(required = false) Long episodeId) {
        return CommonResult.success(studio.overview(projectId, episodeId, actors.current()));
    }

    @PostMapping("/attention-triage/build")
    public CommonResult<Triage> build(@PathVariable long projectId, @RequestBody ObjectNode body) {
        return CommonResult.success(attention.buildAttentionTriage(projectId, decode(body, Build.class), actors.current()));
    }

    @PostMapping("/attention-triage/decide")
    public CommonResult<Triage> decide(@PathVariable long projectId, @RequestBody ObjectNode body) {
        var actor = actors.current();
        return CommonResult.success(attention.decideAttentionTriage(projectId, decode(body, Decide.class), actor,
                access.canManageProject(id(projectId), actor)));
    }

    @PostMapping("/canvas-redline/to-prescription")
    public CommonResult<RedShotZeroCostPreviewEntity> compile(@PathVariable long projectId, @RequestBody ObjectNode body) {
        return CommonResult.success(attention.compileCanvasRedlineToPrescription(
                projectId, decode(body, Redline.class), actors.current()));
    }

    @PostMapping("/studio-ip-vault/promote")
    public CommonResult<VaultItem> promote(@PathVariable long projectId, @RequestBody ObjectNode body) {
        return CommonResult.success(studio.promote(projectId, decode(body, Promote.class), actors.current()));
    }

    @PostMapping("/studio-ip-vault/fork")
    public CommonResult<StudioCanonLineageEntity> fork(@PathVariable long projectId, @RequestBody ObjectNode body) {
        return CommonResult.success(studio.forkVaultItemToProject(projectId, decode(body, Fork.class), actors.current()));
    }

    @PostMapping("/season-canon/handover")
    public CommonResult<StudioCanonLineageEntity> handover(@PathVariable long projectId, @RequestBody ObjectNode body) {
        return CommonResult.success(studio.executeSeasonCanonHandover(
                projectId, decode(body, Handover.class), actors.current()));
    }
}
