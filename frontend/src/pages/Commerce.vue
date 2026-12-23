<script lang="ts">
interface Voyage { principal: number; periodMs: number; profit: number; reputation: number }
interface Road { name: string; realm: string; quote: Voyage; unlocked: boolean }
interface Order {
  id: string
  client: string
  grade: string
  item: string
  quantity: number
  reward: number
  reputation: number
}
interface Project { name: string; level: number; description: string; current: number; next: number; cost: number }
export interface CommerceView {
  routes: Road[]
  voyage: Voyage | null
  offers?: Order[]
  accepted?: Order[]
  capacity?: number
  refreshAtMs?: number
  reputation?: number
  level?: number
  title?: string
  next?: number
  projects?: Project[]
  income?: string
  expense?: string
  ledger?: { atMs: number; label: string; amount: string; balance: string }[]
}
</script>

<script setup lang="ts">
import { computed, ref } from 'vue'
import { useGame } from '../store'
import { estateAction } from '../estate'
import { link } from '../navigation'
import { duration, time } from '../format'
import { elapsed } from '../hunting'
import GamePanel from '../components/GamePanel.vue'
import ProgressBar from '../components/ProgressBar.vue'
import Modal from '../components/Modal.vue'
import InkIcon from '../components/InkIcon.vue'

defineProps<{ now: number }>()
const game = useGame()
const s = computed(() => game.saved!)
const c = computed(() => game.saved?.commerce)
const balance = computed(() => BigInt(game.saved?.market?.coins ?? '0'))
const capital = computed(() => balance.value + BigInt(c.value?.voyage?.principal ?? 0))
const tab = ref('商队贸易')
const tabs = computed(() => ['商队贸易', ...(c.value?.offers ? ['商会订单'] : []),
  ...(c.value?.projects ? ['商业建设', '收支记录'] : [])])
const pending = ref<{ action: string; target: string; title: string; message: string }>()
const orders = computed(() => [
  { name: '已接委托', held: true, items: c.value?.accepted ?? [] },
  { name: '可接委托', held: false, items: c.value?.offers ?? [] },
])
function available(item: string) {
  const good = s.value.market?.goods.find(g => g.name === item)
  return good ? BigInt(good.stock) - BigInt(good.reserved) : 0n
}
function source(item: string) {
  const option = s.value.availableActivities.find(t => t.targetCode === item && ['GATHERING', 'CRAFTING'].includes(t.type))
  return option ? link(option) : { name: 'market' }
}
function depart(road: Road) {
  const q = road.quote
  pending.value = { action: 'start', target: road.name, title: '开始贸易',
    message: road.name + '。切换主挂机，冻结 ' + q.principal + ' 金币，每轮净赚 ' + q.profit + ' 金币。自动续运，停止时退还本金。' }
}
function build(p: Project) {
  pending.value = { action: 'guild.build', target: p.name + ':' + (p.level + 1), title: '升级' + p.name,
    message: '升至 Lv.' + (p.level + 1) + '，花费 ' + p.cost + ' 金币。余额 ' + balance.value + ' → ' + (balance.value - BigInt(p.cost)) }
}
function review(o: Order, deliver: boolean) {
  pending.value = { action: deliver ? 'guild.deliver' : 'guild.drop', target: o.id,
    title: deliver ? '交付委托' : '放弃委托',
    message: deliver ? '扣除' + o.item + ' × ' + o.quantity + '，获得 ' + o.reward + ' 金币，信誉 +' + o.reputation + '（满级封顶）。'
      : '放弃' + o.client + '的' + o.item + '委托，本期无法再次接取。' }
}
async function confirm() {
  if (!pending.value || game.locked) return
  const { action, target, title } = pending.value
  const result = action === 'start'
    ? await game.act('/activities/start', { type: 'TRADE', targetCode: target })
    : await estateAction(action, target)
  pending.value = undefined
  if (result) game.notice = title + '成功。'
}
</script>

