import { computed, ref, shallowRef } from 'vue'
import { defineStore } from 'pinia'
import { request, Batch, Rejection } from './api'
import type { Session, Recovery, Snapshot, Updated, Sync, Report, BattleEvent, Settling } from './types'

type Phase = 'loading' | 'failed' | 'anonymous' | 'create' | 'playing'
interface Intent {
  url: string
  body: object
  key?: string
}

function newOperationKey(): string {
  if (typeof crypto.randomUUID === 'function') return crypto.randomUUID()

  // 普通 HTTP 页面可能只提供 getRandomValues，按 UUID v4 设置版本和变体位。
  const bytes = crypto.getRandomValues(new Uint8Array(16))
  bytes[6] = (bytes[6] & 0x0f) | 0x40
  bytes[8] = (bytes[8] & 0x3f) | 0x80
  const hex = Array.from(bytes, (byte) => byte.toString(16).padStart(2, '0')).join('')
  return [hex.slice(0, 8), hex.slice(8, 12), hex.slice(12, 16), hex.slice(16, 20), hex.slice(20)].join('-')
}

export const useGame = defineStore('game', () => {
  const session = shallowRef<Session>()
  const phase = ref<Phase>('loading')
  const saved = shallowRef<Snapshot>()
  const progress = shallowRef<Settling>()
  const offline = shallowRef<Report>()
  const events = ref<BattleEvent[]>([])
  const error = ref(''),
    notice = ref(''),
    paused = ref(false),
    busy = ref(false)
  const fields = ref<Record<string, string>>({})
  const receivedAt = ref(0)
  const pending = shallowRef<Intent>()
  const locked = computed(() => paused.value || busy.value || !!progress.value || !!pending.value)
  let epoch = 0,
    cursor = '0',
    syncing: Promise<boolean> | undefined

  function clear() {
    epoch++
    session.value = undefined
    saved.value = undefined
    offline.value = undefined
    pending.value = undefined
    events.value = []
    cursor = '0'
    progress.value = undefined
    paused.value = false
    busy.value = false
    fields.value = {}
    notice.value = ''
    error.value = ''
    syncing = undefined
  }
  function accept(s: Snapshot) {
    const old = saved.value
    if (
      old &&
      (s.characterId !== old.characterId ||
        s.worldCode !== old.worldCode ||
        BigInt(s.stateVersion) < BigInt(old.stateVersion))
    )
      return false
    if (s.activity?.activityId !== old?.activity?.activityId) {
      events.value = []
      cursor = '0'
    }
    receivedAt.value = performance.now()
    saved.value = s
    return true
  }
  function resetEvents() {
    events.value = []
    cursor = '0'
  }
  function applySync(data: Sync, resume: boolean) {
    if (!accept(data.snapshot)) return
    if (resume || data.resetEvents) {
      resetEvents()
    } else if (data.snapshot.activity?.combat) {
      for (const event of data.events ?? []) {
        if (BigInt(event.seq) <= BigInt(cursor)) continue
        cursor = event.seq
        events.value.push(event)
      }
      events.value = events.value.slice(-100)
    }
    cursor = data.eventSeq ?? cursor
    if (data.offline && Object.keys(data.offline.totals).length) offline.value = data.offline
  }
  function describe(ex: unknown) {
    if (!(ex instanceof Rejection)) return '连接中断，操作结果尚未确认。请先重新同步。'
    fields.value = ex.detail.fields ?? {}
    let msg = ex.message
    if (ex.detail.maxUsable != null) msg += '，最多可使用 ' + ex.detail.maxUsable + ' 颗'
    for (const m of ex.detail.missing ?? []) msg += '，' + m.itemCode + ' 还缺 ' + m.shortage
    return msg
  }
  async function failure(ex: unknown, id: number) {
    if (id !== epoch) return
    if (ex instanceof Rejection) {
      if (['AUTH_REQUIRED', 'CSRF_INVALID', 'ALREADY_SIGNED_IN'].includes(ex.code)) {
        await init()
        error.value =
          ex.code === 'AUTH_REQUIRED'
            ? '会话已过期，请重新登录。挂机仍会继续。'
            : '会话已刷新，请确认当前账号后再操作。'
        return
      }
      if (ex.detail.snapshot) accept(ex.detail.snapshot)
      if (
        !syncing &&
        ['ACTIVITY_CHANGED', 'IDEMPOTENCY_CONFLICT', 'ATTEMPT_CHANGED'].includes(ex.code) &&
        saved.value
      )
        await synchronize(false, true)
    } else paused.value = true
    if (id === epoch) error.value = describe(ex)
  }
  // 仅第一批发送 resume。后续请求沿用服务端锁定的补算目标。
  async function catchUp(resume: boolean, id: number) {
    let first = true
    while (id === epoch && saved.value && session.value) {
      const activity = saved.value.activity
      const params =
        first && resume
          ? { resume: true }
          : activity?.combat
            ? { activityId: activity.activityId, afterEventSeq: cursor }
            : {}
      try {
        const data = await request<Sync>('/game/sync', params, session.value.csrfToken)
        if (id !== epoch) return false
        applySync(data, resume)
        progress.value = undefined
        paused.value = false
        return true
      } catch (ex) {
        if (id !== epoch) return false
        if (!(ex instanceof Batch)) throw ex
        progress.value = ex.progress
        first = false
      }
    }
    return false
  }
  function synchronize(resume = false, force = false): Promise<boolean> {
    if (syncing) return syncing
    if (!saved.value || (!force && busy.value)) return Promise.resolve(false)
    const id = epoch
    syncing = catchUp(resume, id)
      .catch(async (ex) => {
        if (id === epoch) {
          paused.value = true
          await failure(ex, id)
        }
        return false
      })
      .finally(() => {
        if (id === epoch) syncing = undefined
      })
    return syncing
  }
  async function readCharacter() {
    const id = epoch
    const data = await request<{ snapshot: Snapshot | null }>('/characters/me')
    if (id !== epoch) return
    if (data.snapshot === null) {
      phase.value = 'create'
      return
    }
    if (!data.snapshot?.characterId) throw new Error('invalid response')
    if (!accept(data.snapshot)) throw new Error('identity')
    const ok = await synchronize(true, true)
    if (id === epoch) phase.value = ok ? 'playing' : 'failed'
  }
  async function init() {
    clear()
    phase.value = 'loading'
    const id = epoch
    try {
      const checked = await request<Session>('/auth/session')
      if (id !== epoch) return
      session.value = checked
      if (checked.authenticated) await readCharacter()
      else phase.value = 'anonymous'
    } catch (ex) {
      if (id !== epoch) return
      phase.value = 'failed'
      error.value = describe(ex)
    }
  }
  async function auth(path: 'login' | 'logout' | 'register' | 'recover' | 'recovery-code', body: object) {
    if (!session.value || busy.value) return
    const id = epoch
    busy.value = true
    error.value = ''
    notice.value = ''
    fields.value = {}
    try {
      const data = await request<Session | Recovery | null>('/auth/' + path, body, session.value.csrfToken)
      if (id !== epoch) return
      if (path === 'logout') {
        await init()
        notice.value = '已退出登录，挂机仍会继续。'
        return
      }
      if (data && 'authenticated' in data) {
        session.value = data
        phase.value = 'loading'
        await readCharacter()
        return
      }
      if (data && 'recoveryCode' in data) return data
    } catch (ex) {
      if (id !== epoch) return
      if (!(ex instanceof Rejection)) {
        await init()
        error.value = '未收到完整响应。请检查登录状态，若已注册或找回，请用新凭据登录后重签恢复码。'
      } else {
        if (phase.value === 'loading') phase.value = 'failed'
        await failure(ex, id)
      }
    } finally {
      if (id === epoch) busy.value = false
    }
  }
  async function create(name: string) {
    if (locked.value || phase.value !== 'create' || !session.value) return
    const id = epoch
    const intent = { url: '/characters', body: { name }, key: newOperationKey() }
    busy.value = true
    fields.value = {}
    error.value = ''
    try {
      await submit(intent, id)
    } finally {
      if (id === epoch) busy.value = false
    }
  }
  // 先等待唯一在途的同步请求，原操作与幂等键一起保留。
  // 例如重试停止时必须沿用原活动 ID，以免停止其他标签页新开的活动。
  async function submit<T extends Updated>(intent: Intent, id: number): Promise<T | undefined> {
    while (id === epoch && session.value) {
      try {
        const data = await request<T>(intent.url, intent.body, session.value.csrfToken, intent.key)
        if (id !== epoch) return
        pending.value = undefined
        progress.value = undefined
        accept(data.snapshot)
        if (intent.url === '/characters') phase.value = 'playing'
        return data
      } catch (ex) {
        if (id !== epoch) return
        if (ex instanceof Batch) {
          progress.value = ex.progress
          pending.value = intent
          if (await synchronize(false, true)) continue
          return
        }
        pending.value = ex instanceof Rejection ? undefined : intent
        await failure(ex, id)
        return
      }
    }
  }
  async function act<T extends Updated = Updated>(url: string, body: object) {
    if (locked.value || phase.value !== 'playing') return
    const id = epoch
    busy.value = true
    error.value = ''
    notice.value = ''
    try {
      const intent = { url, body, key: url === '/breakthrough/preview' ? undefined : newOperationKey() }
      if (syncing && !(await syncing)) return
      return await submit<T>(intent, id)
    } finally {
      if (id === epoch) busy.value = false
    }
  }
  async function resume() {
    if (phase.value !== 'playing' && phase.value !== 'create') return
    if (busy.value) return
    const id = epoch
    busy.value = true
    error.value = ''
    try {
      const fresh = await request<Session>('/auth/session')
      if (id !== epoch) return
      if (
        !fresh.authenticated ||
        fresh.csrfToken !== session.value?.csrfToken ||
        fresh.account !== session.value?.account
      ) {
        await init()
        return
      }
      if (phase.value === 'create') {
        await readCharacter()
        if (saved.value) pending.value = undefined
        paused.value = false
      } else await synchronize(true, true)
    } catch (ex) {
      await failure(ex, id)
    } finally {
      if (id === epoch) busy.value = false
    }
  }
  async function retry() {
    if (busy.value || !pending.value) return
    const id = epoch
    busy.value = true
    try {
      if (paused.value || progress.value) {
        busy.value = false
        await resume()
        if (id !== epoch || paused.value || !pending.value || progress.value) return
        busy.value = true
      }
      const result = await submit<Updated>(pending.value, id)
      if (result) notice.value = '操作已核对，请查看当前存档。'
    } finally {
      if (id === epoch) busy.value = false
    }
  }
  async function query<T>(url: string, params: object = {}, method: 'GET' | 'POST' = 'GET') {
    const id = epoch
    try {
      if (method === 'POST' && !session.value) return
      const data = await request<T>(url, params, method === 'POST' ? session.value?.csrfToken : undefined)
      if (id === epoch) return data
    } catch (ex) {
      await failure(ex, id)
    }
  }
  return {
    session,
    phase,
    saved,
    progress,
    offline,
    events,
    error,
    notice,
    busy,
    paused,
    locked,
    fields,
    pending,
    receivedAt,
    init,
    auth,
    create,
    act,
    query,
    synchronize,
    resume,
    retry,
  }
})
