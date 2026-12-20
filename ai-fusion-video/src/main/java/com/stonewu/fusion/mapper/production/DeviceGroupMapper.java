package com.stonewu.fusion.mapper.production;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.time.LocalDateTime;

@Mapper
public interface DeviceGroupMapper {
    record Task(String kind, String jobId, Long apiId, String state, String phase, boolean permit,
                String owner, long epoch, String attempt, String remote, long revision,
                String createdAt, String heartbeatAt, String leaseUntil, long elapsedSeconds) {
    }

    List<Task> queue(@Param("apis") List<Long> apis, @Param("offset") int offset);

    record Attempt(long apiId, long revision, long actor, Long team, Long project, String attempt, String remote) {
    }

    record Confirmation(String kind, String jobId, Long admin, String note, String at) {
    }

    Attempt lockUncertain(@Param("kind") String kind, @Param("id") String id);

    List<Confirmation> confirmations(@Param("group") String group);

    boolean confirmed(@Param("id") String id, @Param("revision") long revision);

    record Place(String id, Long projectId, long apiId, LocalDateTime queued) {
    }

    record Turn(long projectId, LocalDateTime sent) {
    }

    List<Place> places(@Param("ids") List<String> ids);

    List<Turn> turns(@Param("apis") List<Long> apis, @Param("projects") List<Long> projects,
                     @Param("since") LocalDateTime since);

    long api(@Param("submission") String submission);

    boolean occupied(@Param("apis") List<Long> apis);
}
