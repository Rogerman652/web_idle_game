<script setup lang="ts">
import SecretComparison from '../components/SecretComparison.vue'
import { ref, computed, watch } from 'vue'
import { isBreakthroughPill, isPowerPill, isSupplyPill } from '../activities'
import { useGame } from '../store'
import { duration, equipmentChanges } from '../format'
import type { Inventory, EquipmentPreview, Item } from '../types'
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
const verbs = { EQUIP: '穿戴', UNEQUIP: '卸下' }
type Action = keyof typeof verbs
const preview = ref<EquipmentPreview>(),
  action = ref<Action>('EQUIP')
let token = 0,
  check = 0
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
  preview.value = undefined
  check++
  game.error = ''
}
async function inspect(kind: Action) {
  if (!item.value) return
  preview.value = undefined
  action.value = kind
  const id = ++check
  game.error = ''
  const data = await game.query<EquipmentPreview>('/equipment/preview', {
    stackId: item.value.stackId,
    action: kind,
    quantity: '1',
  })
  if (id === check) preview.value = data
}
async function commit(use = false) {
  if (!item.value) return
  const stackId = item.value.stackId
  const url = use ? '/inventory/use' : '/equipment/' + action.value.toLowerCase()
  const body = use ? { stackId, quantity: quantity.value } : { stackId, slot: preview.value!.slot }
  if (await game.act(url, body)) {
    open()
    game.notice = (use ? '使用' : verbs[action.value]) + '成功。'
    await refresh()
  } else preview.value = undefined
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
  <GamePanel title="背包与装备">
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
    <p v-if="game.error" role="alert">{{ game.error }}</p>
    <GameButton
      v-if="item.category === '消耗品' && !isBreakthroughPill(item.itemCode)"
      :disabled="game.locked || !/^[1-9][0-9]*$/.test(quantity)"
      @click="commit(true)"
      >{{ supplyPill ? '转为狩猎补给' : '使用' }}</GameButton
    >
    <template v-if="item.equipSlot">
      <div class="chips">
        <RouterLink v-if="game.saved?.slotEnhancements && item.category === '装备'"
          :to="{ name: 'forge', query: { tab: 'promote', stackId: item.stackId } }">前往炼器阁</RouterLink>
        <GameButton v-if="!item.slot" :disabled="game.locked" @click="inspect('EQUIP')">预览穿戴</GameButton>
        <GameButton v-else-if="item.category === '装备'" :disabled="game.locked" @click="inspect('UNEQUIP')"
          >预览卸下</GameButton
        >
      </div>
      <template v-if="preview">
        <h3>{{ preview.slot }} · {{ verbs[action] }}</h3>
        <p>{{ equipmentChanges(preview) || '战斗属性不变' }}</p>
        <SecretComparison :preview="preview" />
        <GameButton :disabled="game.locked" @click="commit()"
          >确认{{ verbs[action] }}</GameButton
        >
      </template>
    </template>
  </Modal>
</template>

