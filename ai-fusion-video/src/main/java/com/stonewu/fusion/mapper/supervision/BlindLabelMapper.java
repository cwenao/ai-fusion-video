package com.stonewu.fusion.mapper.supervision;

import org.apache.ibatis.annotations.Mapper;
import java.util.List;

@Mapper
public interface BlindLabelMapper {
    record Pending(long reportId, long shotId, String mediaResourceId, String strataJson) {
    }

    List<Pending> pending(long project, long cursor, int limit);

    record Counts(String stratum, int samples, int positives, int falsePass, int falseReject, String state) {
    }

    int sample(long project, long report, String strata, boolean predicted, boolean truth, long actor);

    int accumulate(long project, String key, boolean truth, boolean predicted);

    Counts lock(long project, String key);

    List<Counts> list(long project);

    int state(long project, String key, String state);
}
