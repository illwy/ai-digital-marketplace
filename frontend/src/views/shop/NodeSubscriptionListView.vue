<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { RouterLink } from 'vue-router'
import { useRouter } from 'vue-router'
import { fetchNodeSubscriptions, fetchOrders, renewNodeSubscription } from '../../api/shop'
import { readApiError } from '../../api/http'
import { nodeSubscriptionStatusLabel } from '../../utils/labels'
import { formatDateTime } from '../../utils/time'
import type { NodeSubscriptionView, OrderView } from '../../types/api'

interface ProtocolLink {
  remark?: string
  type?: string
  uri?: string
}

const PROCESSING_STATUSES = new Set(['PROVISIONING', 'PENDING', 'RETRY', 'RUNNING'])
const items = ref<NodeSubscriptionView[]>([])
const pendingOrders = ref<OrderView[]>([])
const loading = ref(false)
const refreshing = ref(false)
const errorMessage = ref('')
const copiedId = ref<number | null>(null)
const expandedId = ref<number | null>(null)
const renewingId = ref<number | null>(null)
const router = useRouter()

const activeItems = computed(() => items.value.filter((item) => item.status === 'ACTIVE'))
const processingItems = computed(() => items.value.filter((item) => PROCESSING_STATUSES.has(item.status)))
const processingCount = computed(() => processingItems.value.length + pendingOrders.value.length)
const hasContent = computed(() => items.value.length > 0 || pendingOrders.value.length > 0)
const nextExpiry = computed(() => {
  const candidates = activeItems.value
    .map((item) => item.expiresAt)
    .filter(Boolean)
    .sort()
  return candidates[0] ?? ''
})

let refreshTimer: number | undefined
let alive = true
let loadSeq = 0

function statusClass(status: string | null | undefined): string {
  return status ? 'status-' + status.toLowerCase() : ''
}

function trafficLabel(bytes: number | null | undefined): string {
  if (bytes == null || Number.isNaN(Number(bytes))) return '未配置'
  const value = Number(bytes)
  if (value >= 1099511627776) return `${(value / 1099511627776).toFixed(1)} TB`
  if (value >= 1073741824) {
    const gb = value / 1073741824
    return gb >= 10 ? `${Math.round(gb)} GB` : `${gb.toFixed(1)} GB`
  }
  if (value >= 1048576) return `${(value / 1048576).toFixed(1)} MB`
  if (value <= 0) return '0 B'
  return `${value} B`
}

function usagePercent(item: NodeSubscriptionView): number | null {
  if (item.usedBytes == null || item.trafficBytes == null || Number(item.trafficBytes) <= 0) return null
  return Math.min(100, Math.max(0, (Number(item.usedBytes) / Number(item.trafficBytes)) * 100))
}

function remainingBytes(item: NodeSubscriptionView): number | null {
  if (item.usedBytes == null || item.trafficBytes == null) return null
  return Math.max(0, Number(item.trafficBytes) - Number(item.usedBytes))
}

function daysLeft(date: string | null | undefined): number | null {
  if (!date) return null
  const diff = new Date(date).getTime() - Date.now()
  return Math.max(0, Math.ceil(diff / 86400000))
}

function expiryTone(date: string | null | undefined): string {
  const days = daysLeft(date)
  if (days === null) return ''
  if (days <= 1) return 'is-danger'
  if (days <= 7) return 'is-warning'
  return ''
}

function parseProtocolLinks(value: string | null | undefined): ProtocolLink[] {
  if (!value) return []
  try {
    const parsed = JSON.parse(value)
    return Array.isArray(parsed) ? parsed.filter((item) => item && item.uri) : []
  } catch {
    return []
  }
}

function protocolName(link: ProtocolLink): string {
  if (link.type === 'external') return link.remark?.replace(/^\[[^]]+\]\s*/, '') || '协议链接'
  return link.type || '协议链接'
}

function shouldPoll(): boolean {
  return alive && !document.hidden && processingCount.value > 0 && !loading.value && !refreshing.value
}

