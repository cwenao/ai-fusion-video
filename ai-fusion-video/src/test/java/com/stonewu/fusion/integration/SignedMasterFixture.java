package com.stonewu.fusion.integration;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.mapper.storyboard.StoryboardItemMapper;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.service.supervision.DeliverySnapshotService;
import com.stonewu.fusion.service.supervision.phase3a.PerformanceSoundscapeMasteringService;
import org.springframework.context.ApplicationContext;

/** 发行测试通过真实冻结、签署和 FFmpeg 交付路径取得横版或竖版母带。 */
final class SignedMasterFixture {
    private SignedMasterFixture() {
    }

    static String render(ApplicationContext context, long project, long episode, String clip, CanvasActor actor,
                         int width, int height) {
        var items = context.getBean(StoryboardItemMapper.class);
        items.update(null, Wrappers.<StoryboardItem>lambdaUpdate()
                .eq(StoryboardItem::getStoryboardEpisodeId, episode)
                .set(StoryboardItem::getVideoUrl, MediaReference.of(clip)));
        var delivery = context.getBean(DeliverySnapshotService.class);
        var approval = delivery.freeze(project, episode, null, null);
        delivery.sign(project, episode, approval, null, actor.userId());
        var req = new PerformanceSoundscapeMasteringService.MasterRenderRequest(episode, null, width, height,
                24, false, null, null);
        var service = context.getBean(PerformanceSoundscapeMasteringService.class);
        return RenderAwait.publish(service, delivery, service.renderMasteredEpisode(project, req, actor, true))
                .masteredVideoMediaId();
    }
}
