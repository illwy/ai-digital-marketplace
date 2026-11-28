<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { fetchMyGenerationProvider, saveMyGenerationProvider } from '../../api/generation'
import { formatApiError } from '../../api/http'
import type { GenerationAuthType, UserGenerationProviderView } from '../../types/api'

const emit = defineEmits<{
  saved: [provider: UserGenerationProviderView]
  loaded: [provider: UserGenerationProviderView | null]
}>()
const loading = ref(false)
const saving = ref(false)
const errorMessage = ref('')
const provider = ref<UserGenerationProviderView | null>(null)
const form = reactive({
  name: '我的 Sub2API', baseUrl: '', apiKey: '', authType: 'BEARER' as GenerationAuthType,
  authHeaderName: '', authQueryName: '', adapterCode: 'SUB2API_MEDIA' as 'SUB2API_MEDIA', sub2Platform: 'openai' as 'openai' | 'grok',
})

function applyProvider(next: UserGenerationProviderView | null): void {
  provider.value = next
  if (!next) return
  form.name = next.name; form.baseUrl = next.baseUrl; form.authType = next.authType
  form.authHeaderName = next.authHeaderName ?? ''; form.authQueryName = next.authQueryName ?? ''
  form.adapterCode = 'SUB2API_MEDIA'; form.sub2Platform = next.sub2Platform ?? 'openai'; form.apiKey = ''
}
async function load(): Promise<void> {
  loading.value = true; errorMessage.value = ''
  try {
    const next = (await fetchMyGenerationProvider()).data.data
    applyProvider(next)
    emit('loaded', next)
  } catch (error) { errorMessage.value = formatApiError(error) } finally { loading.value = false }
}
async function save(): Promise<void> {
  if (saving.value) return
  if (!form.name.trim() || !form.baseUrl.trim()) { errorMessage.value = '请填写 Provider 名称和 Base URL'; return }
  saving.value = true; errorMessage.value = ''
  try {
    const response = await saveMyGenerationProvider({
      name: form.name.trim(), baseUrl: form.baseUrl.trim(), apiKey: form.apiKey || undefined,
      authType: form.authType, authHeaderName: form.authHeaderName.trim() || undefined,
      authQueryName: form.authQueryName.trim() || undefined, adapterCode: form.adapterCode, platform: form.sub2Platform,
    })
    applyProvider(response.data.data); ElMessage.success('Provider 已保存，可以开始探测模型'); emit('saved', response.data.data)
  } catch (error) { errorMessage.value = formatApiError(error) } finally { saving.value = false }
}
onMounted(() => { void load() })
</script>

<template>
  <section class="gen-panel">
    <header class="panel-head"><div><h3>我的 Provider</h3><p>使用你自己的上游地址和 API Key，本站不参与计费。</p></div><el-tag v-if="provider?.credentialConfigured" type="success">密钥已保存</el-tag></header>
    <el-alert v-if="errorMessage" :title="errorMessage" type="error" show-icon :closable="false" />
    <el-form v-loading="loading" label-position="top" @submit.prevent="save">
      <el-form-item label="名称" required><el-input v-model="form.name" maxlength="128" placeholder="例如 我的 GPT Image" /></el-form-item>
      <el-form-item label="Provider 类型"><el-select v-model="form.adapterCode" disabled style="width:100%"><el-option label="Sub2API 媒体协议" value="SUB2API_MEDIA" /></el-select></el-form-item>
      <el-form-item label="平台"><el-radio-group v-model="form.sub2Platform"><el-radio-button value="openai">OpenAI / GPT Image</el-radio-button><el-radio-button value="grok">Grok</el-radio-button></el-radio-group></el-form-item>
      <el-form-item label="Base URL" required><el-input v-model="form.baseUrl" maxlength="512" placeholder="https://your-gateway.example/v1" /></el-form-item>
      <el-form-item label="认证方式"><el-select v-model="form.authType" disabled style="width:100%"><el-option label="Bearer" value="BEARER" /></el-select></el-form-item>
      <el-form-item label="API Key"><el-input v-model="form.apiKey" type="password" show-password autocomplete="new-password" maxlength="2048" :placeholder="provider?.credentialConfigured ? '已保存，留空表示保持不变' : '填写你的 API Key'" /></el-form-item>
      <p class="hint">密钥只提交到服务端并加密保存，页面不会回填或回显。</p>
      <el-button type="primary" native-type="submit" :loading="saving" :disabled="loading">保存 Provider</el-button>
    </el-form>
  </section>
</template>

<style scoped>
.gen-panel{padding:18px 20px;border-radius:18px;background:var(--surface);border:1px solid var(--line)}.panel-head{display:flex;align-items:flex-start;justify-content:space-between;gap:12px;margin-bottom:12px}.panel-head h3{margin:0 0 6px}.panel-head p,.hint{margin:0;color:var(--mute);font-size:13px;line-height:1.5}.hint{margin:-4px 0 12px}
</style>
