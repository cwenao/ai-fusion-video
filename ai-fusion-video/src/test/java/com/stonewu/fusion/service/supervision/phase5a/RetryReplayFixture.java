package com.stonewu.fusion.service.supervision.phase5a;

import com.stonewu.fusion.dto.supervision.phase5a.Phase5aContracts.Gateway;
import com.stonewu.fusion.dto.supervision.phase5a.Phase5aContracts.Health;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import org.springframework.context.ApplicationContext;

/** 复用同一条真实通道审计记录，模拟两次投递，不扩大生产派发接口。 */
public final class RetryReplayFixture {
    private RetryReplayFixture() {
    }

    public static String enqueue(ApplicationContext context, Gateway request, CanvasActor actor, Health health) {
        return context.getBean(ProviderRetryDispatcher.class).dispatch(health, request, actor);
    }

    public static Health record(ApplicationContext context, long project, Gateway request, CanvasActor actor) {
        var recorded = context.getBean(ProviderHealthWindow.class).record(project, request, actor.userId());
        return new Health(recorded.audit(), recorded.rateLimitedRatio(), recorded.safetyFalsePositiveRatio(), 60000, null);
    }
}
