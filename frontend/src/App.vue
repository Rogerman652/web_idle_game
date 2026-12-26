<script setup lang="ts">
import { ref, computed, watch, onMounted, onUnmounted } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { pages } from './navigation'
import { useGame } from './store'
import { label, time } from './format'
import type { Recovery } from './types'
import Account from './pages/Account.vue'
import ProgressBar from './components/ProgressBar.vue'
import GameButton from './components/GameButton.vue'
import Sidebar from './components/Sidebar.vue'
import InkIcon from './components/InkIcon.vue'
import Modal from './components/Modal.vue'
import RecoveryCode from './components/RecoveryCode.vue'
import RewardPopup from './components/RewardPopup.vue'
import DeveloperClock from './components/DeveloperClock.vue'

const game = useGame()
const s = computed(() => game.saved)
const navigation = computed(() => pages.filter(p => {
  if (p.id === 'commerce' || p.id === 'book' || p.id === 'market' || p.id === 'garden') return !!s.value?.[p.id]
  return p.type !== 'SECRET' || s.value?.tempering
}))
const route = useRoute(),
  router = useRouter()
const menu = ref(false),
  showAside = ref(false),
  showUser = ref(false),
  password = ref('')
const recovery = ref<Recovery>()
const now = ref(0)
let polling: number, ticker: number
const combatVisible = computed(() => {
  const activity = s.value?.activity
  return route.name === 'hunting' && activity?.type === 'HUNTING' &&
    (!!activity.combat || (!!activity.huntRound?.duel && route.query.target === activity.targetCode))
})
const speed = computed(() => (s.value?.testSpeedPpm ?? 1_000_000) / 1_000_000)
function update() {
  if (!s.value) return
  const elapsed = Math.max(0, performance.now() - game.receivedAt)
  now.value = s.value.settledAtMs + elapsed * speed.value
}
function pause() {
  clearInterval(polling)
  clearInterval(ticker)
}
function schedule() {
  pause()
  if (document.hidden || game.phase !== 'playing' || !navigator.onLine) return
  update()
  ticker = window.setInterval(update, combatVisible.value ? 80 : 250)
  polling = window.setInterval(
    () => {
      if (!game.paused && !game.pending) void game.synchronize()
    },
    combatVisible.value || speed.value > 1 ? 1000 : 15000,
  )
}
function restore() {
  schedule()
  if (!document.hidden && navigator.onLine) void game.resume()
}
function disconnect() {
  pause()
  game.paused = true
}
function closeAccount() {
  showUser.value = false
  password.value = ''
  recovery.value = undefined
}
async function reissue() {
  recovery.value = await game.auth('recovery-code', { password: password.value })
  password.value = ''
}
watch([combatVisible, speed, () => game.phase], schedule)
watch(() => game.receivedAt, update)
watch(
  () => game.session?.csrfToken,
  () => {
    closeAccount()
    showAside.value = false
    menu.value = false
  },
)
watch(
  () => route.fullPath,
  () => {
    menu.value = false
    showAside.value = false
  },
)
watch(
  () => game.phase,
  (p) => {
    if (p === 'anonymous' || p === 'create') void router.replace('/')
  },
)
onMounted(() => {
  document.addEventListener('visibilitychange', restore)
  window.addEventListener('online', restore)
  window.addEventListener('offline', disconnect)
  void game.init()
})
onUnmounted(() => {
  pause()
  document.removeEventListener('visibilitychange', restore)
  window.removeEventListener('online', restore)
  window.removeEventListener('offline', disconnect)
})
</script>
<template>
  <Account v-if="game.phase !== 'playing' || !s" :key="game.phase" />
  <template v-else>
    <header>
      <div class="summary">
        <button class="text mobile" @click="menu = !menu" :aria-expanded="menu" aria-label="导航">☰</button>
        <RouterLink class="identity" to="/" :title="s.name"
          ><span class="seal">斗</span><strong>{{ s.name }}</strong></RouterLink
        >
        <span class="realm">{{ s.realm }}{{ s.stage }}</span>
        <ProgressBar title="修为" :value="s.attributes.cultivation" :max="s.attributes.requiredCultivation" />
        <button class="text task" :class="{ accent: s.activity }" @click="showAside = !showAside">
          {{ label(s.activity) }}
        </button>
        <GameButton
          danger
          :disabled="game.locked || !s.activity"
          @click="game.act('/activities/stop', { activityId: s.activity!.activityId })"
          >停止挂机</GameButton
        >
        <button class="text" @click="showUser = true">账号</button>
      </div>
    </header>
    <div class="layout">
      <nav :class="{ open: menu }" aria-label="玩法">
        <RouterLink v-for="p in navigation" :key="p.id" :to="{ name: p.id }"
          ><InkIcon group="navigation" :code="p.id" />{{ p.title }}</RouterLink
        >
      </nav>
      <main>
        <DeveloperClock v-if="s.testSpeedPpm != null" :speed="speed" :now="now" />
        <div v-if="game.progress" role="status">
          补算中 · 已至 {{ time(game.progress.settledAtMs) }}，目标 {{ time(game.progress.targetAtMs) }}
        </div>
        <div v-if="game.paused || game.pending" class="panel">
          <p>最后同步 {{ time(s.settledAtMs) }}，修改已暂停。</p>
          <button v-if="game.paused" :disabled="game.busy" @click="game.resume">重新同步</button>
          <button v-else-if="game.pending && !game.busy" @click="game.retry">核对原操作结果并重试</button>
        </div>
        <div v-if="game.error" role="alert" class="split">
          {{ game.error }}<button class="text" @click="game.error = ''">关闭</button>
        </div>
        <div v-if="game.notice" role="status" class="split">
          {{ game.notice }}<button class="text" @click="game.notice = ''">关闭</button>
        </div>
        <RouterView v-slot="{ Component }"
          ><component :is="Component" :key="route.name" :now="now"
        /></RouterView>
      </main>
      <aside :class="{ open: showAside }">
        <Sidebar :now="now" /><button class="mobile" @click="showAside = false">收起</button>
      </aside>
    </div>
    <Modal v-if="showUser" :title="'账号 · ' + game.session?.account" @close="closeAccount">
      <RecoveryCode
        v-if="recovery"
        :account="game.session?.account ?? ''"
        :code="recovery.recoveryCode"
        logged-in
        @done="closeAccount"
      />
      <template v-else>
        <form @submit.prevent="reissue">
          <label
            >当前密码<input v-model="password" type="password" autocomplete="current-password" required
          /></label>
          <p>重签后原恢复码立即失效。</p>
          <p v-if="game.error" role="alert">{{ game.error }}</p>
          <GameButton type="submit" :busy="game.busy">重签恢复码</GameButton>
        </form>
        <button class="danger wide" :disabled="game.busy" @click="game.auth('logout', {})">退出登录</button>
      </template>
    </Modal>
    <RewardPopup v-else />
  </template>
</template>
