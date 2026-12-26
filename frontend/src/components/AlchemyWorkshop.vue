<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import type { Option } from '../types'
import { copyFormula, describeFormula, formulaKey, roleLabel, roles, type Extra, type Formula,
  type FormulaPreview, type Role } from '../alchemy'
import { useGame } from '../store'
import { label, owned, percent, same, target } from '../format'
import { elapsed } from '../hunting'
import { outputOf, seconds, sourceOf } from '../activities'
import { link } from '../navigation'
import InkIcon from './InkIcon.vue'
import AlchemySlot from './AlchemySlot.vue'
import HerbBook from './HerbBook.vue'
import GameButton from './GameButton.vue'
import ProductionInfo from './ProductionInfo.vue'
import ProductionDifficulty from './ProductionDifficulty.vue'
import ProgressBar from './ProgressBar.vue'
import GainList from './GainList.vue'

const props = defineProps<{ item: Option; now: number }>()
const game = useGame()
const s = computed(() => game.saved!)
const code = computed(() => props.item.targetCode!)
const book = computed(() => s.value.alchemy!)
const furnace = computed(() => book.value.furnace)
const card = computed(() => book.value.formulas[code.value])
const standard = computed(() => card.value.standard)
const tool = computed(() => s.value.inventory.find(i => i.slot === '炼丹'))
const active = computed(() => same(props.item, s.value.activity) ? s.value.activity : null)
const running = computed(() => active.value?.formula ?? standard.value)
const lockedGuide = computed(() => !book.value.herbs[standard.value.guide.itemCode])
const draft = ref(copyFormula(running.value))
const draftKey = computed(() => formulaKey(draft.value))
const original = computed(() => draftKey.value === formulaKey(standard.value))
const unchanged = computed(() => active.value && draftKey.value === formulaKey(running.value))
const isDefault = computed(() => same(props.item, s.value.defaultActivity) &&
  draftKey.value === formulaKey(s.value.defaultActivity?.formula ?? standard.value))
const progress = computed(() => elapsed(s.value, props.now))
const savings = computed(() => {
  const rounds = active.value?.gains['节省轮次']
  if (!rounds || !active.value?.inputs) return ''
  return Object.entries(active.value.inputs).map(([name, amount]) =>
    name + ' ×' + (BigInt(rounds) * BigInt(amount))).join('、')
})
const preview = ref<FormulaPreview>()
const analysis = computed(() => preview.value?.alchemy)
const failed = ref(false)
const loading = ref(false)
const finding = ref(false)
const message = ref('')
const retry = ref(0)
const source = (name: string) => sourceOf(s.value, name)
function extraSlot(role: Role): Extra | undefined {
  if (role === 'main' && furnace.value.mainSlots > 1) return 'main2'
  if (role === 'assistant' && furnace.value.assistantSlots > 1) return 'assistant2'
}
const groups = computed(() => roles.map(role => {
  const extra = extraSlot(role)
  return { role, extra, second: extra && draft.value[extra] }
}))
function split(role: Role, pos: Extra) {
  const first = draft.value[role]
  if (first.quantity > 1) first.quantity--
  draft.value[pos] = { itemCode: first.itemCode, quantity: 1 }
}
function expected(role: Role) {
  if (role === 'guide') return analysis.value?.guide.effect ?? '平'
  return book.value.herbs[standard.value[role].itemCode][role]
}

