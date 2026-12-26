<script setup lang="ts">
import { computed } from 'vue'
import { percent } from '../format'
import { elapsed, forecast, rounded } from '../hunting'
import { link } from '../navigation'
import type { HuntRound, Preview, Snapshot } from '../types'
import GainList from './GainList.vue'
import InkIcon from './InkIcon.vue'
import ProgressBar from './ProgressBar.vue'

const props = defineProps<{ snapshot: Snapshot; hunt: HuntRound; monster: NonNullable<Preview['monster']>; now: number }>()
const current = computed(() => props.snapshot.activity?.targetCode === props.monster.name
  ? props.snapshot.activity.huntRound : null)
const progress = computed(() => elapsed(props.snapshot, props.now))
const estimate = computed(() => forecast(props.snapshot, props.hunt, props.now, props.monster.name))
</script>

<template>
  <section class="hunt">
    <div class="split">
      <span>{{ monster.map }} · 攻击 {{ monster.attack }}
        <template v-if="monster.name === '灰狼'"> · 累计击败灰狼 {{ snapshot.wolfKills }} 只</template></span>
      <RouterLink :to="{ name: 'study', query: { target: snapshot.equippedMethod, hunt: monster.name } }">
        主修 · {{ snapshot.equippedMethod }} ↗
      </RouterLink>
    </div>
    <div v-if="current" class="current">
      <ProgressBar title="本轮狩猎" :value="progress" :max="current.periodMs"
        :caption="progress >= current.periodMs ? '等待结算' : '剩余 ' + Math.ceil((current.periodMs - progress) / 1000) + ' 秒'" />
      <small>本轮 {{ current.periodMs / 1000 }} 秒，完成扣 {{ current.costCenti / 100 }} 点。换功、换装从下一轮生效。</small>
      <p v-if="current.methodCode">本轮实战经验归 {{ [current.methodCode, current.skillCode, ...(current.extraSkills ?? [])].join('、') }}</p>
      <p v-else-if="snapshot.studyBoostMs != null">旧版在途轮次，从下一轮开始获得实战经验。</p>
    </div>
    <div v-if="hunt.periodMs" class="stats">
      <div><small>预计击杀 / 时</small><strong>{{ estimate.kills }} 只</strong></div>
      <div><small>折合耗丹 / 时</small><strong>{{ estimate.doses }} 颗</strong></div>
      <div><small>预计续航</small><strong>{{ estimate.time }}</strong></div>
    </div>
    <div class="split">
      <RouterLink :to="link({ type: 'CRAFTING', targetCode: '回血丹' })">
        <InkIcon code="回血丹" />回血丹 × {{ estimate.pills }} · 炼制 ↗
      </RouterLink>
      <span>已开丹余量 {{ (snapshot.supplyCenti ?? 0) / 100 }} 点</span>
    </div>
    <p v-if="snapshot.availableActivities?.some(t => t.targetCode === '回春丹')">
      高级恢复丹需在<RouterLink to="/inventory">背包</RouterLink>主动转为补给，未使用的丹药可留作进阶。
    </p>
    <p>每颗 {{ (snapshot.pillCenti ?? 0) / 100 }} 点，可完成 {{ estimate.rounds }} 轮。补给不足自动停止狩猎。</p>
    <p v-if="hunt.afterGuard">从下轮起可护心 {{ hunt.afterGuard.guardedRounds }} 场，
      <template v-if="hunt.afterGuard.periodMs">药效结束后每场需 {{ hunt.afterGuard.costCenti / 100 }} 点补给。</template>
      <template v-else>药效结束后当前搭配将无法获胜。</template>
    </p>
    <template v-if="hunt.periodMs">
      <h3>{{ current ? '下一轮起' : '当前搭配' }} · {{ hunt.periodMs / 1000 }} 秒 / 只</h3>
      <p>{{ snapshot.equippedSkill }} Lv.{{ snapshot.arts[snapshot.equippedSkill].level }} {{ hunt.duel ? '攻击斗技' : '常驻' }} · 每只消耗
        {{ hunt.costCenti / 100 }} 点补给，获得 {{ rounded(hunt.rewardPpm / 1e6) }} 修为</p>
    </template>
    <p v-else class="danger">{{ current ? '本轮结算后将停止狩猎。' : '' }}当前搭配无法获胜，调整战术或装备后再试。</p>
    <p v-for="(drop,name) in hunt.pages" :key="name" class="accent">
      {{ name }} · 累计每 {{ drop.interval }} 只必得一张，每只另有 {{ percent(drop.chancePpm) }} 掉落一张
    </p>
    <div class="loot">
      <div class="row muted"><span>战利品</span><span>每只掉率</span><span>预计 / 时</span></div>
      <div v-for="drop in estimate.drops" :key="drop.name" class="row">
        <span><InkIcon :code="drop.name" />{{ drop.name }}</span>
        <span>{{ percent(drop.rate) }}</span><b>{{ drop.expected }}</b>
      </div>
    </div>
    <p v-if="hunt.extraHidePpm" class="accent">每只另有 {{ percent(hunt.extraHidePpm) }} 概率多掉一张魔兽皮。</p>
    <small class="muted">每小时按补给充足、下轮状态不变估算。续航计入剩余护心轮数。实际收益以结算为准。</small>
    <template v-if="current && snapshot.activity">
      <h3>本次战果</h3>
      <GainList :gains="snapshot.activity.gains" />
    </template>
  </section>
</template>

<style scoped>
.hunt { display: grid; gap: 10px; margin-block: 8px 16px; }
.hunt a { color: var(--accent); display: inline-flex; align-items: center; min-height: 44px; }
.hunt h3 { margin: 8px 0 0; }
.stats { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(120px, 100%), 1fr)); gap: 8px; }
.stats div { padding: 10px 12px; background: #1462510b; border-top: 2px solid var(--accent); }
.stats strong { display: block; font-size: 1.15rem; color: var(--accent); overflow-wrap: anywhere; }
.row { display: grid; grid-template-columns: 1.5fr 1fr 1fr; align-items: center; border-bottom: 1px solid var(--border); padding-block: 7px; text-align: right; }
.row span:first-child { display: flex; align-items: center; text-align: left; }
</style>
