<script setup lang="ts">
import GenerationModelDiscovery from './GenerationModelDiscovery.vue'
import GenerationProviderSettings from './GenerationProviderSettings.vue'
import type { UserGenerationProviderView } from '../../types/api'

const visible = defineModel<boolean>({ required: true })

defineProps<{
  modelsRefreshKey: number
}>()

const emit = defineEmits<{
  saved: []
  providerLoaded: [provider: UserGenerationProviderView | null]
}>()
</script>

<template>
  <el-drawer
    v-model="visible"
    title="自带渠道与模型配置"
    size="min(760px, 94vw)"
    append-to-body
    :destroy-on-close="false"
  >
    <p class="drawer-lead">
      支持配置你自己的 Sub2API 网关与 API Key，并从上游 <code>/models</code> 探测同步模型。密钥仅服务端加密存储，不在浏览器回显。
    </p>
    <div class="drawer-stack">
      <GenerationProviderSettings
        @loaded="(provider) => emit('providerLoaded', provider)"
        @saved="(provider) => { emit('providerLoaded', provider); emit('saved') }"
      />
      <GenerationModelDiscovery
        :provider-refresh-key="modelsRefreshKey"
        @saved="emit('saved')"
      />
    </div>
  </el-drawer>
</template>

<style scoped>
.drawer-lead {
  margin: 0 0 16px;
  font-size: 13px;
  line-height: 1.6;
  color: var(--mute);
}

.drawer-stack {
  display: flex;
  flex-direction: column;
  gap: 16px;
}
</style>
