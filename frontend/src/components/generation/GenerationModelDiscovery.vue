<script setup lang="ts">
import { ref } from 'vue'
import { ElMessage } from 'element-plus'
import { fetchMyGenerationProvider, probeMyGenerationModels, saveMyGenerationModel } from '../../api/generation'
import { formatApiError } from '../../api/http'
import type { GenerationDiscoveredModel, GenerationMediaType } from '../../types/api'

const emit = defineEmits<{ saved: [] }>()
const loading = ref(false); const savingCode = ref(''); const errorMessage = ref(''); const providerId = ref<number | null>(null)
const models = ref<Array<GenerationDiscoveredModel & { name: string; mediaType: GenerationMediaType }>>([])
async function discover(): Promise<void> {
  if (loading.value) return
  loading.value = true; errorMessage.value = ''
  try {
    const provider = (await fetchMyGenerationProvider()).data.data
    if (!provider) { errorMessage.value = '请先保存 Provider'; return }
    providerId.value = provider.id
    const response = await probeMyGenerationModels()
    models.value = response.data.data.map(item => ({ ...item, name: item.displayName || item.code, mediaType: item.mediaType === 'VIDEO' ? 'VIDEO' : 'IMAGE' }))
    if (!models.value.length) ElMessage.info('上游没有返回可用模型')
  } catch (error) { errorMessage.value = formatApiError(error) } finally { loading.value = false }
}
async function saveModel(model: typeof models.value[number]): Promise<void> {
  if (savingCode.value || !providerId.value || !model.name.trim()) return
  savingCode.value = model.code; errorMessage.value = ''
  try {
    await saveMyGenerationModel({ providerId: providerId.value, code: model.code, name: model.name.trim(), mediaType: model.mediaType })
    ElMessage.success(model.name + ' 已保存'); emit('saved')
  } catch (error) { errorMessage.value = formatApiError(error) } finally { savingCode.value = '' }
}
</script>

<template>
  <section class="gen-panel">
    <header class="panel-head"><div><h3>探测模型</h3><p>从当前 Provider 的 /models 接口读取模型，你可以修改展示名称和媒体类型。</p></div><el-button type="primary" plain :loading="loading" @click="discover">探测模型</el-button></header>
    <el-alert v-if="errorMessage" :title="errorMessage" type="error" show-icon :closable="false" />
    <el-empty v-if="!models.length && !loading" description="保存 Provider 后点击探测模型" />
    <div v-for="model in models" :key="model.code" class="model-row">
      <div class="model-code"><strong>{{ model.code }}</strong><span>上游名称：{{ model.displayName || model.code }}</span></div>
      <el-input v-model="model.name" maxlength="128" placeholder="展示名称" />
      <el-select v-model="model.mediaType" style="width:110px"><el-option label="生图" value="IMAGE" /><el-option label="视频" value="VIDEO" /></el-select>
      <el-button type="primary" :loading="savingCode === model.code" :disabled="savingCode !== ''" @click="saveModel(model)">保存</el-button>
    </div>
  </section>
</template>

<style scoped>
.gen-panel{padding:18px 20px;border-radius:18px;background:var(--surface);border:1px solid var(--line)}.panel-head{display:flex;align-items:flex-start;justify-content:space-between;gap:12px;margin-bottom:12px}.panel-head h3{margin:0 0 6px}.panel-head p{margin:0;color:var(--mute);font-size:13px;line-height:1.5}.model-row{display:grid;grid-template-columns:minmax(130px,1fr) minmax(130px,1fr) 110px 76px;gap:8px;align-items:center;padding:10px 0;border-top:1px solid var(--line)}.model-code{display:flex;flex-direction:column;gap:4px;min-width:0}.model-code strong{overflow:hidden;text-overflow:ellipsis;white-space:nowrap}.model-code span{color:var(--mute);font-size:12px}@media(max-width:680px){.model-row{grid-template-columns:1fr 1fr}.model-code{grid-column:1 / -1}}
</style>
