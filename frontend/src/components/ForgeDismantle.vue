<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useGame } from '../store'
import { battleSlots, owned } from '../format'
import type { DismantleItem, Gains, Item, Updated } from '../types'
import InkIcon from './InkIcon.vue'
import GamePanel from './GamePanel.vue'
import GameButton from './GameButton.vue'

const game = useGame()
const s = computed(() => game.saved!)
const stock = computed(() => s.value.inventory.filter(i => i.category === '装备' && !i.slot))
const essence = computed(() => owned(s.value.inventory, '炼器精华'))
const slot = ref('')
const quality = ref('')
const setName = ref('')
const tier = ref('')
const sets = computed(() => [...new Set(stock.value.flatMap(i => i.setName ? [i.setName] : []))])
const tiers = computed(() => [...new Set(stock.value.map(i => i.tier))].sort())
const visible = computed(() => stock.value.filter(i =>
  (!tier.value || i.tier === Number(tier.value)) && (!setName.value || i.setName === setName.value) &&
  (!slot.value || i.equipSlot === slot.value) && (!quality.value || i.quality === quality.value)))
const counts = ref<Record<string, string>>({})
const selected = computed(() => Object.entries(counts.value).map(([id, count]) => ({
  piece: stock.value.find(i => i.stackId === id), count, id,
})))
const invalid = computed(() => selected.value.some(({ piece, count }) =>
  !piece || !/^[1-9]\d{0,18}$/.test(count) || BigInt(count) > BigInt(piece.quantity)))
const valuable = computed(() => selected.value.some(({ piece }) =>
  piece && !['普通', '优良'].includes(piece.quality ?? '')))
const qualities = ['普通', '优良', '稀有', '史诗', '传说']
const choice = computed<DismantleItem[]>(() => invalid.value ? [] : selected.value.map(({ id, count }) => ({
  stackId: id, quantity: count,
})))
const endpoint = '/equipment/dismantle-batch'

function toggle(piece: Item) {
  if (piece.stackId in counts.value) delete counts.value[piece.stackId]
  else counts.value[piece.stackId] = '1'
}
function chooseQuality(name: string) {
  for (const piece of visible.value) {
    if (piece.quality === name) counts.value[piece.stackId] = piece.quantity
  }
}
// 每个装备名保留最高品质的一件，已穿戴的同品质装备优先保留。
function duplicates() {
  const next: Record<string, string> = {}
  const best = new Map<string, Item>()
  for (const item of s.value.inventory.filter(i => i.category === '装备')) {
    const old = best.get(item.itemCode)
    const diff = qualities.indexOf(item.quality ?? '') - qualities.indexOf(old?.quality ?? '')
    if (!old || diff > 0 || (diff === 0 && item.slot)) best.set(item.itemCode, item)
  }
  for (const piece of visible.value) {
    const left = BigInt(piece.quantity) - (best.get(piece.itemCode) === piece ? 1n : 0n)
    if (left > 0n) next[piece.stackId] = left.toString()
  }
  counts.value = next
}
const lastPieces = computed(() => {
  if (invalid.value) return []
  const codes = new Set(selected.value.flatMap(({ piece }) => piece?.setName ? [piece.itemCode] : []))
  return [...codes].filter(code => s.value.inventory.filter(i => i.itemCode === code).every(i =>
    !i.slot && BigInt(counts.value[i.stackId] ?? '0') === BigInt(i.quantity)))
})
const checked = ref(false)
const refund = ref<string>()
const pending = ref(false)
const retry = ref(0)
let submitting = false
watch([choice, retry], async ([batch], _, onCleanup) => {
  checked.value = false
  let stale = false
  onCleanup(() => { stale = true })
  refund.value = undefined
  pending.value = batch.length > 0 && !submitting
  if (!pending.value) return
  const result = await game.query<{ returns: Gains }>(endpoint + '/preview', { items: batch }, 'POST')
  if (!stale) {
    refund.value = result?.returns['炼器精华']
    pending.value = false
  }
})
async function confirm() {
  if (game.locked || !refund.value || !choice.value.length) return
  if (lastPieces.value.length && !checked.value) {
    checked.value = true
    return
  }
  submitting = true
  refund.value = undefined
  try {
    const result = await game.act<Updated & { returns: Gains }>(endpoint, { items: choice.value })
    // 超时后原清单由全局重试入口接管，避免用新键再次提交同一选择。
    if (result || game.pending?.url === endpoint) counts.value = {}
    if (result) {
      game.notice = '分解成功，获得炼器精华 × ' + result.returns['炼器精华'] + '。'
    }
  } finally {
    submitting = false
  }
}
</script>

