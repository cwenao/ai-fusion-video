package com.stonewu.fusion.mapper.production;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.production.ProductionEntry;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

@Mapper
public interface ProductionEntryMapper extends BaseMapper<ProductionEntry> {
    record FirstReview(String shot, String submission, String selection, String decisionId, String decision) {
    }

    List<FirstReview> firstReviews(@Param("project") long project, @Param("shots") Collection<String> shots);

    record Task(String projectId, String projectName, String subject, String state, int cycle, int returnCount,
                String reason, String scene, Integer version, Integer episodeNumber, String sceneNumber,
                String ownerId, String reviewerId, String block) {
    }

    record TaskQuery(String mode, boolean across, String phase, Integer episode, String scene, String block) {
    }

    List<Task> tasks(@Param("projects") List<Long> projects, @Param("actor") String actor,
                     @Param("query") TaskQuery query, @Param("from") long from, @Param("after") String after);

    record Usage(String kind, String scene, Integer version, String sceneNumber, String shot,
                 String shotNumber, Integer plan, Integer itemVersion, String state) {
    }

    List<Usage> usage(@Param("project") long project, @Param("item") long item, @Param("offset") int offset);

    record Run(String id, String kind, String state, String actor, LocalDateTime created,
               String scene, Integer version, String sceneNumber, int edition) {
    }

    List<Run> runs(@Param("project") long project, @Param("actor") Long actor, @Param("scene") String scene,
                   @Param("start") LocalDateTime start, @Param("end") LocalDateTime end,
                   @Param("state") String state, @Param("offset") int offset);

    record Appearance(String mediaId, String assetId, String assetName, int assetVersion,
                      String itemId, String itemName, int itemVersion) {
    }

    List<Appearance> appearances(@Param("project") long project, @Param("urls") Collection<String> urls);

    record ArtInput(String mediaId, int slot, String state, String origin, String digest) {
    }

    List<ArtInput> artInputs(@Param("project") long project, @Param("media") Collection<String> media);

    List<ProductionEntry> approvedReferences(@Param("project") long project, @Param("media") Collection<String> media);

    List<ProductionEntry> selectionStages(@Param("project") long project, @Param("shots") Collection<String> shots);

    List<ProductionEntry> artHistory(@Param("project") long project, @Param("document") String document,
                                     @Param("offset") int offset);

    List<ProductionEntry> stageHistory(@Param("project") long project, @Param("subject") String subject,
                                       @Param("before") int before);

    List<ProductionEntry> lockedSelections(@Param("project") long project, @Param("sha") String sha);

    ProductionEntry next();

    int claim(@Param("id") String id);

    int renew(ProductionEntry row);

    int settle(@Param("row") ProductionEntry row, @Param("state") String state,
               @Param("result") String result, @Param("poll") boolean poll);
}