// 父级按角色、世界和路线挂载。同步只更新报价，不能把最新库存或记方回写到草稿。
let generation = 0
watch([draftKey, () => s.value.stateVersion, retry], async ([key], previous, onCleanup) => {
  let stale = false
  onCleanup(() => { stale = true })
  if (key !== previous?.[0]) {
    generation++
    finding.value = false
    preview.value = undefined
  }
  loading.value = true
  failed.value = false
  const result = await game.query<FormulaPreview>('/alchemy/preview',
    { targetCode: code.value, formula: copyFormula(draft.value) }, 'POST')
  if (stale) return
  loading.value = false
  if (result?.targetCode === code.value && formulaKey(result.alchemy?.formula) === key) preview.value = result
  else failed.value = true
}, { immediate: true })
onBeforeUnmount(() => { generation++ })
function load(formula: Formula, hint = '') {
  generation++
  message.value = hint
  finding.value = false
  draft.value = copyFormula(formula)
}
async function recommend() {
  const id = ++generation
  finding.value = true
  message.value = ''
  const result = await game.query<FormulaPreview>('/alchemy/preview', { targetCode: code.value, recommend: true }, 'POST')
  if (id !== generation) return
  finding.value = false
  if (!result || result.targetCode !== code.value) message.value = '未能读取库存，请重试。'
  else if (!result.recommended) message.value = '单格搭配缺料或无法配平。已保留试配，可换药或分格再试。'
  else load(result.alchemy.formula, '已按库存选方，尚未开炉。')
}
const verified = computed(() => analysis.value?.valid && !failed.value && !loading.value && !finding.value)
function selection() {
  return { ...target(props.item), ...(original.value ? {} : { formula: copyFormula(draft.value) }) }
}
async function start() {
  if (!verified.value || !preview.value?.available || unchanged.value) return
  if (await game.act('/activities/start', selection())) game.notice = '已开始炼制' + code.value
}
async function remember() {
  if (!verified.value) return
  const restore = original.value
  if (await game.act('/alchemy/save', { targetCode: code.value, formula: copyFormula(draft.value) }))
    game.notice = restore ? '已清除这条路线的记方。' : '已记下' + code.value + '丹方，当前活动不变。'
}
async function setDefault() {
  if (!verified.value || !props.item.unlocked || preview.value?.remainingPills === 0) return
  if (await game.act('/activities/default', { defaultActivity: selection() })) game.notice = '已将此方设为默认活动。'
}
</script>

