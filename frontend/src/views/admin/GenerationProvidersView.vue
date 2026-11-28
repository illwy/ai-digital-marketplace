<script setup lang="ts">
import { onMounted, reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { fetchAdminGenerationProviders, saveAdminGenerationProvider, type GenerationProviderView, type GenerationProviderWritePayload } from '../../api/generation'
import { readApiError } from '../../api/http'
import { mergeSub2Platform } from './sub2PlatformConfig'

const items = ref<GenerationProviderView[]>([])
const loading = ref(false)
const saving = ref(false)
const statusSavingIds = ref(new Set<number>())
const errorMessage = ref('')
const dialogVisible = ref(false)
const form = reactive<GenerationProviderWritePayload & { id: number }>({
  id: 0, code: '', name: '', adapterCode: 'GENERIC_HTTP', status: 'ENABLED', baseUrl: '', authType: 'NONE',
  authHeaderName: '', authQueryName: '', credentialEnvName: '', apiKey: '', submitPath: '/', submitMethod: 'POST',
  queryPath: '', queryMethod: 'GET', cancelPath: '', cancelMethod: 'POST', executionMode: 'ASYNC',
  requestTemplateJson: '', responseMappingJson: '', extraConfigJson: '', timeoutMs: 30000,
})
const sub2Platform = ref<'openai' | 'grok'>('openai')
const sub2PlatformTouched = ref(false)
const credentialConfigured = ref(false)
const clearStoredCredential = ref(false)
function resetSub2Platform() {
  sub2Platform.value = 'openai'
  sub2PlatformTouched.value = false
}
function applySub2Defaults() {
  form.authType = 'BEARER'
  form.executionMode = 'ASYNC'
  form.submitMethod = 'POST'
  form.queryMethod = 'GET'
   if (!form.submitPath.trim() || form.submitPath.trim() === '/') form.submitPath = '/images/generations'
  if (!form.queryPath?.trim()) form.queryPath = '/videos/{{providerTaskId}}'
}
function onAdapterChange(code: 'GENERIC_HTTP' | 'SUB2API_MEDIA') {
  form.adapterCode = code
  if (code === 'SUB2API_MEDIA') {
    applySub2Defaults()
    sub2PlatformTouched.value = true
  }
}
function markSub2Platform() {
  sub2PlatformTouched.value = true
}
type ProviderJsonField = 'requestTemplateJson' | 'responseMappingJson' | 'extraConfigJson'
const providerJsonFields: ProviderJsonField[] = ['requestTemplateJson', 'responseMappingJson', 'extraConfigJson']
const jsonCleared = reactive<Record<ProviderJsonField, boolean>>({ requestTemplateJson: false, responseMappingJson: false, extraConfigJson: false })
function resetEditedJsonFields() {
  for (const field of providerJsonFields) jsonCleared[field] = false
}
function clearJsonField(field: ProviderJsonField) {
  form[field] = ''
  jsonCleared[field] = true
}
function setStatusSaving(id: number, active: boolean) {
  const next = new Set(statusSavingIds.value)
  if (active) next.add(id)
  else next.delete(id)
  statusSavingIds.value = next
}
function isStatusSaving(id: number) {
  return statusSavingIds.value.has(id)
}
function isFormSaving(id: number) {
  return saving.value && form.id === id
}
function isSwitchLocked(id: number) {
  return loading.value || isStatusSaving(id) || isFormSaving(id) || (dialogVisible.value && form.id === id)
}
function isEditLocked(id: number) {
  return loading.value || saving.value || isStatusSaving(id)
}
function beforeDialogClose(done: () => void) {
  if (saving.value) return
  form.apiKey = ''
  done()
}
function markClearCredential() {
  clearStoredCredential.value = true
  form.apiKey = ''
}
watch(() => form.apiKey, (value) => {
  if ((value ?? '').trim() !== '') clearStoredCredential.value = false
})
function requestedStatus(value: boolean | string | number): 'ENABLED' | 'DISABLED' {
  return value === true || value === 1 || value === 'ENABLED' ? 'ENABLED' : 'DISABLED'
}
function replaceProvider(id: number, patch: Partial<GenerationProviderView>) {
  const index = items.value.findIndex((item) => item.id === id)
  if (index < 0) return
  const current = items.value[index]
  if (!current) return
  items.value[index] = { ...current, ...patch }
}

const resetForm = () => Object.assign(form, { id: 0, code: '', name: '', adapterCode: 'GENERIC_HTTP', status: 'ENABLED', baseUrl: '', authType: 'NONE', authHeaderName: '', authQueryName: '', credentialEnvName: '', apiKey: '', submitPath: '/', submitMethod: 'POST', queryPath: '', queryMethod: 'GET', cancelPath: '', cancelMethod: 'POST', executionMode: 'ASYNC', requestTemplateJson: '', responseMappingJson: '', extraConfigJson: '', timeoutMs: 30000 })
const openCreate = () => { if (saving.value) return; resetForm(); resetEditedJsonFields(); resetSub2Platform(); credentialConfigured.value = false; clearStoredCredential.value = false; dialogVisible.value = true }
const openEdit = (row: GenerationProviderView) => {
  if (saving.value || loading.value || isStatusSaving(row.id)) return
  resetEditedJsonFields()
  resetSub2Platform()
  sub2Platform.value = row.sub2Platform ?? 'openai'
  Object.assign(form, {
    id: row.id,
    code: row.code,
    name: row.name,
    adapterCode: row.adapterCode || 'GENERIC_HTTP',
    status: row.status === 'DISABLED' ? 'DISABLED' : 'ENABLED',
    baseUrl: row.baseUrl,
    authType: row.authType,
    authHeaderName: row.authHeaderName ?? '',
    authQueryName: row.authQueryName ?? '',
    credentialEnvName: row.credentialEnvName ?? '',
    apiKey: '',
    submitPath: row.submitPath,
    submitMethod: row.submitMethod,
    queryPath: row.queryPath ?? '',
    queryMethod: row.queryMethod ?? 'GET',
    cancelPath: row.cancelPath ?? '',
    cancelMethod: row.cancelMethod ?? 'POST',
    executionMode: row.executionMode,
    requestTemplateJson: '',
    responseMappingJson: '',
    extraConfigJson: '',
    timeoutMs: row.timeoutMs,
  })
  credentialConfigured.value = row.credentialConfigured === true
  clearStoredCredential.value = false
  dialogVisible.value = true
}
async function load() {
  loading.value = true
  errorMessage.value = ''
  try {
    const next = (await fetchAdminGenerationProviders()).data.data
    const savingIds = statusSavingIds.value
    items.value = next.map((item) => {
      if (!savingIds.has(item.id)) return item
      return items.value.find((row) => row.id === item.id) ?? item
    })
  } catch (e) {
    errorMessage.value = readApiError(e).message
  } finally {
    loading.value = false
  }
}
function providerPayload(status = form.status): GenerationProviderWritePayload {
  const payload: GenerationProviderWritePayload = {
    code: form.code.trim(),
    name: form.name.trim(),
    adapterCode: form.adapterCode || 'GENERIC_HTTP',
    status,
    baseUrl: form.baseUrl.trim(),
    authType: form.authType,
    authHeaderName: form.authHeaderName?.trim(),
    authQueryName: form.authQueryName?.trim(),
    credentialEnvName: form.credentialEnvName?.trim(),
    submitPath: form.submitPath.trim(),
    submitMethod: form.submitMethod,
    queryPath: form.queryPath?.trim(),
    queryMethod: form.queryMethod,
    cancelPath: form.cancelPath?.trim(),
    cancelMethod: form.cancelMethod,
    executionMode: form.executionMode,
    timeoutMs: form.timeoutMs,
  }
  const typedKey = (form.apiKey ?? '').trim()
  if (typedKey !== '') payload.apiKey = typedKey
  else if (clearStoredCredential.value) payload.apiKey = ''
  const creating = form.id === 0
  for (const field of providerJsonFields) {
    const trimmed = (form[field] ?? '').trim()
    if (trimmed !== '') {
      payload[field] = trimmed
      continue
    }
    if (!creating && jsonCleared[field]) payload[field] = ''
  }
  if (payload.adapterCode === 'SUB2API_MEDIA') {
    payload.authType = 'BEARER'
    payload.executionMode = 'ASYNC'
    const typed = (form.extraConfigJson ?? '').trim()
    if (creating || sub2PlatformTouched.value || typed !== '') {
      payload.extraConfigJson = mergeSub2Platform(typed, sub2Platform.value)
    }
  }
  return payload
}
function providerPayloadFromRow(row: GenerationProviderView, status: 'ENABLED' | 'DISABLED'): GenerationProviderWritePayload {
  return {
    code: row.code,
    name: row.name,
    adapterCode: row.adapterCode === 'SUB2API_MEDIA' ? 'SUB2API_MEDIA' : 'GENERIC_HTTP',
    status,
    baseUrl: row.baseUrl,
    authType: row.authType,
    authHeaderName: row.authHeaderName ?? undefined,
    authQueryName: row.authQueryName ?? undefined,
    credentialEnvName: row.credentialEnvName ?? undefined,
    submitPath: row.submitPath,
    submitMethod: row.submitMethod,
    queryPath: row.queryPath ?? undefined,
    queryMethod: row.queryMethod ?? undefined,
    cancelPath: row.cancelPath ?? undefined,
    cancelMethod: row.cancelMethod ?? undefined,
    executionMode: row.executionMode,
    timeoutMs: row.timeoutMs,
  }
}
async function submit() {
  if (saving.value) return
  if (form.id !== 0 && isStatusSaving(form.id)) {
    ElMessage.warning('该行正在更新状态，请稍后再保存')
    return
  }
  const payload = providerPayload()
  const id = form.id
  saving.value = true
  try {
    await saveAdminGenerationProvider(payload, id || undefined)
    ElMessage.success(id ? '已更新 Provider' : '已创建 Provider')
    dialogVisible.value = false
    await load()
  } catch (e) {
    ElMessage.error(readApiError(e).message)
  } finally {
    saving.value = false
  }
}
async function handleStatusChange(row: GenerationProviderView, value: boolean | string | number) {
  if (isSwitchLocked(row.id)) return
  const previousStatus: 'ENABLED' | 'DISABLED' = row.status === 'DISABLED' ? 'DISABLED' : 'ENABLED'
  const nextStatus = requestedStatus(value)
  if (nextStatus === previousStatus) return
  setStatusSaving(row.id, true)
  replaceProvider(row.id, { status: nextStatus })
  try {
    const response = await saveAdminGenerationProvider(providerPayloadFromRow(row, nextStatus), row.id)
    const saved = response.data?.data
    if (!saved || saved.id !== row.id || (saved.status !== 'ENABLED' && saved.status !== 'DISABLED')) {
      replaceProvider(row.id, { status: previousStatus })
      ElMessage.error('状态响应无效，已恢复原状态')
      return
    }
    replaceProvider(saved.id, saved)
    ElMessage.success(saved.status === 'ENABLED' ? 'Provider 已启用' : 'Provider 已停用')
  } catch (e) {
    replaceProvider(row.id, { status: previousStatus })
    ElMessage.error(readApiError(e).message)
  } finally {
    setStatusSaving(row.id, false)
  }
}
onMounted(load)
</script>

<template>
  <div class="page">
<header class="page-head"><div><h2 class="page-title">Provider 配置</h2><p class="page-desc">配置生图与视频上游适配器。可以直接填写 API Key，服务端加密保存且不会回传；也可以继续只填环境变量名。</p></div><el-button type="primary" :disabled="saving" @click="openCreate">新建 Provider</el-button></header>
    <el-alert v-if="errorMessage" :title="errorMessage" type="error" show-icon :closable="false" />
    <div class="table-card glass-panel"><el-table v-loading="loading" :data="items" stripe>
      <el-table-column prop="name" label="名称" min-width="150" /><el-table-column prop="code" label="编码" min-width="140" /><el-table-column prop="adapterCode" label="适配器" min-width="140" /><el-table-column prop="baseUrl" label="Base URL" min-width="220" show-overflow-tooltip /><el-table-column prop="authType" label="认证" width="100" /><el-table-column label="凭据" width="120"><template #default="{ row }"><span v-if="row.credentialConfigured">已加密保存</span><span v-else-if="row.credentialEnvName">环境变量</span><span v-else>未配置</span></template></el-table-column><el-table-column prop="executionMode" label="执行" width="90" /><el-table-column label="状态" width="110"><template #default="{ row }"><el-switch :model-value="row.status === 'ENABLED'" :loading="isStatusSaving(row.id)" :disabled="isSwitchLocked(row.id)" inline-prompt active-text="启用" inactive-text="停用" @change="handleStatusChange(row, $event)" /></template></el-table-column><el-table-column label="操作" width="110" fixed="right"><template #default="{ row }"><el-button text type="primary" :loading="isFormSaving(row.id)" :disabled="isEditLocked(row.id)" @click="openEdit(row)">编辑</el-button></template></el-table-column><template #empty><el-empty description="暂无 Provider，请先添加一个上游配置" /></template>
    </el-table></div>
    <el-dialog v-model="dialogVisible" :title="form.id ? '编辑 Provider' : '新建 Provider'" width="720px" destroy-on-close :close-on-click-modal="!saving" :close-on-press-escape="!saving" :show-close="!saving" :before-close="beforeDialogClose"><el-form label-width="110px">
      <el-form-item label="名称" required><el-input v-model="form.name" maxlength="128" /></el-form-item><el-form-item label="编码" required><el-input v-model="form.code" maxlength="64" placeholder="例如 OPENAI_IMAGE" /></el-form-item><el-form-item label="适配器" required><el-select :model-value="form.adapterCode" style="width: 220px" @change="onAdapterChange"><el-option label="通用 HTTP" value="GENERIC_HTTP" /><el-option label="Sub2API 媒体" value="SUB2API_MEDIA" /></el-select></el-form-item><el-form-item v-if="form.adapterCode === 'SUB2API_MEDIA'" label="平台" required><el-radio-group v-model="sub2Platform" @change="markSub2Platform"><el-radio-button label="openai">OpenAI</el-radio-button><el-radio-button label="grok">Grok</el-radio-button></el-radio-group><div class="security-tip">图片实际请求同步 POST /images/generations，b64 会保存为本地 /api/v1/uploads 地址；Grok 视频仍轮询 /videos/{request_id}。适配器使用固定路径。Base URL 以 /v1 结尾，这里只保存平台名。API Key 在下方单独加密保存，不会写进平台配置。</div></el-form-item><el-form-item label="Base URL" required><el-input v-model="form.baseUrl" maxlength="512" :placeholder="form.adapterCode === 'SUB2API_MEDIA' ? 'https://gateway.example/v1' : 'https://api.example.com'" /></el-form-item><el-form-item label="认证方式"><el-select v-model="form.authType" style="width: 180px" :disabled="form.adapterCode === 'SUB2API_MEDIA'"><el-option label="无" value="NONE" /><el-option label="Bearer" value="BEARER" /><el-option label="请求头" value="HEADER" /><el-option label="查询参数" value="QUERY" /></el-select></el-form-item><el-form-item v-if="form.authType === 'HEADER'" label="认证 Header"><el-input v-model="form.authHeaderName" placeholder="Authorization" /></el-form-item><el-form-item v-if="form.authType === 'QUERY'" label="认证参数"><el-input v-model="form.authQueryName" /></el-form-item><el-form-item label="API Key"><el-input v-model="form.apiKey" type="password" show-password maxlength="2048" autocomplete="new-password" placeholder="留空则不修改已保存密钥" :disabled="saving" /><div class="security-tip"><span v-if="credentialConfigured && !clearStoredCredential">当前已加密保存密钥，页面不能查看。</span><span v-else-if="clearStoredCredential">保存后会清除已保存密钥。</span><span v-else>未保存密钥时，仍可使用环境变量。</span> 密钥只写入服务端，不会回传或回显。</div><el-button v-if="credentialConfigured" link type="danger" :disabled="saving" @click="markClearCredential">清除已保存密钥</el-button></el-form-item><el-form-item label="凭据环境变量"><el-input v-model="form.credentialEnvName" placeholder="GENERATION_PROVIDER_KEY" /><div class="security-tip">可选。未保存 API Key 时从该 GENERATION_ 环境变量读取。已保存密钥优先于环境变量。</div></el-form-item><el-form-item label="提交路径" required><el-input v-model="form.submitPath" placeholder="/v1/generations" /></el-form-item><el-form-item label="提交方法"><el-select v-model="form.submitMethod"><el-option v-for="m in ['GET','POST','PUT','PATCH']" :key="m" :label="m" :value="m" /></el-select></el-form-item><el-form-item label="查询路径"><el-input v-model="form.queryPath" /></el-form-item><el-form-item label="取消路径"><el-input v-model="form.cancelPath" /></el-form-item><el-form-item label="执行模式"><el-radio-group v-model="form.executionMode" :disabled="form.adapterCode === 'SUB2API_MEDIA'"><el-radio-button label="SYNC">同步</el-radio-button><el-radio-button label="ASYNC">异步</el-radio-button></el-radio-group></el-form-item><el-form-item label="状态"><el-select v-model="form.status"><el-option label="启用" value="ENABLED" /><el-option label="停用" value="DISABLED" /></el-select></el-form-item><el-form-item label="超时(ms)"><el-input-number v-model="form.timeoutMs" :min="1000" :step="1000" /></el-form-item><el-form-item label="请求模板 JSON"><el-input v-model="form.requestTemplateJson" type="textarea" :rows="3" placeholder="可选，必须是 JSON 对象"  :disabled="saving" /><el-button link type="danger" :disabled="saving" @click="clearJsonField('requestTemplateJson')">清空</el-button></el-form-item><el-form-item label="响应映射 JSON"><el-input v-model="form.responseMappingJson" type="textarea" :rows="3" placeholder="可选，必须是 JSON 对象"  :disabled="saving" /><el-button link type="danger" :disabled="saving" @click="clearJsonField('responseMappingJson')">清空</el-button></el-form-item><el-form-item label="额外配置 JSON"><el-input v-model="form.extraConfigJson" type="textarea" :rows="3" placeholder="可选"  :disabled="saving" /><el-button link type="danger" :disabled="saving || form.adapterCode === 'SUB2API_MEDIA'" @click="clearJsonField('extraConfigJson')">清空</el-button></el-form-item>
      <div class="json-tip">编辑时已有 JSON 不会回显；未触碰字段保持不变，输入会覆盖，点击清空会删除。Sub2API 的平台配置由服务端保护，不能清空。</div>
    </el-form><template #footer><el-button :disabled="saving" @click="dialogVisible = false">取消</el-button><el-button type="primary" :loading="saving" :disabled="saving" @click="submit">保存</el-button></template></el-dialog>
  </div>
</template>

<style scoped>
.page{display:flex;flex-direction:column;gap:16px}.page-head{display:flex;align-items:flex-end;justify-content:space-between;gap:16px}.page-title{margin:0;font-family:var(--font-display);font-size:24px}.page-desc{margin:4px 0 0;color:var(--mute);font-size:13.5px}.table-card{overflow:hidden}.table-card :deep(.el-table::before){display:none}.security-tip,.json-tip{color:var(--mute);font-size:12px;line-height:1.5;margin-top:5px}.json-tip{margin:0 0 12px 110px}@media(max-width:700px){.page-head{align-items:flex-start;flex-direction:column}.page-title{font-size:20px}.json-tip{margin-left:0}}
</style>
