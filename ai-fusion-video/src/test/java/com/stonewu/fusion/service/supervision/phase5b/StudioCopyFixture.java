package com.stonewu.fusion.service.supervision.phase5b;

import com.stonewu.fusion.service.canvas.model.CanvasActor;
import org.springframework.context.ApplicationContext;

/** 在真实工作室拷贝事务边界执行跨项目复制，不扩大生产类的可见性。 */
public final class StudioCopyFixture {
    private StudioCopyFixture() {
    }

    public static String copy(ApplicationContext beans, long project, long target, CanvasActor actor, String media) {
        return beans.getBean(StudioMediaCopies.class).withCopies(project, target, actor, batch -> batch.copy(media));
    }
}
