package com.ai.ragadb.utils;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.concurrent.TimeUnit;

/**
 * 基于 Redisson RLock 的分布式锁：看门狗自动续期（默认 30s，任务未结束不失效）、
 * 可重入、unlock 由 Lua 校验持有者（不会误删他人锁）。
 * 缓存读写仍走 StringRedisTemplate，与锁互不影响。
 */
@Component
@RequiredArgsConstructor
public class RedisLockUtil {
    private final RedissonClient redissonClient;
    private final StringRedisTemplate stringRedisTemplate;

    /**
     * 尝试获取Redis锁（不等待，立即失败），持有期间看门狗自动续期
     *
     * @param key 锁key
     * @return true表示加锁成功，false表示锁已存在
     */
    public boolean tryLock(String key) {
        RLock lock = redissonClient.getLock(key);
        try {
            return lock.tryLock(0, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /**
     * 释放Redis锁（仅当前线程持有该锁时才释放，避免误删他人锁）
     *
     * @param key 锁key
     */
    public void unlock(String key) {
        RLock lock = redissonClient.getLock(key);
        if (lock.isHeldByCurrentThread()) {
            lock.unlock();
        }
    }

    public String readCache(String key) {
        return stringRedisTemplate.opsForValue().get(key);
    }

    public void writeCache(String key, ObjectMapper objectMapper, Object value) {
        writeCache(key, objectMapper, value, Duration.ofMinutes(30));
    }

    /** 指定 TTL 的缓存写入（语义缓存答案按 app.rag.cache.redis-ttl 配置） */
    public void writeCache(String key, ObjectMapper objectMapper, Object value, Duration ttl) {
        try {
            stringRedisTemplate.opsForValue().set(key, objectMapper.writeValueAsString(value), ttl);
        } catch (JsonProcessingException e) {
            throw new RuntimeException("缓存写入失败", e);
        }
    }

    public void deleteCache(String key) {
        stringRedisTemplate.delete(key);
    }

    /** 按模式扫描 key（语义缓存按 scope 失效用），返回匹配的 key 列表 */
    public java.util.List<String> scanKeys(String pattern) {
        java.util.List<String> keys = new java.util.ArrayList<>();
        try (var cursor = stringRedisTemplate.scan(
                org.springframework.data.redis.core.ScanOptions.scanOptions().match(pattern).count(200).build())) {
            cursor.forEachRemaining(keys::add);
        }
        return keys;
    }
}
