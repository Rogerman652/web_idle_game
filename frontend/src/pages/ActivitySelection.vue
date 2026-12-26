<script setup lang="ts">
import { battleTime, outcomeLabel } from '../duel'
import { computed } from 'vue'
import type { ActivityType, Option } from '../types'
import { useGame } from '../store'
import { link } from '../navigation'
import { battleSlots, names, owned, percent, same } from '../format'
import ProductionDifficulty from '../components/ProductionDifficulty.vue'
import { introduction, outputOf, requirement, seconds, status } from '../activities'
import GamePanel from '../components/GamePanel.vue'
import InkIcon from '../components/InkIcon.vue'
import ProgressBar from '../components/ProgressBar.vue'
import HerbBook from '../components/HerbBook.vue'

const props = defineProps<{ type: ActivityType; items: Option[]; forge?: '装备' | '工具' }>()
const s = computed(() => useGame().saved!)
const groups = computed(() => [...new Set(props.items.map(t => t.skill).filter(Boolean))])
const group = defineModel<string>('group', { required: true })
const category = defineModel<string>('category', { required: true })
const kinds = computed(() => [...new Set(Object.values(s.value.alchemy?.formulas ?? {}).map(t => t.kind))])
const visible = computed(() => (group.value ? [group.value] : groups.value.length ? groups.value : [''])
  .map(name => ({
    name, level: s.value.skills[name], tool: s.value.inventory.find(i => i.slot === name),
    cards: props.items.filter(t => (t.skill || '') === name &&
      (category.value === '全部' || t.slot === category.value ||
        (name === '炼丹' && s.value.alchemy?.formulas[t.targetCode!]?.kind === category.value))),
  })))
