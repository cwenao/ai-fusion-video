package com.stonewu.fusion.infrastructure.queue;

import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * 通用 Redis 任务队列（多实例并发安全）
 * <p>
 * 使用 Redis 原子操作确保多实例部署时的并发安全：
 * - LPOP/RPUSH：原子取/放任务
 * - INCR/DECR：原子控制并发计数
 */
@Component
@Slf4j
public class RedisTaskQueue {

    private static final String KEY_PREFIX = "fv:taskqueue:";
    private static final String QUEUE_REGISTRY_KEY = KEY_PREFIX + "registered_queues";
    private static final int DEFAULT_MAX_CONCURRENT = 1;

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    /**
     * 将任务放入队列
     */
    public void push(String queueName, String taskData) {
        String queueKey = getQueueKey(queueName);
        stringRedisTemplate.opsForList().rightPush(queueKey, taskData);
        registerQueue(queueName);
        log.debug("[push] 任务入队，queue:{}, task:{}", queueName, taskData);
    }

    /**
     * Remove one pending occurrence without affecting a running lease.
     */
    public boolean remove(String queueName, String taskData) {
        Long removed = stringRedisTemplate.opsForList()
                .remove(getQueueKey(queueName), 1, taskData);
        cleanupQueueRegistration(queueName);
        return removed != null && removed > 0;
    }

    /**
     * 尝试获取执行许可并取出任务
     */
    public String acquireAndPop(String queueName, int timeoutSeconds) {
        String concurrentKey = getConcurrentKey(queueName);
        String queueKey = getQueueKey(queueName);
        int maxConcurrent = getMaxConcurrent(queueName);

        Long current = stringRedisTemplate.opsForValue().increment(concurrentKey, 0);
        if (current != null && current >= maxConcurrent) {
            return null;
        }

        String taskData;
        try {
            taskData = stringRedisTemplate.opsForList().leftPop(queueKey, timeoutSeconds, TimeUnit.SECONDS);
        } catch (Exception e) {
            log.error("[acquireAndPop] 取任务异常，queue:{}", queueName, e);
            return null;
        }

        if (taskData == null) {
            return null;
        }

        current = stringRedisTemplate.opsForValue().increment(concurrentKey);
        if (current == null) {
            stringRedisTemplate.opsForList().leftPush(queueKey, taskData);
            return null;
        }

        stringRedisTemplate.expire(concurrentKey, 10, TimeUnit.MINUTES);

        if (current > maxConcurrent) {
            stringRedisTemplate.opsForValue().decrement(concurrentKey);
            stringRedisTemplate.opsForList().leftPush(queueKey, taskData);
            return null;
        }

        log.info("[acquireAndPop] 获取任务，queue:{}, task:{}, concurrent:{}/{}",
                queueName, taskData, current, maxConcurrent);
        return taskData;
    }

    /**
     * 释放执行许可
     */
    public void release(String queueName) {
        String concurrentKey = getConcurrentKey(queueName);
        String value = stringRedisTemplate.opsForValue().get(concurrentKey);
        int currentValue = 0;
        if (value != null) {
            try {
                currentValue = Integer.parseInt(value);
            } catch (NumberFormatException e) {
                stringRedisTemplate.opsForValue().set(concurrentKey, "0");
                return;
            }
        }
        if (currentValue <= 0) {
            return;
        }
        Long afterDecr = stringRedisTemplate.opsForValue().decrement(concurrentKey);
        if (afterDecr != null && afterDecr < 0) {
            stringRedisTemplate.opsForValue().set(concurrentKey, "0");
        }
        cleanupQueueRegistration(queueName);
    }

    public int getConcurrentCount(String queueName) {
        String value = stringRedisTemplate.opsForValue().get(getConcurrentKey(queueName));
        if (value != null) {
            try {
                return Math.max(0, Integer.parseInt(value));
            } catch (NumberFormatException e) {
                return 0;
            }
        }
        return 0;
    }

    public int getQueueLength(String queueName) {
        Long size = stringRedisTemplate.opsForList().size(getQueueKey(queueName));
        return size != null ? size.intValue() : 0;
    }

    public int getMaxConcurrent(String queueName) {
        String value = stringRedisTemplate.opsForValue().get(getMaxConcurrentKey(queueName));
        if (value != null) {
            try {
                return Integer.parseInt(value);
            } catch (NumberFormatException e) {
                return DEFAULT_MAX_CONCURRENT;
            }
        }
        return DEFAULT_MAX_CONCURRENT;
    }

    public void setMaxConcurrent(String queueName, int maxConcurrent) {
        stringRedisTemplate.opsForValue().set(getMaxConcurrentKey(queueName), String.valueOf(maxConcurrent));
        registerQueue(queueName);
    }

    public Set<String> listRegisteredQueuesByPrefix(String queuePrefix) {
        Set<String> queueNames = stringRedisTemplate.opsForSet().members(QUEUE_REGISTRY_KEY);
        if (queueNames == null || queueNames.isEmpty()) {
            return Collections.emptySet();
        }

        Set<String> matchedQueueNames = new LinkedHashSet<>();
        for (String queueName : queueNames) {
            if (queueName != null && queueName.startsWith(queuePrefix)) {
                matchedQueueNames.add(queueName);
            }
        }
        return matchedQueueNames;
    }

    /**
     * 标记任务开始执行
     */
    public void markRunning(String queueName, String taskId, int timeoutMinutes) {
        String runningKey = getRunningKey(queueName, taskId);
        stringRedisTemplate.opsForValue().set(runningKey, "1", timeoutMinutes, TimeUnit.MINUTES);
    }

    /**
     * 标记任务完成
     */
    public void markComplete(String queueName, String taskId) {
        stringRedisTemplate.delete(getRunningKey(queueName, taskId));
    }

    /**
     * 终态已写入时，后台 worker 可能仍在收尾；删除记录前必须等待租约释放。
     */
    public boolean isRunning(String queueName, String taskId) {
        return Boolean.TRUE.equals(stringRedisTemplate.hasKey(getRunningKey(queueName, taskId)));
    }

    /**
     * 续约任务租约
     */
    public boolean renewLease(String queueName, String taskId, int timeoutMinutes) {
        String runningKey = getRunningKey(queueName, taskId);
        Boolean result = stringRedisTemplate.expire(runningKey, timeoutMinutes, TimeUnit.MINUTES);
        return Boolean.TRUE.equals(result);
    }

    private String getQueueKey(String queueName) {
        return KEY_PREFIX + queueName + ":queue";
    }

    private String getConcurrentKey(String queueName) {
        return KEY_PREFIX + queueName + ":concurrent";
    }

    private String getMaxConcurrentKey(String queueName) {
        return KEY_PREFIX + queueName + ":max_concurrent";
    }

    private String getRunningKey(String queueName, String taskId) {
        return KEY_PREFIX + queueName + ":running:" + taskId;
    }

    private void registerQueue(String queueName) {
        stringRedisTemplate.opsForSet().add(QUEUE_REGISTRY_KEY, queueName);
    }

    private void cleanupQueueRegistration(String queueName) {
        if (getQueueLength(queueName) > 0 || getConcurrentCount(queueName) > 0) {
            return;
        }
        stringRedisTemplate.opsForSet().remove(QUEUE_REGISTRY_KEY, queueName);
    }
}