<template>
  <div class="work-head">
    <InkIcon :code="outputOf(item)" />
    <div>
      <small>{{ item.tier }} 品 · {{ card.kind }} · 需炼丹 Lv.{{ item.level }}
        <span :class="item.unlocked ? 'accent' : 'danger'">（当前 Lv.{{ s.skills['炼丹'].level }}）</span></small>
      <h2>{{ code }} <small>持有 {{ owned(s.inventory, outputOf(item)) }} 颗</small></h2>
      <p>{{ item.effect }}</p>
      <p v-if="item.remainingPills != null" class="accent">{{ item.remainingPills ?
        '还需炼制 ' + item.remainingPills + ' 颗，备足终身用量自动停炉。' : '已备足终身用量。' }}</p>
    </div>
  </div>
  <section v-if="active" aria-label="当前炉" class="live">
    <div class="split">
      <strong>正在炼制 · {{ active.formula ? '自配方' : '标准方' }}</strong>
      <button v-if="!unchanged" class="text" @click="load(running)">载入当前方</button>
      <span>已结算 {{ active.roundNo }} 轮</span>
    </div>
    <small>{{ describeFormula(running) }}</small>
    <small v-if="active.inputs">每轮消耗 {{ Object.entries(active.inputs).map(([name,n]) => name + ' ×' + n).join('、') }}
      · 不计节省还可炼 {{ active.maxRounds }} 轮</small>
    <ProgressBar title="本轮进度" tone="qi" :value="progress" :max="active.periodMs"
      :caption="progress >= active.periodMs ? '等待结算' : '剩余 ' + seconds(active.periodMs - progress)" />
    <details v-if="Object.keys(active.gains).length">
      <summary>本炉收支</summary>
      <GainList :gains="active.gains" />
      <small v-if="savings">已节省 {{ savings }}</small>
    </details>
  </section>
  <div class="tools">
    <button :aria-pressed="original" @click="load(standard)">标准方</button>
    <button v-if="card.saved" :aria-pressed="draftKey === formulaKey(card.saved)" @click="load(card.saved)">我的丹方</button>
    <button class="recommend" :disabled="finding || game.locked" @click="recommend">
      {{ finding ? '选方中…' : '按库存配方' }}
    </button>
    <GameButton :busy="game.busy" :disabled="!verified || game.locked || (original ? !card.saved : draftKey === formulaKey(card.saved))"
      @click="remember">{{ original && card.saved ? '清除记方' : '记下此方' }}</GameButton>
  </div>
  <p v-if="message" role="status">{{ message }}</p>
  <div class="workshop">
    <section class="ingredients" aria-label="试配丹方" @change="message = ''" @click="message = ''">
      <div class="split bench-head">
        <h3>试配丹方</h3>
        <small>每格计一次寒热</small>
      </div>
      <div v-for="{ role, extra, second } in groups" :key="role" class="ingredient">
        <div class="group">
          <strong>{{ roleLabel[role] }}</strong>
          <span v-if="analysis" :class="analysis[role].actual < analysis[role].required ? 'danger' : 'accent'">
            {{ role === 'guide' && lockedGuide ? '固定性平' : (role === 'guide' ? '需性' : '') + analysis[role].effect }}
            · {{ analysis[role].actual }} / {{ analysis[role].required }}
          </span>
          <button v-if="extra && !second" class="text" @click="split(role, extra)">+ 分格</button>
        </div>
        <AlchemySlot :position="role" :expected="expected(role)" :fixed="role === 'guide' && lockedGuide"
          :dose="draft[role]" @change="draft[role] = $event" />
        <AlchemySlot v-if="extra && second" :position="extra" :fixed="false"
          :expected="expected(role)" :dose="second" @change="draft[extra] = $event"
          @remove="delete draft[extra]" />
      </div>
      <small v-if="lockedGuide">丹引锁定为平性，需让主辅寒热相抵。</small>
      <small v-else>主辅偏热用寒引，偏寒用热引，相平用平引。</small>
      <small v-if="furnace.mainSlots < 2 || furnace.assistantSlots < 2">二阶炉可分辅药，四阶炉可分主药。</small>
    </section>
    <section class="receipt" aria-label="验方与开炉">
      <div class="kiln">
        <InkIcon :code="furnace.name" />
        <div>
          <strong>{{ furnace.name || '未装备丹炉' }}</strong>
          <small :class="{ danger: (analysis?.units ?? 0) > furnace.capacity }">入炉 {{ analysis?.units ?? '…' }} / {{ furnace.capacity }} 份</small>
          <small v-if="tool">速度 +{{ percent(tool.speedPpm) }} · 成功率 +{{ percent(tool.successPpm) }}</small>
        </div>
      </div>
      <p v-if="failed" role="alert">验方失败，草稿已保留。<button @click="retry++">重新验方</button></p>
      <template v-else-if="preview && analysis">
        <div class="diagnosis" aria-live="polite" :class="{ invalid: !analysis.valid }">
          <strong>{{ analysis.valid ? '药方合格' : '配伍待调整' }}</strong>
          <span>主辅{{ !analysis.heat ? '相平' : analysis.heat > 0 ? '偏热' : '偏寒' }}
            <template v-if="analysis.heat">{{ Math.abs(analysis.heat) }} 格</template> ·
            {{ analysis.lockedGuide ? '丹引固定性平' : '用' + analysis.guide.effect + '引' }}</span>
          <small v-for="issue in analysis.issues" :key="issue" class="danger">{{ issue }}</small>
          <small v-if="analysis.excess">多出 {{ analysis.excess }} 药力，不增加成丹数量。</small>
        </div>
        <h3>每轮用料</h3>
        <div v-for="(n, name) in preview.inputs" :key="name" class="material">
          <RouterLink v-if="source(name)" :to="link(source(name)!)"><InkIcon :code="name" />{{ name }} ↗</RouterLink>
          <span v-else>{{ name }}</span>
          <small v-if="analysis.fixed[name]">固定</small>
          <span :class="{ danger: preview.missing.some(m => m.itemCode === name) }">×{{ n }} · 有 {{ owned(s.inventory, name) }}</span>
        </div>
        <div class="pace">
          <strong>{{ seconds(preview.periodMs) }} / 轮</strong>
          <span>成功率 {{ percent(preview.successPpm) }} · 基础产量 {{ preview.baseQuantity }} 颗</span>
          <span>节省 {{ percent(preview.savingPpm) }} · 双倍 {{ percent(preview.extraPpm) }}</span>
          <span v-if="preview.maxOutput != null">本轮最多入账 {{ preview.maxOutput }} 颗，超出终身用量的部分不发放。</span>
          <span v-if="analysis.valid && preview.remainingPills == null">不计节省可炼 {{ preview.maxRounds }} 轮</span>
          <span v-else-if="analysis.valid">材料可支撑 {{ preview.maxRounds }} 轮，还需成丹 {{ preview.remainingPills }} 颗</span>
        </div>
        <p v-if="!preview.available && analysis.valid" class="danger">{{ preview.reason }}</p>
        <small v-for="m in preview.missing" :key="m.itemCode" class="danger">{{ m.itemCode }} 还缺 {{ m.shortage }} 份</small>
      </template>
      <p v-else role="status">正在验方…</p>
      <div class="split">
        <small>默认 · {{ label(s.defaultActivity) }}</small>
        <button class="text" :disabled="!verified || !item.unlocked || item.remainingPills === 0 || !!isDefault || game.locked"
          @click="setDefault">{{ isDefault ? '已设为默认' : '此方设为默认' }}</button>
      </div>
      <p v-if="!unchanged && s.activity">切换会放弃{{ label(s.activity) }}未完成的一轮，已入账收益保留。</p>
      <small v-else>{{ item.remainingPills != null ? '备足用量或材料耗尽后停炉' : '连续炼制至材料耗尽' }}，按默认活动设置继续或空闲。</small>
      <div class="work-actions">
        <GameButton v-if="active" danger :busy="game.busy" :disabled="game.locked"
          @click="game.act('/activities/stop', { activityId: active.activityId })">停止炼制</GameButton>
        <GameButton v-if="!unchanged" primary :busy="game.busy" :disabled="game.locked || !verified || !preview?.available"
          @click="start">{{ active ? '换方重开' : s.activity ? '切换炼制' : '开始炼制' }}{{ code }}</GameButton>
      </div>
    </section>
  </div>
  <HerbBook />
  <details v-if="preview">
    <summary>熟练度与成品用途 · Lv.{{ s.masteries[code]?.level ?? 1 }}</summary>
    <small>基础 {{ seconds(item.periodMs) }} · 熟练度提速 +{{ percent(preview.masterySpeedPpm ?? 0) }}</small>
    <ProductionDifficulty v-if="preview.skillTier && preview.difficultyTier" skill="炼丹" :rank="preview.skillTier"
      :unlocked="item.unlocked" :difficulty="preview.difficultyTier" :detail="{
        speedPpm: preview.tierSpeedPpm ?? 0, xpPpm: preview.skillXpPpm ?? 0, periodMs: preview.periodMs,
        masteryMaxed: s.masteries[code]?.requiredXp === '0',
      }" />
    <ProductionInfo :item="item" :preview="preview" />
  </details>
