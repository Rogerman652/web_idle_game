<script setup lang="ts">
import { computed } from 'vue'
import { roleFor, roleLabel, type Dose, type Formula } from '../alchemy'
import { owned } from '../format'
import { useGame } from '../store'
import InkIcon from './InkIcon.vue'

const props = defineProps<{
  position: keyof Formula
  dose: Dose
  expected: string
  fixed: boolean
}>()
const emit = defineEmits<{ change: [dose: Dose]; remove: [] }>()
const s = computed(() => useGame().saved!)
const book = computed(() => s.value.alchemy!)
const role = computed(() => roleFor(props.position))
const title = computed(() => roleLabel[props.position])
const herb = computed(() => book.value.herbs[props.dose.itemCode])
const options = computed(() => {
  const field = role.value === 'guide' ? 'nature' : role.value
  const rows = Object.entries(book.value.herbs).map(([code, item]) => ({
    code, effect: item[field],
    text: code + ' · ' + (field === 'nature' ? '' : item[field] + ' ') + item.nature +
      ' · 力 ' + item.power + ' · 有 ' + owned(s.value.inventory, code),
  }))
  return [
    { title: '符合' + props.expected + (field === 'nature' ? '性' : '药效'), rows: rows.filter(v => v.effect === props.expected) },
    { title: '其他药材', rows: rows.filter(v => v.effect !== props.expected) },
  ]
})
const nature = computed(() => herb.value?.nature ?? '平')
function update(event: Event, quantity: boolean) {
  const value = (event.target as HTMLSelectElement).value
  emit('change', quantity ? { ...props.dose, quantity: Number(value) } : { ...props.dose, itemCode: value })
}
</script>

<template>
  <div class="dose">
    <InkIcon :code="dose.itemCode" />
    <div class="controls">
      <template v-if="fixed">
        <strong>{{ dose.itemCode }} ×{{ dose.quantity }}</strong>
        <small>指定丹引 · 性平 · 不可替换</small>
      </template>
      <template v-else>
        <div class="fields">
          <select :aria-label="title + '药材'" :value="dose.itemCode" @change="update($event, false)">
            <optgroup v-for="group in options" :key="group.title" :label="group.title">
              <option v-for="choice in group.rows" :key="choice.code" :value="choice.code">
                {{ choice.code === dose.itemCode ? choice.code : choice.text }}
              </option>
            </optgroup>
          </select>
          <select :aria-label="title + '份数'" :value="dose.quantity" @change="update($event, true)">
            <option v-for="n in book.furnace.capacity" :key="n" :value="n">×{{ n }}</option>
          </select>
        </div>
        <div class="details">
          <span :class="{ cold: nature === '寒', danger: nature === '热' }">性{{ nature }}</span>
          <span v-if="role !== 'guide'">{{ herb[role] }}</span>
          <span>药力 {{ herb.power }} / 份</span>
          <span>持有 {{ owned(s.inventory, dose.itemCode) }}</span>
        </div>
      </template>
    </div>
    <button v-if="position !== role" class="text" :aria-label="'移除' + title" @click="emit('remove')">移除</button>
  </div>
</template>

<style scoped>
.dose, .fields, .details { display: flex; align-items: center; gap: 8px; }
.dose { margin-block: 8px; }
.ink-icon { --size: 46px; margin: 0; background: radial-gradient(circle, #ede2cb, transparent 72%); }
.controls { flex: 1; min-width: 0; }
.fields select { min-width: 0; margin: 0; height: 44px; padding: 6px; }
.fields select:last-child { width: 70px; flex: none; }
.details { flex-wrap: wrap; font-size: 13px; color: var(--muted); margin-top: 4px; gap: 2px 10px; }
.cold { color: #255982; }
.text { font-size: 14px; padding: 2px; }
@container (max-width: 410px) {
  .ink-icon { --size: 30px; }
  .fields select:last-child { width: 57px; }
  .fields select { padding: 4px 2px; font-size: 14px; }
}
</style>
