package com.stonewu.fusion.mapper.media;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

@Mapper
public interface AssetMediaMapper {
    record LegacyAsset(long id, long creator, Long teamId) {
    }

    List<LegacyAsset> legacyAssets(@Param("after") long after, @Param("limit") int limit);

    List<String> localMedia(@Param("after") String after, @Param("limit") int limit);

    boolean belongsToAsset(@Param("mediaId") String mediaId);

    int abandonExpired();
}
