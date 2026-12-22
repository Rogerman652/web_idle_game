package com.rogerproject.fishminer.settlement.domain;

/** 锁定播种时的成熟时刻和产量，后续升级、调参均不重算。 */
public record Plot(String item, long plantedAtMs, long readyAtMs, int quantity) {}
