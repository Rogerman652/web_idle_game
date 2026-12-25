<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { percent } from '../format'
import type { DuelReport } from '../duel'
import InkIcon from './InkIcon.vue'
import QiBeads from './QiBeads.vue'

const props = defineProps<{ duel: DuelReport; player: string; liveIndex?: number; focusIndex?: number }>()
// 点击回合只移动回看位置。本轮未手选时按服务端快照推算展示进度。
const cursor = ref<number>()
watch(() => props.focusIndex, () => { cursor.value = undefined })
const index = computed(() => Math.min(props.duel.turns.length - 1,
  cursor.value ?? props.liveIndex ?? props.focusIndex ?? 0))
const turn = computed(() => props.duel.turns[index.value])
const enemyAction = computed(() => {
  const t = turn.value
  if (!t.enemyFirst && !t.enemyHp) return '敌方已败，未能出手'
  if (!t.incoming) return '敌方蓄力，本回合不造成伤害'
  const result = [t.intent + ' ' + t.incoming]
  if (t.blocked) result.push('护盾抵消 ' + t.blocked)
  result.push(t.taken ? '受伤 ' + t.taken : '完全格挡')
  if (t.sealed) result.push('下回合少吸一枚气')
  if (t.enemyRestored) result.push('敌方回复 ' + t.enemyRestored)
  return result.join(' · ')
})
</script>

<template>
  <section v-if="turn" class="replay" aria-label="逐回合战报">
    <div class="field">
      <div class="fighter">
        <img class="figure" src="../assets/ink/characters/cultivator.png" alt="" />
        <div class="vitals">
          <strong>{{ player }}</strong>
          <small>攻击 {{ duel.attack }} · 防御 {{ duel.defense }}</small>
          <div class="life"><i :style="{ width: turn.hp / duel.maxHp * 100 + '%' }" /></div>
          <b>生命 {{ turn.hp }} / {{ duel.maxHp }}</b>
        </div>
      </div>
      <div class="intent">
        <small>{{ turn.enemyFirst ? '敌方先手' : '我方先手' }}</small>
        <strong>{{ turn.intent }}</strong>
        <small>{{ turn.incoming ? '来袭 ' + turn.incoming : '蓄力中' }}</small>
      </div>
      <div class="fighter opponent">
        <InkIcon :code="duel.targetCode" />
        <div class="vitals">
          <strong>{{ duel.enemy }}</strong>
          <small>攻击 {{ duel.enemyAttack }} · 护甲 {{ turn.armor }}</small>
          <div class="life"><i :style="{ width: turn.enemyHp / duel.enemyMaxHp * 100 + '%' }" /></div>
          <b>生命 {{ turn.enemyHp }} / {{ duel.enemyMaxHp }}</b>
        </div>
      </div>
    </div>
    <div class="rounds" role="group" aria-label="查看回合">
      <strong>第 {{ turn.number }} 回合</strong>
      <button v-for="(t,i) in duel.turns" :key="t.number" :aria-pressed="index === i"
        :aria-label="'查看第 ' + t.number + ' 回合 · ' + t.intent" @click="cursor = i">
        {{ t.number }}<span>{{ t.intent }}</span>
      </button>
      <button v-if="liveIndex != null && cursor != null" class="text" @click="cursor = undefined">跟随进度</button>
    </div>
    <div class="qi">
      <strong>气池</strong>
      <QiBeads :values="turn.pool" :carried="turn.pool.length - turn.gathered.length" />
      <small>吸入 {{ turn.gathered.length }} · 上限 {{ duel.capacity }}
        <template v-if="turn.gathered.length < turn.pool.length"> · 下划线为上回合留存</template>
      </small>
      <span class="balance">余气 <QiBeads v-if="turn.left" :values="turn.left" compact /><b v-else>无</b></span>
    </div>
    <ol class="sequence">
      <li v-if="turn.enemyFirst" class="enemy">{{ enemyAction }}</li>
      <li v-for="(step,i) in turn.steps" :key="i" :class="{ skipped: step.skipped }">
        <span class="move"><InkIcon v-if="step.element && !step.skipped" :code="step.name" />{{ step.name }}</span>
        <template v-if="step.skipped">跳过 · {{ step.effect }}</template>
        <template v-else>
          <QiBeads v-if="step.spent" :values="step.spent" compact />
          <strong v-if="step.affinity" class="accent">合气</strong>
          <strong v-if="step.chain" class="combo">连招</strong>
          <span v-if="step.boostPpm">增伤 {{ percent(step.boostPpm) }}</span>
          <span v-if="step.absorbed">敌盾抵消 {{ step.absorbed }}</span>
          <b v-if="step.damage" class="damage">造成 {{ step.damage }} 伤害</b>
          <span v-if="step.effect">{{ step.effect }}</span>
        </template>
      </li>
      <li v-if="turn.burn" class="damage">灼烧穿盾 · 造成 {{ turn.burn }} 伤害</li>
      <li v-if="!turn.enemyFirst" class="enemy">{{ enemyAction }}</li>
    </ol>
    <div class="foot">
      <span>生命与护甲显示回合末数值</span>
      <span>我方护盾 {{ turn.shield - turn.blocked }}</span>
      <span v-if="turn.enemyShield">敌方护盾 {{ turn.enemyShield }}</span>
      <span v-if="turn.restored" class="accent">本回合共回复 {{ turn.restored }}</span>
      <span v-if="!turn.hp || !turn.enemyHp || turn.number === duel.maxTurns">交锋结束</span>
    </div>
  </section>