<template>
  <GamePanel v-if="c" title="米特尔商会">
    <div class="summary">
      <div class="split">
        <strong v-if="c.level">{{ c.title }} · Lv.{{ c.level }}</strong>
        <RouterLink to="/market">坊市 ↗</RouterLink>
        <strong>{{ balance.toLocaleString('zh-CN') }} 金币</strong>
      </div>
      <ProgressBar v-if="c.next" title="商会信誉" :value="c.reputation ?? 0" :max="c.next" />
      <p v-else-if="c.level">信誉已满 · {{ c.reputation }}</p>
      <div v-if="c.ledger" class="split"><span>今日收入 +{{ c.income }}</span><span>今日支出 −{{ c.expense }}</span></div>
    </div>
    <div class="chips">
      <button v-for="name in tabs" :key="name" :aria-pressed="tab === name" @click="tab = name">{{ name }}</button>
    </div>

    <template v-if="tab === '商队贸易'">
      <p class="muted">贸易占用主挂机，离线自动续运。停止或切换退还本金，未完成的轮次没有利润。</p>
      <div v-if="c.voyage && s.activity" class="entry">
        <div class="split">
          <strong>在途 · {{ s.activity.targetCode }}</strong>
          <button :disabled="game.locked" @click="game.act('/activities/stop', { activityId: s.activity.activityId })">停止并退本</button>
        </div>
        <p>冻结 {{ c.voyage.principal }} · 本轮净利 {{ c.voyage.profit }} · 已完成 {{ s.activity.roundNo }} 轮</p>
        <ProgressBar title="预计剩余" :value="elapsed(s, now)" :max="c.voyage.periodMs"
          :caption="duration(c.voyage.periodMs - elapsed(s, now))" />
      </div>
      <p v-if="capital < 100n"><RouterLink to="/gathering">先采集</RouterLink>并在坊市出售，或交付委托积攒本金。</p>
      <div class="grid-list">
        <article v-for="road in c.routes" :key="road.name" class="entry">
          <strong>{{ road.name }}</strong>
          <p>本金 {{ road.quote.principal }} · {{ duration(road.quote.periodMs) }} / 轮</p>
          <p class="accent">净利 +{{ road.quote.profit }} 金币 <span v-if="c.level">· 信誉 +{{ road.quote.reputation }}</span></p>
          <div class="split">
            <small>约 {{ Math.floor(road.quote.profit * 3600000 / road.quote.periodMs) }} 金币 / 小时</small>
            <span v-if="!road.unlocked" class="muted">{{ road.realm }}解锁</span>
            <span v-else-if="s.activity?.targetCode === road.name" class="accent">续运中</span>
            <button v-else :disabled="game.locked || capital < road.quote.principal" @click="depart(road)">
              {{ capital < road.quote.principal ? '本金不足' : '开始贸易' }}
            </button>
          </div>
        </article>
      </div>
    </template>

    <template v-else-if="tab === '商会订单'">
      <p>已接 {{ c.accepted?.length }} / {{ c.capacity }} · 距换单 {{ duration((c.refreshAtMs ?? now) - now) }}</p>
      <p class="muted">每 6 游戏小时换单，已接委托保留。可交付量已扣除当前挂机一轮用料。</p>
      <template v-for="group in orders" :key="group.name">
        <h3>{{ group.name }}</h3>
        <p v-if="!group.items.length" class="muted">{{ group.held ? '从下方选择适合自己的委托。' : '本期已接完。' }}</p>
        <div class="grid-list">
          <article v-for="o in group.items" :key="o.id" class="entry">
            <div class="split"><strong>{{ o.client }}</strong><small>{{ o.grade }}</small></div>
            <p><InkIcon :code="o.item" />{{ o.item }} · 可交 {{ available(o.item) }} / {{ o.quantity }}</p>
            <p class="accent">+{{ o.reward }} 金币 · 信誉 +{{ o.reputation }}</p>
            <div class="chips">
              <RouterLink :to="source(o.item)">前往生产 →</RouterLink>
              <template v-if="group.held">
                <button :disabled="game.locked" @click="review(o, false)">放弃</button>
                <button :disabled="game.locked || available(o.item) < o.quantity" @click="review(o, true)">交付</button>
              </template>
              <button v-else :disabled="game.locked || (c.accepted?.length ?? 0) >= (c.capacity ?? 0)"
                @click="estateAction('guild.accept', o.id)">接取</button>
            </div>
          </article>
        </div>
      </template>
    </template>

    <template v-else-if="tab === '商业建设'">
      <p class="muted">每升一级商会增加 1% 贸易利润，Lv.3、8 各增加一个订单保留位。建设不改变在途商队和已接订单。</p>
      <div class="grid-list">
        <article v-for="p in c.projects" :key="p.name" class="entry">
          <strong>{{ p.name }} · Lv.{{ p.level }}</strong>
          <p>{{ p.description.replace('%', '') }}{{ p.current }}{{ p.description.includes('%') ? '%' : '' }}
            <template v-if="p.cost"> → {{ p.next }}{{ p.description.includes('%') ? '%' : '' }}</template>
          </p>
          <button v-if="p.cost" :disabled="game.locked || balance < p.cost" @click="build(p)">升级 · {{ p.cost }} 金币</button>
          <span v-else class="accent">已满级</span>
        </article>
      </div>
    </template>

    <template v-else>
      <p class="muted">最近 50 笔 · 北京时间。冻结和退还本金不计入当日收支。</p>
      <p v-if="!c.ledger?.length">暂无记录。</p>
      <div v-for="(entry, i) in c.ledger" :key="i" class="entry split">
        <span>{{ entry.label }}<small class="muted">{{ time(entry.atMs) }}</small></span>
        <span :class="entry.amount.startsWith('-') ? 'danger' : 'accent'">{{ BigInt(entry.amount) > 0n ? '+' : '' }}{{ entry.amount }}
          <small class="muted">余额 {{ entry.balance }}</small></span>
      </div>
    </template>
    <Modal v-if="pending" :title="pending.title" @close="pending = undefined">
      <p>{{ pending.message }}</p>
      <button class="primary" :disabled="game.locked" @click="confirm">确认{{ pending.title }}</button>
    </Modal>
  </GamePanel>
</template>

<style scoped>
.summary { background: #1462510b; border-left: 3px solid var(--accent); padding: .85rem 1rem; }
.summary > * + *, .chips, .grid-list, .entry, h3 { margin-top: .65rem; }
.grid-list { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(100%, 17rem), 1fr)); gap: .75rem; }
.grid-list .entry { margin: 0; padding: .85rem; border: 1px solid var(--border); border-radius: .45rem; }
article > * + * { margin-top: .4rem; }
small.muted { display: block; }
</style>
