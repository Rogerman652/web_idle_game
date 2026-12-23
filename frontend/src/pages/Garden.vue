<script lang="ts">
interface Crop {
  item: string
  level: number
  cost: number
  minutes: number
  quantity: number
}
interface Plot {
  item: string
  plantedAtMs: number
  readyAtMs: number
  quantity: number
}
interface Building {
  name: '灵田' | '聚灵井' | '修炼室' | '灵植傀儡'
  level: number
  nextPrice: number
}
export interface GardenView {
  coins: string
  herbalLevel: number
  fieldCount: number
  cultivationPpmPerLevel: number
  crops: Crop[]
  buildings: Building[]
  reserve?: string
  auto?: Record<string, { mode: string; paused: boolean } | undefined>
  plots: Record<string, Plot | undefined>
}
</script>

<script setup lang="ts">
import { computed, ref } from 'vue'
import { useGame } from '../store'
import { estateAction } from '../estate'
import { duration, percent } from '../format'
import GamePanel from '../components/GamePanel.vue'
import GameButton from '../components/GameButton.vue'
import ProgressBar from '../components/ProgressBar.vue'
import InkIcon from '../components/InkIcon.vue'
import Modal from '../components/Modal.vue'

const props = defineProps<{ now: number }>()
const game = useGame()
const garden = computed(() => game.saved?.garden)
const clock = computed(() => Math.max(game.saved?.settledAtMs ?? 0, props.now))
const selected = ref('')
const puppet = computed(() => garden.value?.buildings.find(b => b.name === '灵植傀儡')?.level ?? 0)
const modes = ref<Record<number, string>>({})
const reserveDraft = ref<string>()
const reserve = computed(() => reserveDraft.value ?? garden.value?.reserve ?? '0')
const validReserve = computed(() => /^(0|[1-9][0-9]{0,18})$/.test(reserve.value)
  && BigInt(reserve.value) <= 9223372036854775807n)
const crop = computed(() => {
  const crops = garden.value?.crops
  return crops?.find(c => c.item === selected.value) ?? crops?.[0]
})
const fields = computed(() => {
  const g = garden.value
  if (!g) return []
  return Array.from({ length: g.fieldCount }, (_, index) => {
    const slot = index + 1
    const plot = g.plots[slot]
    const auto = g.auto?.[slot]
    const mode = modes.value[slot] ?? auto?.mode ?? 'off'
    const seed = g.crops.find(c => c.item === mode)
    return { slot, plot, auto, mode, seed, ready: !!plot && clock.value >= plot.readyAtMs }
  })
})
const confirm = ref<Building>()
const pending = ref('')
const shortage = (cost: number) => Math.max(0, cost - Number(garden.value?.coins ?? 0))

function effect(b: Building, level: number) {
  switch (b.name) {
    case '灵植傀儡': return ['手动照料', '自动收获', '自动收获与循环播种'][level]
    case '灵田': return (level + 1) + ' 块地'
    case '修炼室': return '基础修炼 +' + percent(level * (garden.value?.cultivationPpmPerLevel ?? 0))
    case '聚灵井': return '播种产量 +' + level + ' 株'
  }
}

async function act(action: string, target: string) {
  if (game.locked || pending.value) return
  confirm.value = undefined
  pending.value = target
  try {
    const [key, value] = target.split(':')
    const plot = garden.value?.plots[key]
    const result = await estateAction('garden.' + action, target)
    if (!result) return
    if (action === 'auto') {
      delete modes.value[Number(key)]
      game.notice = '灵田 ' + key + (garden.value?.auto?.[key]?.paused ? ' 已暂停，请检查地块提示。' : ' 照料设置已保存。')
    }
    if (action === 'reserve') {
      reserveDraft.value = undefined
      game.notice = '自动播种保留额已更新。'
    }
    if (action === 'harvest' && plot) game.notice = '已收获' + plot.item + ' × ' + plot.quantity + '，已放入背包。'
    if (action === 'plant') game.notice = '已在灵田 ' + key + ' 播种' + value + '。'
    if (action === 'upgrade') game.notice = key + '已升至 Lv.' + value + '。'
  } finally {
    pending.value = ''
  }
}
</script>