function stopPolling(): void {
  if (refreshTimer !== undefined) {
    window.clearInterval(refreshTimer)
    refreshTimer = undefined
  }
}

function startPolling(): void {
  stopPolling()
  if (!shouldPoll()) return
  refreshTimer = window.setInterval(() => {
    if (shouldPoll()) void load({ silent: true })
  }, 15000)
}

async function load(options: { silent?: boolean } = {}): Promise<void> {
  const seq = ++loadSeq
  const silent = Boolean(options.silent)
  if (silent || hasContent.value) refreshing.value = true
  else loading.value = true
  if (!silent) errorMessage.value = ''

  try {
    const [subsResult, ordersResult] = await Promise.allSettled([fetchNodeSubscriptions(), fetchOrders(1)])
    if (!alive || seq !== loadSeq) return

    if (ordersResult.status === 'fulfilled') {
      const orders = ordersResult.value.data.data
      pendingOrders.value = Array.isArray(orders)
        ? orders.filter((order) => order.payStatus === 'PAID' && order.deliveryStatus === 'PROVISIONING')
        : []
    } else if (!silent) {
      errorMessage.value = '开通进度暂时无法加载，请稍后重试'
    }

    if (subsResult.status === 'fulfilled') {
      const subs = subsResult.value.data.data
      items.value = Array.isArray(subs) ? subs : []
    } else {
      errorMessage.value = readApiError(subsResult.reason).message
    }
  } catch (error) {
    if (alive && seq === loadSeq) errorMessage.value = readApiError(error).message
  } finally {
    if (seq === loadSeq) {
      loading.value = false
      refreshing.value = false
      if (alive) startPolling()
    }
  }
}

async function copy(value: string, label: string, id?: number): Promise<void> {
  if (!value) return
  try {
    await navigator.clipboard.writeText(value)
    if (id !== undefined) {
      copiedId.value = id
      window.setTimeout(() => { if (copiedId.value === id) copiedId.value = null }, 1800)
    }
    ElMessage.success(`${label}已复制`)
  } catch {
    ElMessage.error('复制失败，请手动选择内容')
  }
}

function openSubscription(url: string): void {
  if (url) window.open(url, '_blank', 'noopener,noreferrer')
}

async function renew(item: NodeSubscriptionView): Promise<void> {
  renewingId.value = item.id
  try {
    const { data } = await renewNodeSubscription(item.id)
    await router.push(`/orders/${data.data.id}/pay`)
  } catch (error) {
    ElMessage.error(readApiError(error).message)
  } finally {
    renewingId.value = null
  }
}

function onVisibility(): void {
  if (document.hidden) stopPolling()
  else if (processingCount.value > 0) void load({ silent: true })
}

onMounted(() => {
  alive = true
  void load()
  document.addEventListener('visibilitychange', onVisibility)
})

onUnmounted(() => {
  alive = false
  stopPolling()
  document.removeEventListener('visibilitychange', onVisibility)
})
</script>

