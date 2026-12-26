<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { battleTime, compareQuotes, outcomeLabel, tacticName, type Battle, type BattlePreview, type Rotation } from '../duel'
import { time } from '../format'
import { elapsed } from '../hunting'
import { useGame } from '../store'
import type { ActivityType, Snapshot } from '../types'
import DuelReplay from './DuelReplay.vue'
import GameButton from './GameButton.vue'
import TacticsEditor from './TacticsEditor.vue'

const props = defineProps<{ snapshot: Snapshot; type: ActivityType; targetCode: string; plan: BattlePreview; now: number }>()
const emit = defineEmits<{ saved: []; editing: [value: boolean] }>()
const game = useGame()
const active = computed(() => props.snapshot.activity?.targetCode === props.targetCode &&
  props.snapshot.activity.type === props.type ? props.snapshot.activity : null)
const locked = computed<Battle | undefined>(() => {
  const round = active.value?.huntRound
  if (round?.duel) return { ...round, duel: round.duel }
  return undefined
})
const last = computed(() => props.snapshot.lastBattle?.duel.targetCode === props.targetCode
  ? props.snapshot.lastBattle : undefined)
const view = ref<'next' | 'live' | 'last'>()
const tab = computed(() => {
  if (view.value === 'last' && last.value) return 'last'
  return view.value !== 'next' && locked.value ? 'live' : 'next'
})
const liveIndex = computed(() => locked.value && tab.value === 'live'
  ? Math.floor(elapsed(props.snapshot, props.now) * locked.value.duel.turnCount / locked.value.periodMs) : undefined)
const draft = ref<Rotation>()
const liveHunt = computed(() => !draft.value && props.type === 'HUNTING' && tab.value === 'live')
const line = ref(0)
const trial = ref<BattlePreview>()
const failed = ref(false)
const retry = ref(0)
const dirty = computed(() => draft.value && JSON.stringify(draft.value) !== JSON.stringify(props.plan.duel.rotation))
const showing = computed(() => {
  if (draft.value) return dirty.value ? trial.value : props.plan
  if (tab.value === 'live') return locked.value
  if (tab.value === 'last') return last.value
  return props.plan
})
const source = computed(() => draft.value ? '草稿' : tab.value === 'next' ? '下轮' : tab.value === 'last' ? '上场' : '本轮')
const difference = computed(() => dirty.value && trial.value ? compareQuotes(props.plan, trial.value) : '')
watch(() => !!draft.value, editing => emit('editing', editing))

function edit() {
  line.value = 0
  draft.value = props.plan.duel.rotation.map(row => [...row])
}
function body(rotation: Rotation) {
  return { type: props.type, targetCode: props.targetCode, rotation: rotation.map(r => [...r]) }
}

// 同一装备和战术下的周期同步不打断试招。换装或修改草稿时作废旧响应。
watch([() => JSON.stringify(draft.value), () => JSON.stringify(props.plan), retry], async (_, __, onCleanup) => {
  let stale = false
  onCleanup(() => { stale = true })
  trial.value = undefined
  failed.value = false
  if (!draft.value || !dirty.value) return
  const result = await game.query<{ battle: BattlePreview }>('/combat/preview', body(draft.value), 'POST')
  if (stale) return
  if (result?.battle.duel.targetCode === props.targetCode) trial.value = result.battle
  else failed.value = true
})

async function save() {
  if (!draft.value || !dirty.value || !trial.value) return
  const reset = !trial.value.custom
  if (await game.act('/combat/tactics', body(reset ? [] : draft.value))) {
    game.notice = props.targetCode + (reset ? '已恢复稳进' : '战术已保存') + (active.value ? '，从下一轮起生效。' : '。')
    emit('saved')
  }
}
</script>

