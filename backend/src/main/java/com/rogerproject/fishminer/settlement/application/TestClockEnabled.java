package com.rogerproject.fishminer.settlement.application;

import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.env.Environment;
import org.springframework.core.type.AnnotatedTypeMetadata;

/** 开发、演练和云测都使用 dev，需要同时匹配来源和数据库。 */
public final class TestClockEnabled implements Condition {
    public static boolean enabled(Environment env) {
        String[] profiles = env.getActiveProfiles();
        if (profiles.length != 1 || !"dev".equals(profiles[0])
                || !"true".equals(env.getProperty("FM_TEST_CLOCK", "true"))) return false;
        return cloud(env) || "http://localhost:5173".equals(env.getProperty("PUBLIC_ORIGIN"))
                && "jdbc:postgresql://127.0.0.1:5432/fishminer_dev".equals(env.getProperty("spring.datasource.url"));
    }

    public static boolean cloud(Environment env) {
        return "http://101.33.205.133:8081".equals(env.getProperty("PUBLIC_ORIGIN"))
                && "jdbc:postgresql://db:5432/fishminer_dev".equals(env.getProperty("spring.datasource.url"));
    }

    @Override
    public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
        return enabled(context.getEnvironment());
    }
}
