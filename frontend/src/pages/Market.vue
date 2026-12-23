<script lang="ts">
interface Good {
  name: string
  sell: number
  buy: number
  stock: string
  reserved: string
  section?: string
  tier?: number
  requiredRealm?: string
  unlocked?: boolean
  lockReason?: string
}

interface Upgrade {
  skill: string
  price: number
  speedPpm: number
  acquired: boolean
}

export interface MarketView {
  coins: string
  limit: number
  goods: Good[]
  upgrades: Upgrade[]
}
</script>

<script setup lang="ts">
import { computed, ref } from 'vue'
import { useGame } from '../store'
import { estateAction } from '../estate'
import { introduction, outputOf } from '../activities'
import { percent } from '../format'
import GamePanel from '../components/GamePanel.vue'
import GameButton from '../components/GameButton.vue'
import InkIcon from '../components/InkIcon.vue'
import Modal from '../components/Modal.vue'

const game = useGame()
const market = computed(() => game.saved?.market)
const tabs = { sell: '出售', buy: '购买', upgrade: '永久升级' }
const tab = ref<keyof typeof tabs>('sell')
const query = ref('')
const search = ref('')
const section = ref('')
const tier = ref(0)
const onlyUnlocked = ref(false)
const sections = computed(() => ['百草阁', '矿石坊', '杂货铺', '丹药阁', ...(game.saved?.commerce ? ['炼器阁', '破境阁'] : [])])
const grades = ['全部阶级', '一阶', '二阶', '三阶', '四阶', '五阶']
const selected = ref('')
const quantity = ref('1')
const balance = computed(() => BigInt(market.value?.coins ?? '0'))
const selling = computed(() => tab.value === 'sell')
const stock = computed(() => market.value?.goods.filter(item =>
  selling.value ? item.sell > 0 && item.stock !== '0' : item.buy > 0) ?? [])
const expanded = computed(() => !!market.value?.goods[0]?.section)
const visible = computed(() => {
  if (selling.value) return stock.value.filter(item => item.name.includes(query.value.trim()))
  if (!expanded.value) return stock.value
  return stock.value.filter(item =>
    (!section.value || section.value === item.section) &&
    (!tier.value || tier.value === item.tier) &&
    (!onlyUnlocked.value || item.unlocked) &&
    item.name.includes(search.value.trim()))
    .sort((a, b) => (a.tier ?? 0) - (b.tier ?? 0))
})
const details = computed(() => {
  const saved = game.saved
  const name = selected.value
  if (!saved || !name || tab.value !== 'buy' || !expanded.value) return
  const activities = saved.availableActivities ?? []
  const production = activities.filter(t => ['GATHERING', 'CRAFTING'].includes(t.type) && outputOf(t) === name)
  const sources = new Set(production.map(t => t.skill))
  for (const [monster, drops] of Object.entries(saved.book?.drops ?? {})) {
    if (drops.includes(name)) sources.add('狩猎' + monster)
  }
  if (saved.garden?.crops.some(c => c.item === name)) sources.add('灵田')
  for (const t of activities) if (t.secret?.material === name && t.targetCode) sources.add(t.targetCode)
  if (name === '炼器精华') sources.add('装备分解')
  const recipes = activities.filter(t => t.type === 'CRAFTING' && t.inputs[name]).map(t => t.targetCode)
  return {
    use: production.length ? introduction(production[0], saved)
      : name === '炼器精华' ? '用于装备升品及部位强化。' : good.value?.section === '破境阁' ? '用于大境界突破。' : '',
    sources: [...sources].join('、'),
    recipes: recipes.join('、'),
  }
})
const good = computed(() => market.value?.goods.find(item => item.name === selected.value))
const upgrade = computed(() => market.value?.upgrades.find(item => item.skill === selected.value))
const unit = computed(() => upgrade.value?.price ?? (selling.value ? good.value?.sell : good.value?.buy) ?? 0)
const count = computed(() => /^[1-9]\d{0,3}$/.test(quantity.value) ? Number(quantity.value) : 0)
const amount = computed(() => BigInt(unit.value) * BigInt(count.value))
const after = computed(() => balance.value + (selling.value ? amount.value : -amount.value))
function available(item: Good) {
  return BigInt(item.stock) - BigInt(item.reserved)
}
const maximum = computed(() => {
  if (!good.value || !unit.value || !market.value) return 0
  const limit = BigInt(market.value.limit)
  const capacity = selling.value ? available(good.value) : balance.value / BigInt(unit.value)
  return Number(capacity > limit ? limit : capacity)
})
const problem = computed(() => {
  if (!selling.value && good.value?.unlocked === false) return good.value.lockReason || good.value.requiredRealm + '解锁'
  if (!unit.value || upgrade.value?.acquired) return '此项暂不可交易'
  if (!count.value || count.value > (market.value?.limit ?? 0)) return '请输入 1 至 ' + market.value?.limit + ' 的整数'
  if (after.value < 0n) return '还差 ' + -after.value + ' 金币'
  if (selling.value && count.value > maximum.value) return '本次最多可出售 ' + maximum.value + ' 件'
  return ''
})

