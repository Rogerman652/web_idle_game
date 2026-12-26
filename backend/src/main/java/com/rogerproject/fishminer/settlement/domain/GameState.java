package com.rogerproject.fishminer.settlement.domain;

import java.util.*;

/** Internal aggregate. Never return it to the client (contains private seeds). */
public final class GameState {
    public UUID characterId, playerId, worldId;
    public String name, configVersion;
    public String equippedMethod = "纳气诀";
    public Map<String,String> equippedSkills = new TreeMap<>(Map.of("SKILL", "碎石掌"));
    public long wolfKills, supplyCenti;
    public Map<String,List<List<String>>> battlePlans = new TreeMap<>();
    public DuelReport.Completed lastBattle;
    public long coins;
    public Commerce commerce = new Commerce();
    public String title = "";
    public Map<String,Long> discoveries = new TreeMap<>(), kills = new TreeMap<>();
    public Set<String> purchases = new TreeSet<>();
    public Map<String,Integer> buildings = new TreeMap<>();
    public long gardenReserve;
    public Map<String,Long> gardenSell = new TreeMap<>();
    public Map<String,Garden.Automation> gardenAuto = new TreeMap<>();
    public Map<String,Plot> plots = new TreeMap<>();
    public long stateVersion = 1, createdAtMs, settledAtMs, lastCompletedAtMs;
    public Long catchupTargetAtMs, offlineFromMs, offlineToMs;
    public CharacterClock testClock;
    public UUID pendingJumpKey;
    public boolean pendingResume;
    public long hp, qi;
    public int stageIndex, failures;
    public Fraction cultivation = Fraction.ZERO, reserve = Fraction.ZERO;
    public Fraction studyBoostMs = Fraction.ZERO;
    public Fraction power = Fraction.ZERO, toxicity = Fraction.ZERO;
    public int guardRounds;
    public Map<String,Map<String,Alchemy.Dose>> savedFormulas = new TreeMap<>();
    public Map<String,Integer> talents = new LinkedHashMap<>();
    public Map<String,Integer> temperUses = new TreeMap<>();
    public Map<String,Integer> secretMisses = new TreeMap<>();
    public Map<String,Integer> slotEnhancements = new TreeMap<>();
    public List<Stack> inventory = new ArrayList<>();
    public Map<String,Progress> skills = new TreeMap<>(), mastery = new TreeMap<>(), arts = new TreeMap<>();
    public Set<String> learnedRecipes = new TreeSet<>();
    public Activity activity;
    public Target defaultActivity = new Target("CULTIVATION", null);
    public long buffUntilMs, skillReadyAtMs, potionReadyAtMs;
    public int hpThresholdPct, qiThresholdPct;
    public boolean stopOnMissing;
    public Attempt attempt;
    public Map<UUID,Attempt> attempts = new LinkedHashMap<>();
    public transient List<Segment> toolHistory = List.of();
    public transient List<Segment> segments = new ArrayList<>();

    public static final class Stack {
        public UUID stackId = UUID.randomUUID();
        public String itemCode, variantKey = "", slot, quality, stat;
        public long quantity, value;
    }

    public static final class Progress {
        public int level = 1;
        public Fraction xp = Fraction.ZERO;
    }

    public static class Target {
        public String type, targetCode;
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
        public Map<String,Alchemy.Dose> formula;
        public Target() {}
        public Target(String type, String targetCode) {
            this.type = type;
            this.targetCode = targetCode;
        }
    }

    public static final class Activity extends Target {
        public UUID activityId;
        public String seed;
        public int algorithmVersion = 1;
        public long startedAtMs, roundNo, eventNo;
        public Fraction progress = Fraction.ZERO;
        public Map<String,Fraction> gains = new TreeMap<>();
        public HuntRound huntRound;
        public long enemyHp, nextPlayerAtMs, nextEnemyAtMs, respawnAtMs, kills, eventSeq;
        public List<Event> events = new ArrayList<>();
    }

    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    public record HuntRound(long periodMs, long costCenti, long rewardPpm,
                            Map<String,Long> drops, long extraHidePpm, String methodCode, String skillCode, boolean gearRoll,
                            List<String> extraSkills, long practicePpm, Map<String,PageDrop> pages, DuelReport duel,
                            AfterGuard afterGuard) {
        public boolean winnable() { return duel == null || duel.won(); }

        public HuntRound(long periodMs, long costCenti, long rewardPpm, Map<String,Long> drops,
                         long extraHidePpm, String methodCode, String skillCode, boolean gearRoll,
                         List<String> extraSkills, long practicePpm, Map<String,PageDrop> pages) {
            this(periodMs, costCenti, rewardPpm, drops, extraHidePpm, methodCode, skillCode,
                    gearRoll, extraSkills, practicePpm, pages, null, null);
        }
        public HuntRound(long periodMs, long costCenti, long rewardPpm, Map<String,Long> drops,
                         long extraHidePpm, String methodCode, String skillCode, boolean gearRoll) {
            this(periodMs, costCenti, rewardPpm, drops, extraHidePpm, methodCode, skillCode, gearRoll, null, 0, null);
        }
        public HuntRound(long periodMs, long costCenti, long rewardPpm, Map<String,Long> drops,
                         long extraHidePpm, String methodCode, String skillCode) {
            this(periodMs, costCenti, rewardPpm, drops, extraHidePpm, methodCode, skillCode, false);
        }
    }

    public record AfterGuard(int guardedRounds, long periodMs, long costCenti) {}
    public record PageDrop(int interval, long chancePpm) {}

    public record Event(long seq, long atMs, String type, String message, long amount) {}

    public static final class Segment extends Target {
        public String configVersion, stopReason, day;
        public UUID activityId;
        public long startedAtMs, fromMs, toMs;
        public Map<String,Fraction> gains = new TreeMap<>(), total = new TreeMap<>();
    }

    public static final class Attempt {
        public UUID attemptId = UUID.randomUUID();
        public String targetRealm, fingerprint, pillCode, seed, status = "PENDING";
        public Map<String,Object> result;
    }
}
