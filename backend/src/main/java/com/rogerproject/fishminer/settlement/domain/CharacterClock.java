package com.rogerproject.fishminer.settlement.domain;

import java.util.Set;

/** 角色的游戏时间基准。与服务器的认证时钟、单批计算预算无关。 */
public record CharacterClock(long realAtMs, long gameAtMs, int speed) {
    public static final long PPM_SCALE = 1_000_000L;
    private static final Set<Integer> SPEEDS = Set.of(1, 10, 60, 360, 3600);
    private static final Set<Long> JUMPS_MS = Set.of(3_600_000L, 21_600_000L, 86_400_000L, 172_800_000L, 604_800_000L);

    public CharacterClock {
        if (!SPEEDS.contains(speed)) throw new IllegalArgumentException("无效的角色时钟倍率");
    }

    public static boolean acceptsSpeed(long ppm) {
        return SPEEDS.stream().anyMatch(speed -> speed * PPM_SCALE == ppm);
    }

    public static boolean acceptsJump(long ms) {
        return JUMPS_MS.contains(ms);
    }

    public CharacterClock advance(long nowMs, boolean enabled, long jumpMs) {
        int rate = enabled ? speed : 1;
        long real = Math.max(nowMs, realAtMs);
        long elapsed = Math.multiplyExact(real - realAtMs, rate);
        return new CharacterClock(real, Math.addExact(Math.addExact(gameAtMs, elapsed), jumpMs), rate);
    }
}
