"""Reproduce the local calibration scenarios in docs/numerical/10-数值模拟与验证.md."""
import argparse
import hashlib
import hmac
import json
from collections import Counter
from fractions import Fraction as F
from functools import lru_cache
from math import ceil
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1] / "game-config" / "test-v1"
PPM = 1_000_000
MINUTE = 60_000
DAY = 1440 * MINUTE
REALMS = "斗之气 斗者 斗师 大斗师 斗灵 斗王 斗皇 斗宗 斗尊 半圣 斗圣 斗帝".split()
HOURS = (3, 21, 48, 96, 168, 264, 360, 480, 720, 720, 1440)


def load_config(root=ROOT, *, expected_version="test-v1"):
    manifest = (root / "manifest.json").read_bytes()
    data = json.loads(manifest)
    if data["profile"] != "test" or data["version"] != expected_version:
        raise ValueError(f"Expected {expected_version}")
    config = {"version": data["version"], "sha256": hashlib.sha256(manifest).hexdigest()}
    for entry in data["files"]:
        path = (root / entry["path"]).resolve()
        if not path.is_relative_to(root.resolve()):
            raise ValueError("Path outside version")
        raw = path.read_bytes()
        if hashlib.sha256(raw).hexdigest() != entry["sha256"]:
            raise ValueError(f"Checksum mismatch: {path.name}")
        part = json.loads(raw)
        if config.keys() & part.keys():
            raise ValueError(f"Duplicate configuration key in {path.name}")
        config.update(part)
    return config


@lru_cache(maxsize=16384)
def field(value):
    raw = str(value).encode("utf-8")
    return len(raw).to_bytes(4, "big") + raw


def roll(seed, number, key):
    prefix = field(number) + field(key) + field(0)
    retry = 0
    while True:
        digest = hmac.digest(seed, prefix + field(retry), "sha256")
        draw = int.from_bytes(digest[:4], "big")
        if draw < 4_294_000_000:
            return draw % PPM
        retry += 1


def curve(config):
    bonus = config["arts"]["纳气诀"]["bonusPpm"]
    rows = []
    for index, hours in enumerate(HOURS):
        base = 60 + index * 6
        if index < 2:
            stages = config["stages"][3 * index:3 * index + 3]
            base = stages[0]["rate"]
            thresholds = tuple(stage["required"] for stage in stages)
        else:
            unit = F(hours * 60 * 2 * base * 110, 3 * 100 * 12)
            thresholds = tuple(unit * weight for weight in (3, 4, 5))
        rate = F(base * (PPM + bonus), PPM * MINUTE)
        rows.append((thresholds, rate))
    return rows


@lru_cache(maxsize=128)
def rounds_required(level, xp, craft=False):
    return ceil(F(sum((n * n + 5 if craft else 3 * n * n + 20)
                      for n in range(1, level)), xp))


def specialization(config, switch):
    herb = config["gathering"]["凝血草"]
    tool = config["items"]["二阶药锄"]
    speed = tool["speedPpm"] if switch else 0
    times = [rounds_required(level, herb["masteryXp"]) for level in (10, 50, 100)]
    low, mid, high = times
    duration = (low + F((mid - low) * PPM, 1_050_000 + speed)
                + F((high - mid) * PPM, 1_150_000 + speed))
    return times, duration * herb["periodMs"] / DAY


def gain(amount, reserve, interval, row):
    """Use cumulative realm progress since all three stages have the same rate."""
    thresholds, rate = row
    cap = sum(thresholds)
    time = min(interval, (cap - amount) / rate)
    amount += time * rate
    reserve_time = min(interval - time, (F(thresholds[-1], 5) - reserve) * 2 / rate)
    reserve += reserve_time * rate / 2
    return amount, reserve, interval - time - reserve_time


def threshold(number, cfg, failures):
    chance = cfg["successPpm"] if number == 1 else (85 - 5 * number) * 10_000
    return min(PPM, chance + failures * cfg["pityPpm"])


