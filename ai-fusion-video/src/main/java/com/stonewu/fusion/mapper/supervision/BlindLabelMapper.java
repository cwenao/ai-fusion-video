package com.stonewu.fusion.mapper.supervision;

import org.apache.ibatis.annotations.Mapper;
import java.util.List;

@Mapper
public interface BlindLabelMapper {
    record Pending(long reportId, long shotId, String mediaResourceId, String strataJson) {
    }

    List<Pending> pending(long project, long cursor, int limit, String version);

    record Counts(String stratum, int samples, int positives, int falsePass, int falseReject, String state,
                  int heldSamples, int heldPositives, int heldFp, int heldFn) {
    }

    record Families(int training, int held) {
    }

    Families families(long project, String version, String subset);

    int sample(long project, long report, String strata, boolean predicted, boolean truth, long actor,
               String version, String family, boolean held);

    int accumulate(long project, String key, boolean truth, boolean predicted, String version, boolean held);

    Counts lock(long project, String key, String version);

    List<Counts> list(long project, String version);

    int state(long project, String key, String state);
}
