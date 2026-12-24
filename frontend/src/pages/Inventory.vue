<script setup lang="ts">
import EquipmentChange from '../components/EquipmentChange.vue'
import { ref, computed, watch } from 'vue'
import { isBreakthroughPill, isPowerPill, isSupplyPill } from '../activities'
import { useGame } from '../store'
import { duration } from '../format'
import type { Inventory, Item } from '../types'
import Modal from '../components/Modal.vue'
import ItemSlot from '../components/ItemSlot.vue'
import ItemTooltip from '../components/ItemTooltip.vue'
import GamePanel from '../components/GamePanel.vue'
import GameButton from '../components/GameButton.vue'
defineProps<{ now: number }>()
const game = useGame()
const category = ref(''),
  name = ref(''),
  page = ref(1),
  query = ref('')
const result = ref<Inventory>(),
  pick = ref<string>(),
  quantity = ref('1')
const item = computed(() => game.saved?.inventory.find((i) => i.stackId === pick.value))
const supplyPill = computed(() => isSupplyPill(item.value?.itemCode ?? ''))
let token = 0
async function refresh() {
  const id = ++token
  const data = await game.query<Inventory>('/inventory', {
    category: category.value || undefined,
    name: query.value || undefined,
    page: page.value,
    size: 20,
  })
  if (id === token) result.value = data
}
watch([category, query, page, () => game.saved?.stateVersion], refresh, { immediate: true })
function open(i?: Item) {
  pick.value = i?.stackId
  quantity.value = '1'
  game.error = ''
}
async function useItem() {
  if (item.value && await game.act('/inventory/use', { stackId: item.value.stackId, quantity: quantity.value })) {
    open()
    game.notice = '使用成功。'
    await refresh()
  }
}
function changed() {
  open()
  refresh()
}
function search() {
  query.value = name.value.trim()
  page.value = 1
}
function filterItems(value: string) {
  category.value = value
  page.value = 1
}
</script>
<template>
  <GamePanel title="背包">
    <div v-if="game.saved?.attributes.combatPower" class="pace">
      <strong>综合战力 {{ game.saved.attributes.combatPower }}</strong>
      <span>装备贡献 +{{ game.saved.attributes.gearPower }}</span>
      <span v-for="(count, set) in game.saved.attributes.sets" :key="set">{{ set }} · {{ count }}/6</span>
    </div>
    <p v-if="game.saved?.studyBoostMs != null">参悟 {{ game.saved.studyXpPerMinute }} 经验 / 分钟 · 悟道果剩余 {{ duration(Number(game.saved.studyBoostMs)) }}</p>
    <form
      class="search"
      @submit.prevent="search"
    >
      <input type="search" aria-label="按物品名称搜索" placeholder="按物品名称搜索" v-model="name" />
      <button>查询</button>
    </form>
    <div class="chips">
      <button
        v-for="c in ['', '材料', '消耗品', '装备', '工具']"
        :key="c"
        :aria-pressed="category === c"
        @click="filterItems(c)"
      >
        {{ c || '全部' }}
      </button>
      <RouterLink to="/study">功法 ↗</RouterLink>
    </div>
    <template v-if="result">
      <div class="items">
        <ItemSlot v-for="i in result.items" :key="i.stackId" :item="i" @click="open(i)" />
      </div>
      <p v-if="!result.items.length">没有符合条件的物品。</p>
      <div class="split">
        <button :disabled="page <= 1" @click="page--">上一页</button>
        <span>第 {{ page }} 页 · 共 {{ result.total }} 项</span>
        <button :disabled="page * result.size >= result.total" @click="page++">下一页</button>
      </div>
    </template>
  </GamePanel>
  <Modal v-if="item" :title="item.name" @close="open()">
    <ItemTooltip :item="item" />
    <label v-if="!item.slot && (game.saved?.tempering?.[item.itemCode] || supplyPill || isPowerPill(item.itemCode) || ['凝神丹', '悟道果'].includes(item.itemCode))"
      >数量<input inputmode="numeric" pattern="[1-9][0-9]*" v-model="quantity"
    /></label>
    <p v-if="!item.equipSlot && game.error" role="alert">{{ game.error }}</p>
    <GameButton
      v-if="item.category === '消耗品' && !isBreakthroughPill(item.itemCode)"
      :disabled="game.locked || !/^[1-9][0-9]*$/.test(quantity)"
      @click="useItem()"
      >{{ supplyPill ? '转为狩猎补给' : '使用' }}</GameButton
    >
    <RouterLink v-if="item.category === '工具'" :to="{ name: 'forge', query: { tab: 'tools' } }">前往工具升阶</RouterLink>
    <EquipmentChange v-else-if="item.equipSlot" v-slot="{ inspect }" @changed="changed">
      <div class="chips">
        <RouterLink v-if="game.saved?.slotEnhancements && item.category === '装备'"
          :to="{ name: 'forge', query: { tab: 'promote', stackId: item.stackId } }">前往炼器阁</RouterLink>
        <GameButton v-if="!item.slot" :disabled="game.locked" @click="inspect(item)">预览穿戴</GameButton>
        <GameButton v-else-if="item.category === '装备'" :disabled="game.locked" @click="inspect(item)"
          >预览卸下</GameButton
        >
      </div>
    </EquipmentChange>
  </Modal>
</template>

