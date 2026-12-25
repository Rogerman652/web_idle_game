<script setup lang="ts">
import { computed } from 'vue'
import { useGame } from '../store'
import { battleTime, outcomeLabel, type DuelSummary } from '../duel'
import type { EquipmentPreview } from '../types'

const props = defineProps<{ changes: NonNullable<EquipmentPreview['huntChanges']> }>()
const game = useGame()
const targets = computed(() => (game.saved?.availableActivities ?? []).flatMap(t => {
  const code = t.targetCode
  if (t.type !== 'HUNTING' || !code || !props.changes[code]) return []
  const { before, after } = props.changes[code]
  if (before.periodMs === after.periodMs && before.costCenti === after.costCenti &&
      before.outcome === after.outcome && before.turnCount === after.turnCount) return []
  return [{ code, unlocked: t.unlocked, before, after }]
}))
const current = computed(() => targets.value.find(t => t.code === game.saved?.activity?.targetCode))

function text(quote: DuelSummary) {
  const result = quote.turnCount + ' 回合' + outcomeLabel[quote.outcome]
  return quote.periodMs ? result + ' · ' + battleTime(quote.periodMs) + ' · 补给 ' + quote.costCenti / 100 : result
}
</script>

<template>
  <div v-if="targets.length">
    <p v-if="current && !current.after.periodMs" class="danger">当前狩猎将在本轮结算后停止，请调整战术。</p>
    <details :open="!!current">
      <summary>狩猎下轮变化 · {{ targets.length }} 种魔兽</summary>
      <div v-for="row in targets" :key="row.code" class="hunt-change">
        <b>{{ row.code }}{{ row.unlocked ? '' : '（未解锁）' }}</b>
        <small>当前 · {{ text(row.before) }}</small>
        <small :class="row.after.periodMs ? 'accent' : 'danger'">换后 · {{ text(row.after) }}</small>
      </div>
    </details>
  </div>
</template>

<style scoped>
summary { padding: 9px 0; color: var(--accent); }
.hunt-change { border-top: 1px dashed var(--border); padding: 8px 0; }
</style>
