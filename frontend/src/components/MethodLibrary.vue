<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { useGame } from '../store'
import { label, percent, duration } from '../format'
import { huntComparison } from '../hunting'
import { sourceOf } from '../activities'
import GainList from './GainList.vue'
import { link } from '../navigation'
import type { Art, Method, Attributes, Preview } from '../types'
import GamePanel from './GamePanel.vue'
import GameButton from './GameButton.vue'
import ProgressBar from './ProgressBar.vue'
import Modal from './Modal.vue'
import InkIcon from './InkIcon.vue'

const game = useGame()
const route = useRoute()
const s = computed(() => game.saved!)
const catalog = computed(() => s.value.methodCatalog!)
const tabs = ['我的功法', '功法阁', '我的斗技']
const detail = computed(() => typeof route.query.target === 'string' ? route.query.target : '')
const tab = ref(tabs[0])
const element = ref('全部')
const status = ref('全部')
const elements = computed(() => ['全部', ...new Set(Object.values(catalog.value).map(m => m.element))])
const count = computed(() => Object.values(catalog.value).filter(m => m.learned).length)
const skill = computed(() => s.value.arts[s.value.equippedSkill])
const choice = ref<{ name: string; action: 'learn' | 'equip' }>()
const selected = computed(() => choice.value && catalog.value[choice.value.name])
const statNames: Record<string, string> = {
  cultivation: '修炼效率', coreBonusPpm: '魔核相对掉率',
  speedPpm: '狩猎速度', attack: '攻击', defense: '防御', maxQi: '斗气上限', maxHp: '生命上限',
  critChancePpm: '暴击率', dodgePpm: '闪避率', skill: '斗技倍率',
}
const insights = computed(() => Object.entries(s.value.insights ?? {}))
function inheritanceText(method: Method) {
  const progress = method.inheritance
  if (!progress) return ''
  if (progress.ratioPpm === 0) return '同流派传承 · ' + method.prerequisite + '达到 Lv.' + method.requiredLevel + ' 后可传承'
  return method.prerequisite + ' Lv.' + method.ownedLevel + ' 传承 ' + percent(progress.ratioPpm)
    + '（' + progress.totalXp + ' 经验） · 学会后 Lv.' + progress.level + '，' + progress.xp + ' / ' + progress.requiredXp
}
const visible = computed(() => {
  const list = Object.entries(catalog.value)
  if (detail.value) return list.filter(([name]) => name === detail.value)
  if (tab.value === '功法阁') {
    return list.filter(([, m]) => status.value === '全部' ||
      (status.value === '已学习' && m.learned) || (status.value === '可解锁' && m.available) ||
      (status.value === '未解锁' && !m.learned && !m.available))
  }
  const first = route.query.target || s.value.equippedMethod
  return list.filter(([, m]) => m.learned && (element.value === '全部' || m.element === element.value))
    .sort(([a], [b]) => Number(b === first) - Number(a === first))
})
watch(() => route.query.target, (code) => {
  choice.value = undefined
  if (code === s.value.equippedSkill) tab.value = '我的斗技'
  else if (code && (!catalog.value[String(code)]?.learned || tab.value === '我的斗技')) tab.value = '功法阁'
}, { immediate: true })