def failure(amount, reserve, late, cfg):
    loss = ceil(F(late * cfg["lossPpm"], PPM))
    return amount - loss + min(loss, reserve), max(0, reserve - loss)


def fixed_cases(config):
    herb = config["gathering"]["凝血草"]
    pill = config["recipes"]["回血丹"]
    period = herb["periodMs"]
    row = curve(config)[0]
    amount, reserve, _ = gain(0, 0, 140 * MINUTE, row)
    cfg = config["breakthrough"]
    cases = {}
    for saved in (0, 1):
        rounds = 60 // pill["inputs"]["凝血草"] + saved
        cases[str(saved)] = [rounds * pill["quantity"], 25 - rounds * pill["periodMs"] // MINUTE]
    return {
        "herbs72h": 3 * DAY // period * herb["quantity"],
        "rounds630s": 1 + (630_000 - period) * 105 // (period * 100),
        "pillsAndMinutes": cases,
        "lateAndReserve": [int(amount - sum(row[0][:2])), int(reserve)],
        "attemptsPpm": [threshold(1, cfg, n) for n in range(3)],
        "herbsUsed": 3 * cfg["quantity"],
    }


class Player:
    def __init__(self, config, rows, sample):
        self.config = config
        self.rows = rows
        self.sample = sample
        self.realm = self.failures = self.attempts = self.run = self.number = 0
        self.progress = self.amount = self.reserve = 0
        self.activity = None
        self.mastery = Counter()
        self.stock = Counter()
        self.time = Counter()
        self.arrivals = []
        self.cost_per_bar = config["recipes"]["铁锭"]["inputs"]["铁矿石"]

    def choose(self, activity):
        if activity == self.activity:
            return
        self.activity = activity
        self.progress = self.number = 0
        self.run += 1
        self.seed = hashlib.sha256(f"{self.sample}:run:{self.run}".encode()).digest()

    def needs(self):
        target = self.realm + 1
        cfg = self.config["breakthrough"]
        if target == 1:
            return {cfg["item"]: cfg["quantity"]}
        return {"聚灵草": target * 20, "铁锭": target * 5}

    def decide(self, now):
        cfg = self.config["breakthrough"]
        thresholds, _ = self.rows[self.realm]
        needs = self.needs()
        if self.amount == sum(thresholds) and all(self.stock[k] >= v for k, v in needs.items()):
            self.stock.subtract(needs)
            self.attempts += 1
            seed = hashlib.sha256(f"{self.sample}:attempt:{self.attempts}".encode()).digest()
            if roll(seed, 1, "breakthrough") < threshold(self.realm + 1, cfg, self.failures):
                self.realm += 1
                self.arrivals.append(now)
                self.amount, self.reserve, self.failures = self.reserve, 0, 0
                if self.realm == len(self.rows):
                    return
            else:
                self.amount, self.reserve = failure(self.amount, self.reserve, thresholds[-1], cfg)
                self.failures += 1
            needs = self.needs()
        for item, count in needs.items():
            shortage = count - self.stock[item]
            if shortage > 0:
                if item == "铁锭" and self.stock["铁矿石"] < shortage * self.cost_per_bar:
                    item = "铁矿石"
                self.choose(item)
                return
        self.choose("修炼")

    def advance(self, elapsed):
        if self.activity not in ("修炼", None):
            remaining = self.produce(elapsed)
            self.time["work"] += elapsed - remaining
            if not remaining:
                return
            elapsed = remaining
        if self.activity == "修炼":
            self.amount, self.reserve, idle = gain(self.amount, self.reserve, elapsed, self.rows[self.realm])
            self.time["training"] += elapsed - idle
            if self.reserve < F(self.rows[self.realm][0][-1], 5):
                return
            self.choose(None)
            elapsed = idle
        self.time["idle"] += elapsed

    def produce(self, elapsed):
        name = self.activity
        craft = name == "铁锭"
        task = self.config["recipes" if craft else "gathering"][name]
        levels = [(level, rounds_required(level, task["masteryXp"], craft))
                  for level in (10, 25, 50, 75, 90, 100)]
        # Each speed/reward change takes effect on the following cycle.
        while elapsed > 0:
            done = self.mastery[name]
            level = max((lv for lv, limit in levels if done >= limit), default=1)
            speed = 100 + 5 * (level >= 10) + 10 * (not craft and level >= 50)
            period = F(task["periodMs"] * 100, speed)
            possible = self.progress + elapsed / period
            budget = min(int(possible), next((n - done for _, n in levels if n > done), int(possible)))
            if not budget:
                self.progress = possible
                return 0
            extra = (100_000 * (level >= 75) if craft else
                     task["extraPpm"] + 50_000 * (level >= 25) + 100_000 * (level >= 75))
            rare = task["rarePpm"] * (120 if level >= 90 else 100) // 100
            quantity = task["quantity"] + (not craft and level >= 100)
            for n in range(1, budget + 1):
                self.number += 1
                if craft and (level < 25 or roll(self.seed, self.number, "saving") >= 50_000):
                    self.stock["铁矿石"] -= self.cost_per_bar
                self.stock[name] += quantity
                if extra and roll(self.seed, self.number, "extra") < extra:
                    self.stock[name] += 1
                if rare and roll(self.seed, self.number, "rare") < rare:
                    self.stock[task["rareItem"]] += 1
                if craft and self.stock["铁矿石"] < self.cost_per_bar:
                    self.mastery[name] += n
                    remaining = elapsed - (n - self.progress) * period
                    self.choose("修炼")
                    return remaining
            self.mastery[name] += budget
            elapsed -= (budget - self.progress) * period
            self.progress = 0
        return 0


def run(config, rows, sample, hours, days=365):
    player = Player(config, rows, sample)
    player.choose("凝血草")
    player.advance(15 * MINUTE)
    player.choose("修炼")
    previous = 15 * MINUTE
    for day in range(days + 1):
        for hour in ((11, 12, 18, 22) if not day else hours):
            now = day * DAY + (hour - 8) * 60 * MINUTE
            if now > days * DAY:
                return player
            player.advance(now - previous)
            player.decide(now)
            previous = now
            if player.realm == len(rows):
                return player
    return player


def summary(config, rows, count, hours):
    group = [run(config, rows, n, hours) for n in range(1, count + 1)]
    result = {}
    for i, name in enumerate(REALMS[1:]):
        arrivals = sorted(p.arrivals[i] for p in group if i < p.realm)
        def percentile(percent):
            rank = (count * percent + 99) // 100
            return round(arrivals[rank-1] / DAY, 3) if len(arrivals) >= rank else None
        result[name] = {"missed": count - len(arrivals), "rate": len(arrivals) / count,
                        "p50Days": percentile(50), "p90Days": percentile(90)}
    result["meanDays"] = {k: round(float(sum(p.time[k] for p in group) / count / DAY), 3)
                          for k in ("training", "work", "idle")}
    result["meanFailures"] = sum(p.attempts - p.realm for p in group) / count
    result["firstMissedSample"] = next((p.sample for p in group if p.realm < len(rows)), None)
    return result


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--samples", type=int, default=0)
    args = parser.parse_args()
    if args.samples < 0:
        parser.error("samples must be non-negative")
    config = load_config()
    rows = curve(config)
    hours = [float(sum(t) / rate * F(3, 2) / MINUTE / 60) for t, rate in rows]
    result = {"version": config["version"], "sha256": config["sha256"],
              "fixed": fixed_cases(config), "referenceHours": hours,
              "referenceDays": sum(hours) / 24, "samples": args.samples,
              "specializationDays": [round(float(specialization(config, use)[1]), 4) for use in (False, True)]}
    if args.samples:
        result["active"] = summary(config, rows, args.samples, (8, 12, 18, 22))
        result["infrequent"] = summary(config, rows, args.samples, (8, 20))
    print(json.dumps(result, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
