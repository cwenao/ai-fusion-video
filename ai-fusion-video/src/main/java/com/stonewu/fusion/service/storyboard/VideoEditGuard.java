package com.stonewu.fusion.service.storyboard;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.mapper.storyboard.StoryboardItemMapper;
import com.stonewu.fusion.entity.production.ProductionEntry;
import com.stonewu.fusion.mapper.production.ProductionEntryMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/** 已排队的合成和直接引用媒体原件的剪辑都要读取当前锁定状态。 */
@Component
@RequiredArgsConstructor
public class VideoEditGuard {
    private final StoryboardItemMapper shots;
    private final ProductionEntryMapper production;

    public Set<Long> lockedSelections(List<Long> shotIds) {
        var selections = production.selectList(Wrappers.<ProductionEntry>lambdaQuery()
                .select(ProductionEntry::getSubjectId).eq(ProductionEntry::getKindCode, "SELECTION")
                .eq(ProductionEntry::getStateCode, "LOCKED")
                .in(ProductionEntry::getSubjectId, shotIds.stream().map(String::valueOf).toList()));
        return selections.stream().map(row -> Long.parseLong(row.getSubjectId())).collect(Collectors.toSet());
    }

    public void requireUnlockedSelections(List<Long> shotIds) {
        var locked = lockedSelections(shotIds);
        for (long shot : shotIds) {
            if (locked.contains(shot)) {
                throw ShotVideoState.locked(shot);
            }
        }
    }

    public void requireEditableShots(List<Long> shotIds) {
        requireUnlockedSelections(shotIds);
        var locked = shots.selectList(Wrappers.<StoryboardItem>lambdaQuery().select(StoryboardItem::getId, StoryboardItem::getVersion)
                .in(StoryboardItem::getId, shotIds).eq(StoryboardItem::getVideoLocked, true));
        if (!locked.isEmpty()) {
            throw ShotVideoState.locked(locked.getFirst().getId(), locked.getFirst().getVersion());
        }
    }

    public void requireEditableMedia(Long projectId, List<String> mediaIds) {
        Long locked = shots.lockedVideoSource(projectId, mediaIds);
        if (locked != null) {
            throw ShotVideoState.locked(locked);
        }
    }
}
