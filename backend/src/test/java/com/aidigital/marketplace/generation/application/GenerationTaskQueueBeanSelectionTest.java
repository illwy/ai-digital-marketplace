package com.aidigital.marketplace.generation.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

import com.aidigital.marketplace.generation.config.GenerationProperties;

@SpringJUnitConfig(GenerationTaskQueueBeanSelectionTest.Config.class)
class GenerationTaskQueueBeanSelectionTest {

    @Configuration
    static class Config {

        @Bean
        StringRedisTemplate stringRedisTemplate() {
            return mock(StringRedisTemplate.class);
        }

        @Bean
        GenerationProperties generationProperties() {
            return new GenerationProperties();
        }

        @Bean
        @Primary
        RedisStreamGenerationTaskQueue redisStreamGenerationTaskQueue(
                StringRedisTemplate redis, GenerationProperties properties) {
            return new RedisStreamGenerationTaskQueue(redis, properties);
        }

        @Bean
        GenerationTaskQueue generationTaskQueue() {
            return (taskId, taskNo) -> {
            };
        }
    }

    @Autowired
    GenerationTaskQueue injected;

    @Autowired
    RedisStreamGenerationTaskQueue redisQueue;

    @Autowired
    @Qualifier("generationTaskQueue")
    GenerationTaskQueue otherQueue;

    @Test
    void defaultInjectionSelectsPrimaryRedisStreamQueue() {
        assertThat(injected).isSameAs(redisQueue);
        assertThat(injected).isInstanceOf(RedisStreamGenerationTaskQueue.class);
        assertThat(otherQueue).isNotSameAs(redisQueue);
    }
}
