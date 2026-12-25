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
import SecretComparison from './SecretComparison.vue'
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
const slots = computed(() => Object.keys(slotNames).filter(key => Object.values(catalog.value).some(m => m.slot === key)))
const slotNames: Record<string,string> = { SKILL: '攻击', DEFENSE: '防御', MOVE: '身法', SECRET: '秘法' }
const gates: Record<string,string> = { SKILL: '建角', DEFENSE: '斗者', MOVE: '斗师', SECRET: '大斗师' }
const slotFilter = ref('全部')
function equipped(name: string) {
  return name === s.value.equippedMethod || Object.values(s.value.equippedSkills ?? {}).includes(name)
}
const preset = ref(0)
const applying = ref('')
const presets = ref<string[]>([])
const presetKey = computed(() => 'fishminer.arts.' + s.value.worldCode + '.' + s.value.characterId)
watch([presetKey, () => !!s.value.skillCaps], ([key]) => {
  applying.value = ''
  if (!s.value.skillCaps) return
  try {
    presets.value = [1,2,3].map(i => localStorage.getItem(key + '.' + i) ?? '')
  } catch {
    presets.value = []
    game.notice = '无法读取本机搭配，请检查浏览器存储权限'
  }
}, { immediate: true })
function savePreset() {
  const codes = [s.value.equippedMethod, ...Object.keys(slotNames).map(k => s.value.equippedSkills?.[k] ?? '')].join('|')
  try {
    localStorage.setItem(presetKey.value + '.' + (preset.value + 1), codes)
  } catch {
    game.notice = '无法保存本机搭配，请检查浏览器存储空间和权限'
    return
  }
  presets.value[preset.value] = codes
  game.notice = '已保存当前搭配到本机'
}
async function equipPreset() {
  if (await game.act('/arts/equip', { targetCode: '搭配|' + applying.value })) game.notice = '已切换搭配'
  applying.value = ''
}
const elements = computed(() => ['全部', ...new Set(Object.values(catalog.value).filter(m => !m.slot).map(m => m.element))])
const count = computed(() => Object.values(catalog.value).filter(m => !m.slot && m.learned).length)
const skill = computed(() => s.value.arts[s.value.equippedSkill])
const choice = ref<{ name: string; action: 'learn' | 'equip' }>()
const selected = computed(() => choice.value && catalog.value[choice.value.name])
const statNames: Record<string, string> = {
  practicePpm: '实战经验', savingPpm: '补给减耗', efficiencyPpm: '补给利用率', gearBonusPpm: '装备相对掉率',
  rewardPpm: '战斗修为', reduction: '固定减耗',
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
  let list = Object.entries(catalog.value)
  if (detail.value) return list.filter(([name]) => name === detail.value)
  const combat = tab.value === '我的斗技'
  list = list.filter(([,m]) => combat ? m.slot && (slotFilter.value === '全部' || m.slot === slotFilter.value) : !m.slot)
  if (tab.value === '功法阁' || combat) {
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
  if (catalog.value[String(code)]?.slot || code === s.value.equippedSkill) tab.value = '我的斗技'
  else if (code && (!catalog.value[String(code)]?.learned || tab.value === '我的斗技')) tab.value = '功法阁'
}, { immediate: true })

