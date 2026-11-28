<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { fetchAdminNodeSubscriptions, fetchAdminNodeJobs, retryAdminNodeJob } from '../../api/admin'
import { readApiError } from '../../api/http'
import { formatDateTime } from '../../utils/time'
import type { AdminNodeSubscriptionView, NodeProvisionJobView } from '../../types/api'

const items = ref<AdminNodeSubscriptionView[]>([])
const username = ref('')
const status = ref('')
const loading = ref(false)
const errorMessage = ref('')
const jobs = ref<NodeProvisionJobView[]>([])
const jobStatus = ref('')
const jobsLoading = ref(false)
const jobsError = ref('')
const retryingId = ref<number | null>(null)

async function load(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  try {
    const { data } = await fetchAdminNodeSubscriptions({ username: username.value.trim() || undefined, status: status.value || undefined })
    items.value = data.data
  } catch (error) {
    errorMessage.value = readApiError(error).message
  } finally {
    loading.value = false
  }
}

async function loadJobs(): Promise<void> {
  jobsLoading.value = true
  jobsError.value = ''
  try {
    const { data } = await fetchAdminNodeJobs({ status: jobStatus.value || undefined })
    jobs.value = data.data
  } catch (error) {
    jobsError.value = readApiError(error).message
  } finally {
    jobsLoading.value = false
  }
}

async function retryJob(id: number): Promise<void> {
  retryingId.value = id
  try {
    await retryAdminNodeJob(id)
    ElMessage.success('已重新排队，后台将在数秒内重试')
    await loadJobs()
  } catch (error) {
    ElMessage.error(readApiError(error).message)
  } finally {
    retryingId.value = null
  }
}

async function copy(value: string): Promise<void> {
  if (!value) return
  await navigator.clipboard.writeText(value)
  ElMessage.success('HTTP 订阅地址已复制')
}

function jobStatusClass(status: string): string {
  return 'job-' + status.toLowerCase()
}

onMounted(() => { void load(); void loadJobs() })
</script>

<template>
  <div class="page">
    <header class="page-head"><div><h2 class="page-title">节点订阅</h2><p class="page-desc">管理用户的 HTTP 订阅地址和开通状态，并监控后台开通任务。</p></div></header>

    <div class="filter-bar glass-panel">
      <el-form inline @submit.prevent="load">
        <el-form-item label="用户 ID / 用户名"><el-input v-model="username" placeholder="例如 10001 或 yzr" clearable /></el-form-item>
        <el-form-item label="状态"><el-select v-model="status" placeholder="全部" clearable><el-option label="正常" value="ACTIVE" /><el-option label="过期" value="EXPIRED" /><el-option label="失败" value="FAILED" /></el-select></el-form-item>
        <el-form-item><el-button type="primary" native-type="submit" :loading="loading">查询</el-button></el-form-item>
      </el-form>
    </div>
    <el-alert v-if="errorMessage" :title="errorMessage" type="error" show-icon :closable="false" />
    <div class="table-card glass-panel">
      <el-table v-loading="loading" :data="items">
        <el-table-column prop="id" label="ID" width="80" />
        <el-table-column prop="username" label="用户" width="140" />
        <el-table-column prop="clientName" label="客户端" min-width="160" />
        <el-table-column label="区域" width="120"><template #default="{ row }">{{ row.region || '—' }}</template></el-table-column>
        <el-table-column prop="status" label="状态" width="100" />
        <el-table-column label="到期时间" width="180"><template #default="{ row }">{{ formatDateTime(row.expiresAt) }}</template></el-table-column>
        <el-table-column label="HTTP 订阅地址" min-width="280"><template #default="{ row }"><span class="url">{{ row.subscriptionUrl || '未生成' }}</span></template></el-table-column>
        <el-table-column label="操作" width="100" fixed="right"><template #default="{ row }"><el-button text type="primary" :disabled="!row.subscriptionUrl" @click="copy(row.subscriptionUrl)">复制</el-button></template></el-table-column>
        <template #empty><el-empty description="暂无节点订阅" /></template>
      </el-table>
    </div>

    <header class="page-head section-gap"><div><h2 class="page-title">开通任务</h2><p class="page-desc">2S-UI 自动开通队列。失败任务可重新排队重试。</p></div></header>
    <div class="filter-bar glass-panel">
      <el-form inline @submit.prevent="loadJobs">
        <el-form-item label="任务状态"><el-select v-model="jobStatus" placeholder="全部" clearable><el-option label="待处理" value="PENDING" /><el-option label="重试中" value="RETRY" /><el-option label="运行中" value="RUNNING" /><el-option label="成功" value="SUCCESS" /><el-option label="失败" value="FAILED" /></el-select></el-form-item>
        <el-form-item><el-button type="primary" native-type="submit" :loading="jobsLoading">查询</el-button></el-form-item>
      </el-form>
    </div>
    <el-alert v-if="jobsError" :title="jobsError" type="error" show-icon :closable="false" />
    <div class="table-card glass-panel">
      <el-table v-loading="jobsLoading" :data="jobs">
        <el-table-column prop="id" label="ID" width="80" />
        <el-table-column prop="orderId" label="订单" width="90" />
        <el-table-column prop="userId" label="用户" width="90" />
        <el-table-column prop="productId" label="商品" width="90" />
        <el-table-column label="状态" width="110"><template #default="{ row }"><span :class="jobStatusClass(row.status)">{{ row.status }}</span></template></el-table-column>
        <el-table-column prop="attempts" label="尝试" width="70" />
        <el-table-column label="下次执行" width="180"><template #default="{ row }">{{ formatDateTime(row.nextRunAt) }}</template></el-table-column>
        <el-table-column label="最后错误" min-width="220"><template #default="{ row }"><span class="err">{{ row.lastError || '—' }}</span></template></el-table-column>
        <el-table-column label="操作" width="100" fixed="right"><template #default="{ row }"><el-button text type="primary" :loading="retryingId === row.id" :disabled="row.status === 'SUCCESS'" @click="retryJob(row.id)">重试</el-button></template></el-table-column>
        <template #empty><el-empty description="暂无开通任务" /></template>
      </el-table>
    </div>
  </div>
</template>

<style scoped>
.page { display:flex; flex-direction:column; gap:16px; }
.url { display:block; overflow:hidden; text-overflow:ellipsis; white-space:nowrap; font-family:var(--font-mono); color:var(--azure-soft); }
.err { color:var(--red); font-size:12px; }
.section-gap { margin-top:18px; }
.job-success { color:var(--green); }
.job-failed { color:var(--red); font-weight:700; }
.job-retry, .job-pending, .job-running { color:var(--amber); }
</style>