</template>

<style scoped>
.workshop { display: grid; grid-template-columns: minmax(0, 1.14fr) minmax(0, 1fr); gap: clamp(16px, 3cqi, 32px); }
.tools, .group, .material, .kiln, .diagnosis { display: flex; align-items: center; flex-wrap: wrap; gap: 8px; }
.tools { margin-bottom: 14px; }
.tools button, .text { font-size: 14px; padding: 7px 12px; }
.tools .recommend { background: #146251; color: #fffcf4; border-color: var(--accent); }
.recommend:hover:not(:disabled) { background: #124c41; }
.live { padding: 10px 16px; background: #1462510c; border-left: 3px solid var(--accent); margin-bottom: 16px; }
.workshop p { margin-block: 5px; }
.workshop h3 { margin: 0; }
.bench-head { margin-bottom: 12px; }
.ingredient { border-top: 1px solid var(--border); padding: 9px 0 10px; }
.group { font-size: 14px; min-height: 28px; }
.group strong { font: bold 17px var(--serif); }
.group .text { margin-left: auto; padding: 0; }
.receipt { border-left: 1px solid var(--border); padding-left: clamp(16px, 3cqi, 28px); }
.kiln { flex-wrap: nowrap; gap: 14px; padding-bottom: 10px; }
.kiln .ink-icon { --size: 65px; margin: 0; }
.kiln strong { font: bold 19px var(--serif); }
.diagnosis { gap: 2px 12px; color: var(--accent); padding: 10px 12px; background: #1462510e;
  border-block: 1px solid #14625142; font-size: 14px; margin: 0 0 12px; }
.diagnosis small { width: 100%; }
.diagnosis.invalid { color: var(--red); border-color: #90242155; background: #90242109; }
.material { font-size: 14px; min-height: 44px; border-bottom: 1px dashed var(--border); }
.material a { display: inline-flex; align-items: center; min-height: 44px; }
.material > :last-child { margin-left: auto; }
.pace { margin-top: 12px; padding: 8px 12px; }
.pace strong { font-size: 19px; }
@container (max-width: 680px) {
  .workshop { grid-template-columns: minmax(0,1fr); }
  .receipt { border: 0; padding: 0; }
  .tools { gap: 6px; }
  .tools button { padding: 6px 9px; }
}
</style>
