<script setup lang="ts">
import { computed, ref } from 'vue'
import type { Material } from '../types'
import { useGame } from '../store'
import { estateAction } from '../estate'
import Modal from './Modal.vue'

const props = defineProps<{ materials: Material[]; purpose: string }>()
const emit = defineEmits<{ bought: [] }>()
const game = useGame()
const quote = ref('')
const rows = computed(() => props.materials.filter(m => BigInt(m.shortage) > 0n).map(m => ({
  name: m.itemCode,
  count: m.shortage,
  good: game.saved?.market?.goods.find(g => g.name === m.itemCode),
})))
const locked = computed(() => rows.value.find(row => !row.good?.unlocked || !row.good.buy))
const total = computed(() => rows.value.reduce((sum, row) => sum + BigInt(row.count) * BigInt(row.good?.buy ?? 0), 0n))
const balance = computed(() => BigInt(game.saved?.market?.coins ?? '0'))
const token = computed(() => [props.purpose, rows.value.map(row =>
  [row.name, row.count, row.good?.buy].join(':')).join(','), total.value].join(';'))

async function buy() {
  if (game.locked || locked.value || balance.value < total.value || quote.value !== token.value) return
  const result = await estateAction('market.fill', quote.value)
  quote.value = ''
  if (result) {
    game.notice = '材料已补齐，请核对预览后再确认。'
    emit('bought')
  }
}
</script>

<template>
  <div v-if="game.saved?.commerce && rows.length" class="entry">
    <p v-if="locked" class="muted">{{ locked.name }} · {{ locked.good?.lockReason || '暂不可采购' }}</p>
    <button v-else :disabled="game.locked" @click="quote = token">一键补齐 · {{ total }} 金币</button>
    <Modal v-if="quote" title="确认补齐材料" @close="quote = ''">
      <p v-for="row in rows" :key="row.name">{{ row.name }} × {{ row.count }} · 单价 {{ row.good?.buy }} 金币</p>
      <p>合计 {{ total }} 金币 · 余额 {{ balance }} → {{ balance - total }}</p>
      <p v-if="quote !== token || locked" class="danger">报价已变化，请重新预览。</p>
      <p v-else-if="balance < total" class="danger">还差 {{ total - balance }} 金币。</p>
      <p>本次只购买材料，成长操作仍需手动确认。</p>
      <button class="primary" :disabled="game.locked || !!locked || quote !== token || balance < total" @click="buy">确认购买</button>
    </Modal>
  </div>
</template>