function effectText(key: string, value: number, level: number) {
  const n = value > 0 ? Math.floor(value * (10 + level) / 20) : value
  return (n > 0 ? '+' : '') + (key === 'reduction' ? String(n) : percent(n))
}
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
    斗技倍率: percent(art.effectPpm),
    ...(s.value.hunt?.duel ? {} : { 斗气消耗: art.cost, 冷却: art.cooldownMs / 1000 + ' 秒' }),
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
  game.notice = action === 'learn' ? '已学会' + name + '，可自行装备' : (catalog.value[name].slot ? '已装备' : '已主修') + name
  if (action === 'learn') {
    tab.value = catalog.value[name].slot ? '我的斗技' : '我的功法'
    status.value = '全部'
    element.value = catalog.value[name].slot ? '全部' : catalog.value[name].element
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
      <span>已学功法 {{ count }} / {{ Object.values(catalog).filter(m => !m.slot).length }}</span>
    </div>
    <section v-if="!detail && slots.length" class="loadout" aria-label="当前斗技">
      <button v-for="key in slots" :key="key" :aria-pressed="tab === '我的斗技' && slotFilter === key"
        @click="tab = '我的斗技'; slotFilter = key; status = '全部'">
        <small>{{ slotNames[key] }} · {{ gates[key] }}开放</small>
        <strong>{{ s.equippedSkills?.[key] || '选择斗技' }}</strong>
        <span v-if="s.equippedSkills?.[key]">Lv.{{ s.arts[s.equippedSkills[key]].level }}</span>
      </button>
    </section>
    <div v-if="s.skillCaps && !detail" class="chips presets">
      <select v-model="preset" aria-label="本机搭配"><option v-for="i in 3" :key="i" :value="i-1">搭配 {{ i }}</option></select>
      <button @click="savePreset">{{ presets[preset] ? '覆盖本机搭配' : '保存当前搭配' }}</button>
      <button :disabled="!presets[preset] || game.locked" @click="applying = presets[preset]">切换搭配</button>
    </div>
    <Modal v-if="applying" title="切换搭配" @close="applying = ''">
      <p>{{ applying.split('|').map(code => code || '空槽').join(' · ') }}</p>
      <p>切换不恢复生命和斗气，试炼失格会放弃当前轮。</p>
      <GameButton primary :disabled="game.locked" @click="equipPreset">确认切换</GameButton>
    </Modal>
    <p v-if="s.studyBoostMs != null">
      参悟 {{ s.studyXpPerMinute }} 经验 / 分钟 · 悟道果剩余 {{ duration(Number(s.studyBoostMs)) }}，仅参悟时消耗。
      <span v-if="s.activity?.huntRound?.methodCode">本轮实战经验归 {{ s.activity.huntRound.methodCode }}、{{ [s.activity.huntRound.skillCode, ...(s.activity.huntRound.extraSkills ?? [])].join("、") }}。</span>
    </p>
    <p v-if="detail && (detail === s.equippedSkill || catalog[detail]?.learned)">
      参悟占用挂机位置，只提升所选目标熟练度。
      <template v-if="s.activity && !studying(detail)">切换后放弃未完成轮次，已入账收益保留。</template>
      自然结束后 · {{ s.defaultActivity ? label(s.defaultActivity) : '空闲' }}。
    </p>
    <div v-if="!slots.length && !detail && tab === '我的斗技'" class="choices">
      <RouterLink class="choice" :to="link({ type: 'STUDY', targetCode: s.equippedSkill })">
        <h3>{{ s.equippedSkill }} · 黄阶低级</h3>
        <p>{{ s.hunt ? '常驻狩猎倍率' : '攻击倍率' }} {{ percent(skill.effectPpm) }}</p>
        <ProgressBar v-if="skill.requiredXp !== '0'" :title="'熟练度 Lv.' + skill.level" :value="skill.xp" :max="skill.requiredXp" />
        <div class="split choice-foot"><b>{{ studying(s.equippedSkill) ? '参悟中' : skill.requiredXp === '0' ? '已满级' : '已学习' }}</b>查看详情 →</div>
      </RouterLink>
    </div>
    <article v-else-if="!slots.length && detail === s.equippedSkill" class="manual">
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
        <div v-if="tab === '我的斗技'" class="chips filters">
          <button v-for="key in ['全部', ...slots]" :key="key" :aria-pressed="slotFilter === key"
            @click="slotFilter = key">{{ slotNames[key] || '全部斗技' }}</button>
        </div>
        <div v-if="tab !== '我的功法'" class="chips filters">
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
            <h3><InkIcon :code="name" /><span class="method-element">{{ m.element }}</span>{{ name }}</h3>
            <small>{{ m.grade }} · {{ m.style }} · {{ m.stage }}</small>
            <p>{{ m.passive }}</p>
            <small v-if="m.combatArt" class="accent">{{ m.slot ? m.combatArt.element + ' · 耗气 ' + m.combatArt.cost : '主修临战' }} · {{ m.combatArt.effect }}</small>
            <ProgressBar v-if="m.learned && s.arts[name].requiredXp !== '0'" :title="'熟练度 Lv.' + s.arts[name].level"
              :value="s.arts[name].xp" :max="s.arts[name].requiredXp" />
            <small v-if="m.insight?.active" class="accent">感悟已生效</small>
            <div class="split choice-foot">
              <b>{{ studying(name) ? '参悟中' : equipped(name) ? (m.slot ? '已装备' : '主修') : m.learned ? '已学习' : m.available ? '可解锁' : '未解锁' }}</b>
              查看详情 →
            </div>
          </RouterLink>
        </div>
      </template>
      <p v-if="!visible.length">暂无符合条件的功法或斗技。</p>
      <div v-else-if="detail" class="manuals">
        <article v-for="[name, m] in visible" :key="name" class="manual" :class="{ equipped: equipped(name) }">
          <div class="split">
            <h3><InkIcon :code="name" /><span class="method-element">{{ m.element }}</span>{{ name }}</h3>
            <b :class="{ accent: m.learned || m.available }">
              {{ equipped(name) ? (m.slot ? '已装备' : '主修') : m.learned ? '已学习' : m.available ? '可解锁' : '未解锁' }}
            </b>
          </div>
          <small>{{ m.grade }} · {{ m.slot ? m.style + '斗技' : m.style === '基础' ? '基础功法' : m.style + '流' }}</small>
          <p v-if="m.learned && s.arts[name].requiredXp === '0'">熟练度 Lv.{{ s.arts[name].level }} · 已满级</p>
          <ProgressBar v-else-if="m.learned" :title="'熟练度 Lv.' + s.arts[name].level"
            :value="s.arts[name].xp" :max="s.arts[name].requiredXp" />
          <p v-if="m.slot === 'SKILL'">攻击倍率 {{ percent(m.effectPpm) }} <span v-if="m.nextEffectPpm !== m.effectPpm">→ {{ percent(m.nextEffectPpm) }}</span></p>
          <p v-for="(v,k) in m.effects" :key="k">{{ statNames[k] }} {{ effectText(k,v,s.arts[name]?.level ?? 1) }}
            <small v-if="v > 0 && (s.arts[name]?.level ?? 1) < 10"> → {{ effectText(k,v,(s.arts[name]?.level ?? 1)+1) }}</small>
          </p>
          <p v-if="!m.slot"><template v-if="m.insight">{{ m.learned ? '主修时' : 'Lv.1 主修时' }} · </template>修炼效率 +{{ percent(m.effectPpm) }}
            <small v-if="m.learned && m.nextEffectPpm !== m.effectPpm"> → 下级 +{{ percent(m.nextEffectPpm) }}</small>
          </p>
          <p v-for="(value, key) in m.bonuses" :key="key">
            {{ statNames[key] }} +{{ bonusText(key, value) }}
            <small v-if="m.learned && m.nextBonuses[key] !== value"> → 下级 +{{ bonusText(key, m.nextBonuses[key]) }}</small>
          </p>
          <p class="passive">{{ m.passive }}</p>
          <p v-if="m.combatArt" class="passive">
            <b>{{ m.slot ? m.combatArt.element + ' · 耗气 ' + m.combatArt.cost : '主修临战' }}</b> · {{ m.combatArt.effect }}
          </p>
          <p v-if="m.insight" :class="{ accent: m.insight.active }">
            {{ m.insight.active ? '感悟已生效' : '圆满感悟' }} · {{ statNames[m.insight.stat] }} +{{ percent(m.insight.bonusPpm) }}<small v-if="m.slot && s.skillCaps"> · 斗技上限 {{ percent(s.skillCaps[m.insight.stat]) }}</small>
          </p>
          <template v-if="!m.learned">
            <p v-if="m.inheritance" class="inheritance">{{ inheritanceText(m) }}</p>
            <p :class="m.stageMet ? 'accent' : 'danger'">{{ m.stage }} · {{ m.stageMet ? '已达到' : '未达到' }}</p>
            <p v-if="m.prerequisite" :class="m.ownedLevel >= m.requiredLevel ? 'accent' : 'danger'">
              {{ m.prerequisite }} Lv.{{ m.ownedLevel }} / {{ m.requiredLevel }}
            </p>
            <p v-if="m.source">获取 · {{ m.source }}</p>
            <p v-if="m.kills != null">累计击败魔兽 {{ m.kills }} / {{ m.requiredKills }}</p>
            <RouterLink v-else-if="m.requiredKills" :to="link({ type: 'HUNTING', targetCode: s.monster.name })">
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
              @click="choice = { name, action: 'learn' }">{{ m.available ? (m.slot ? '学习斗技' : '学习功法') : '条件不足' }}</GameButton>
          </template>
          <div v-else :class="studying(name) ? 'chips' : 'work-actions'">
            <GameButton v-if="!equipped(name)" :disabled="game.locked"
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
    <Modal v-if="choice && selected" :title="(choice.action === 'learn' ? '学习' : selected.slot ? '装备' : '主修') + choice.name"
      @close="choice = undefined">
      <p v-if="s.studyBoostMs != null">参悟 {{ s.studyXpPerMinute }} 经验 / 分钟 · 果效 {{ duration(Number(s.studyBoostMs)) }}</p>
      <template v-if="choice.action === 'learn'">
        <template v-if="selected.inheritance">
          <p class="inheritance">{{ inheritanceText(selected) }}</p>
          <p>仅首次学习时按前置功法等级结算，之后补练不会追加经验。</p>
        </template>
        <p>学习后保留当前搭配。{{ selected.materials.length ? "将消耗以下材料。" : "无需消耗材料。" }}</p>
        <p v-for="item in selected.materials" :key="item.itemCode">{{ item.itemCode }} × {{ item.required }}</p>
      </template>
      <template v-else>
        <p>{{ selected.slot ? s.equippedSkills?.[selected.slot] || "空槽" : s.equippedMethod }} → {{ choice.name }}</p>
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
        <SecretComparison v-if="selected.combatArt && selected.after" method
          :preview="{ before: s.attributes, after: selected.after }" />
        <p v-if="s.activity?.huntRound" class="accent">本轮参数已固定，下一轮使用新搭配。<template v-if="!huntTarget || huntTarget === s.activity.targetCode">续航已计入当前轮。</template></p>
        <p>原效果 · {{ catalog[selected.slot ? s.equippedSkills?.[selected.slot] ?? "" : s.equippedMethod]?.passive || "无" }}</p>
        <p>新效果 · {{ selected.passive }}</p>
        <p v-if="selected.combatArt">临战 · {{ selected.combatArt.effect }}</p>
        <p>换装不恢复生命或斗气，超出新上限的部分会扣除。试炼失格将放弃未完成轮。</p>
      </template>
      <GameButton primary class="wide" :busy="game.busy"
        :disabled="game.locked || (choice.action === 'learn' && !selected.available)" @click="confirm">
        {{ choice.action === 'learn' ? '确认学习' : '确认装备' }}
      </GameButton>
    </Modal>
  </GamePanel>
</template>

<style scoped>
.loadout { display:grid; grid-template-columns:repeat(auto-fit,minmax(min(100%,142px),1fr)); gap:10px; margin-block:14px }
.loadout button { display:grid; text-align:left; gap:4px; border:1px solid var(--border); padding:12px; background:#fffcf488; border-radius:6px }
.loadout button[aria-pressed=true] { border-color:var(--accent); background:#deede6 }
.loadout strong { color:var(--accent); font: bold 18px var(--serif) }
.presets button,.presets select { padding:6px 10px }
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
.method-element {
  display: inline-block;
  vertical-align: middle;
  border: 1px solid;
  padding: 0 5px;
  font: 18px/1.5 var(--serif);
  margin-right: 8px;
  color: var(--cinnabar);
}
.passive { color: var(--accent); border-left: 2px solid var(--border); padding-left: 10px; }
.manual a { display: inline-flex; align-items: center; min-height: 44px; }
</style>