<template>
  <section class="planner" aria-label="斗气回合战">
    <div v-if="snapshot.alchemy" class="split">
      <RouterLink :to="{ name: 'crafting', query: { target: '护心丹' } }">炼制护心丹 ↗</RouterLink>
      <small>剩余 {{ snapshot.alchemy.guardRounds }} 场 · 首回合护盾 +{{ snapshot.alchemy.guardShield }}
        <template v-if="locked?.duel.openingShield">（含已开轮）</template>
      </small>
    </div>
    <div v-if="!draft" class="switches">
      <div v-if="locked || last" role="group" aria-label="战报来源" class="choices-bar">
        <button v-if="locked" :aria-pressed="tab === 'live'" @click="view = 'live'">本轮锁定</button>
        <button :aria-pressed="tab === 'next'" @click="view = 'next'">下轮试算</button>
        <button v-if="last" :aria-pressed="tab === 'last'" @click="view = 'last'">上一场</button>
      </div>
      <h3 v-else>下轮试算</h3>
      <button class="edit" :disabled="game.locked" @click="edit">编排战术</button>
    </div>
    <div class="lab" :class="{ editing: draft }">
      <TacticsEditor v-if="draft" v-model="draft" v-model:index="line" :plan="plan" :busy="game.busy" />
      <div class="results">
        <section v-if="draft" class="compare" aria-label="保存前对比">
          <div class="quote">
            <b>原战术 · {{ tacticName(plan.templates, plan.duel.rotation) }}</b>
            <span>{{ plan.duel.turnCount }} 回合{{ outcomeLabel[plan.duel.outcome] }}</span>
            <span v-if="plan.periodMs">{{ battleTime(plan.periodMs) }} · 补给 {{ plan.costCenti / 100 }}</span>
          </div>
          <p v-if="failed" role="alert">试招失败，草稿已保留。<button @click="retry++">重新试招</button></p>
          <p v-else-if="!showing" role="status">正在试招…</p>
        </section>
        <template v-if="showing">
          <div class="quote result" :class="{ loss: showing.duel.outcome !== 'WIN' }" aria-live="polite">
            <b>{{ source }} · {{ tacticName(plan.templates, showing.duel.rotation) }}</b>
            <span v-if="showing.duel.openingShield">护心丹 · 首回合护盾 +{{ showing.duel.openingShield }}</span>
            <strong>{{ liveHunt ? '预计 ' : '' }}{{ showing.duel.turnCount }} 回合{{ outcomeLabel[showing.duel.outcome] }}</strong>
            <span v-if="showing.periodMs">{{ battleTime(showing.periodMs) }} · 补给 {{ showing.costCenti / 100 }} 点</span>
            <span v-else>敌方剩余生命 {{ showing.duel.enemyHp }} · 无法开轮</span>
          </div>
          <p v-if="difference" role="status">{{ difference }}</p>
          <p v-else-if="draft && showing.duel.outcome !== 'WIN'" role="alert">保存后此目标将无法开新轮。已锁定的一轮仍会正常结算。</p>
          <p v-else-if="!draft && tab === 'last'">上一场已于 {{ time(last!.atMs) }} 结算。</p>
          <p v-else-if="liveHunt">击杀后自动结算，战果可在「上一场」查看。新战术从下一轮开始生效。</p>
          <p v-else-if="!draft && tab === 'live'">本轮结果已锁定，进度仅用于回看。新战术从下一轮开始生效。</p>
          <p v-else-if="!draft && active && !locked">旧版在途轮没有战报。这里展示下一轮试算。</p>
        </template>
        <div v-if="draft" class="decisions">
          <GameButton primary :disabled="game.locked || !dirty || !trial" :busy="game.busy" @click="save">
            {{ trial && !trial.custom ? '恢复稳进' : '保存战术' }}
          </GameButton>
          <GameButton :disabled="game.busy" @click="draft = undefined">取消编辑</GameButton>
          <small>仅对此目标生效。试招不消耗补给。</small>
        </div>
        <template v-if="showing">
          <p v-if="draft && line >= showing.duel.turnCount" role="status">
            交锋在第 {{ showing.duel.turnCount }} 回合结束，第 {{ line + 1 }} 行未执行。
          </p>
          <DuelReplay :key="draft ? 'draft' : tab === 'live' ? 'live' + active?.roundNo : tab"
            :duel="showing.duel" :player="snapshot.name" :focus-index="draft ? line : undefined"
            :live-index="draft ? undefined : liveIndex" :live-hunt="liveHunt" />
          <div class="footnote">
            <span>{{ showing.duel.method }} · {{ showing.duel.style }} · 基础吸气 {{ showing.duel.draw }} 枚 / 回合</span>
            <span>每轮最多 {{ showing.duel.maxTurns }} 回合 · 临战生命与气池每轮重置</span>
          </div>
        </template>
      </div>
    </div>
    <slot v-if="!draft" />
  </section>
</template>

<style scoped>
.planner { margin-bottom: 20px; padding-bottom: 14px; border-bottom: 1px solid var(--border); }
.switches, .choices-bar, .quote, .decisions, .footnote { display: flex; flex-wrap: wrap; align-items: center; gap: 6px 12px; }
.switches, .footnote { justify-content: space-between; }
.switches, .decisions { margin-bottom: 12px; }
.switches h3 { margin: 0; font-size: 20px; }
.choices-bar { gap: 6px; }
.switches button { padding: 8px 12px; font-size: 14px; }
button.edit { background: var(--accent); color: white; border-color: var(--accent); font-size: 16px; }
button.edit:hover:not(:disabled) { background: #0a473a; }
.lab.editing { display: grid; align-items: start; gap: 18px; grid-template-columns: minmax(0, 1fr); }
.results { min-width: 0; }
.compare .quote { border-bottom: 1px solid var(--border); }
.quote { padding: 10px 14px; background: #78644309; font-size: 14px; }
.quote b { margin-right: auto; }
.result { color: var(--accent); background: #14625110; border-top: 2px solid currentColor; }
.result b { font-weight: 600; color: inherit; }
.result strong { font-size: 18px; }
.loss { color: var(--red); background: #a535250e; }
.decisions { margin-top: 10px; }
.footnote { margin-top: 8px; color: var(--muted); font-size: 14px; }
@container (min-width: 780px) {
  .lab.editing { grid-template-columns: minmax(335px, .78fr) minmax(0, 1.22fr); }
}
@container (max-width: 475px) {
  .switches button { flex: 1; padding-inline: 6px; }
  .choices-bar { width: 100%; }
  .switches h3 { flex: 1; }
  .quote span { width: 100%; }
  .decisions button { flex: 1; }
}
</style>
