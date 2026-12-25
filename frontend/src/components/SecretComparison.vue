<script setup lang="ts">
import { computed } from 'vue'
import { duration } from '../format'
import type { EquipmentPreview } from '../types'
import { useGame } from '../store'

const props = defineProps<{ preview: Pick<EquipmentPreview, 'before' | 'after'>; method?: boolean }>()
const game = useGame()
const rows = computed(() => {
  const { before, after } = props.preview
  return (game.saved?.availableActivities ?? []).flatMap(t => {
    if (!t.secret || !t.targetCode || !t.unlocked) return []
    const a = before.secretPeriods?.[t.targetCode], b = after.secretPeriods?.[t.targetCode]
    const set = t.secret.setName
    const stop = t.secret.minimumPower && set && ((after.sets?.[set] ?? 0) < 6 ||
      (after.combatPower ?? 0) < t.secret.minimumPower)
    return a != null && b != null && (a !== b || stop) ? [{ name: t.targetCode, a, b, stop }] : []
  })
})
</script>
<template>
  <div v-if="rows.length">
    <p v-if="rows.some(r => r.stop)" class="danger">{{ method ? '更换功法或斗技' : '换装' }}后将无法挑战试炼，正在进行的试炼会立即停止。</p>
    <p v-if="rows.some(r => !r.stop && !r.b && game.saved?.activity?.targetCode === r.name)" class="danger">当前秘境将在本轮结算后停止，请调整战术。</p>
    <details>
      <summary>秘境下轮耗时变化 · {{ rows.length }} 关</summary>
      <div v-for="row in rows" :key="row.name" class="split">
        <span>{{ row.name }}</span>
        <b>{{ row.a ? duration(row.a) : '无法获胜' }} → {{ row.stop ? '不可挑战' : row.b ? duration(row.b) : '无法获胜' }}</b>
      </div>
    </details>
  </div>
</template>
