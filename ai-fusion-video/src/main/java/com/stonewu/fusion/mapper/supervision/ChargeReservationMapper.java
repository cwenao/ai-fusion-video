package com.stonewu.fusion.mapper.supervision;

import java.time.LocalDateTime;
import java.util.Map;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.supervision.ChargeReservation;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import java.util.List;

@Mapper
public interface ChargeReservationMapper extends BaseMapper<ChargeReservation> {
    List<Map<String, Object>> audit(long project, String job, String run, String media);

    void lockHourlyWindow();

    LocalDateTime reservationTime();

    long hourlyUnits(@Param("project") Long project, @Param("exclude") String exclude);

    String storage(long project, String media);

    List<ChargeReservation> recent(@Param("project") long project, @Param("beforeId") Long beforeId,
                                   @Param("status") String status, @Param("target") String target);
}