function bonusText(key: string, value: number) {
  return ['critChancePpm', 'dodgePpm', 'skill'].includes(key)
    ? value / 10000 + ' 个百分点' : percent(value)
}
function source(code: string) {
  return sourceOf(s.value, code)
}
function attributeRows(a: Attributes, art: Method['skill']) {
  return {
    每分钟修为: a.cultivationPerMinute, 攻击: a.attack, 防御: a.defense,
    生命: a.hp + ' / ' + a.maxHp, 斗气: a.qi + ' / ' + a.maxQi,
    暴击率: percent(a.critChancePpm), 暴击伤害: percent(a.critMultiplierPpm), 闪避率: percent(a.dodgePpm),
    斗技倍率: percent(art.effectPpm), 斗气消耗: art.cost, 冷却: art.cooldownMs / 1000 + ' 秒',
  }
}
const huntTargets = computed(() => (s.value.availableActivities ?? []).filter(t => t.type === 'HUNTING' && t.minStageIndex != null))
const huntTarget = ref('')
watch([() => route.query.hunt, () => huntTargets.value.length], () => {
  const targets = huntTargets.value
  huntTarget.value = targets.find(t => t.targetCode === route.query.hunt)?.targetCode
    ?? targets.find(t => t.targetCode === s.value.activity?.targetCode)?.targetCode
    ?? targets[0]?.targetCode ?? ''
}, { immediate: true })
const comparisonPreview = ref<Preview>()
watch([huntTarget, choice, () => s.value.stateVersion], async ([code, current], _, onCleanup) => {
  let stale = false
  onCleanup(() => { stale = true })
  if (!code || current?.action !== 'equip') {
    comparisonPreview.value = undefined
    return
  }
  if (comparisonPreview.value?.targetCode !== code) comparisonPreview.value = undefined
  const result = await game.query<Preview>('/activities/preview', { type: 'HUNTING', targetCode: code })
  if (!stale) comparisonPreview.value = result
})
const comparison = computed(() => {
  const method = selected.value
  if (!method?.after) return []
  const before = attributeRows(s.value.attributes, skill.value)
  const after = attributeRows(method.after, method.skill)
  const plan = huntTarget.value ? comparisonPreview.value?.hunt : s.value.hunt
  const next = huntTarget.value ? comparisonPreview.value?.methodHunts?.[choice.value!.name] : method.hunt
  const estimates = plan && next ? huntComparison(s.value, plan, next, huntTarget.value) : []
  const changes = (Object.keys(before) as (keyof typeof before)[])
    .filter(key => before[key] !== after[key])
    .map(key => ({ key, before: before[key], after: after[key] }))
  return [...changes, ...estimates]
})
function studying(name: string) {
  return s.value.activity?.type === 'STUDY' && s.value.activity.targetCode === name
}
function studyLabel(name: string, art: Art) {
  if (art.requiredXp === '0') return '已满级'
  if (studying(name)) return '参悟中'
  return s.value.activity ? '切换到参悟' : '开始参悟'
}
async function study(name: string) {
  if (await game.act('/activities/start', { type: 'STUDY', targetCode: name })) {
    game.notice = '已开始参悟 · ' + name
  }
}
async function confirm() {
  if (!choice.value) return
  const { action, name } = choice.value
  const result = await game.act('/arts/' + action, { targetCode: name })
  choice.value = undefined
  if (!result) return
  game.notice = action === 'learn' ? '已学会' + name + '，可自行装备' : '已主修' + name
  if (action === 'learn') {
    tab.value = '我的功法'
    element.value = catalog.value[name].element
  }
}
</script>

