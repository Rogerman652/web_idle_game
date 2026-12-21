"""test-v11 破境路线对照。所有路线共享同一批掉落与每个部位的强化成本。"""
from functools import lru_cache
from math import ceil
from random import Random
from statistics import mean

from simulate import load_config, ROOT, PPM

C = load_config(ROOT.parent / "test-v11", expected_version="test-v11")
R = C["combatRating"]
SET = C["gearSets"]["三元玄灵"]
ZONES = C["secrets"]
BASE = ["铁剑", "铁盔", "铁甲", "铁靴", "铁戒", "狼牙坠"]
GEAR = {zone["gear"]: name for name, zone in ZONES.items() if zone.get("gear")}
ORDER = (0, 4, 2, 1, 5, 3)
BOSS = next(name for name, z in ZONES.items() if z.get("minimumPower"))
HOUR = 3600000


def efficiency(ratio):
    curve = R["curve"]
    if ratio <= curve[0][0]:
        return curve[0][1]
    for (x, y), (end, value) in zip(curve, curve[1:]):
        if ratio <= end:
            return y + (ratio - x) * (value - y) // (end - x)
    return curve[-1][1]


@lru_cache(maxsize=50000)
def period(name, stage, worn, level):
    z = ZONES[name]
    status = C["stages"][stage].copy()
    count = 0
    bonus = C["enhancements"][level-1]["bonusPpm"] if level else 0
    ring = 0
    for i, q in enumerate(worn):
        if q == -2:
            continue
        count += q >= 0
        piece = C["items"][BASE[i] if q == -1 else SET["items"][i]]
        v = piece["value"] * C["qualities"][max(q, 0)]["multiplierPpm"] // PPM
        v = v * (PPM + bonus) // PPM
        stat = piece["stat"]
        status[stat] = status.get(stat, 0) + v
        if i == 1:
            status["maxHp"] += v * R["helmetHp"]
        if i == 4:
            ring = v * R["ringSkillPpm"]
    for step in SET["bonuses"]:
        if count >= step["pieces"]:
            for key in ("attack", "defense", "maxHp"):
                status[key] = status[key] * (PPM + step.get(key, 0)) // PPM
    casting = C["arts"]["碎石掌"]["multiplierPpm"]
    output = (status["attack"] * R["attackWeight"] * (casting + ring)
              * (100 + status.get("exploreSpeed", 0)) // (casting * 100))
    scores = (output, status["defense"] * R["defenseWeight"], status["maxHp"] * R["hpWeight"])
    resonance = SET["bonuses"][-1]["power"] if count == 6 else 0
    power = sum(a*b for a, b in zip(scores, z["weights"])) * (PPM + resonance) // (100 * PPM)
    if name == BOSS:
        assert count == 6 and power >= z["minimumPower"]
    rate = efficiency(power * PPM // z["recommendedPower"])
    return (z["periodMs"] * PPM + rate - 1) // rate


def drops(seed):
    rng = Random(seed)
    for slot in ORDER:
        name = GEAR[SET["items"][slot]]
        z = ZONES[name]
        rounds = next((n for n in range(1, z["gearPity"])
                       if rng.randrange(PPM) < z["gearChancePpm"]), z["gearPity"])
        value = rng.randrange(PPM)
        for quality, weight in enumerate(SET["qualityPpm"]):
            value -= weight
            if value < 0:
                yield slot, name, rounds, quality
                break


def preparation(mode, level, minutes):
    pieces = {"裸装": 0, "旧三件": 3, "先补齐": 6, "后强化": 6}[mode]
    costs = sum(step["cost"] for step in C["enhancements"][:level]) * 6
    # 固定原料工时，分别对精华取得速度做敏感性分析。
    craft = C["recipes"]["铁剑"]["periodMs"] + 2 * (C["recipes"]["铁锭"]["periodMs"]
            + 3 * C["gathering"]["铁矿石"]["periodMs"])
    return pieces * craft + costs * minutes * 60000


def route(draws, mode, level):
    worn = [-2] * 6
    if mode == "旧三件":
        for i in (0, 2, 5):
            worn[i] = -1
    elif mode != "裸装":
        worn = [-1] * 6
    elapsed = 0
    for slot, name, rounds, quality in draws:
        # 取得首件后切关，当前目标的最后一轮不追溯提速。
        elapsed += rounds * period(name, 9, tuple(worn), 0 if mode == "后强化" else level)
        worn[slot] = quality
    target = C["breakthrough"]["斗灵"]
    for name, z in ZONES.items():
        if z["layer"] == "核心":
            elapsed += target["inputs"][z["material"]] * period(name, 11, tuple(worn), level)
    return (elapsed + target["sealCount"] * period(BOSS, 11, tuple(worn), level)) / HOUR


def run(samples=3000):
    streams = [list(drops(seed)) for seed in range(samples)]
    cases = [("裸装", 0), ("旧三件", 0)] + [("先补齐", i) for i in range(6)] + [("后强化", 2)]
    results = {(m, n): [route(draw, m, n) for draw in streams] for m, n in cases}
    print("配置", C["sha256"], "种子 0 至", samples - 1)
    for minutes in (0.5, 1.7, 3):
        print("每精华分钟", minutes, "准备h P10 P50 P90 均值")
        for (mode, level), times in results.items():
            prep = preparation(mode, level, minutes) / HOUR
            values = sorted(t + prep for t in times)
            print(mode, level, round(prep, 2),
                  *(round(values[ceil(p * samples) - 1], 2) for p in (0.1, 0.5, 0.9)), round(mean(values), 2))
    early, late = results["先补齐", 2], results["后强化", 2]
    print("同成本先强化 +2 严格更快", sum(a < b for a, b in zip(early, late)), "平均节省", mean(late) - mean(early))
    assert all(a <= b for a, b in zip(early, late))
    assert mean(results["先补齐", 0]) + 0.5 < mean(results["裸装", 0])


if __name__ == "__main__":
    run()
