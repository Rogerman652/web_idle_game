package com.rogerproject.fishminer.settlement.domain;

import java.util.List;

/** 一场交锋的公开记录。只含当轮输入和实际结果，不保存可用于重抽掉落的私有数据。 */
public record DuelReport(String targetCode, String enemy, String method, String style,
                         long maxHp, long attack, long defense, long enemyMaxHp, long enemyAttack, long armor,
                         int draw, int capacity, int maxTurns, List<List<String>> rotation,
                         String outcome, int turnCount, long hp, long enemyHp, List<Turn> turns,
                         @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_DEFAULT)
                         int openingShield) {
    public boolean won() { return "WIN".equals(outcome); }

    public record Completed(long atMs, long periodMs, long costCenti, DuelReport duel) {}
    public record Summary(String outcome, int turnCount, long periodMs, long costCenti, String intent) {}
    public record Comparison(Summary before, Summary after) {}

    public record Turn(int number, String intent, boolean enemyFirst, long incoming,
                       String gathered, String pool, String left, List<Step> steps,
                       long shield, long blocked, long taken, long restored, long enemyRestored,
                       long armor, long enemyShield, long burn, boolean sealed, long hp, long enemyHp) {}

    public record Step(String command, String name, String element, String spent,
                       boolean affinity, boolean chain, long damage, long absorbed, long boostPpm,
                       String effect, boolean skipped) {}
}
