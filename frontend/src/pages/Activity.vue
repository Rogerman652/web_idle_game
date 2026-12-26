<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useGame } from '../store'
import SecretList from '../components/SecretList.vue'
import SecretDetail from '../components/SecretDetail.vue'
import ActivitySelection from './ActivitySelection.vue'
import AlchemyWorkshop from '../components/AlchemyWorkshop.vue'
import ProductionInfo from '../components/ProductionInfo.vue'
import GainList from '../components/GainList.vue'
import ProductionDifficulty from '../components/ProductionDifficulty.vue'
import { introduction, outputOf, requirement, seconds, sourceOf } from '../activities'
import { elapsed } from '../hunting'
import { link } from '../navigation'
import type { ActivityType, Preview } from '../types'
import { names, target, percent, owned, same } from '../format'
import GamePanel from '../components/GamePanel.vue'
import ProgressBar from '../components/ProgressBar.vue'
import CultivationGrowth from '../components/CultivationGrowth.vue'
import ActivityControls from '../components/ActivityControls.vue'
import BattlePlanner from '../components/BattlePlanner.vue'
import MethodLibrary from '../components/MethodLibrary.vue'
import Hunting from '../components/Hunting.vue'
import Battle from '../components/Battle.vue'
import Breakthrough from '../components/Breakthrough.vue'
import InkIcon from '../components/InkIcon.vue'
const props = defineProps<{ type: ActivityType; now: number; forge?: '装备' | '工具' }>()
const route = useRoute(),
  router = useRouter(),
  game = useGame()
const s = computed(() => game.saved!)
const a = computed(() => s.value.attributes)
const library = computed(() => props.type === 'STUDY' && !!s.value.methodCatalog?.[s.value.equippedMethod])
const items = computed(() => s.value.availableActivities.filter(t => t.type === props.type &&
  (props.forge ? t.skill === '炼器' && t.category === props.forge : t.skill !== '炼器')))
const back = computed(() => ({ name: route.name!, query: props.forge === '工具' ? { tab: 'tools' } : {} }))
// 旧书签只有配方编号，等角色快照提供配方分类后再定位。
watch(() => route.name === 'crafting' && route.query.target &&
  s.value.availableActivities.find(t => t.skill === '炼器' && t.targetCode === route.query.target),
  recipe => { if (recipe) void router.replace(link(recipe)) }, { immediate: true })
const group = ref('')
const category = ref('全部')
const selection = computed(() => props.type !== 'CULTIVATION' && route.query.target == null)
const selected = computed(() => items.value.find(t =>
  props.type === 'CULTIVATION' || t.targetCode === route.query.target))
