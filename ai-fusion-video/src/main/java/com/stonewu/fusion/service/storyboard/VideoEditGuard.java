package com.stonewu.fusion.service.storyboard;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.mapper.storyboard.StoryboardItemMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

/** 已排队的合成和直接引用媒体原件的剪辑都要读取当前锁定状态。 */
@Component
@RequiredArgsConstructor
public class VideoEditGuard {
    private final StoryboardItemMapper shots;

    public void requireEditableShots(List<Long> shotIds) {
        var locked = shots.selectList(Wrappers.<StoryboardItem>lambdaQuery().select(StoryboardItem::getId)
                .in(StoryboardItem::getId, shotIds).eq(StoryboardItem::getVideoLocked, true));
        if (!locked.isEmpty()) {
            throw ShotVideoState.locked(locked.getFirst().getId());
        }
    }

    public void requireEditableMedia(Long projectId, List<String> mediaIds) {
        Long locked = shots.lockedVideoSource(projectId, mediaIds);
        if (locked != null) {
            throw ShotVideoState.locked(locked);
        }
    }
}
