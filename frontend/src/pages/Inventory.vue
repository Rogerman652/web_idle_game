<script setup lang="ts">
import { ref, computed, watch } from 'vue'
import { isPowerPill, isSupplyPill } from '../activities'
import { useGame } from '../store'
import { duration, owned } from '../format'
import type { Inventory, EquipmentPreview, ImprovementPreview, Item, Attributes } from '../types'
import ProgressBar from '../components/ProgressBar.vue'
import Modal from '../components/Modal.vue'
import GainList from '../components/GainList.vue'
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
const verbs = { EQUIP: '穿戴', UNEQUIP: '卸下', DISMANTLE: '分解', PROMOTE: '升品', ENHANCE: '强化' }
type Action = keyof typeof verbs
const slots = computed(() => game.saved?.slotEnhancements)
const essence = computed(() => owned(game.saved?.inventory ?? [], '炼器精华'))
const equipment = computed(() =>
  ['武器', '护甲', '饰品'].map((slot) => ({
    slot, level: slots.value?.[slot] ?? 0,
    worn: game.saved?.inventory.find((i) => i.slot === slot),
  })),
)
const preview = ref<EquipmentPreview | ImprovementPreview>(),
  action = ref<Action>('EQUIP')
const improvement = computed(() => preview.value && 'material' in preview.value ? preview.value : undefined)
const changes = computed(() => {
  const p = preview.value
  if (!p) return []
  const labels: Partial<Record<keyof Attributes, string>> = {
    maxHp: '生命上限',
    maxQi: '斗气上限',
    attack: '攻击',
    defense: '防御',
  }
  return (Object.keys(labels) as (keyof Attributes)[])
    .filter((k) => p.before[k] !== p.after[k])
    .map((k) => labels[k] + ' ' + p.before[k] + ' → ' + p.after[k])
})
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
watch(quantity, () => {
  preview.value = undefined
  check++
})
async function inspect(kind: Action) {
  if (!item.value) return
  preview.value = undefined
  action.value = kind
  const id = ++check
  game.error = ''
  const data = await game.query<EquipmentPreview | ImprovementPreview>('/equipment/preview', {
    stackId: item.value.stackId,
    action: kind,
    quantity: kind === 'DISMANTLE' ? quantity.value : '1',
  })
  if (id === check) preview.value = data
}
async function commit(use = false) {
  if (!item.value) return
  const stackId = item.value.stackId
  const url = use ? '/inventory/use' : '/equipment/' + action.value.toLowerCase()
  const p = improvement.value
  const body = p
    ? { stackId, slot: p.slot, quality: p.quality, level: p.level }
    : use || action.value === 'DISMANTLE'
      ? { stackId, quantity: quantity.value }
      : { stackId, slot: preview.value!.slot }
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
    <p v-if="game.saved?.studyBoostMs != null">参悟 {{ game.saved.studyXpPerMinute }} 经验 / 分钟 · 悟道果剩余 {{ duration(Number(game.saved.studyBoostMs)) }}</p>
    <section v-if="slots" class="training">
      <div class="split">
        <h3>装备培养</h3>
        <span>炼器 Lv.{{ game.saved?.skills['炼器']?.level }} · 炼器精华 <b>{{ essence }}</b></span>
      </div>
      <div class="gear-row">
        <template v-for="{ slot, level, worn } in equipment" :key="slot">
          <button v-if="worn" @click="open(worn)">
            {{ slot }} +{{ level }}
            <small>{{ worn.name }} · 培养</small>
          </button>
          <span v-else>{{ slot }} +{{ level }}<small>未穿戴</small></span>
        </template>
      </div>
      <small>分解多余装备获得精华。升品提升单件品质，强化等级随部位保留。</small>
    </section>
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
    <label v-if="!item.slot && (item.category === '装备' || supplyPill || isPowerPill(item.itemCode) || ['凝神丹', '悟道果'].includes(item.itemCode))"
      >{{ item.category === '装备' ? '分解数量' : '数量' }}<input inputmode="numeric" pattern="[1-9][0-9]*" v-model="quantity"
    /></label>
    <p v-if="game.error" role="alert">{{ game.error }}</p>
    <GameButton
      v-if="item.category === '消耗品' && !['聚气散', '筑基丹'].includes(item.itemCode)"
      :disabled="game.locked || !/^[1-9][0-9]*$/.test(quantity)"
      @click="commit(true)"
      >{{ supplyPill ? '转为狩猎补给' : '使用' }}</GameButton
    >
    <template v-if="item.equipSlot">
      <div class="chips">
        <template v-if="slots && item.category === '装备'">
          <GameButton :disabled="game.locked" @click="inspect('PROMOTE')">预览升品</GameButton>
          <GameButton v-if="item.slot" :disabled="game.locked" @click="inspect('ENHANCE')">预览强化</GameButton>
        </template>
        <GameButton v-if="!item.slot" :disabled="game.locked" @click="inspect('EQUIP')">预览穿戴</GameButton>
        <GameButton v-else-if="item.category === '装备'" :disabled="game.locked" @click="inspect('UNEQUIP')"
          >预览卸下</GameButton
        >
        <GameButton
          danger
          v-if="item.category === '装备' && !item.slot"
          :disabled="game.locked || !/^[1-9][0-9]*$/.test(quantity)"
          @click="inspect('DISMANTLE')"
          >预览分解</GameButton
        >
      </div>
      <template v-if="preview">
        <h3>{{ preview.slot }} · {{ verbs[action] }}</h3>
        <template v-if="action === 'DISMANTLE'">
          <p>分解 {{ item.quality }}{{ item.name }} × {{ quantity }} 将返还以下物品，操作不可撤销。</p>
          <GainList :gains="preview.returns" />
        </template>
        <div v-else-if="improvement" aria-live="polite">
          <template v-if="improvement.material.required !== '0'">
            <p v-if="action === 'PROMOTE'">
              {{ improvement.quality }} → {{ improvement.nextQuality }} · 仅升品 1 件
            </p>
            <p v-else>
              +{{ improvement.level }} → +{{ improvement.nextLevel }} · 需要炼器 Lv.{{ improvement.requiredLevel }}
            </p>
            <p>计入部位强化后，单件加成 +{{ improvement.value }} → +{{ improvement.nextValue }}</p>
            <p v-if="item.slot">{{ changes.join('，') || '取整后角色属性不变' }}</p>
            <ProgressBar title="炼器精华" :value="improvement.material.owned" :max="improvement.material.required" />
            <p v-if="improvement.material.shortage !== '0'">还需 {{ improvement.material.shortage }} 点炼器精华</p>
          </template>
          <p v-if="improvement.reason" class="reason">{{ improvement.reason }}</p>
        </div>
        <p v-else>{{ changes.join('，') || '战斗属性不变' }}</p>
        <GameButton :danger="action === 'DISMANTLE'" :disabled="game.locked || improvement?.available === false" @click="commit()"
          >确认{{ verbs[action] }}</GameButton
        >
      </template>
    </template>
  </Modal>
</template>
<style scoped>
.training {
  padding-bottom: 1rem;
  margin-bottom: 1rem;
  border-bottom: 1px solid var(--border);
}
.training b, .reason { color: var(--cinnabar); }
.gear-row {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: .5rem;
  margin: .6rem 0;
}
.gear-row > * { padding: .55rem .2rem; text-align: center; }
.gear-row > span { border: 1px dashed var(--border); color: var(--muted); }
.gear-row small { display: block; }
</style>