function open(name: string) {
  quantity.value = '1'
  selected.value = name
}
async function confirm() {
  if (problem.value || game.locked) return
  const summary = tabs[tab.value] + '「' + selected.value + '」× ' + count.value
    + (selling.value ? '，获得 ' : '，花费 ') + amount.value + ' 金币。'
  const result = await estateAction('market.' + tab.value, selected.value, count.value)
  selected.value = ''
  if (result) game.notice = summary
}
</script>

<template>
  <GamePanel v-if="market" :title="game.saved?.commerce ? '坊市' : '商店'">
    <div class="split">
      <div class="chips">
        <button v-for="(label, id) in tabs" :key="id" :aria-pressed="tab === id" @click="tab = id">
          {{ label }}
        </button>
      </div>
      <RouterLink v-if="game.saved?.commerce" to="/commerce">前往商会赚钱 →</RouterLink>
      <strong class="balance">持有 {{ balance.toLocaleString('zh-CN') }} 金币</strong>
    </div>

    <template v-if="tab === 'upgrade'">
      <p class="muted">每项限购一次，立即生效。提速与工具、熟练度及阶差加成相加。</p>
      <div class="wares">
        <div v-for="item in market.upgrades" :key="item.skill" class="entry split">
          <span>
            <strong>{{ item.skill }}</strong> · 速度 +{{ percent(item.speedPpm) }}
            <small class="muted">{{ item.price }} 金币</small>
          </span>
          <span v-if="item.acquired" class="accent">已生效</span>
          <button v-else :disabled="game.locked" :aria-label="'升级' + item.skill" @click="open(item.skill)">升级</button>
        </div>
      </div>
    </template>

    <template v-else>
      <template v-if="selling">
        <p class="muted">收购普通药材、矿石、兽皮、加工品及部分丹药。自动保留当前一轮挂机所需物品。</p>
        <input v-if="stock.length > 10 || query" v-model="query" type="search" aria-label="搜索可出售物品" placeholder="按物品名筛选" />
        <p v-if="!stock.length" class="empty">
          暂无可出售物品。前往 <RouterLink :to="{ name: 'gathering' }">采集</RouterLink> 获取凝血草，每株可售
          {{ market.goods.find(item => item.name === '凝血草')?.sell }} 金币。
        </p>
        <p v-else-if="!visible.length" class="empty">没有符合条件的物品。</p>
      </template>
      <template v-else-if="expanded">
        <div class="chips departments">
          <button v-for="name in ['', ...sections]" :key="name" :aria-pressed="section === name"
            @click="section = name">{{ name || '全部' }}</button>
        </div>
        <div class="filters">
          <input v-model="search" type="search" aria-label="搜索商品" placeholder="搜索商品名称" />
          <select v-model="tier" aria-label="商品阶级">
            <option v-for="(label, index) in grades" :key="index" :value="index">{{ label }}</option>
          </select>
          <label><input v-model="onlyUnlocked" type="checkbox" /> 仅显示已解锁</label>
        </div>
        <small class="muted">共 {{ visible.length }} 种 · 购买直接入背包，不增加技能经验。</small>
        <p v-if="!visible.length" class="empty">没有符合条件的商品。</p>
      </template>
      <p v-else class="muted">可购买基础原料，直接放入背包。购买不增加采集经验。</p>
      <div class="wares" :class="{ catalog: !selling && expanded }">
        <div v-for="item in visible" :key="item.name" class="entry split">
          <span>
            <strong><InkIcon :code="item.name" />{{ item.name }}</strong> × {{ item.stock }}
            <small class="muted">
              <template v-if="!selling && item.tier">{{ grades[item.tier] }} · </template>
              每件 {{ selling ? item.sell : item.buy }} 金币
              <template v-if="selling && item.reserved !== '0'"> · 保留 {{ item.reserved }} 件</template>
            </small>
          </span>
          <small v-if="!selling && item.unlocked === false" class="locked">{{ item.lockReason || item.requiredRealm + '解锁' }}</small>
          <button v-else :disabled="game.locked || (selling && available(item) <= 0n)"
            :aria-label="tabs[tab] + item.name" @click="open(item.name)">{{ tabs[tab] }}</button>
        </div>
      </div>
    </template>

    <Modal v-if="selected" :title="tabs[tab] + ' · ' + selected" @close="selected = ''">
      <div class="split"><span>单价</span><strong>{{ unit }} 金币</strong></div>
      <template v-if="good">
        <div v-if="details" class="details">
          <p>背包持有 {{ good.stock }} 件</p>
          <p v-if="details.use">{{ details.use }}</p>
          <p v-if="details.recipes">关联配方 · {{ details.recipes }}</p>
          <p v-if="details.sources">其他来源 · {{ details.sources }}</p>
        </div>
        <div class="split">
          <label for="market-quantity">数量 · 最多 {{ maximum }}</label>
          <div class="chips">
            <template v-if="details">
              <button v-for="n in [1, 10, 100]" :key="n" :disabled="game.locked || n > maximum"
                :aria-pressed="quantity === String(n)" @click="quantity = String(n)">×{{ n }}</button>
            </template>
            <button :disabled="!maximum || game.locked" @click="quantity = String(maximum)">最大</button>
          </div>
        </div>
        <input id="market-quantity" v-model="quantity" inputmode="numeric" :disabled="game.locked" :aria-invalid="!!problem" />
        <p v-if="selling" class="danger">出售不可撤销，请自行留足后续生产和突破用量。</p>
      </template>
      <p v-else-if="upgrade">{{ selected }}速度永久提升 {{ percent(upgrade.speedPpm) }}。</p>
      <div class="split"><span>{{ selling ? '获得' : '花费' }}</span><strong>{{ amount }} 金币</strong></div>
      <p v-if="problem" role="alert">{{ problem }}</p>
      <div v-else class="split"><span>金币余额</span><strong class="accent">{{ balance }} → {{ after }}</strong></div>
      <GameButton class="wide submit" primary :busy="game.busy" :disabled="game.locked || !!problem" @click="confirm">
        确认{{ tabs[tab] }}
      </GameButton>
    </Modal>
  </GamePanel>
  <GamePanel v-else>当前版本尚未开放商店。</GamePanel>
</template>

<style scoped>
.balance { color: #825418; font: bold 19px var(--serif); }
.wares { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(100%, 270px), 1fr)); gap: 0 24px; margin-top: 16px; }
.entry { border-top: 1px solid var(--border); margin: 0; padding: 14px 0; }
.entry small { margin-top: 4px; }
.departments { margin: 20px 0 12px; }
.filters { display: flex; gap: 12px; align-items: center; flex-wrap: wrap; margin-bottom: 10px; }
.filters input[type=search] { flex: 1 1 180px; min-width: 0; }
.filters select, .filters input[type=checkbox] { width: auto; }
.filters label { display: flex; align-items: center; gap: 6px; }
.catalog { gap: 12px; }
.catalog .entry { border: 1px solid var(--border); padding: 14px; border-radius: 8px; }
.catalog .entry > span { min-width: 0; overflow-wrap: anywhere; }
.locked { color: #785938; }
.details { margin: 12px 0; padding: 10px 0; border-block: 1px solid var(--border); }
.details p { margin: 4px 0; }
.empty { margin: 20px 0; }
.submit { margin: 18px 0 8px; }
</style>
