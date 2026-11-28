<script setup lang="ts">
import { computed, onMounted, shallowRef } from 'vue'
import { Setting } from '@element-plus/icons-vue'
import { motion } from 'motion-v'
import GenerationLightbox from '../../components/generation/GenerationLightbox.vue'
import GenerationSettingsDrawer from '../../components/generation/GenerationSettingsDrawer.vue'
import GenerationTaskForm, {
  type StudioReferenceInjection,
  type StudioReuseDraft,
} from '../../components/generation/GenerationTaskForm.vue'
import GenerationTaskList from '../../components/generation/GenerationTaskList.vue'
import { isGenerationTaskTerminal } from '../../composables/generationTaskStatus'
import type { GenerationMediaType } from '../../composables/useGenerationModels'
import { useGenerationTaskBoard } from '../../composables/useGenerationTaskBoard'
import type { GenerationTaskView, UserGenerationProviderView } from '../../types/api'

const {
  tasks,
  loading,
  errorMessage,
  page,
  total,
  mediaTypeFilter,
  statusFilter,
  load,
  changePage,
  applyFilters,
  cancel,
  prependCreated,
} = useGenerationTaskBoard()

const modelsRefreshKey = shallowRef(0)
const settingsOpen = shallowRef(false)
const hasOwnProviderKey = shallowRef(false)
const previewTask = shallowRef<GenerationTaskView | null>(null)
const reuseDraft = shallowRef<StudioReuseDraft | null>(null)
const referenceInjection = shallowRef<StudioReferenceInjection | null>(null)
let actionSeq = 0

const activeCount = computed(
  () => tasks.value.filter((item) => !isGenerationTaskTerminal(item.status)).length,
)

function refreshGenerationModels(): void {
  modelsRefreshKey.value += 1
}

function handleProviderLoaded(provider: UserGenerationProviderView | null): void {
  hasOwnProviderKey.value = Boolean(provider?.credentialConfigured)
}

function handleUseAsReference(url: string, targetMedia: GenerationMediaType): void {
  referenceInjection.value = { seq: ++actionSeq, url, targetMedia }
}

function handleReuseParams(task: GenerationTaskView): void {
  reuseDraft.value = { seq: ++actionSeq, task }
}

onMounted(() => {
  void load()
})
</script>

<template>
  <motion.div
    class="studio-page"
    :initial="{ opacity: 0, y: 16 }"
    :animate="{ opacity: 1, y: 0 }"
    :transition="{ duration: 0.4, ease: [0.22, 1, 0.36, 1] }"
  >
    <header class="studio-hero glass-panel">
      <div class="hero-left">
        <div class="hero-eyebrow">
          <span class="eyebrow-dot" :class="{ 'is-busy': activeCount > 0 }"></span>
          <span>{{ activeCount > 0 ? activeCount + ' 个任务生成中' : 'AI 创作工作台' }}</span>
        </div>
        <h2 class="studio-title font-display">生图 / <span class="grad-text">视频工作台</span></h2>
        <p class="studio-subtitle">
          支持文生图、图像编辑（/images/edits）、Grok 视频与参考图直传。第一期只记账报价，不扣商城钱包。
        </p>
      </div>

      <div class="hero-actions">
        <button type="button" class="channel-btn" @click="settingsOpen = true">
          <el-icon><Setting /></el-icon>
          <span>自带渠道与模型</span>
          <span class="channel-dot" :class="{ 'is-ready': hasOwnProviderKey }"></span>
        </button>
      </div>
    </header>

    <p v-if="errorMessage" class="studio-error">{{ errorMessage }}</p>

    <div class="studio-workspace">
      <GenerationTaskForm
        :models-refresh-key="modelsRefreshKey"
        :reuse-draft="reuseDraft"
        :reference-injection="referenceInjection"
        @created="prependCreated"
        @open-settings="settingsOpen = true"
      />

      <GenerationTaskList
        :tasks="tasks"
        :loading="loading"
        :page="page"
        :total="total"
        :media-type-filter="mediaTypeFilter"
        :status-filter="statusFilter"
        @page-change="changePage"
        @filter-change="applyFilters"
        @cancel="cancel"
        @refresh="() => load()"
        @preview="(task) => { previewTask = task }"
        @use-as-reference="handleUseAsReference"
        @reuse-params="handleReuseParams"
      />
    </div>

    <GenerationLightbox
      :task="previewTask"
      @close="previewTask = null"
      @use-as-reference="handleUseAsReference"
      @reuse-params="handleReuseParams"
    />

    <GenerationSettingsDrawer
      v-model="settingsOpen"
      :models-refresh-key="modelsRefreshKey"
      @saved="refreshGenerationModels"
      @provider-loaded="handleProviderLoaded"
    />
  </motion.div>
</template>

<style scoped>
.studio-page {
  display: flex;
  flex-direction: column;
  gap: 18px;
}

.studio-hero {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 14px 20px;
  padding: 18px 22px;
  border-radius: 20px;
  background: rgba(255, 255, 255, 0.82);
  border: 1px solid var(--line);
}

.hero-left {
  display: flex;
  flex-direction: column;
  gap: 6px;
  min-inline-size: 0;
}

.hero-eyebrow {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  font-size: 12px;
  font-weight: 600;
  color: var(--gold-soft);
}

.eyebrow-dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: var(--gold);
}

.eyebrow-dot.is-busy {
  background: var(--coral);
  box-shadow: 0 0 10px rgba(255, 93, 74, 0.65);
}

.studio-title {
  margin: 0;
  font-size: clamp(22px, 2.8vw, 28px);
  font-weight: 800;
  line-height: 1.2;
}

.studio-subtitle {
  margin: 0;
  font-size: 13px;
  color: var(--mute);
  line-height: 1.5;
}

.channel-btn {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  padding: 10px 16px;
  border-radius: 999px;
  border: 1px solid var(--line-strong);
  background: #ffffff;
  color: var(--ink);
  font-size: 13px;
  font-weight: 600;
  cursor: pointer;
  transition: border-color 0.2s ease, box-shadow 0.2s ease, transform 0.18s ease;
}

.channel-btn:hover {
  border-color: var(--gold);
  box-shadow: 0 6px 18px rgba(18, 179, 154, 0.16);
  transform: translateY(-1px);
}

.channel-dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: var(--line-strong);
}

.channel-dot.is-ready {
  background: var(--green);
  box-shadow: 0 0 8px rgba(22, 163, 74, 0.55);
}

.studio-error {
  margin: 0;
  padding: 10px 14px;
  border-radius: 12px;
  background: rgba(225, 29, 72, 0.08);
  color: var(--red);
  font-size: 13px;
}

.studio-workspace {
  display: grid;
  grid-template-columns: minmax(340px, 405px) minmax(0, 1fr);
  gap: 20px;
  align-items: start;
}

@media (max-width: 1040px) {
  .studio-workspace {
    grid-template-columns: 1fr;
  }
}

@media (prefers-reduced-motion: reduce) {
  .channel-btn {
    transition: none;
  }
}
</style>