const alchemy = computed(() => selected.value?.skill === '炼丹' && s.value.alchemy?.formulas[selected.value.targetCode!])
const upgrade = computed(() => selected.value?.toolUpgrade)
const alreadyUpgraded = computed(() => upgrade.value && upgrade.value.currentTier >= (selected.value?.tier ?? 0))
const currentTool = computed(() => s.value.inventory.find(i => i.slot === selected.value?.slot && i.category === '工具'))
const production = computed(() => props.type === 'CRAFTING' || props.type === 'GATHERING')
const art = computed(() => s.value.arts[selected.value?.targetCode ?? ''])
const active = computed(() => selected.value && same(selected.value, s.value.activity) ? s.value.activity : null)
const tool = computed(() => s.value.inventory.find(i => i.category === '工具' && i.slot === selected.value?.skill))
const source = (code: string) => sourceOf(s.value, code)
const preview = ref<Preview>()
const editingTactics = ref(false)
const previewKey = computed(() => [s.value.worldCode, s.value.characterId, props.type, selected.value?.targetCode].join('/'))
const failed = ref(false)
const retry = ref(0)
const hunt = computed(() => selected.value?.minStageIndex == null ? s.value.hunt : preview.value?.hunt)
const savedMaterials = computed(() => {
  const saved = active.value?.gains?.['节省轮次']
  if (!saved || !selected.value) return []
  return Object.entries(selected.value.inputs).map(([code, n]) => ({
    code, quantity: (BigInt(saved) * BigInt(n)).toString(),
  }))
})
const round = computed(() => elapsed(s.value, props.now))
const quantity = computed(() => preview.value?.baseQuantity ?? selected.value?.quantity ?? 0)
watch(
  [previewKey, () => s.value.stateVersion, retry, () => !!alchemy.value],
  async ([code], previous, onCleanup) => {
    let stale = false
    onCleanup(() => { stale = true })
    if (code !== previous?.[0]) {
      preview.value = undefined
      editingTactics.value = false
    }
    failed.value = false
    if (library.value || !selected.value || alchemy.value) return
    const data = await game.query<Preview>('/activities/preview', target(selected.value))
    if (!stale) {
      if (data || !preview.value?.battle) preview.value = data
      failed.value = !data
    }
  },
  { immediate: true },
)
const verb = computed(() => {
  if (upgrade.value) return '升阶'
  if (props.type !== 'CRAFTING') return names[props.type]
  return selected.value?.skill === '炼器' ? '锻造' : selected.value?.skill === '炼丹' ? '炼制' : '加工'
})
function tacticsSaved() {
  editingTactics.value = false
  // 保存快照已触发 stateVersion 监听，清掉旧报价并等同一次详情读取。
  preview.value = undefined
}
</script>
<template>
  <MethodLibrary v-if="library" />
  <SecretList v-else-if="selection && type === 'SECRET'" :snapshot="s" :now="now" />
  <ActivitySelection v-else-if="selection" :type="type" :items="items" :forge="forge" v-model:group="group" v-model:category="category" />
  <GamePanel v-else :title="type === 'CULTIVATION' ? '修炼' : undefined">
    <RouterLink v-if="type !== 'CULTIVATION'" class="back-link" :to="back">← 返回{{ forge === '工具' ? '工具升阶' : forge ? '装备打造' : type === 'SECRET' ? '秘境' : names[type] }}列表</RouterLink>
    <AlchemyWorkshop v-if="selected && alchemy" :key="previewKey" :item="selected" :now="now" />
    <template v-else-if="selected">
      <div v-if="selected.targetCode" class="work-head">
        <InkIcon :code="outputOf(selected)" />
        <div>
          <small v-if="alreadyUpgraded">{{ upgrade?.currentTier === upgrade?.maxTier ? '已满阶' : '已升阶' }}</small>
          <small v-else>{{ requirement(selected) }} · {{ active ? '进行中' : selected.unlocked ? '已解锁' : '未解锁' }}</small>
          <h2>{{ selected.targetCode }} <small v-if="selected.tier">{{ selected.tier }} 阶 {{ selected.slot || selected.category }}</small></h2>
          <p v-if="alreadyUpgraded">当前{{ selected.slot }}工具 · {{ upgrade?.current }}，加成已永久生效。</p>
          <p v-else-if="upgrade">{{ active ? '升阶中' : '升阶完成后自动替换，永久生效。' }}</p>
          <p v-else>{{ introduction(selected, s) }}</p>
          <p v-if="!upgrade && preview?.effect && preview.effect !== introduction(selected, s)">{{ preview.effect }}</p>
        </div>
      </div>
      <p v-else>{{ s.realm }}{{ s.stage }} · 修炼积累修为，小阶段自动进阶，大境界需满足条件后手动突破。</p>
      <div v-if="type === 'CULTIVATION'">
        <ProgressBar title="修为" :value="a.cultivation" :max="a.requiredCultivation" />
        <ProgressBar title="储备" :value="a.reserve" :max="s.reserveCap" tone="qi" />
        <p v-if="a.growth?.storing">
          储备增长 {{ Number(a.cultivationPerMinute) / 2 }} / 分钟，储备满后自然结束。
        </p>
        <p v-else>修炼效率 {{ a.cultivationPerMinute }} / 分钟。后期修为达标后转存储备，储备满后自然结束。
          <template v-if="!a.growth">预计储备增长 {{ Number(a.cultivationPerMinute) / 2 }} / 分钟。</template>
        </p>
        <CultivationGrowth v-if="a.growth" :growth="a.growth" :active="!!active" :alchemy="!!s.alchemy" />
      </div>
      <template v-if="art">
        <ProgressBar :title="'已装备 · 熟练度 Lv.' + art.level" :value="art.xp" :max="art.requiredXp" />
        <p>
          {{ art.cost ? '攻击倍率' : '修炼加成' }} {{ percent(art.effectPpm) }} · 下级
          {{ percent(art.nextEffectPpm) }}
        </p>
        <p v-if="art.cost">斗气消耗 {{ art.cost }} · 冷却 {{ art.cooldownMs / 1000 }} 秒</p>
        <p>参悟占用挂机位置。</p>
      </template>
      <BattlePlanner v-if="preview?.battle && selected.targetCode" :key="previewKey"
        :snapshot="s" :type="type" :target-code="selected.targetCode" :plan="preview.battle" :now="now"
        @editing="editingTactics = $event" @saved="tacticsSaved">
        <ActivityControls :active="active" :selected="selected" :preview="preview" :verb="verb"
          :back="back" :failed="failed" @retry="retry++" />
      </BattlePlanner>
      <template v-if="type === 'HUNTING' && !editingTactics">
        <Hunting v-if="hunt" :snapshot="s" :hunt="hunt" :monster="preview?.monster ?? s.monster" :now="now" />
        <Battle v-else-if="!s.hunt" :now="now" />
      </template>
      <SecretDetail v-if="selected.secret && !editingTactics" :snapshot="s" :zone="preview?.secret ?? selected.secret" :rounds="preview?.maxRounds" />
      <div v-if="!alreadyUpgraded && !editingTactics" :class="{ 'work-grid': production && preview && !(active && upgrade) }">
        <div v-if="upgrade && !active" class="work-block">
          <h3>{{ upgrade.current }} → {{ outputOf(selected) }}</h3>
          <p>{{ selected.slot }}速度　+{{ percent(currentTool?.speedPpm ?? 0) }} → +{{ percent(upgrade.speedPpm) }}</p>
          <p v-if="upgrade.successPpm">成功率加成　+{{ percent(currentTool?.successPpm ?? 0) }} → +{{ percent(upgrade.successPpm) }}</p>
        </div>
        <ProductionInfo v-else-if="!upgrade && production && preview" :item="selected" :preview="preview" />
        <div class="work-block">
          <template v-if="production && preview && !(upgrade && active)">
            <div class="pace">
              <ProductionDifficulty v-if="!upgrade && preview.skillTier && preview.difficultyTier &&
                  preview.tierSpeedPpm != null && preview.skillXpPpm != null"
                :skill="selected.skill" :unlocked="selected.unlocked" :rank="preview.skillTier"
                :difficulty="preview.difficultyTier" :detail="{
                  speedPpm: preview.tierSpeedPpm, xpPpm: preview.skillXpPpm, periodMs: preview.periodMs,
                  masteryMaxed: s.masteries[selected.targetCode!]?.requiredXp === '0',
                }" />
              <small>当前{{ verb }}时间</small>
              <strong>{{ seconds(preview.periodMs) }}{{ upgrade ? '' : ' / 轮' }}</strong>
              <span v-if="!upgrade">基础 {{ seconds(selected.periodMs) }} · 每轮基础产出 × {{ quantity }}</span>
              <span v-if="preview.masterySpeedPpm != null">熟练度提速 +{{ percent(preview.masterySpeedPpm) }}</span>
            </div>
            <h3>解锁条件与材料</h3>
            <div class="split"><span>需要 {{ requirement(selected) }}</span>
              <b :class="selected.unlocked ? 'accent' : 'danger'">当前 Lv.{{ s.skills[selected.skill]?.level ?? 1 }}</b>
            </div>
            <div v-if="upgrade && selected.slot && selected.slot !== selected.skill" class="split">
              <span>需要 {{ selected.slot }} Lv.{{ upgrade.requiredLevel }}</span>
              <b>当前 Lv.{{ s.skills[selected.slot]?.level ?? 1 }}</b>
            </div>
            <p v-if="tool"><InkIcon :code="tool.itemCode" />{{ tool.name }} · 速度 +{{ percent(tool.speedPpm) }}
              <template v-if="tool.successPpm"> · 成功率 +{{ percent(tool.successPpm) }}</template>
            </p>
            <p v-else class="danger">请先装备{{ selected.skill }}工具</p>
            <div v-for="(n, code) in selected.inputs" :key="code" class="split">
              <RouterLink v-if="source(code)" :to="link(source(code)!)">
                <InkIcon :code="code" />{{ code }} ↗
              </RouterLink>
              <span v-else>{{ code }}</span>
              <span>{{ upgrade ? '需要' : '每轮' }} {{ n }} · 持有 {{ owned(s.inventory, code) }}</span>
            </div>
            <template v-if="type === 'GATHERING'">
              <p>额外产出 {{ percent(preview.extraPpm) }}
                <template v-if="selected.rareItem"> · {{ selected.rareItem }} {{ percent(preview.rarePpm) }}</template>
              </p>
              <p>预计每小时 {{ ((3600000 / preview.periodMs) * (quantity + preview.extraPpm / 1e6)).toFixed(1) }} 件{{ selected.targetCode }}</p>
            </template>
            <template v-else-if="!upgrade">
              <p>成功率 {{ percent(preview.successPpm) }} · 节省率 {{ percent(preview.savingPpm) }}
                <template v-if="preview.extraPpm"> · 双倍产出 {{ percent(preview.extraPpm) }}</template>
              </p>
              <p>不计节省可尝试 {{ preview.maxRounds }} 轮</p>
            </template>
          </template>
          <template v-if="active && (production || selected.secret)">
            <ProgressBar v-if="active.periodMs" :title="upgrade ? '升阶进度' : '本轮进度'" tone="qi" :value="round" :max="active.periodMs"
              :caption="round >= active.periodMs ? '等待结算' : '预计剩余 ' + ((active.periodMs - round) / 1000).toFixed(1) + ' 秒'" />
            <strong v-if="!upgrade">本次已结算 {{ active.roundNo }} 轮</strong>
            <GainList v-if="!upgrade" :gains="active.gains" />
            <div v-for="row in upgrade ? [] : savedMaterials" :key="row.code" class="split">
              <span>已节省{{ row.code }}</span><b>{{ row.quantity }}</b>
            </div>
          </template>
          <ActivityControls v-if="!preview?.battle" :active="active" :selected="selected" :preview="preview"
            :verb="verb" :back="back" :failed="failed" @retry="retry++" />
        </div>
      </div>
    </template>
    <p v-else>该事项已不可用，请返回列表重新选择。</p>
  </GamePanel>
  <Breakthrough v-if="type === 'CULTIVATION'" />
</template>
