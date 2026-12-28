package com.stonewu.fusion.mapper.system;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import java.util.List;

@Mapper
public interface CredentialMigrationMapper {
    enum Field {
        API("afv_api_config", "api_key", 512),
        APP("afv_api_config", "app_secret", 65535),
        PROXY("afv_api_config", "proxy_password", 255),
        ACCESS("afv_storage_config", "access_key", 256),
        STORAGE("afv_storage_config", "secret_key", 256),
        EVENT("afv_event_subscription", "secret_key", 255),
        ORCA("afv_orca_channel", "secret_key", 512),
        SYSTEM("afv_system_config", "config_value", 65535);

        public final String table;
        public final String column;
        public final int capacity;

        Field(String table, String column, int capacity) {
            this.table = table;
            this.column = column;
            this.capacity = capacity;
        }
    }

    class Entry {
        public long id;
        public String stored;
        public String configKey;
    }

    List<Entry> scan(@Param("field") Field field, @Param("after") long after);
    int replace(@Param("field") Field field, @Param("entry") Entry entry, @Param("sealed") String sealed);
    String read(@Param("field") Field field, @Param("id") long id);
}
