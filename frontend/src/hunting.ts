import { duration, owned } from './format'
import { battleTime, outcomeLabel } from './duel'
import type { HuntRound, Snapshot } from './types'

type HuntState = Pick<Snapshot, 'activity' | 'inventory' | 'settledAtMs' | 'pillCenti' | 'supplyCenti'>

export const rounded = (value: number) => Number(value.toFixed(2))

export function elapsed(s: HuntState, now: number) {
  const a = s.activity
  if (!a?.periodMs) return 0
  return Math.min(a.periodMs, Math.round(a.periodMs * a.progressPpm / 1e6) + Math.max(0, now - s.settledAtMs))
}

// 只估算当前属性不变时的产量。库存、实际进度和掉落都由服务端决定。
export function forecast(s: HuntState, plan: HuntRound, now = s.settledAtMs, target?: string) {
  const current = !target || s.activity?.targetCode === target ? s.activity?.huntRound : undefined
  const pills = owned(s.inventory, '回血丹')
  const pill = s.pillCenti
  if (!pill || s.supplyCenti == null) throw new Error('狩猎快照缺少补给数据')
  const supply = BigInt(pills) * BigInt(pill) + BigInt(s.supplyCenti) - BigInt(current?.costCenti ?? 0)
  // 失利时新轮没有报价。已锁定的一轮仍照常结算。
  let rounds = plan.costCenti > 0 && supply > 0 ? supply / BigInt(plan.costCenti) : 0n
  const normal = plan.afterGuard
  let later = 0n
  if (normal && rounds > BigInt(normal.guardedRounds)) {
    rounds = BigInt(normal.guardedRounds)
    const rest = supply - BigInt(plan.costCenti) * rounds
    if (normal.costCenti > 0) later = rest / BigInt(normal.costCenti)
  }
  const remaining = (current?.periodMs ?? 0) - (current ? elapsed(s, now) : 0)
  const kills = plan.periodMs > 0 ? 3600000 / plan.periodMs : 0
  const base = { ...plan.drops }
  if (plan.extraHidePpm) base.魔兽皮 ??= 0
  const drops = Object.entries(base).map(([name, rate]) => ({
    name, rate, expected: rounded(kills * (rate + (name === '魔兽皮' ? plan.extraHidePpm : 0)) / 1e6),
  }))
  return {
    pills, kills: rounded(kills), doses: rounded(kills * plan.costCenti / pill), drops,
    rounds: (rounds + later + (current ? 1n : 0n)).toString(),
    time: duration(remaining + Number(rounds) * plan.periodMs + Number(later) * (normal?.periodMs ?? 0)),
  }
}

export function huntComparison(s: HuntState, before: HuntRound, after: HuntRound, target?: string) {
  function metrics(plan: HuntRound) {
    const f = forecast(s, plan, s.settledAtMs, target)
    const rows: Record<string, string> = {
      ...(plan.duel ? {
        战况: plan.duel.turnCount + ' 回合' + outcomeLabel[plan.duel.outcome],
        单轮耗时: battleTime(plan.periodMs),
        单轮补给: plan.costCenti ? plan.costCenti / 100 + ' 点' : '—',
      } : {}),
      '击杀 / 时': String(f.kills), '耗丹 / 时': String(f.doses), 预计续航: f.time,
    }
    for (const drop of f.drops) rows[drop.name + ' / 时'] = String(drop.expected)
    return rows
  }
  const a = metrics(before), b = metrics(after)
  return Object.keys({ ...a, ...b }).map(key => ({ key, before: a[key] ?? '0', after: b[key] ?? '0' }))
}
