"""Compare single-target training times with the agreed low-tier speed/XP table."""
import json
import unittest
from fractions import Fraction
from math import ceil

from simulate import DAY, ROOT, load_config


def milestones(task, *, gathering, table=None):
    # Both samples use a basic tool and a guaranteed recipe with unlimited inputs.
    level = mastery = 1
    xp = mastery_xp = rounds = elapsed = 0
    result = {}
    while level < 100:
        gain = Fraction(task["skillXp"])
        speed = 100 + (5 if mastery >= 10 else 0)
        if table:
            gap = sum(task["level"] < bound <= level for bound in table["levels"])
            rates = table["skillXpPpm"]
            gain *= Fraction(rates[min(gap, len(rates) - 1)], 1_000_000)
            speed += Fraction(table["speedPerTierPpm"] * gap, 10_000)
        if gathering and mastery >= 50:
            speed += 10
        if not gathering and mastery >= 90:
            speed += 15

        # Jump to the next skill or mastery boundary, retaining the last round's surplus.
        threshold = 2 * (3 * level**2 + 20 if gathering else level**2 + 5)
        mastery_threshold = 3 * mastery**2 + 20 if gathering else mastery**2 + 5
        count = ceil((threshold - xp) / gain)
        if mastery < 100:
            count = min(count, ceil(Fraction(mastery_threshold - mastery_xp, task["masteryXp"])))
        rounds += count
        elapsed += Fraction(count * task["periodMs"] * 100, speed)
        if mastery < 100:
            mastery_xp += count * task["masteryXp"]
            if mastery_xp >= mastery_threshold:
                mastery_xp -= mastery_threshold
                mastery += 1
        xp += count * gain
        if xp >= threshold:
            xp -= threshold
            level += 1
            result[level] = (rounds, round(float(elapsed / DAY), 3))
    return result


class ProductionPacingTest(unittest.TestCase):
    def test_low_tier_training(self):
        config = load_config(ROOT.parent / "test-v8", expected_version="test-v8")
        path = ROOT.parents[1] / "backend/src/test/resources/production-difficulty.json"
        table = json.loads(path.read_bytes())["productionDifficulty"]
        for category, name, initial, old_days, days in [
            ("gathering", "凝血草", 207, 60.310, (0.644, 24.942, 380.719)),
            ("recipes", "回血丹", 66, 42.021, (0.425, 16.663, 252.337)),
        ]:
            with self.subTest(name=name):
                task = config[category][name]
                gathering = category == "gathering"
                before = milestones(task, gathering=gathering)
                after = milestones(task, gathering=gathering, table=table)
                self.assertEqual(before[10], after[10])
                self.assertEqual(after[10][0], initial)
                self.assertEqual(before[100][1], old_days)
                self.assertEqual(tuple(after[n][1] for n in (20, 50, 100)), days)

def supply_times(config, code, skill_level=40, stocked=None):
    """Expected seconds by tier for one output, including failures and every listed input."""
    table = config["productionDifficulty"]
    task = config["gathering"].get(code) or config["recipes"][code]
    tier = sum(n <= task["level"] for n in table["levels"])
    rank = sum(n <= skill_level for n in table["levels"])
    assert task["level"] <= skill_level
    speed = 1_000_000 + table["speedPpm"][rank - tier]
    costs = [Fraction(0) for _ in range(rank)]
    costs[tier - 1] = Fraction(task["periodMs"] * 1000, speed)
    for name, count in task["inputs"].items():
        if name == stocked:
            continue
        # An upgrade can use a stored pill. With zero stock, make the previous grade directly.
        for i, seconds in enumerate(supply_times(config, name, skill_level)):
            costs[i] += count * seconds
    attempts = Fraction(1_000_000, task["successPpm"] * task["quantity"])
    return [cost * attempts for cost in costs]


def gathering_milestones(config, route):
    """Follow the highest unlocked resource on a fixed path with the starting tool."""
    table = config["productionDifficulty"]
    xp = elapsed = mastery_xp = 0
    mastery = 1
    results = {}
    for level in range(1, 100):
        rank = sum(n <= level for n in table["levels"])
        tier = min(rank, len(route))
        task = config["gathering"][route[tier - 1]]
        if level == task["level"]:
            mastery, mastery_xp = 1, 0
        gap = rank - tier
        # The last available gathering tier is protected when the normal rate becomes zero.
        rates = table["skillXpPpm"]
        gain = Fraction(task["skillXp"] * rates[min(gap, len(rates) - 2)], 1_000_000)
        threshold = 6 * level**2 + 40
        while xp < threshold:
            count = ceil((threshold - xp) / gain)
            required = 3 * mastery**2 + 20
            if mastery < 100:
                count = min(count, ceil(Fraction(required - mastery_xp, task["masteryXp"])))
            speed = 1_000_000 + table["speedPpm"][gap]
            speed += (50_000 if mastery >= 10 else 0) + (100_000 if mastery >= 50 else 0)
            elapsed += Fraction(count * task["periodMs"] * 1_000_000, speed)
            xp += gain * count
            if mastery < 100:
                mastery_xp += task["masteryXp"] * count
                if mastery_xp >= required:
                    mastery_xp -= required
                    mastery += 1
        xp -= threshold
        results[level + 1] = float(elapsed / DAY)
    return results


class FiveTierTest(unittest.TestCase):
    def test_highest_unlocked_gathering_milestones(self):
        config = load_config(ROOT.parent / "test-v9", expected_version="test-v9")
        for route in [("凝血草", "血灵芝", "龙血藤", "赤血参", "血玉参"),
                      ("铁矿石", "赤铁矿", "玄铁矿", "星陨矿", "天陨矿")]:
            results = gathering_milestones(config, route)
            self.assertAlmostEqual(results[40], 1.7855, places=4)
            self.assertAlmostEqual(results[100], 59.9569, places=4)

    def test_fifth_grade_budgets(self):
        config = load_config(ROOT.parent / "test-v9", expected_version="test-v9")
        for item in ("血玉丹", "天元丹"):
            for route in ("", "·进阶"):
                with self.subTest(item=item, route=route):
                    costs = supply_times(config, item + route)
                    self.assertGreaterEqual(costs[4] / sum(costs), Fraction(65, 100))
                    self.assertLessEqual(sum(costs[:3]) / sum(costs), Fraction(20, 100))

    def test_upgrade_saves_time_when_an_earlier_pill_is_available(self):
        config = load_config(ROOT.parent / "test-v9", expected_version="test-v9")
        for name, task in config["recipes"].items():
            if not name.endswith("·进阶"):
                continue
            previous, = (code for code in task["inputs"] if config["items"][code]["category"] == "消耗品")
            stocked = sum(supply_times(config, name, stocked=previous))
            direct = sum(supply_times(config, task["item"]))
            self.assertLess(stocked, direct)
            self.assertLess(direct, sum(supply_times(config, name)))

    def test_all_direct_pill_routes_can_be_supplied_at_unlock(self):
        config = load_config(ROOT.parent / "test-v9", expected_version="test-v9")
        for name, task in config["recipes"].items():
            item = config["items"][task["item"]]
            if item.get("supply") or "toxicity" in item:
                self.assertGreater(sum(supply_times(config, name, task["level"])), 0)
