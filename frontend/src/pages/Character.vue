<script setup lang="ts">
import { computed } from 'vue'
import { useGame } from '../store'
import { link } from '../navigation'
import { label, percent } from '../format'
import AttributeBar from '../components/AttributeBar.vue'
import GamePanel from '../components/GamePanel.vue'
import ProgressBar from '../components/ProgressBar.vue'
import InkIcon from '../components/InkIcon.vue'
defineProps<{ now: number }>()
const s = computed(() => useGame().saved!)
const a = computed(() => s.value.attributes)
const effects: Record<string, string> = {
  根骨: '生命与防御',
  悟性: '参悟效率',
  资质: '修炼效率',
  福缘: '稀有掉落',
  灵魂力: '炼丹与炼器',
}
</script>
<template>
  <GamePanel class="portrait">
    <div class="overline">默认世界</div>
    <h1>{{ s.name }}</h1>
    <p v-if="s.market && s.book" class="pace">
      <RouterLink to="/book">{{ s.book.title || '万物图鉴' }}</RouterLink>
      <RouterLink to="/market">{{ s.market.coins }} 金币</RouterLink>
      <RouterLink to="/garden">进入洞府 →</RouterLink>
    </p>
    <p>{{ s.realm }} · {{ s.stage }}</p>
    <p v-if="a.combatPower" class="pace"><strong>综合战力 {{ a.combatPower }}</strong>
      <span>装备贡献 +{{ a.gearPower }} · 战靴提速 {{ a.exploreSpeed }}%</span>
      <RouterLink to="/equipment">查看装备 →</RouterLink>
    </p>
    <RouterLink class="button primary" to="/cultivation">前往修炼 →</RouterLink>
  </GamePanel>
  <GamePanel title="人物属性">
    <div class="pair">
      <div>
        <AttributeBar :hp="a.hp" :max-hp="a.maxHp" :qi="a.qi" :max-qi="a.maxQi" />
        <ProgressBar title="修为" :value="a.cultivation" :max="a.requiredCultivation" />
      </div>
      <dl>
        <div class="split">
          <dt>攻击力</dt>
          <dd>{{ a.attack }}</dd>
        </div>
        <div class="split">
          <dt>防御力</dt>
          <dd>{{ a.defense }}</dd>
        </div>
        <div class="split">
          <dt>攻击速度</dt>
          <dd>每 {{ a.attackIntervalMs / 1000 }} 秒 1 次</dd>
        </div>
        <div class="split">
          <dt>暴击率</dt>
          <dd>{{ percent(a.critChancePpm) }}</dd>
        </div>
        <div class="split">
          <dt>暴击伤害</dt>
          <dd>{{ a.critMultiplierPpm / 1000000 }} 倍</dd>
        </div>
        <div class="split">
          <dt>闪避率</dt>
          <dd>{{ percent(a.dodgePpm) }}</dd>
        </div>
        <div class="split">
          <dt>修炼效率</dt>
          <dd>{{ a.cultivationPerMinute }} / 分钟</dd>
        </div>
      </dl>
    </div>
    <small v-if="s.hunt?.duel" class="muted">每轮以满生命出战，基础每回合吸气 {{ s.hunt.duel.draw }} 枚，受斗气上限影响。临战生命与气池独立，攻击速度、暴击和闪避仅供旧版参考。</small>
    <small v-else-if="s.hunt" class="muted">狩猎使用攻击力、防御力与生命上限。攻击速度、暴击和闪避仅供旧版参考。</small>
  </GamePanel>
  <GamePanel title="先天天赋">
    <div class="talents">
      <div v-for="(v, k) in s.talents" :key="k">
        <InkIcon group="talents" :code="k" />
        <span>{{ k }}</span
        ><b>{{ v }}</b
        ><small>{{ effects[k] }}</small>
      </div>
    </div>
  </GamePanel>
  <GamePanel title="所持与所学">
    <div class="split">
      <span>功法 · {{ s.equippedMethod }}</span
      ><span>斗技 · {{ s.equippedSkills ? Object.values(s.equippedSkills).join(" · ") : s.equippedSkill }}</span
      ><RouterLink to="/study">参悟 →</RouterLink>
    </div>
    <p>工具 · {{ s.tools.join('、') }}</p>
    <p>
      战斗装备 ·
      {{
        s.inventory
          .filter((i) => i.category === '装备' && i.slot)
          .map((i) => i.slot && s.slotEnhancements ? i.name + ' +' + s.slotEnhancements[i.slot] : i.name)
          .join('、') || '未穿戴'
      }}
    </p>
    <div class="chips">
      <RouterLink to="/inventory">查看背包 →</RouterLink>
      <RouterLink to="/equipment">管理装备 →</RouterLink>
    </div>
  </GamePanel>
  <GamePanel title="已解锁活动">
    <p>默认活动 · {{ s.defaultActivity ? label(s.defaultActivity) : '关闭' }}</p>
    <div class="chips">
      <RouterLink
        v-for="t in s.availableActivities.filter((t) => t.unlocked)"
        :key="label(t)"
        :to="link(t)"
        >{{ label(t) }}</RouterLink
      >
    </div>
  </GamePanel>
</template>