<template>
  <template v-if="garden && crop">
    <GamePanel title="洞府 · 灵田">
      <div class="split">
        <span>持有 <strong class="accent">{{ garden.coins }}</strong> 金币</span>
        <RouterLink :to="{ name: 'market' }">前往商店出售物品 →</RouterLink>
      </div>
      <p>离线时药材照常生长，成熟后可随时收获。播种和收获不打断挂机。</p>
      <div class="seed">
        <label>
          选择种苗 · 采药 Lv.{{ garden.herbalLevel }}
          <select :value="crop.item" @change="selected = ($event.target as HTMLSelectElement).value">
            <option v-for="c in garden.crops" :key="c.item" :value="c.item" :disabled="c.level > garden.herbalLevel">
              {{ c.item }} · {{ c.cost }} 金币{{ c.level > garden.herbalLevel ? '（需采药 Lv.' + c.level + '）' : '' }}
            </option>
          </select>
        </label>
        <div class="estimate">
          <InkIcon :code="crop.item" />
          <div>
            <b>{{ crop.item }} × {{ crop.quantity }}</b>
            <small>{{ crop.minutes }} 分钟成熟 · 每块 {{ crop.cost }} 金币</small>
          </div>
        </div>
      </div>
      <div v-if="puppet >= 2" class="reserve">
        <label>自动播种保留金币
          <input inputmode="numeric" maxlength="19" :value="reserve"
            @input="reserveDraft = ($event.target as HTMLInputElement).value" />
        </label>
        <GameButton :disabled="game.locked || !validReserve || reserve === garden.reserve"
          @click="act('reserve', reserve)">保存保留额</GameButton>
        <small :class="{ danger: !validReserve }">{{ validReserve
          ? '仅限制自动播种。余额不足时先收获再暂停，补足后需手动恢复。'
          : '请输入 0 到 9223372036854775807 的整数，不要加前导零。' }}</small>
      </div>
      <div class="plots">
        <article v-for="{slot, plot, ready, auto, mode, seed} in fields" :key="slot" :class="{ planted: plot }">
          <div class="split plot-heading">
            <b>灵田 {{ slot }}</b>
            <small :class="{ accent: plot }">{{ plot ? ready ? auto && !auto.paused ? '等待自动结算' : '已到收获时间' : '生长中' : '空地' }}</small>
          </div>
          <template v-if="plot">
            <div class="estimate"><InkIcon :code="plot.item" /> {{ plot.item }} × {{ plot.quantity }}</div>
            <ProgressBar title="剩余时间" :value="clock - plot.plantedAtMs" :max="plot.readyAtMs - plot.plantedAtMs"
              :caption="duration(Math.ceil((plot.readyAtMs - clock) / 1000) * 1000)" />
            <GameButton v-if="!auto || auto.paused" primary :busy="pending === slot + ':' + plot.plantedAtMs"
              :disabled="game.locked || !ready" @click="act('harvest', slot + ':' + plot.plantedAtMs)">
              收获{{ plot.item }}
            </GameButton>
          </template>
          <template v-else>
            <small :class="{ danger: shortage(crop.cost) }">
              {{ shortage(crop.cost) ? '还差 ' + shortage(crop.cost) + ' 金币' : '可购买种苗并播种' }}
            </small>
            <GameButton primary :busy="pending === slot + ':' + crop.item"
              :disabled="game.locked || !!shortage(crop.cost)" @click="act('plant', slot + ':' + crop.item)">
              播种{{ crop.item }} · {{ crop.cost }} 金币
            </GameButton>
          </template>
          <div v-if="puppet" class="automation">
            <label>灵植傀儡 · Lv.{{ puppet }}
              <select :value="mode" :disabled="game.locked" @change="modes[slot] = ($event.target as HTMLSelectElement).value">
                <option value="off">关闭 · 手动照料</option>
                <option value="harvest">仅自动收获</option>
                <template v-if="puppet >= 2">
                  <option v-for="c in garden.crops" :key="c.item" :value="c.item" :disabled="c.level > garden.herbalLevel">
                    循环种植{{ c.item }} · {{ c.cost }} 金币/轮{{ c.level > garden.herbalLevel ? '（需采药 Lv.' + c.level + '）' : '' }}
                  </option>
                </template>
              </select>
            </label>
            <small v-if="auto?.paused" class="danger">已暂停 · {{ plot ? '药材数量超出上限' : '可用金币不足或受保留额限制' }}，请手动恢复。</small>
            <small v-if="seed">{{ plot ? '本轮收获后' : '启用后立即' }}播种{{ seed.item }}，离线也会自动扣费。</small>
            <small v-else-if="mode === 'harvest'">成熟后自动入背包，不再续种。</small>
            <GameButton v-if="auto?.paused || mode !== (auto?.mode ?? 'off')" :disabled="game.locked"
              @click="act('auto', slot + ':' + mode)">
              {{ auto?.paused && mode === auto.mode ? '恢复照料' : '保存照料设置' }}
            </GameButton>
          </div>
        </article>
      </div>
      <small>按角色游戏时间估算，收获以服务端结算为准。灵田不提供采药经验和熟练度。</small>
    </GamePanel>
    <GamePanel title="营建洞府">
      <div v-for="b in garden.buildings" :key="b.name" class="split building">
        <div>
          <h3>{{ b.name }} · Lv.{{ b.level }}</h3>
          <small>
            {{ effect(b, b.level) }}
            <span v-if="b.nextPrice" class="accent"> → {{ effect(b, b.level + 1) }}</span>
          </small>
        </div>
        <div v-if="b.nextPrice">
          <GameButton :disabled="game.locked || !!shortage(b.nextPrice)"
            :busy="pending === b.name + ':' + (b.level + 1)" @click="confirm = b">
            升级 · {{ b.nextPrice }} 金币
          </GameButton>
          <small v-if="shortage(b.nextPrice)" class="danger">还差 {{ shortage(b.nextPrice) }} 金币</small>
        </div>
        <b v-else class="accent">已满级</b>
      </div>
      <p>聚灵井只提高新播种的产量，已种下的药材产量不变。</p>
    </GamePanel>
    <Modal v-if="confirm" :title="'升级' + confirm.name + '至 Lv.' + (confirm.level + 1)" @close="confirm = undefined">
      <p>{{ effect(confirm, confirm.level) }} → {{ effect(confirm, confirm.level + 1) }}</p>
      <p>花费 {{ confirm.nextPrice }} 金币，升级后无法撤销。</p>
      <GameButton primary class="wide" :disabled="game.locked || !!shortage(confirm.nextPrice)"
        @click="act('upgrade', confirm.name + ':' + (confirm.level + 1))">确认升级</GameButton>
    </Modal>
  </template>
  <GamePanel v-else>此版本尚未开放洞府。</GamePanel>
</template>

<style scoped>
.reserve { display: flex; flex-wrap: wrap; align-items: end; gap: 8px; }
.reserve small { flex-basis: 100%; }
.reserve label, .automation label { margin: 0; }
.automation { display: grid; gap: 8px; border-top: 1px solid var(--border); padding-top: 12px; }
.automation, .automation label, .automation select, article { min-width: 0; }
.automation select { width: 100%; }
.seed, .plots {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(100%, 230px), 1fr));
  gap: 12px;
  margin: 16px 0;
}
.seed { align-items: center; }
.seed label { margin: 0; min-width: 0; }
.estimate { display: flex; align-items: center; gap: 10px; }
.estimate .ink-icon { width: 46px; height: 46px; }
article {
  display: grid;
  align-content: space-between;
  gap: 12px;
  padding: 16px;
  background: var(--panel);
  border: 1px dashed var(--line);
  border-radius: 4px;
}
article.planted { background: #14625108; border: 1px solid var(--accent); }
.plot-heading { margin: 0; }
.building { padding: 14px 0; border-bottom: 1px solid var(--border); }
.building h3 { margin: 0 0 4px; }
</style>
