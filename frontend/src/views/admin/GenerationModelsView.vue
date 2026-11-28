<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { fetchAdminGenerationModels, fetchAdminGenerationProviders, saveAdminGenerationModel } from '../../api/generation'
import { readApiError } from '../../api/http'
import type { GenerationModelView } from '../../types/api'

const models = ref<GenerationModelView[]>([])
const providers = ref<{ id: number; name: string }[]>([])
const loading = ref(false)
const saving = ref(false)
const statusSavingIds = ref(new Set<number>())
const errorMessage = ref('')
const dialogVisible = ref(false)
const form = reactive({ id: 0, providerId: 0, code: '', name: '', mediaType: 'IMAGE' as 'IMAGE' | 'VIDEO', status: 'ENABLED' as 'ENABLED' | 'DISABLED', priceFen: 0, maxPromptLength: 4000, defaultParamsJson: '', extraConfigJson: '' })
type ModelJsonField = 'defaultParamsJson' | 'extraConfigJson'
const modelJsonFields: ModelJsonField[] = ['defaultParamsJson', 'extraConfigJson']
const jsonCleared = reactive<Record<ModelJsonField, boolean>>({ defaultParamsJson: false, extraConfigJson: false })
function resetEditedJsonFields() { for (const field of modelJsonFields) jsonCleared[field] = false }
function clearJsonField(field: ModelJsonField) { form[field] = ''; jsonCleared[field] = true }
function setStatusSaving(id: number, active: boolean) {
  const next = new Set(statusSavingIds.value)
  if (active) next.add(id)
  else next.delete(id)
  statusSavingIds.value = next
}
function isStatusSaving(id: number) { return statusSavingIds.value.has(id) }
function isFormSaving(id: number) { return saving.value && form.id === id }
function isSwitchLocked(id: number) {
  return loading.value || isStatusSaving(id) || isFormSaving(id) || (dialogVisible.value && form.id === id)
}
function isEditLocked(id: number) { return loading.value || saving.value || isStatusSaving(id) }
function beforeDialogClose(done: () => void) { if (saving.value) return; done() }
function requestedStatus(value: boolean | string | number): 'ENABLED' | 'DISABLED' {
  return value === true || value === 1 || value === 'ENABLED' ? 'ENABLED' : 'DISABLED'
}
function replaceModel(id: number, patch: Partial<GenerationModelView>) {
  const index = models.value.findIndex((item) => item.id === id)
  if (index < 0) return
  const current = models.value[index]
  if (!current) return
  models.value[index] = { ...current, ...patch }
}
function resetForm() { Object.assign(form, { id: 0, providerId: providers.value[0]?.id ?? 0, code: '', name: '', mediaType: 'IMAGE', status: 'ENABLED', priceFen: 0, maxPromptLength: 4000, defaultParamsJson: '', extraConfigJson: '' }) }
function openCreate() { if (saving.value) return; resetForm(); resetEditedJsonFields(); dialogVisible.value = true }
function openEdit(row: GenerationModelView) {
  if (saving.value || loading.value || isStatusSaving(row.id)) return
  resetEditedJsonFields()
  Object.assign(form, {
    id: row.id,
    providerId: row.providerId,
    code: row.code,
    name: row.name,
    mediaType: row.mediaType === 'VIDEO' ? 'VIDEO' : 'IMAGE',
    status: row.status === 'DISABLED' ? 'DISABLED' : 'ENABLED',
    priceFen: row.priceFen,
    maxPromptLength: row.maxPromptLength,
    defaultParamsJson: '',
    extraConfigJson: '',
  })
  dialogVisible.value = true
}
async function load() {
  loading.value = true
  errorMessage.value = ''
  try {
    const [providerResponse, modelResponse] = await Promise.all([fetchAdminGenerationProviders(), fetchAdminGenerationModels()])
    providers.value = providerResponse.data.data
    const next = modelResponse.data.data
    const savingIds = statusSavingIds.value
    models.value = next.map((item) => {
      if (!savingIds.has(item.id)) return item
      return models.value.find((row) => row.id === item.id) ?? item
    })
  } catch (e) {
    errorMessage.value = readApiError(e).message
  } finally {
    loading.value = false
  }
}
function modelPayload(status = form.status) {
  const payload: { providerId: number; code: string; name: string; mediaType: 'IMAGE' | 'VIDEO'; status: 'ENABLED' | 'DISABLED'; priceFen: number; maxPromptLength: number; defaultParamsJson?: string; extraConfigJson?: string } = {
    providerId: form.providerId,
    code: form.code.trim(),
    name: form.name.trim(),
    mediaType: form.mediaType,
    status,
    priceFen: form.priceFen,
    maxPromptLength: form.maxPromptLength,
  }
  const creating = form.id === 0
  for (const field of modelJsonFields) {
    const trimmed = form[field].trim()
    if (trimmed !== '') payload[field] = trimmed
    else if (!creating && jsonCleared[field]) payload[field] = ''
  }
  return payload
}
function modelPayloadFromRow(row: GenerationModelView, status: 'ENABLED' | 'DISABLED') {
  return {
    providerId: row.providerId,
    code: row.code,
    name: row.name,
    mediaType: row.mediaType === 'VIDEO' ? 'VIDEO' as const : 'IMAGE' as const,
    status,
    priceFen: row.priceFen,
    maxPromptLength: row.maxPromptLength,
  }
}
async function submit() {
  if (saving.value) return
  if (form.id !== 0 && isStatusSaving(form.id)) {
    ElMessage.warning('该行正在更新状态，请稍后再保存')
    return
  }
  const payload = modelPayload()
  const id = form.id
  saving.value = true
  try {
    await saveAdminGenerationModel(payload, id || undefined)
    ElMessage.success(id ? '已更新 Model' : '已创建 Model')
    dialogVisible.value = false
    await load()
  } catch (e) {
    ElMessage.error(readApiError(e).message)
  } finally {
    saving.value = false
  }
}
async function handleStatusChange(row: GenerationModelView, value: boolean | string | number) {
  if (isSwitchLocked(row.id)) return
  const previousStatus: 'ENABLED' | 'DISABLED' = row.status === 'DISABLED' ? 'DISABLED' : 'ENABLED'
  const nextStatus = requestedStatus(value)
  if (nextStatus === previousStatus) return
  setStatusSaving(row.id, true)
  replaceModel(row.id, { status: nextStatus })
  try {
    const response = await saveAdminGenerationModel(modelPayloadFromRow(row, nextStatus), row.id)
    const saved = response.data?.data
    if (!saved || saved.id !== row.id || (saved.status !== 'ENABLED' && saved.status !== 'DISABLED')) {
      replaceModel(row.id, { status: previousStatus })
      ElMessage.error('状态响应无效，已恢复原状态')
      return
    }
    replaceModel(saved.id, { ...saved, status: saved.status })
    ElMessage.success(saved.status === 'ENABLED' ? 'Model 已启用' : 'Model 已停用')
  } catch (e) {
    replaceModel(row.id, { status: previousStatus })
    ElMessage.error(readApiError(e).message)
  } finally {
    setStatusSaving(row.id, false)
  }
}
onMounted(load)
</script>