</template>

<style scoped>
.replay { container-type: inline-size; border: 1px solid var(--border); background: #fffcf485; }
.field {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto minmax(0, 1fr);
  align-items: center;
  padding: 16px clamp(8px, 2.5cqi, 24px);
  gap: clamp(6px, 2cqi, 24px);
  background: linear-gradient(90deg, #f9f4e9f0, #fffaf17a 48%, #fffaf1ee),
    url(../assets/ink/backgrounds/mountains.webp) center 58% / cover;
}
.fighter { display: flex; gap: 12px; align-items: center; }
.figure, .opponent .ink-icon {
  --size: clamp(70px, 13cqi, 124px);
  width: var(--size);
  height: var(--size);
  object-fit: cover;
  object-position: center 12%;
  margin: 0;
  border-radius: 50%;
}
.opponent { flex-direction: row-reverse; text-align: right; }
.vitals { flex: 1; overflow-wrap: anywhere; font-size: 14px; }
.vitals strong { font: bold clamp(17px, 3cqi, 23px) var(--serif); }
.life { height: 8px; margin: 6px 0 2px; background: #28251825; border-radius: 2px; overflow: hidden; }
.life i { display: block; height: 100%; background: var(--accent); }
.opponent i { margin-left: auto; background: var(--cinnabar); }
.intent { text-align: center; background: #fffaf1d9; border-block: 1px solid var(--line); padding: 6px 10px; }
.intent strong { font: bold 22px var(--serif); letter-spacing: .1em; color: var(--cinnabar); }
.rounds, .qi, li, .balance, .move, .foot { display: flex; flex-wrap: wrap; gap: 6px 12px; align-items: center; }
.rounds, .qi, .foot { padding: 10px 14px; border-top: 1px solid var(--border); }
.rounds { gap: 6px; }
.rounds strong { margin-right: 6px; font: bold 17px var(--serif); }
.rounds button { min-width: 48px; padding: 2px 6px; font-size: 14px; line-height: 1.35; gap: 0; flex-direction: column; }
.rounds button[aria-pressed=true] { color: white; background: var(--accent); border-color: var(--accent); }
.qi, .foot { background: #7561390b; }
.balance { margin-left: auto; font-size: 14px; }
.sequence { list-style: none; margin: 0; padding: 0 14px; }
li { padding: 7px 0; font-size: 14px; border-bottom: 1px dashed var(--border); }
li:last-child { border: none; }
.move { min-width: 7em; font-weight: 600; gap: 2px; }
.skipped { color: var(--muted); padding: 4px 0; }
.skipped .move { font-weight: 400; }
.enemy, .damage { color: var(--red); font-weight: 600; }
.combo { color: #694581; }
.foot { font-size: 14px; color: var(--muted); }
@container (max-width: 590px) {
  .fighter { flex-direction: column; text-align: center; gap: 4px; }
  .vitals { width: 100%; }
  .intent { padding: 5px; }
  .qi { gap: 10px; }
  .qi small { order: 1; width: 100%; }
  .rounds, .qi, .foot { padding: 9px; }
  .sequence { padding: 0 9px; }
  .move { min-width: auto; }
}
@container (max-width: 365px) {
  .field { grid-template-columns: repeat(2, minmax(0, 1fr)); align-items: start; }
  .intent { grid-row: 2; grid-column: span 2; display: flex; justify-content: center; align-items: center; gap: 10px; }
  .intent strong { font-size: 17px; }
}
</style>
