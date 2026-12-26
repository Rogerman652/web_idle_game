<script lang="ts">
interface BookEntry {
  name: string
  category: string
  count: string
}
export interface BookView {
  entries: BookEntry[]
  achievements: { name: string; metric: string; progress: string; goal: number; unlocked: boolean }[]
  title: string
  drops: Record<string, string[]>
}
</script>

<script setup lang="ts">
import { computed, ref } from 'vue'
import { useGame } from '../store'
import { estateAction } from '../estate'
import { link } from '../navigation'
import { outputOf } from '../activities'
import GamePanel from '../components/GamePanel.vue'
import ProgressBar from '../components/ProgressBar.vue'
import InkIcon from '../components/InkIcon.vue'
import Modal from '../components/Modal.vue'

const game = useGame()
const book = computed(() => game.saved?.book)
const tab = ref('图鉴')
const category = ref('')
const query = ref('')
const missing = ref(false)
const pick = ref('')
const entries = computed(() => book.value?.entries ?? [])
const selected = computed(() => entries.value.find(entry => entry.name === pick.value))
const achievements = computed(() => book.value?.achievements ?? [])
const achieved = computed(() => achievements.value.filter(a => a.unlocked).length)
const found = computed(() => entries.value.filter(entry => entry.count !== '0').length)
const groups = computed(() => {
  const counts = new Map<string, { found: number; total: number }>()
  for (const entry of entries.value) {
    const row = counts.get(entry.category) ?? { found: 0, total: 0 }
    row.total++
    if (entry.count !== '0') row.found++
    counts.set(entry.category, row)
  }
  return counts
})
const results = computed(() => entries.value.filter(entry =>
  (!category.value || entry.category === category.value) &&
  (!missing.value || entry.count === '0') && entry.name.includes(query.value.trim())))

function summary(entry: BookEntry) {
  if (entry.count === '0') return '未点亮'
  const count = BigInt(entry.count).toLocaleString()
  switch (entry.category) {
    case '功法斗技': return 'Lv.' + count
    case '魔兽': return '击败 ' + count + ' 次'
    case '秘境': return '通关 ' + count + ' 次'
    default: return '累计 ' + count
  }
}
const activities = computed(() => game.saved?.availableActivities ?? [])
const herb = computed(() => game.saved?.alchemy?.herbs[pick.value])
const formula = computed(() => game.saved?.alchemy?.formulas[pick.value])
const sources = computed(() => activities.value.filter(t => {
  const name = pick.value
  if (book.value?.drops[t.targetCode ?? '']?.includes(name)) return true
  if (t.secret) return [t.secret.material, t.secret.reward, t.secret.gear].includes(name)
  return ['CRAFTING', 'GATHERING'].includes(t.type) && (outputOf(t) === name || t.rareItem === name)
}))
const recipes = computed(() => activities.value.filter(t => t.type === 'CRAFTING' && t.inputs[pick.value]))
const stage = computed(() => activities.value.find(t => t.targetCode === pick.value)?.secret)
const method = computed(() => game.saved?.methodCatalog?.[pick.value])
const canGrow = computed(() => game.saved?.garden?.crops.some(c => c.item === pick.value))
const canBuy = computed(() => game.saved?.market?.goods.some(g => g.name === pick.value && g.buy > 0))
</script>