<template>
  <div class="page">
    <header class="page-head"><div><h2 class="page-title">Model 配置</h2><p class="page-desc">管理可售的生图与视频模型，以及价格和提示词限制。</p></div><el-button type="primary" :disabled="saving" @click="openCreate">新建 Model</el-button></header>
    <el-alert v-if="errorMessage" :title="errorMessage" type="error" show-icon :closable="false" />
    <div class="table-card glass-panel"><el-table v-loading="loading" :data="models" stripe><el-table-column prop="name" label="名称" min-width="150" /><el-table-column prop="code" label="编码" min-width="140" /><el-table-column prop="providerName" label="Provider" min-width="140" /><el-table-column label="类型" width="90"><template #default="{ row }"><el-tag :type="row.mediaType === 'IMAGE' ? 'success' : 'warning'">{{ row.mediaType === 'IMAGE' ? '生图' : '视频' }}</el-tag></template></el-table-column><el-table-column label="价格" width="90"><template #default="{ row }">{{ (row.priceFen / 100).toFixed(2) }} 元</template></el-table-column><el-table-column label="状态" width="110"><template #default="{ row }"><el-switch :model-value="row.status === 'ENABLED'" :loading="isStatusSaving(row.id)" :disabled="isSwitchLocked(row.id)" inline-prompt active-text="启用" inactive-text="停用" @change="handleStatusChange(row, $event)" /></template></el-table-column><el-table-column label="操作" width="110" fixed="right"><template #default="{ row }"><el-button text type="primary" :loading="isFormSaving(row.id)" :disabled="isEditLocked(row.id)" @click="openEdit(row)">编辑</el-button></template></el-table-column><template #empty><el-empty description="暂无 Model，请先添加模型配置" /></template></el-table></div>
    <el-dialog v-model="dialogVisible" :title="form.id ? '编辑 Model' : '新建 Model'" width="560px" destroy-on-close :close-on-click-modal="!saving" :close-on-press-escape="!saving" :show-close="!saving" :before-close="beforeDialogClose"><el-form label-width="100px"><el-form-item label="Provider" required><el-select v-model="form.providerId" style="width:100%"><el-option v-for="provider in providers" :key="provider.id" :label="provider.name" :value="provider.id" /></el-select></el-form-item><el-form-item label="名称" required><el-input v-model="form.name" maxlength="128" /></el-form-item><el-form-item label="编码" required><el-input v-model="form.code" maxlength="64" /></el-form-item><el-form-item label="媒体类型"><el-radio-group v-model="form.mediaType"><el-radio-button label="IMAGE">生图</el-radio-button><el-radio-button label="VIDEO">视频</el-radio-button></el-radio-group></el-form-item><el-form-item label="价格(分)"><el-input-number v-model="form.priceFen" :min="0" :step="100" /></el-form-item><el-form-item label="最大提示词"><el-input-number v-model="form.maxPromptLength" :min="1" :step="100" /></el-form-item><el-form-item label="状态"><el-select v-model="form.status"><el-option label="启用" value="ENABLED" /><el-option label="停用" value="DISABLED" /></el-select></el-form-item><el-form-item label="默认参数 JSON"><el-input v-model="form.defaultParamsJson" type="textarea" :rows="3"  :disabled="saving" /><el-button link type="danger" :disabled="saving" @click="clearJsonField('defaultParamsJson')">清空</el-button></el-form-item><el-form-item label="额外配置 JSON"><el-input v-model="form.extraConfigJson" type="textarea" :rows="3"  :disabled="saving" /><el-button link type="danger" :disabled="saving" @click="clearJsonField('extraConfigJson')">清空</el-button></el-form-item></el-form><div class="json-tip">编辑时已有 JSON 不会回显；未触碰的字段保持不变，填写内容会覆盖，点击“清空”会删除原配置。</div><template #footer><el-button :disabled="saving" @click="dialogVisible = false">取消</el-button><el-button type="primary" :loading="saving" :disabled="saving" @click="submit">保存</el-button></template></el-dialog>
  </div>
</template>
<style scoped>
.page{display:flex;flex-direction:column;gap:16px}.page-head{display:flex;align-items:flex-end;justify-content:space-between;gap:16px}.page-title{margin:0;font-family:var(--font-display);font-size:24px}.page-desc{margin:4px 0 0;color:var(--mute);font-size:13.5px}.table-card{overflow:hidden}.table-card :deep(.el-table::before){display:none}.json-tip{color:var(--mute);font-size:12px;line-height:1.5;margin:0 0 12px 100px}@media(max-width:700px){.page-head{align-items:flex-start;flex-direction:column}.page-title{font-size:20px}.json-tip{margin-left:0}}
</style>