<template>
  <section class="node-console">
    <header class="console-header">
      <div>
        <p class="eyebrow">NODE ACCESS / CONTROL CENTER</p>
        <h1 class="page-title font-display">我的<span class="grad-text">订阅</span></h1>
        <p class="page-desc">管理你的节点订阅、导入客户端，并在到期前完成续费。</p>
      </div>
      <el-button class="refresh-button" :loading="loading || refreshing" @click="load()">
        <span class="refresh-icon">↻</span> 刷新状态
      </el-button>
    </header>

    <div v-if="errorMessage" class="console-alert" role="alert">
      <strong>同步遇到问题</strong>
      <span>{{ errorMessage }}</span>
      <el-button text type="primary" @click="load()">重新加载</el-button>
    </div>

    <section class="overview-grid" aria-label="订阅概览">
      <article class="overview-card overview-card--primary">
        <div class="overview-icon">⌁</div>
        <div><span>运行中订阅</span><strong>{{ activeItems.length }}</strong></div>
        <small>当前可用节点</small>
      </article>
      <article class="overview-card">
        <div class="overview-icon overview-icon--blue">◷</div>
        <div><span>开通处理中</span><strong>{{ processingCount }}</strong></div>
        <small>{{ processingCount ? '系统会自动刷新进度' : '暂无待处理任务' }}</small>
      </article>
      <article class="overview-card">
        <div class="overview-icon overview-icon--orange">!</div>
        <div><span>最近到期</span><strong>{{ daysLeft(nextExpiry) === null ? '—' : `${daysLeft(nextExpiry)}天` }}</strong></div>
        <small>{{ nextExpiry ? formatDateTime(nextExpiry) : '暂无有效订阅' }}</small>
      </article>
    </section>

    <section class="guide-strip">
      <div class="guide-mark">01</div>
      <div>
        <strong>推荐使用 HTTPS 订阅地址</strong>
        <p>复制下方订阅地址，在 Clash、Mihomo、Shadowrocket 等客户端中添加远程订阅。</p>
      </div>
      <RouterLink to="/" class="guide-link">购买新节点 →</RouterLink>
    </section>

    <el-skeleton v-if="loading && !hasContent" :rows="10" animated />
    <el-empty v-else-if="!hasContent && !errorMessage" description="还没有节点订阅">
      <RouterLink to="/"><el-button type="primary">去选节点商品</el-button></RouterLink>
    </el-empty>

    <section v-else class="subscription-list" aria-label="我的节点订阅">
      <article v-for="order in pendingOrders" :key="`pending-${order.id}`" class="subscription-card is-pending">
        <div class="card-topline"><span class="status-pill status-pill--warning"><i></i> 开通中</span><span>订单 {{ order.orderNo }}</span></div>
        <div class="card-main">
          <div><h2>{{ order.productName }}</h2><p>付款已确认，正在同步到节点控制面。</p></div>
          <div class="pending-spinner">◌</div>
        </div>
        <div class="pending-progress"><span></span></div>
        <div class="card-footer"><span>通常会在几十秒内完成</span><RouterLink :to="`/orders/${order.id}`">查看订单 →</RouterLink></div>
      </article>

      <article v-for="item in items" :key="item.id" class="subscription-card" :class="{ 'is-expired': item.status === 'EXPIRED', 'is-failed': item.status === 'FAILED' }">
        <div class="card-topline">
          <span class="status-pill" :class="statusClass(item.status)"><i></i> {{ nodeSubscriptionStatusLabel(item.status) }}</span>
          <span class="client-id">ID {{ String(item.id).padStart(4, '0') }}</span>
        </div>
        <div class="card-heading">
          <div><p class="card-kicker">{{ item.region || 'NODE' }} / {{ item.clientName }}</p><h2>{{ item.clientName }}</h2></div>
          <div class="expiry-block" :class="expiryTone(item.expiresAt)"><small>到期时间</small><strong>{{ formatDateTime(item.expiresAt) || '等待开通' }}</strong><em v-if="daysLeft(item.expiresAt) !== null">剩余 {{ daysLeft(item.expiresAt) }} 天</em></div>
        </div>

        <div class="metrics-row">
          <div class="metric-traffic">
            <span>套餐流量</span>
            <strong v-if="item.usedBytes == null">{{ trafficLabel(item.trafficBytes) }}</strong>
            <strong v-else>{{ trafficLabel(item.usedBytes) }} / {{ trafficLabel(item.trafficBytes) }}</strong>
            <div v-if="usagePercent(item) !== null" class="usage-track" :class="{ 'is-warning': (usagePercent(item) ?? 0) >= 80, 'is-danger': (usagePercent(item) ?? 0) >= 95 }">
              <span class="usage-fill" :style="{ width: (usagePercent(item) ?? 0) + '%' }"></span>
            </div>
            <em v-if="remainingBytes(item) !== null">剩余 {{ trafficLabel(remainingBytes(item)) }}</em>
            <em v-else>用量将从节点控制面同步</em>
          </div>
          <div><span>设备上限</span><strong>{{ item.deviceLimit || '不限' }}</strong></div>
          <div><span>接入区域</span><strong>{{ item.region || '—' }}</strong></div>
        </div>

        <div class="subscription-box">
          <div class="box-label"><span>HTTPS 订阅地址</span><span class="secure-label">● 安全连接</span></div>
          <div class="url-row">
            <code>{{ item.subscriptionUrl || '等待开通完成后生成' }}</code>
            <el-button v-if="item.subscriptionUrl" type="primary" @click="copy(item.subscriptionUrl, '订阅地址', item.id)">{{ copiedId === item.id ? '已复制' : '复制' }}</el-button>
          </div>
        </div>

        <div class="action-row">
          <el-button type="primary" :disabled="!item.subscriptionUrl" @click="openSubscription(item.subscriptionUrl)">打开订阅</el-button>
          <el-button :disabled="!item.subscriptionUrl" @click="copy(item.subscriptionUrl, '订阅地址', item.id)">复制链接</el-button>
          <el-button class="renew-link" text type="primary" :loading="renewingId === item.id" @click="renew(item)">续费订阅 <span>→</span></el-button>
        </div>

        <details v-if="item.clashConfig" class="protocol-details" :open="expandedId === item.id" @toggle="expandedId = expandedId === item.id ? null : item.id">
          <summary><span>高级连接方式</span><span>Clash / Mihomo 配置 · {{ parseProtocolLinks(item.clashConfig).length }} 个协议</span></summary>
          <div class="protocol-grid">
            <div v-for="link in parseProtocolLinks(item.clashConfig)" :key="link.uri" class="protocol-card">
              <div><span class="protocol-dot"></span><strong>{{ protocolName(link) }}</strong></div>
              <button type="button" @click="copy(link.uri || '', protocolName(link))">复制</button>
              <code>{{ link.uri }}</code>
            </div>
          </div>
          <p class="protocol-tip">如果客户端支持远程订阅，优先使用上方 HTTPS 订阅地址；单独协议链接适合手动导入或排查连接。</p>
        </details>
      </article>
    </section>
  </section>
