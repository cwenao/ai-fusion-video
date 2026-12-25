package com.stonewu.fusion.ops;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.Hidden;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.actuate.health.HealthEndpoint;
import org.springframework.boot.actuate.health.Status;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@Slf4j
@Hidden
@RestController
@RequiredArgsConstructor
public class OpsController {
    private final HealthEndpoint endpoint;
    private final QueueService service;

    record Unavailable(@JsonProperty("health") QueueSummary.Health health) {
    }

    @GetMapping(OpsSecurity.SUMMARY)
    public ResponseEntity<?> summary() {
        String database = probe("db");
        String redis = probe("redis");
        String status = "UP".equals(database) && "UP".equals(redis) ? "UP" : "DOWN";
        var health = new QueueSummary.Health(status, database, redis);
        if ("DOWN".equals(database)) {
            return ResponseEntity.status(503).body(new Unavailable(health));
        }
        try {
            return ResponseEntity.ok(service.snapshot(health));
        } catch (RuntimeException failure) {
            log.warn("队列汇总查询失败，异常类型 {}", failure.getClass().getSimpleName());
            return ResponseEntity.status(503).body(new Unavailable(new QueueSummary.Health("DOWN", database, redis)));
        }
    }

    private String probe(String name) {
        try {
            var component = endpoint.healthForPath(name);
            return component != null && Status.UP.equals(component.getStatus()) ? "UP" : "DOWN";
        } catch (RuntimeException failure) {
            return "DOWN";
        }
    }
}