<template>
  <GamePanel title="装备分解">
    <div class="work-grid forge-grid">
      <div class="work-block">
        <div class="filters">
          <select v-model="slot" aria-label="筛选部位">
            <option value="">全部部位</option>
            <option v-for="name in battleSlots(s.slotEnhancements)" :key="name">{{ name }}</option>
          </select>
          <select v-if="s.attributes?.combatPower" v-model="tier" aria-label="筛选品阶">
            <option value="">全部品阶</option>
            <option v-for="n in tiers" :key="n" :value="String(n)">{{ n }} 阶</option>
          </select>
          <select v-if="s.attributes?.combatPower" v-model="setName" aria-label="筛选套装">
            <option value="">全部套装</option>
            <option v-for="name in sets" :key="name">{{ name }}</option>
          </select>
          <select v-model="quality" aria-label="筛选品质">
            <option value="">全部品质</option>
            <option v-for="name in qualities" :key="name">{{ name }}</option>
          </select>
        </div>
        <p v-if="!stock.length">暂无可分解的装备。穿戴中的装备和工具无法分解。</p>
        <p v-else-if="!visible.length">没有符合筛选条件的装备。</p>
        <template v-else>
          <button v-if="s.attributes?.combatPower" :disabled="game.locked" @click="duplicates">选择重复装备 · 每种保留最高品质一件</button>
          <small>按品质选中筛选结果中的全部数量</small>
          <div class="chips">
            <button v-for="name in qualities.filter(q => visible.some(i => i.quality === q))"
              :key="name" :disabled="game.locked" @click="chooseQuality(name)">选择{{ name }}</button>
          </div>
          <div v-for="piece in visible" :key="piece.stackId" class="row">
            <label>
              <input type="checkbox" :checked="piece.stackId in counts" :disabled="game.locked" @change="toggle(piece)" />
              <InkIcon :code="piece.itemCode" />
              <span :data-quality="piece.quality">{{ piece.quality }}{{ piece.name }} × {{ piece.quantity }}</span>
            </label>
            <input v-if="piece.stackId in counts" v-model="counts[piece.stackId]" inputmode="numeric"
              :aria-label="piece.quality + piece.name + '分解数量'" :disabled="game.locked" />
          </div>
        </template>
      </div>
      <div class="work-block">
        <div class="split">
          <h3>分解预览</h3>
          <button :disabled="game.locked || !selected.length" @click="counts = {}">清空选择</button>
        </div>
        <p v-if="!selected.length">选择未穿戴装备后，在这里核对数量和返还精华。</p>
        <template v-else>
          <div v-for="{ piece, id, count } in selected" :key="id" class="split">
            <span v-if="piece" :data-quality="piece.quality">{{ piece.quality }}{{ piece.name }} × {{ count }}</span>
            <span v-else class="danger">装备已变化，请移除</span>
            <button class="text" :disabled="game.locked" @click="delete counts[id]">移除</button>
          </div>
          <div aria-live="polite">
            <p v-if="invalid" class="danger">请检查装备和数量，数量须为正整数且不超过库存。</p>
            <p v-else-if="pending">正在核对返还数量…</p>
            <div v-else-if="refund" class="pace">
              <strong>炼器精华 +{{ refund }}</strong>
              <span>持有 {{ essence }} → {{ BigInt(essence) + BigInt(refund) }}</span>
            </div>
            <button v-else :disabled="game.locked" @click="retry++">重新预览</button>
          </div>
          <strong v-if="valuable" class="danger">含高品质装备，请仔细核对。</strong>
          <p v-if="lastPieces.length" class="danger">将分解最后一件{{ lastPieces.join('、') }}。{{ checked ? '请再次确认。' : '' }}</p>
          <p>分解后无法撤销，请确认以上全部装备和数量。</p>
          <GameButton danger :disabled="game.locked || !refund || invalid" @click="confirm">{{ checked ? '再次确认分解' : '确认分解' }}</GameButton>
        </template>
      </div>
    </div>
  </GamePanel>
</template>

<style scoped>
.filters, .row { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 8px; }
.row { grid-template-columns: 1fr minmax(5rem, 30%); align-items: center; border-bottom: 1px solid var(--border); padding-bottom: 8px; }
.row label { display: flex; align-items: center; gap: 6px; margin: 0; min-height: 44px; cursor: pointer; }
.row input[type='checkbox'] { flex: none; }
</style>
