package com.rogerproject.fishminer.settlement.application;

import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.env.Environment;
import org.springframework.core.type.AnnotatedTypeMetadata;

/** 云测和演练也使用 dev，只允许宿主机开发链路显式开启。 */
public final class LocalClockEnabled implements Condition {
    public static boolean enabled(Environment env) {
        String[] profiles = env.getActiveProfiles();
        return "true".equals(env.getProperty("FM_TEST_CLOCK"))
                && profiles.length == 1 && "dev".equals(profiles[0])
                && "http://localhost:5173".equals(env.getProperty("PUBLIC_ORIGIN"))
                && "jdbc:postgresql://127.0.0.1:5432/fishminer_dev".equals(env.getProperty("spring.datasource.url"));
    }

    @Override
    public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
        return enabled(context.getEnvironment());
    }
}
