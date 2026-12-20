package com.stonewu.fusion.integration;

import com.stonewu.fusion.entity.storage.StorageConfig;
import com.stonewu.fusion.mapper.storage.StorageConfigMapper;
import com.stonewu.fusion.service.storage.ObjectStorageConfigResolver;
import com.stonewu.fusion.service.storage.S3ClientFactory;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;

import java.nio.file.Path;

/** 每个集成测试类独占的对象存储。离线构建可显式指定相同版本的本地镜像。 */
final class TestObjectStorage extends GenericContainer<TestObjectStorage> {
    static final String USER = "media-test";
    static final String PASSWORD = "media-test-password";

    TestObjectStorage() {
        super(System.getProperty("test.minio.image", "quay.io/minio/minio:RELEASE.2025-09-07T16-13-09Z"));
        withEnv("MINIO_ROOT_USER", USER);
        withEnv("MINIO_ROOT_PASSWORD", PASSWORD);
        withCommand("server /data");
        withExposedPorts(9000);
        waitingFor(Wait.forHttp("/minio/health/ready").forPort(9000));
    }

    // 默认媒体走本地，资产和预览走独立的真实桶。生成、导入和预览共用同一套存储约定。
    void installCanvasStorage(Path files, StorageConfigMapper stores, ObjectStorageConfigResolver resolver,
                              S3ClientFactory clients) {
        stores.insert(StorageConfig.builder().name("画布测试存储").type("local").basePath(files.toString())
                .isDefault(true).build());
        var assets = StorageConfig.builder().name("资产测试存储").type("s3").provider("minio")
                .endpoint(endpoint()).bucketName("canvas-assets").region("us-east-1")
                .accessKey(USER).secretKey(PASSWORD).basePath("assets").build();
        stores.insert(assets);
        clients.getClient(resolver.resolve(assets)).createBucket(request -> request.bucket(assets.getBucketName()));
    }

    String endpoint() {
        return "http://" + getHost() + ":" + getMappedPort(9000);
    }
}
