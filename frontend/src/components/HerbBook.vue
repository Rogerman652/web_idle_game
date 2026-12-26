<script setup lang="ts">
import { computed, ref } from 'vue'
import { useGame } from '../store'
import { sourceOf } from '../activities'
import { owned } from '../format'
import { link } from '../navigation'
import InkIcon from './InkIcon.vue'

const s = computed(() => useGame().saved!)
const filter = ref('')
const inStock = ref(false)
const list = computed(() => Object.entries(s.value.alchemy!.herbs).map(([code, herb]) => ({
  code, ...herb, stock: owned(s.value.inventory, code), source: sourceOf(s.value, code),
})))
const visible = computed(() => list.value.filter(row => (!inStock.value || row.stock !== '0') &&
  [row.code, row.main, row.assistant, row.nature].some(v => v.includes(filter.value.trim()))))
</script>

<template>
  <details class="book">
    <summary>药材谱 · {{ list.length }} 味</summary>
    <div class="search">
      <input type="search" v-model="filter" aria-label="查找药材" placeholder="药名、药效或寒热" />
      <label class="check"><input type="checkbox" v-model="inStock" />只看持有</label>
    </div>
    <p>主、辅各取对应药效，药引按寒热选择。点药名查看来源。</p>
    <div class="herb-table">
      <div class="herb header"><span>药材</span><span>主药</span><span>辅药</span><span>性</span><span>药力</span><span>持有</span></div>
      <div class="herb" v-for="row in visible" :key="row.code">
        <RouterLink v-if="row.source" :to="link(row.source)"><InkIcon :code="row.code" />{{ row.code }}</RouterLink>
        <span v-else>{{ row.code }}</span>
        <span>{{ row.main }}</span><span>{{ row.assistant }}</span>
        <b :class="{ cold: row.nature === '寒', danger: row.nature === '热' }">{{ row.nature }}</b>
        <span>{{ row.power }}</span><span>{{ row.stock }}</span>
      </div>
    </div>
    <p v-if="!visible.length">没有符合条件的药材。</p>
  </details>
</template>

<style scoped>
.book { margin: 10px 0; border-block: 1px solid var(--border); }
summary { color: var(--accent); font-weight: 600; }
.search { display: grid; grid-template-columns: 1fr auto; align-items: center; gap: 10px; margin: 0; }
label { margin: 0; gap: 6px; font-size: 14px; }
.herb-table { max-height: 45vh; overflow-y: auto; }
.herb { display: grid; grid-template-columns: minmax(0, 2.5fr) 1fr 1fr .6fr 1fr 1.2fr; gap: 3px;
  min-height: 44px; align-items: center; text-align: center; border-top: 1px solid var(--border); font-size: 14px; }
.herb > :first-child { text-align: left; }
.herb > :last-child { text-align: right; }
.herb a { display: flex; align-items: center; min-height: 44px; }
.header { position: sticky; top: 0; color: var(--muted); background: var(--panel); }
.cold { color: #295f81; }
@container (max-width: 450px) {
  .ink-icon { display: none; }
  .herb { font-size: 13px; }
}
</style>