</template>

<style scoped>
.node-console { display: flex; flex-direction: column; gap: 20px; }
.console-header { display: flex; justify-content: space-between; align-items: flex-start; gap: 20px; }
.eyebrow { margin: 0 0 10px; color: var(--gold-soft); font: 700 11px var(--font-mono); letter-spacing: .16em; }
.page-title { margin: 0; font-size: clamp(28px, 4vw, 40px); letter-spacing: -.04em; }
.page-desc { margin: 10px 0 0; color: var(--mute); font-size: 14px; }
.refresh-button { min-height: 42px; }
.refresh-icon { font-size: 19px; line-height: 1; }
.console-alert { display: flex; align-items: center; gap: 12px; padding: 13px 16px; border: 1px solid rgba(225,29,72,.2); border-radius: 12px; color: var(--red); background: rgba(225,29,72,.06); }
.console-alert span { flex: 1; color: var(--ink-soft); }
.overview-grid { display: grid; grid-template-columns: repeat(3, 1fr); gap: 14px; }
.overview-card { position: relative; display: grid; grid-template-columns: auto 1fr; gap: 12px; min-height: 102px; padding: 18px; overflow: hidden; border: 1px solid var(--line); border-radius: 16px; background: rgba(255,255,255,.78); box-shadow: 0 10px 30px rgba(26,36,48,.05); }
.overview-card--primary { border-color: rgba(18,179,154,.35); background: linear-gradient(135deg, rgba(230,251,246,.96), rgba(255,255,255,.8)); }
.overview-card small { grid-column: 2; margin-top: -5px; color: var(--mute); font-size: 12px; }
.overview-card span { display: block; color: var(--mute); font-size: 12px; }
.overview-card strong { display: block; margin-top: 5px; color: var(--ink); font: 700 27px var(--font-mono); }
.overview-icon { display: grid; place-items: center; width: 38px; height: 38px; border-radius: 11px; color: #fff; background: var(--grad-primary); font-size: 22px; box-shadow: var(--glow-gold); }
.overview-icon--blue { background: linear-gradient(135deg,#5caef0,#2679c3); box-shadow: var(--glow-azure); }
.overview-icon--orange { background: linear-gradient(135deg,#ffc15a,#ec8e19); }
.guide-strip { display: flex; align-items: center; gap: 14px; padding: 15px 18px; border: 1px solid rgba(47,143,219,.2); border-radius: 14px; background: rgba(239,248,255,.82); }
.guide-mark { display: grid; place-items: center; width: 34px; height: 34px; border-radius: 10px; color: #fff; background: var(--azure); font: 700 12px var(--font-mono); }
.guide-strip strong { color: var(--ink); font-size: 13px; }
.guide-strip p { margin: 3px 0 0; color: var(--mute); font-size: 12px; }
.guide-link { margin-left: auto; color: var(--azure-soft); font-size: 13px; text-decoration: none; white-space: nowrap; }
.subscription-list { display: grid; gap: 16px; }
.subscription-card { padding: 22px; border: 1px solid var(--line-strong); border-radius: 18px; background: rgba(255,255,255,.88); box-shadow: 0 16px 36px rgba(26,36,48,.07); }
.subscription-card.is-pending { border-color: rgba(232,163,23,.35); background: linear-gradient(135deg, rgba(255,250,239,.94), rgba(255,255,255,.9)); }
.subscription-card.is-expired, .subscription-card.is-failed { opacity: .82; }
.card-topline, .card-footer, .box-label, .url-row, .action-row { display: flex; align-items: center; justify-content: space-between; gap: 12px; }
.card-topline { color: var(--mute); font: 12px var(--font-mono); }
.status-pill { display: inline-flex; align-items: center; gap: 7px; color: var(--green); font: 700 12px var(--font-body); }
.status-pill i { width: 7px; height: 7px; border-radius: 50%; background: currentColor; box-shadow: 0 0 0 4px color-mix(in srgb, currentColor 12%, transparent); }
.status-pill--warning, .status-provisioning, .status-pending, .status-retry, .status-running { color: var(--amber); }
.status-expired, .status-failed { color: var(--red); }
.card-heading { display: flex; align-items: flex-start; justify-content: space-between; gap: 20px; margin-top: 18px; }
.card-kicker { margin: 0 0 8px; color: var(--azure-soft); font: 11px var(--font-mono); letter-spacing: .08em; }
.card-heading h2 { margin: 0; color: var(--ink); font-size: 23px; }
.expiry-block { display: flex; flex-direction: column; align-items: flex-end; }
.expiry-block small { color: var(--mute); font-size: 11px; }
.expiry-block strong { margin-top: 4px; color: var(--ink); font: 600 14px var(--font-mono); }
.expiry-block em { margin-top: 3px; color: var(--green); font-size: 12px; font-style: normal; }
.expiry-block.is-warning em, .expiry-block.is-warning strong { color: var(--amber); }
.expiry-block.is-danger em, .expiry-block.is-danger strong { color: var(--red); }
.metrics-row { display: grid; grid-template-columns: repeat(3, 1fr); gap: 1px; margin: 20px 0; border: 1px solid var(--line); border-radius: 12px; overflow: hidden; background: var(--line); }
.metrics-row > div { padding: 13px 15px; background: rgba(247,250,249,.86); }
.metrics-row span { display: block; color: var(--mute); font-size: 11px; }
.metrics-row strong { display: block; margin-top: 5px; color: var(--ink-soft); font: 600 13px var(--font-mono); }
.metric-traffic em { display: block; margin-top: 6px; color: var(--mute); font-size: 11px; font-style: normal; }
.usage-track { height: 6px; margin-top: 8px; overflow: hidden; border-radius: 99px; background: rgba(18,179,154,.16); }
.usage-fill { display: block; height: 100%; border-radius: inherit; background: var(--green); }
.usage-track.is-warning .usage-fill { background: var(--amber); }
.usage-track.is-danger .usage-fill { background: var(--red); }
.subscription-box { padding: 14px; border: 1px solid rgba(18,179,154,.22); border-radius: 13px; background: rgba(239,252,248,.74); }
.box-label { color: var(--ink-soft); font-size: 12px; }
.secure-label { color: var(--green); font: 11px var(--font-mono); }
.url-row { align-items: stretch; margin-top: 10px; }
.url-row code { flex: 1; min-width: 0; padding: 11px 12px; overflow: hidden; border-radius: 9px; color: var(--ink-soft); background: rgba(255,255,255,.9); white-space: nowrap; text-overflow: ellipsis; font: 12px var(--font-mono); }
.action-row { justify-content: flex-start; margin-top: 15px; }
.renew-link { margin-left: auto; color: var(--coral-soft); font-size: 13px; text-decoration: none; }
.renew-link:hover { text-decoration: underline; }
.protocol-details { margin-top: 18px; border-top: 1px solid var(--line); padding-top: 14px; color: var(--mute); font-size: 13px; }
.protocol-details summary { display: flex; justify-content: space-between; gap: 12px; cursor: pointer; list-style: none; }
.protocol-details summary::-webkit-details-marker { display: none; }
.protocol-details summary span:first-child { color: var(--ink-soft); font-weight: 700; }
.protocol-details summary span:last-child { color: var(--mute); font-size: 12px; }
.protocol-grid { display: grid; grid-template-columns: repeat(2, 1fr); gap: 10px; margin-top: 13px; }
.protocol-card { display: grid; grid-template-columns: 1fr auto; gap: 8px; padding: 12px; border: 1px solid var(--line); border-radius: 11px; background: #f7faf9; }
.protocol-card > div { display: flex; align-items: center; gap: 7px; color: var(--ink-soft); }
.protocol-card button { border: 0; color: var(--azure-soft); background: transparent; cursor: pointer; font-size: 12px; }
.protocol-card code { grid-column: 1 / -1; overflow: hidden; color: var(--mute); white-space: nowrap; text-overflow: ellipsis; font: 11px var(--font-mono); }
.protocol-dot { width: 7px; height: 7px; border-radius: 50%; background: var(--azure); }
.protocol-tip { margin: 12px 0 0; color: var(--mute); font-size: 12px; }
.pending-spinner { color: var(--amber); font-size: 32px; animation: spin 1.4s linear infinite; }
.pending-progress { height: 5px; margin: 18px 0 12px; overflow: hidden; border-radius: 99px; background: rgba(232,163,23,.16); }
.pending-progress span { display: block; width: 42%; height: 100%; border-radius: inherit; background: var(--amber); animation: progress 1.8s ease-in-out infinite; }
.card-footer { color: var(--mute); font-size: 12px; }
.card-footer a { color: var(--azure-soft); text-decoration: none; }
@keyframes spin { to { transform: rotate(360deg); } }
@keyframes progress { 0% { transform: translateX(-120%); } 100% { transform: translateX(260%); } }
@media (max-width: 720px) {
  .console-header { flex-direction: column; }
  .overview-grid { grid-template-columns: 1fr; }
  .guide-strip { align-items: flex-start; flex-wrap: wrap; }
  .guide-link { width: 100%; margin-left: 48px; }
  .card-heading { flex-direction: column; }
  .expiry-block { align-items: flex-start; }
  .metrics-row { grid-template-columns: 1fr; }
  .url-row, .action-row { align-items: stretch; flex-direction: column; }
  .renew-link { margin: 0; }
  .protocol-grid { grid-template-columns: 1fr; }
}
@media (prefers-reduced-motion: reduce) { .pending-spinner, .pending-progress span { animation: none; } }
</style>

