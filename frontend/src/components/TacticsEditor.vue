<script setup lang="ts">
import { computed } from 'vue'
import { slotLabel, tacticName, type BattleCommand, type BattlePreview, type Rotation } from '../duel'
import { percent } from '../format'
import InkIcon from './InkIcon.vue'
import QiBeads from './QiBeads.vue'

const props = defineProps<{ plan: BattlePreview; busy: boolean }>()
const rows = defineModel<Rotation>({ required: true })
const index = defineModel<number>('index', { required: true })
const row = computed(() => rows.value[index.value])
const templateName = computed(() => tacticName(props.plan.templates, rows.value))
const action = (code: BattleCommand) => props.plan.actions.find(a => a.code === code)!
const count = (code: BattleCommand) => row.value.filter(step => step === code).length
const used = computed(() => row.value.reduce((total, code) => {
  const a = action(code)
  return total + (a.available ? a.cost : 0)
}, 0))

function preset(value: Rotation) {
  rows.value = value.map(r => [...r])
  index.value = 0
}
function append() {
  rows.value.push([])
  index.value = rows.value.length - 1
}
function remove() {
  rows.value.splice(index.value, 1)
  index.value = Math.min(index.value, rows.value.length - 1)
}
</script>

<template>
  <fieldset :disabled="busy" class="editor">
    <legend>编排战术</legend>
    <div class="presets">
      <button v-for="(rotation, name) in plan.templates" :key="name" :aria-pressed="name === templateName"
        @click="preset(rotation)">{{ name }}</button>
    </div>
    <small>每轮从第 1 行起，逐回合循环。换斗技后沿用槽位顺序。</small>
    <div class="line-select" role="group" aria-label="选择循环行">
      <button v-for="(_,i) in rows" :key="i" :aria-pressed="i === index" @click="index = i">第 {{ i + 1 }} 行</button>
      <button :disabled="rows.length >= plan.duel.maxTurns" @click="append">＋ 添一行</button>
      <button class="text danger" :disabled="rows.length === 1" @click="remove">删本行</button>
    </div>
    <div class="line">
      <div class="split">
        <strong>第 {{ index + 1 }} 行 · 需 {{ used }} 气</strong>
        <button class="text" :disabled="!row.length" @click="row.splice(0)">清空本行</button>
      </div>
      <div v-if="row.length" class="orders">
        <button v-for="(code,i) in row" :key="i" :class="{ empty: !action(code).available }"
          :aria-label="'撤下第 ' + (i + 1) + ' 招' + action(code).name" @click="row.splice(i,1)">
          <span>{{ i + 1 }}</span>{{ action(code).name }}<span aria-hidden="true">×</span>
        </button>
      </div>
      <small v-else>空行会普攻一次，留气到下一回合。</small>
      <small v-if="row.length">点上方招式撤下。空槽和缺气的招式会跳过，未出攻击斗技时自动普攻。</small>
    </div>
    <div class="palette" role="group" aria-label="添加招式">
      <button v-for="a in plan.actions" :key="a.code" :disabled="!a.available || count(a.code) >= a.limit"
        :aria-label="'添加' + a.name + ' · 耗气 ' + a.cost + ' · 已排 ' + count(a.code) + ' 次，上限 ' + a.limit"
        :title="a.effect" @click="row.push(a.code)">
        <span class="action-name">
          <InkIcon v-if="a.element" :code="a.name" />
          <strong>{{ a.name }}</strong>
          <QiBeads v-if="a.element" :values="a.element" compact />
        </span>
        <span v-if="a.available">{{ a.element ? slotLabel[a.code] + ' · ' : '' }}耗气 {{ a.cost }} · {{ count(a.code) }}/{{ a.limit }}</span>
        <span v-else>尚未装备</span>
      </button>
    </div>
    <details>
      <summary>合气、连招与招式效果</summary>
      <p>主修和攻击的属性气更常出现。出招优先使用同属性气，触发合气。无同气时可用其他气。</p>
      <p>{{ [...plan.elements, plan.elements[0]].join(' → ') }}</p>
      <p>同回合相邻两招按上图顺序衔接，后一招为攻击斗技时连招增伤 {{ percent(plan.chainPpm) }}。跳过的招式不计，无属性招式会中断连招。</p>
      <p v-for="a in plan.actions" :key="a.code"><b>{{ a.name }}</b> · {{ a.effect }}</p>
    </details>
  </fieldset>
</template>

<style scoped>
.editor { padding: 0; margin: 0; border: 0; min-width: 0; display: grid; gap: 10px; container-type: inline-size; }
legend { font: bold 18px var(--serif); margin-bottom: 8px; }
.presets { display: grid; grid-template-columns: repeat(3, 1fr); gap: 6px; }
.editor button { padding: 6px 10px; font-size: 14px; }
.presets button[aria-pressed=true], .line-select button[aria-pressed=true] {
  border-color: var(--accent); background: var(--accent); color: white;
}
.line-select, .orders, .action-name { display: flex; align-items: center; flex-wrap: wrap; gap: 6px; }
.line { padding: 0 12px 10px; border-left: 3px solid var(--accent); background: #1462510c; }
.line .split { margin: 0; }
.orders { margin-bottom: 8px; }
.orders button { border-color: #14625185; color: var(--accent); gap: 6px; }
.orders .empty { color: var(--muted); border-style: dashed; }
.orders span { color: var(--muted); }
.palette { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 6px; }
@container (min-width: 460px) {
  .palette { grid-template-columns: repeat(3, minmax(0, 1fr)); }
}
.palette button { flex-direction: column; gap: 3px; color: var(--ink); padding: 6px; }
.palette button:disabled { opacity: 1; color: var(--muted); background: #78644308; border-color: var(--border); }
.action-name { justify-content: center; }
.action-name .ink-icon { margin: 0; }
summary { padding: 9px 0; color: var(--accent); }
details p { margin: 6px 0; }
</style>