const intros: Partial<Record<ActivityType, string>> = {
  GATHERING: '选择要采集的资源。每种资源单独积累熟练度，逐步提高采集速度和产量。',
  CRAFTING: '选择配方，查看所需材料与成品效果。',
  HUNTING: '选择魔兽，查看战利品、补给消耗与预计续航。',
}
</script>
<template>
  <GamePanel :title="forge === '工具' ? '工具升阶' : forge ? '装备打造' : type === 'HUNTING' ? '魔兽山脉' : names[type]">
    <p v-if="forge === '装备'">提高炼器等级可改善装备品质，解锁更高的强化等级。</p>
    <p v-else-if="forge === '工具'">选择下一阶路线。升阶完成后自动生效，同阶只需完成一条路线。</p>
    <p v-else-if="type === 'HUNTING' && items.some(t => t.duelSummary)">查看魔兽首招，试排战术。未解锁也能试招，不消耗补给。</p>
    <p v-else>{{ intros[type] }}</p>
    <div v-if="!forge && groups.length" class="chips filters">
      <button v-for="name in ['', ...groups]" :key="name" :aria-pressed="group === name"
        @click="group = name; category = '全部'">{{ name || '全部' }}</button>
    </div>
    <section v-for="section in visible" :key="section.name">
      <template v-if="!forge && section.level">
        <div class="split group-title">
          <strong>{{ section.name }} · Lv.{{ section.level.level }}</strong>
          <span v-if="section.tool"><InkIcon :code="section.tool.itemCode" />{{ section.tool.name }}
            · 速度 +{{ percent(section.tool.speedPpm) }}</span>
        </div>
        <ProgressBar v-if="section.level.requiredXp !== '0'" title="技能经验"
          :value="section.level.xp" :max="section.level.requiredXp" />
      </template>
      <template v-if="section.name === '炼丹' && s.alchemy">
        <p>选丹方后可按药性换药，或按库存配方。这里的轮数按标准方计算。</p>
        <div class="chips kinds" role="group" aria-label="按丹药用途筛选">
          <button v-for="kind in ['全部', ...kinds]" :key="kind"
            :aria-pressed="(group === '炼丹' ? category : '全部') === kind"
            @click="group = '炼丹'; category = kind">{{ kind }}</button>
        </div>
        <HerbBook />
      </template>
      <div v-if="forge === '装备'" class="chips filters">
        <button v-for="name in ['全部', ...battleSlots(s.slotEnhancements)]" :key="name"
          :aria-pressed="category === name" @click="category = name">{{ name }}</button>
      </div>
      <div v-if="forge === '工具'" class="choices">
        <template v-for="t in section.cards" :key="t.targetCode!">
          <div v-if="t.toolUpgrade && t.toolUpgrade.currentTier === t.toolUpgrade.maxTier &&
            t.tier === t.toolUpgrade.maxTier && t.targetCode === t.itemCode" class="choice">
            <div class="choice-title"><InkIcon :code="t.toolUpgrade.current" /><h3>{{ t.toolUpgrade.current }}</h3></div>
            <strong class="accent">已满阶</strong>
          </div>
          <RouterLink v-else-if="t.toolUpgrade && t.tier === t.toolUpgrade.currentTier + 1"
            :to="link(t)" class="choice" :class="{ running: same(t, s.activity), sealed: !t.unlocked }">
            <div class="choice-title">
              <InkIcon :code="outputOf(t)" />
              <div><small>{{ t.slot }} · 当前 {{ t.toolUpgrade.current }}</small><h3>{{ t.targetCode }}</h3></div>
            </div>
            <p>{{ t.effect }}</p>
            <small>炼器 Lv.{{ t.level }}<template v-if="t.slot !== '炼器'"> · {{ t.slot }} Lv.{{ t.toolUpgrade.requiredLevel }}</template></small>
            <div class="split choice-foot">
              <b class="accent">{{ same(t, s.activity) ? '升阶中' : t.unlocked ? '查看升阶' : '未解锁' }}</b>
              <span>{{ seconds(t.actualPeriodMs ?? t.periodMs) }} →</span>
            </div>
          </RouterLink>
        </template>
      </div>
      <div v-else class="choices">
        <RouterLink v-for="t in section.cards" :key="t.targetCode!" :to="link(t)" class="choice"
          :class="{ running: same(t, s.activity), sealed: !t.unlocked }">
          <div class="choice-title">
            <InkIcon :code="outputOf(t)" />
            <div><h3>{{ t.targetCode }}</h3>
              <small v-if="t.skill === '炼丹' && s.alchemy">{{ t.tier }} 品 · {{ s.alchemy.formulas[t.targetCode!].kind }}
                <template v-if="s.alchemy.formulas[t.targetCode!].saved"> · 已记方</template></small>
              <small v-else><template v-if="t.tier">{{ t.tier }} 阶 · </template>{{ t.category === '装备' ? t.slot : t.category || requirement(t) }}</small>
            </div>
          </div>
          <ProductionDifficulty v-if="t.skillTier && t.difficultyTier" :skill="t.skill" :rank="t.skillTier"
            :difficulty="t.difficultyTier" :unlocked="t.unlocked" />
          <p>{{ introduction(t, s) }}</p>
          <template v-if="t.duelSummary">
            <div class="split"><span>首招 · {{ t.duelSummary.intent }}</span>
              <b :class="t.duelSummary.outcome === 'WIN' ? 'accent' : 'danger'">
                {{ t.duelSummary.turnCount }} 回合{{ outcomeLabel[t.duelSummary.outcome] }}
              </b>
            </div>
            <small v-if="t.duelSummary.periodMs">下轮 {{ battleTime(t.duelSummary.periodMs) }} · 补给 {{ t.duelSummary.costCenti / 100 }} 点</small>
            <small v-else>当前搭配无法获胜，可调整战术</small>
          </template>
          <template v-if="t.skill">
            <div class="split"><span>持有 {{ owned(s.inventory, outputOf(t)) }}</span>
              <span>{{ t.actualPeriodMs ? '' : '基础 ' }}{{ seconds(t.actualPeriodMs ?? t.periodMs) }} / 轮</span>
            </div>
            <small v-if="t.maxRounds != null && t.successPpm != null">成功率 {{ percent(t.successPpm) }} · 不计节省 {{ t.maxRounds }} 轮</small>
            <small v-if="t.remainingPills != null && t.remainingPills > 0">还需 {{ t.remainingPills }} 颗，炼足即停</small>
            <ProgressBar v-if="s.masteries[t.targetCode!]?.requiredXp !== '0'" tone="qi"
              :title="'熟练度 Lv.' + (s.masteries[t.targetCode!]?.level ?? 1)"
              :value="s.masteries[t.targetCode!]?.xp ?? 0" :max="s.masteries[t.targetCode!]?.requiredXp ?? 1"
              :caption="s.masteries[t.targetCode!] ? undefined : '尚未练习'" />
            <small v-else>熟练度已满</small>
            <small>{{ requirement(t) }}</small>
          </template>
          <div class="split choice-foot">
            <b :class="t.maxRounds === '0' && !same(t,s.activity) ? 'danger' : 'accent'">{{ status(s,t) }}</b>
            <span>{{ t.duelSummary ? '战术与试招' : t.skill === '炼丹' && s.alchemy ? '查看丹方' : '查看详情' }} →</span>
          </div>
        </RouterLink>
      </div>
    </section>
  </GamePanel>
</template>
<style scoped>
.filters { margin-top: 16px; }
.kinds button { padding: 6px 12px; font-size: 14px; }
.group-title { border-top: 1px solid var(--border); padding-top: 16px; margin-top: 20px; }
.group-title strong { font: bold 20px var(--serif); }
</style>