<template>
  <GamePanel title="功法与斗技">
    <RouterLink v-if="detail" class="back-link" :to="{ name: 'study' }">← 返回功法与斗技</RouterLink>
    <div v-else class="tabs library-tabs">
      <button v-for="name in tabs" :key="name" :aria-pressed="tab === name" @click="tab = name">
        {{ name }}
      </button>
    </div>
    <div class="split method-summary">
      <strong>主修 · {{ s.equippedMethod }} Lv.{{ s.arts[s.equippedMethod].level }}</strong>
      <span>已学功法 {{ count }} / {{ Object.keys(catalog).length }}</span>
    </div>
    <p v-if="s.studyBoostMs != null">
      参悟 {{ s.studyXpPerMinute }} 经验 / 分钟 · 悟道果剩余 {{ duration(Number(s.studyBoostMs)) }}，仅参悟时消耗。
      <span v-if="s.activity?.huntRound?.methodCode">本轮实战经验归 {{ s.activity.huntRound.methodCode }}、{{ s.activity.huntRound.skillCode }}。</span>
    </p>
    <p v-if="detail && (detail === s.equippedSkill || catalog[detail]?.learned)">
      参悟占用挂机位置，只提升所选目标熟练度。
      <template v-if="s.activity && !studying(detail)">切换后放弃未完成轮次，已入账收益保留。</template>
      自然结束后 · {{ s.defaultActivity ? label(s.defaultActivity) : '空闲' }}。
    </p>
    <div v-if="!detail && tab === '我的斗技'" class="choices">
      <RouterLink class="choice" :to="link({ type: 'STUDY', targetCode: s.equippedSkill })">
        <h3>{{ s.equippedSkill }} · 黄阶低级</h3>
        <p>{{ s.hunt ? '常驻狩猎倍率' : '攻击倍率' }} {{ percent(skill.effectPpm) }}</p>
        <ProgressBar v-if="skill.requiredXp !== '0'" :title="'熟练度 Lv.' + skill.level" :value="skill.xp" :max="skill.requiredXp" />
        <div class="split choice-foot"><b>{{ studying(s.equippedSkill) ? '参悟中' : skill.requiredXp === '0' ? '已满级' : '已学习' }}</b>查看详情 →</div>
      </RouterLink>
    </div>
    <article v-else-if="detail === s.equippedSkill" class="manual">
      <h3>{{ s.equippedSkill }} · 黄阶低级</h3>
      <p v-if="skill.requiredXp === '0'">熟练度 Lv.{{ skill.level }} · 已满级</p>
      <ProgressBar v-else :title="'熟练度 Lv.' + skill.level" :value="skill.xp" :max="skill.requiredXp" />
      <p>{{ s.hunt ? '常驻狩猎倍率' : '攻击倍率' }} {{ percent(skill.effectPpm) }}<span v-if="skill.requiredXp !== '0'"> → {{ percent(skill.nextEffectPpm) }}</span></p>
      <p v-if="s.hunt">熟练度升级提高狩猎倍率，缩短单只耗时。狩猎时持续生效，无需消耗斗气。</p>
      <p v-else>斗气消耗 {{ skill.cost }} · 冷却 {{ skill.cooldownMs / 1000 }} 秒</p>
      <div v-if="!studying(s.equippedSkill)" class="work-actions">
        <GameButton primary :disabled="game.locked || skill.requiredXp === '0'"
          @click="study(s.equippedSkill)">{{ studyLabel(s.equippedSkill, skill) }}</GameButton>
      </div>
    </article>
    <template v-else>
      <section v-if="s.insights" class="insights" aria-label="永久感悟">
        <strong>永久感悟</strong>
        <span v-if="!insights.length">功法达到 Lv.10 后自动生效，换功保留。</span>
        <template v-else>
          <span v-for="[key, value] in insights" :key="key">{{ statNames[key] }} +{{ percent(value) }}</span>
          <small>同类相加，换功保留</small>
        </template>
      </section>
      <p v-if="s.attributes.growth">主修达到 Lv.3、5、7、10 时，平台期额外加成上限依次提升至 5%、10%、15%、20%。</p>
      <template v-if="!detail">
        <div v-if="tab === '功法阁'" class="chips filters">
          <button v-for="key in ['全部', '可解锁', '已学习', '未解锁']" :key="key"
            :aria-pressed="status === key" @click="status = key">{{ key }}</button>
        </div>
        <div v-else class="chips filters">
          <button v-for="key in elements" :key="key" :aria-pressed="element === key"
            @click="element = key">{{ key === '无' ? '无属性' : key }}</button>
        </div>
        <div class="choices">
          <RouterLink v-for="[name, m] in visible" :key="name" class="choice" :class="{ running: studying(name), sealed: !m.learned && !m.available }"
            :to="link({ type: 'STUDY', targetCode: name })">
            <h3><span class="seal">{{ m.element }}</span>{{ name }}</h3>
            <small>{{ m.grade }} · {{ m.style }} · {{ m.stage }}</small>
            <p>{{ m.passive }}</p>
            <ProgressBar v-if="m.learned && s.arts[name].requiredXp !== '0'" :title="'熟练度 Lv.' + s.arts[name].level"
              :value="s.arts[name].xp" :max="s.arts[name].requiredXp" />
            <small v-if="m.insight?.active" class="accent">感悟已生效</small>
            <div class="split choice-foot">
              <b>{{ studying(name) ? '参悟中' : name === s.equippedMethod ? '主修' : m.learned ? '已学习' : m.available ? '可解锁' : '未解锁' }}</b>
              查看详情 →
            </div>
          </RouterLink>
        </div>
      </template>
      <p v-if="!visible.length">暂无符合条件的功法。</p>
      <div v-else-if="detail" class="manuals">
        <article v-for="[name, m] in visible" :key="name" class="manual" :class="{ equipped: name === s.equippedMethod }">
          <div class="split">
            <h3><span class="seal">{{ m.element }}</span>{{ name }}</h3>
            <b :class="{ accent: m.learned || m.available }">
              {{ s.equippedMethod === name ? '主修' : m.learned ? '已学习' : m.available ? '可解锁' : '未解锁' }}
            </b>
          </div>
          <small>{{ m.grade }} · {{ m.style === '基础' ? '基础功法' : m.style + '流' }}</small>
          <p v-if="m.learned && s.arts[name].requiredXp === '0'">熟练度 Lv.{{ s.arts[name].level }} · 已满级</p>
          <ProgressBar v-else-if="m.learned" :title="'熟练度 Lv.' + s.arts[name].level"
            :value="s.arts[name].xp" :max="s.arts[name].requiredXp" />
          <p><template v-if="m.insight">{{ m.learned ? '主修时' : 'Lv.1 主修时' }} · </template>修炼效率 +{{ percent(m.effectPpm) }}
            <small v-if="m.learned && m.nextEffectPpm !== m.effectPpm"> → 下级 +{{ percent(m.nextEffectPpm) }}</small>
          </p>
          <p v-for="(value, key) in m.bonuses" :key="key">
            {{ statNames[key] }} +{{ bonusText(key, value) }}
            <small v-if="m.learned && m.nextBonuses[key] !== value"> → 下级 +{{ bonusText(key, m.nextBonuses[key]) }}</small>
          </p>
          <p class="passive">{{ m.passive }}</p>
          <p v-if="m.insight" :class="{ accent: m.insight.active }">
            {{ m.insight.active ? '感悟已生效' : '圆满感悟' }} · {{ statNames[m.insight.stat] }} +{{ percent(m.insight.bonusPpm) }}
          </p>
          <template v-if="!m.learned">
            <p v-if="m.inheritance" class="inheritance">{{ inheritanceText(m) }}</p>
            <p :class="m.stageMet ? 'accent' : 'danger'">{{ m.stage }} · {{ m.stageMet ? '已达到' : '未达到' }}</p>
            <p v-if="m.prerequisite" :class="m.ownedLevel >= m.requiredLevel ? 'accent' : 'danger'">
              {{ m.prerequisite }} Lv.{{ m.ownedLevel }} / {{ m.requiredLevel }}
            </p>
            <RouterLink v-if="m.requiredKills" :to="link({ type: 'HUNTING', targetCode: s.monster.name })">
              累计击败灰狼 {{ s.wolfKills }} / {{ m.requiredKills }} ↗
            </RouterLink>
            <div v-for="item in m.materials" :key="item.itemCode" class="split">
              <RouterLink v-if="source(item.itemCode)" :to="link(source(item.itemCode)!)">
                <InkIcon :code="item.itemCode" />{{ item.itemCode }} ↗
              </RouterLink>
              <span v-else>{{ item.itemCode }}</span>
              <span :class="item.shortage === '0' ? 'accent' : 'danger'">{{ item.owned }} / {{ item.required }}
                <small v-if="item.shortage !== '0'">（缺 {{ item.shortage }}）</small>
              </span>
            </div>
            <GameButton :primary="m.available" :disabled="game.locked || !m.available"
              @click="choice = { name, action: 'learn' }">{{ m.available ? '学习功法' : '条件不足' }}</GameButton>
          </template>
          <div v-else :class="studying(name) ? 'chips' : 'work-actions'">
            <GameButton v-if="name !== s.equippedMethod" :disabled="game.locked"
              @click="choice = { name, action: 'equip' }">装备</GameButton>
            <GameButton v-if="!studying(name)" primary :disabled="game.locked || studying(name) || s.arts[name].requiredXp === '0'"
              @click="study(name)">{{ studyLabel(name, s.arts[name]) }}</GameButton>
          </div>
        </article>
      </div>
    </template>
    <template v-if="detail && studying(detail) && s.activity">
      <h3>本次参悟 · 已入账</h3>
      <GainList :gains="s.activity.gains" />
      <div class="work-actions">
        <GameButton danger :disabled="game.locked" @click="game.act('/activities/stop', { activityId: s.activity.activityId })">停止参悟</GameButton>
      </div>
    </template>
    <Modal v-if="choice && selected" :title="(choice.action === 'learn' ? '学习' : '主修') + choice.name"
      @close="choice = undefined">
      <p v-if="s.studyBoostMs != null">参悟 {{ s.studyXpPerMinute }} 经验 / 分钟 · 果效 {{ duration(Number(s.studyBoostMs)) }}</p>
      <template v-if="choice.action === 'learn'">
        <template v-if="selected.inheritance">
          <p class="inheritance">{{ inheritanceText(selected) }}</p>
          <p>仅首次学习时按前置功法等级结算，之后补练不会追加经验。</p>
        </template>
        <p>学习后保留当前主修，将消耗以下材料。</p>
        <p v-for="item in selected.materials" :key="item.itemCode">{{ item.itemCode }} × {{ item.required }}</p>
      </template>
      <template v-else>
        <p>{{ s.equippedMethod }} → {{ choice.name }}</p>
        <template v-if="huntTarget">
          <p>Lv.{{ s.arts[choice.name].level }} · {{ s.arts[choice.name].requiredXp === '0' ? '已圆满' : s.arts[choice.name].xp + ' / ' + s.arts[choice.name].requiredXp }}</p>
          <label>狩猎对比
            <select v-model="huntTarget">
              <option v-for="t in huntTargets" :key="t.targetCode!" :value="t.targetCode">
                {{ t.targetCode }}{{ t.unlocked ? '' : '（未解锁）' }}
              </option>
            </select>
          </label>
          <p v-if="!comparisonPreview">等待目标预览…</p>
          <p v-else-if="!comparisonPreview.available">{{ comparisonPreview.reason }}</p>
        </template>
        <div v-for="row in comparison" :key="row.key" class="split">
          <span>{{ row.key }}</span><b>{{ row.before }} → {{ row.after }}</b>
        </div>
        <p v-if="s.activity?.huntRound" class="accent">本轮参数已固定，下一轮使用新主修。<template v-if="!huntTarget || huntTarget === s.activity.targetCode">续航已计入当前轮。</template></p>
        <p>原被动 · {{ catalog[s.equippedMethod].passive }}</p>
        <p>新被动 · {{ selected.passive }}</p>
        <p>换功不恢复生命或斗气，超出新上限的部分会扣除。</p>
      </template>
      <GameButton primary class="wide" :busy="game.busy"
        :disabled="game.locked || (choice.action === 'learn' && !selected.available)" @click="confirm">
        {{ choice.action === 'learn' ? '确认学习' : '确认装备' }}
      </GameButton>
    </Modal>
  </GamePanel>
</template>

<style scoped>
.library-tabs button { padding: 8px 2px; font-size: clamp(15px, 2vw, 19px); }
.method-summary { margin: 16px 0 8px; color: var(--accent); }
.insights { display: flex; align-items: baseline; flex-wrap: wrap; gap: 6px 16px; margin-block: 12px; padding-block: 10px; border-block: 1px solid var(--border); }
.insights strong, .inheritance { color: var(--accent); }
.filters { margin-block: 14px; }
.filters button { padding: 6px 12px; }
.manuals { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(100%, 290px), 1fr)); gap: 14px; }
.manual { border: 1px solid var(--border); background: #fffcf488; padding: 16px; display: flex; flex-direction: column; gap: 8px; }
.manual.equipped { border-top: 3px solid var(--accent); }
.manual h3 { margin: 0; }
.manual > :last-child { margin-top: auto; }
.seal { display: inline-block; border: 1px solid; padding: 0 5px; font: 18px/1.5 var(--serif); margin-right: 8px; color: var(--cinnabar); }
.passive { color: var(--accent); border-left: 2px solid var(--border); padding-left: 10px; }
.manual a { display: inline-flex; align-items: center; min-height: 44px; }
</style>