<template>
  <template v-if="book">
    <GamePanel title="万物图鉴">
      <div class="split">
        <strong>已点亮 {{ found }} / {{ entries.length }} 项</strong>
        <span>佩戴称号　<b class="accent">{{ book.title || '无' }}</b></span>
      </div>
      <ProgressBar title="总完成度" :value="found" :max="entries.length"
        :caption="(100 * found / entries.length).toFixed(1) + '%'" />
      <div class="chips book-tabs">
        <button :aria-pressed="tab === '图鉴'" @click="tab = '图鉴'">图鉴</button>
        <button :aria-pressed="tab === '成就'" @click="tab = '成就'">成就与称号　{{ achieved }} / {{ achievements.length }}</button>
      </div>
      <small v-if="tab === '图鉴'">出售和消耗不影响收集进度。旧存档仅补记可核实的物品与战绩。</small>
      <small v-else>完成目标即可佩戴同名称号。称号仅供展示，不影响属性。</small>
    </GamePanel>
    <GamePanel v-if="tab === '图鉴'">
      <div class="chips categories">
        <button :aria-pressed="!category" @click="category = ''">全部</button>
        <button v-for="[name, row] in groups" :key="name" :aria-pressed="category === name" @click="category = name">
          {{ name }} {{ row.found }}/{{ row.total }}
        </button>
      </div>
      <div class="split filters">
        <input v-model="query" type="search" aria-label="搜索图鉴名称" placeholder="搜索图鉴名称" />
        <label class="check"><input v-model="missing" type="checkbox" />只看未点亮</label>
      </div>
      <p v-if="!results.length">暂无匹配的条目，请更换分类或清空筛选。</p>
      <div class="entries">
        <button v-for="entry in results" :key="entry.name" :class="{ unseen: entry.count === '0' }"
          @click="pick = entry.name">
          <InkIcon :code="entry.name" />
          <span><b>{{ entry.name }}</b><small>{{ summary(entry) }}</small></span>
        </button>
      </div>
    </GamePanel>
    <GamePanel v-else title="成就与称号">
      <div class="achievements">
        <article v-for="a in achievements" :key="a.name">
          <div class="split">
            <h3>{{ a.name }}</h3>
            <span v-if="!a.unlocked">未达成</span>
            <button v-else-if="a.name === book.title" class="primary" :disabled="game.locked"
              :aria-label="'摘下' + a.name" @click="estateAction('book.clear', a.name)">摘下</button>
            <button v-else :disabled="game.locked" :aria-label="'佩戴' + a.name"
              @click="estateAction('book.wear', a.name)">佩戴</button>
          </div>
          <ProgressBar :title="a.metric" :value="a.progress" :max="a.goal" />
        </article>
      </div>
    </GamePanel>
    <Modal v-if="selected" :title="selected.name" @close="pick = ''">
      <p class="accent">{{ selected.category }} · {{ summary(selected) }}</p>
      <p v-if="herb">主药 {{ herb.main }} · 辅药 {{ herb.assistant }} · 性{{ herb.nature }} · 每份 {{ herb.power }} 药力</p>
      <p v-if="formula">{{ formula.kind }} · {{ sources.find(t => t.skill === '炼丹')?.effect }}</p>
      <template v-if="selected.category === '魔兽'">
        <p>可能掉落 {{ book.drops[pick]?.join('、') }}</p>
        <RouterLink class="button" :to="link({ type: 'HUNTING', targetCode: pick })">查看狩猎 →</RouterLink>
      </template>
      <template v-else-if="selected.category === '秘境'">
        <p v-if="book.drops[pick]">斗技残页 · {{ book.drops[pick].join("、") }}</p>
        <p v-if="stage">守卫 {{ stage.enemy }} · {{ stage.requirement }}</p>
        <RouterLink class="button" :to="link({ type: 'SECRET', targetCode: pick })">查看秘境 →</RouterLink>
      </template>
      <template v-else-if="selected.category === '功法斗技'">
        <p v-if="method">{{ method.grade }} · {{ method.style }} · {{ method.passive }} {{ method.source }}</p>
        <RouterLink class="button" :to="link({ type: 'STUDY', targetCode: pick })">
          查看功法与斗技 →
        </RouterLink>
      </template>
      <template v-else>
        <div v-if="sources.length" class="chips">
          主要来源
          <RouterLink v-for="t in sources" :key="t.targetCode!" :to="link(t)">{{ t.skill }} {{ t.targetCode }} ↗</RouterLink>
        </div>
        <p v-else-if="selected.category === '工具'">建角时获得的基础工具。</p>
        <RouterLink v-else-if="pick === '炼器精华'" class="button" :to="{ name: 'forge', query: { tab: 'dismantle' } }">
          分解战斗装备 →
        </RouterLink>
        <RouterLink v-else-if="['凝元斗晶', '三元灵心'].includes(pick)" class="button" :to="{ name: 'cultivation' }">
          突破时凝聚 →
        </RouterLink>
        <div v-if="canGrow || canBuy" class="chips">
          其他来源
          <RouterLink v-if="canGrow" to="/garden">灵田种植 ↗</RouterLink>
          <RouterLink v-if="canBuy" to="/market">商店购买 ↗</RouterLink>
        </div>
        <div v-if="recipes.length" class="chips">
          用于制作
          <RouterLink v-for="t in recipes" :key="t.targetCode!" :to="link(t)">{{ t.targetCode }} ↗</RouterLink>
        </div>
      </template>
    </Modal>
  </template>
  <GamePanel v-else>当前配置尚未开放万物图鉴。</GamePanel>
</template>

<style scoped>
.book-tabs button { flex: 1 0 auto; }
.book-tabs [aria-pressed='true'] { color: var(--panel); background: var(--ink); }
.categories { margin-top: 0; }
.categories button { padding: 6px 10px; }
.filters { margin-bottom: 12px; }
.filters input[type='search'] { flex: 1 1 12rem; min-width: 0; }
.filters label { margin: 0; }
.entries, .achievements { display: grid; gap: 10px; }
.entries { grid-template-columns: repeat(auto-fill, minmax(min(10rem, 100%), 1fr)); }
.entries button {
  text-align: left;
  padding: 12px;
  justify-content: start;
  color: var(--accent);
  border-color: var(--border);
  overflow-wrap: anywhere;
}
.entries small { display: block; }
.entries .unseen { color: var(--muted); background: #eee8d959; border-style: dashed; }
.unseen .ink-icon { filter: grayscale(1); opacity: .55; }
.achievements { grid-template-columns: repeat(auto-fit, minmax(min(18rem, 100%), 1fr)); }
article { border: 1px solid var(--border); padding: 12px; background: var(--panel); }
article .split { min-height: 44px; }
article h3 { margin: 0; }
.button { margin: 12px 0; }
@media (max-width: 580px) {
  .entries { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .entries button { flex-direction: column; text-align: center; padding: 8px; }
}
</style>
