<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { equipmentChanges, percent } from '../format'
import { useGame } from '../store'
import type { EquipmentPreview, Item } from '../types'
import GameButton from './GameButton.vue'
import SecretComparison from './SecretComparison.vue'

const game = useGame()
const emit = defineEmits<{ changed: [] }>()
const preview = ref<EquipmentPreview>()
const selectedId = ref<string>()
const selected = computed(() => game.saved?.inventory.find(i => i.stackId === selectedId.value))
const current = computed(() => game.saved?.inventory.find(i => i.slot === selected.value?.equipSlot))
const verb = computed(() => selected.value?.slot ? '卸下' : '穿戴')
let request = 0

// 同步可能改变当前穿戴或候选归属，不能确认旧对比。
watch([() => current.value?.stackId, () => selected.value?.slot, () => selected.value?.stackId], () => {
  preview.value = undefined
  request++
}, { flush: 'sync' })

async function inspect(item: Item) {
  if (game.locked || (item.slot && item.category !== '装备')) return
  selectedId.value = item.stackId
  preview.value = undefined
  game.error = ''
  const id = ++request
  const data = await game.query<EquipmentPreview>('/equipment/preview', {
    stackId: item.stackId, action: item.slot ? 'UNEQUIP' : 'EQUIP', quantity: '1',
  })
  if (id === request) preview.value = data
}

async function confirmChange() {
  const item = selected.value
  if (!item || !preview.value || game.locked) return
  const label = verb.value
  const url = item.slot ? '/equipment/unequip' : '/equipment/equip'
  const body = { stackId: item.stackId, slot: preview.value.slot }
  preview.value = undefined
  if (await game.act(url, body)) {
    game.notice = label + '成功。'
    emit('changed')
  }
}
</script>
<template>
  <slot :inspect="inspect" :selected="selected" />
  <p v-if="game.error" role="alert">{{ game.error }}</p>
  <div v-if="preview && selected" class="work-block">
    <h3>{{ preview.slot }} · {{ verb }} {{ selected.quality }} {{ selected.name }}</h3>
    <template v-if="selected.category === '工具'">
      <p>速度加成 {{ percent(current?.speedPpm ?? 0) }} → {{ percent(selected.speedPpm) }}</p>
      <p>成功率加成 {{ percent(current?.successPpm ?? 0) }} → {{ percent(selected.successPpm) }}</p>
    </template>
    <template v-else>
      <p>{{ equipmentChanges(preview) || '战斗属性不变' }}</p>
      <SecretComparison :preview="preview" />
    </template>
    <GameButton primary :disabled="game.locked" @click="confirmChange">确认{{ verb }}</GameButton>
  </div>
</template>
