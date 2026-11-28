<script setup lang="ts">
import { computed, nextTick, shallowRef, watch } from 'vue'
import { MagicStick, Picture, Setting, VideoCamera } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import { createGenerationTask } from '../../api/generation'
import { formatApiError, newIdempotencyKey } from '../../api/http'
import { createGenerationIdempotencyState } from '../../composables/generationTaskIntent'
import {
  buildTaskExtraParams,
  createDefaultStudioParams,
  parseTaskParams,
  type StudioParamsState,
} from '../../composables/generationStudioParams'
import { useGenerationModels, type GenerationMediaType } from '../../composables/useGenerationModels'
import { formatFen } from '../../utils/money'
import type { GenerationTaskView } from '../../types/api'
import GenerationParamsPanel from './GenerationParamsPanel.vue'
import GenerationReferencePicker from './GenerationReferencePicker.vue'

export interface StudioReuseDraft {
  seq: number
  task: GenerationTaskView
}

export interface StudioReferenceInjection {
  seq: number
  url: string
  targetMedia: GenerationMediaType
}

const props = withDefaults(
  defineProps<{
    modelsRefreshKey?: number
    reuseDraft?: StudioReuseDraft | null
    referenceInjection?: StudioReferenceInjection | null
  }>(),
  {
    modelsRefreshKey: 0,
    reuseDraft: null,
    referenceInjection: null,
  },
)

const emit = defineEmits<{
  created: [task: GenerationTaskView]
  openSettings: []
}>()

const mediaType = shallowRef<GenerationMediaType>('IMAGE')
const prompt = shallowRef('')
const negativePrompt = shallowRef('')
const showNegative = shallowRef(false)
const paramsState = shallowRef<StudioParamsState>(createDefaultStudioParams())
const submitting = shallowRef(false)
const submitError = shallowRef('')
const idempotency = createGenerationIdempotencyState(newIdempotencyKey)

const {
  models,
  modelId,
  loading: loadingModels,
  errorMessage: modelsError,
  selectedModel,
  promptLimit,
  loadModels,
} = useGenerationModels(mediaType)

watch(
  () => props.modelsRefreshKey,
  () => {
    void loadModels()
  },
)

watch(
  () => props.reuseDraft,
  async (draft) => {
    if (!draft) return
    const targetType: GenerationMediaType = draft.task.mediaType === 'VIDEO' ? 'VIDEO' : 'IMAGE'
    const typeChanged = mediaType.value !== targetType
    mediaType.value = targetType
    prompt.value = draft.task.prompt ?? ''
    negativePrompt.value = draft.task.negativePrompt ?? ''
    showNegative.value = Boolean(draft.task.negativePrompt)
    paramsState.value = parseTaskParams(draft.task.paramsJson)
    if (typeChanged) {
      await nextTick()
    }
    if (models.value.some((m) => m.id === draft.task.modelId)) {
      modelId.value = draft.task.modelId
    }
    ElMessage.success('已回填该任务参数')
  },
)

watch(
  () => props.referenceInjection,
  (injection) => {
    if (!injection) return
    if (mediaType.value !== injection.targetMedia) {
      mediaType.value = injection.targetMedia
    }
    const existing = paramsState.value.referenceImages
    if (existing.includes(injection.url)) {
      ElMessage.info('该图片已在参考图队列中')
      return
    }
    if (existing.length >= 4) {
      ElMessage.warning('参考图最多 4 张，已替换为首张')
      paramsState.value = {
        ...paramsState.value,
        referenceImages: [injection.url, ...existing.slice(1, 4)],
      }
      return
    }
    paramsState.value = {
      ...paramsState.value,
      referenceImages: [...existing, injection.url],
    }
    ElMessage.success(injection.targetMedia === 'VIDEO' ? '已设为视频参考图' : '已设为图生图参考图')
  },
)

watch(models, (next) => {
  if (props.reuseDraft && next.some((m) => m.id === props.reuseDraft?.task.modelId)) {
    modelId.value = props.reuseDraft.task.modelId
  }
})

const errorMessage = computed(() => submitError.value || modelsError.value)

const submitLabel = computed(() => {
  if (submitting.value) return '正在提交队列…'
  if (mediaType.value === 'VIDEO') {
    return paramsState.value.referenceImages.length ? '开始图生视频' : '开始生成视频'
  }
  return paramsState.value.referenceImages.length ? '开始图像编辑' : '立即生成图片'
})

function platformBadgeText(adapterCode?: string | null, sub2Platform?: string | null): string {
  if (adapterCode === 'SUB2API_MEDIA') {
    if (sub2Platform === 'openai') return 'OpenAI'
    if (sub2Platform === 'grok') return 'Grok'
    return 'Sub2API'
  }
  return '通用'
}

async function submit(): Promise<void> {
  if (submitting.value || idempotency.isBusy()) {
    return
  }
  if (!modelId.value) {
    submitError.value = '请选择可用模型'
    return
  }
  const trimmedPrompt = prompt.value.trim()
  if (!trimmedPrompt) {
    submitError.value = '请输入创作提示词'
    return
  }
  if (paramsState.value.seed.trim() && !Number.isFinite(Number(paramsState.value.seed.trim()))) {
    submitError.value = 'Seed 必须是有效数字'
    return
  }

  const extraParams = buildTaskExtraParams(paramsState.value, mediaType.value, {
    adapterCode: selectedModel.value?.adapterCode,
    sub2Platform: selectedModel.value?.sub2Platform,
  })

  const payload = {
    modelId: modelId.value,
    prompt: trimmedPrompt,
    negativePrompt: negativePrompt.value.trim() || undefined,
    extraParams,
  }
  const idempotencyKey = idempotency.beginSubmit(payload)
  if (!idempotencyKey) {
    return
  }
  submitting.value = true
  submitError.value = ''
  try {
    const { data } = await createGenerationTask(payload, idempotencyKey)
    idempotency.endSubmit(true)
    emit('created', data.data)
    prompt.value = ''
    negativePrompt.value = ''
    ElMessage.success('任务已入队，正在后台调度')
  } catch (error) {
    idempotency.endSubmit(false)
    submitError.value = formatApiError(error)
  } finally {
    submitting.value = false
  }
}
</script>

<template>
  <section class="studio-dock glass-panel">
    <div class="mode-switch" role="tablist" aria-label="创作模式">
      <button
        type="button"
        role="tab"
        :aria-selected="mediaType === 'IMAGE'"
        class="mode-tab"
        :class="{ 'is-active': mediaType === 'IMAGE' }"
        @click="mediaType = 'IMAGE'"
      >
        <el-icon><Picture /></el-icon>
        <span>图片创作</span>
      </button>
      <button
        type="button"
        role="tab"
        :aria-selected="mediaType === 'VIDEO'"
        class="mode-tab"
        :class="{ 'is-active': mediaType === 'VIDEO' }"
        @click="mediaType = 'VIDEO'"
      >
        <el-icon><VideoCamera /></el-icon>
        <span>视频创作</span>
      </button>
    </div>

    <p v-if="errorMessage" class="dock-error">{{ errorMessage }}</p>

    <form class="dock-form" @submit.prevent="submit">
      <div class="dock-section">
        <div class="section-head">
          <span class="section-label">选择模型</span>
          <button type="button" class="section-link" @click="emit('openSettings')">
            <el-icon><Setting /></el-icon>
            渠道设置
          </button>
        </div>

        <el-select
          v-model="modelId"
          :loading="loadingModels"
          placeholder="选择可用模型"
          style="width: 100%"
        >
          <el-option
            v-for="item in models"
            :key="item.id"
            :label="item.name"
            :value="item.id"
          >
            <div class="model-opt">
              <span class="model-opt-name">{{ item.name }}</span>
              <span class="model-opt-tags">
                <span class="tag-chip">{{ platformBadgeText(item.adapterCode, item.sub2Platform) }}</span>
                <span class="tag-chip tag-chip--scope">{{ item.scope === 'USER' ? '自有' : '平台' }}</span>
                <span class="model-opt-price font-mono">{{ item.priceFen > 0 ? formatFen(item.priceFen) : '免费' }}</span>
              </span>
            </div>
          </el-option>
        </el-select>

        <div v-if="selectedModel" class="selected-model-meta">
          <span class="tag-chip">{{ platformBadgeText(selectedModel.adapterCode, selectedModel.sub2Platform) }}</span>
          <span class="tag-chip tag-chip--scope">{{ selectedModel.providerName }}</span>
          <span class="meta-quote font-mono">
            {{ selectedModel.priceFen > 0 ? '参考报价 ' + formatFen(selectedModel.priceFen) : '自有通道免费' }}
          </span>
        </div>

        <div v-if="!loadingModels && !models.length" class="empty-model-box">
          <span>暂无可用的{{ mediaType === 'VIDEO' ? '视频' : '图片' }}模型</span>
          <el-button size="small" type="primary" plain @click="emit('openSettings')">
            配置自有 Sub2API 渠道
          </el-button>
        </div>
      </div>

      <div class="dock-section">
        <div class="section-head">
          <span class="section-label">创作提示词</span>
          <span class="char-count font-mono">{{ prompt.length }} / {{ promptLimit }}</span>
        </div>
        <el-input
          v-model="prompt"
          type="textarea"
          :rows="4"
          :maxlength="promptLimit"
          resize="vertical"
          :placeholder="mediaType === 'VIDEO'
            ? '描述画面主体、镜头运动、光影氛围…（Ctrl/Cmd + Enter 提交）'
            : '描述主体、风格、构图与细节…（Ctrl/Cmd + Enter 提交）'"
          @keydown.ctrl.enter.prevent="submit"
          @keydown.meta.enter.prevent="submit"
        />
        <div class="neg-row">
          <button type="button" class="neg-toggle" @click="showNegative = !showNegative">
            {{ showNegative ? '收起反向提示词' : '+ 反向提示词（可选）' }}
          </button>
        </div>
        <el-input
          v-if="showNegative"
          v-model="negativePrompt"
          type="textarea"
          :rows="2"
          maxlength="4000"
          placeholder="输入希望画面避免出现的元素，如 blurry, low quality, watermark"
        />
      </div>

      <GenerationReferencePicker v-model="paramsState.referenceImages" :media-type="mediaType" />

      <GenerationParamsPanel
        v-model="paramsState"
        :media-type="mediaType"
        :adapter-code="selectedModel?.adapterCode"
        :sub2-platform="selectedModel?.sub2Platform"
      />

      <button
        type="submit"
        class="dock-submit-btn"
        :disabled="submitting || !models.length || loadingModels"
      >
        <el-icon><MagicStick /></el-icon>
        <span>{{ submitLabel }}</span>
      </button>
    </form>
  </section>
</template>

<style scoped>
.studio-dock {
  display: flex;
  flex-direction: column;
  gap: 14px;
  padding: 16px;
  border-radius: 20px;
  background: rgba(255, 255, 255, 0.86);
  border: 1px solid var(--line);
  box-shadow: 0 14px 40px rgba(20, 40, 38, 0.06);
  position: sticky;
  top: 86px;
  max-height: calc(100dvh - 104px);
  overflow-y: auto;
  scrollbar-gutter: stable;
  overscroll-behavior: contain;
}

.mode-switch {
  display: grid;
  grid-template-columns: repeat(2, 1fr);
  gap: 6px;
  padding: 4px;
  border-radius: 14px;
  background: var(--bg);
  border: 1px solid var(--line);
}

.mode-tab {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 7px;
  padding: 9px 12px;
  border: none;
  border-radius: 10px;
  background: transparent;
  color: var(--mute);
  font-size: 14px;
  font-weight: 600;
  cursor: pointer;
  transition: all 0.2s var(--ease-out);
}

.mode-tab:hover {
  color: var(--ink);
}

.mode-tab.is-active {
  background: #ffffff;
  color: var(--gold-soft);
  box-shadow: 0 4px 14px rgba(18, 179, 154, 0.16), inset 0 0 0 1px rgba(18, 179, 154, 0.3);
}

.dock-error {
  margin: 0;
  padding: 8px 12px;
  border-radius: 10px;
  background: rgba(225, 29, 72, 0.08);
  color: var(--red);
  font-size: 13px;
}

.dock-form {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.dock-section {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.section-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.section-label {
  font-size: 13px;
  font-weight: 600;
  color: var(--ink);
}

.section-link {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 0;
  border: none;
  background: transparent;
  color: var(--azure-soft);
  font-size: 12px;
  cursor: pointer;
}

.section-link:hover {
  color: var(--gold-soft);
}

.char-count {
  font-size: 11px;
  color: var(--mute);
}

.selected-model-meta {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
}

.model-opt {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  width: 100%;
}

.model-opt-name {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.model-opt-tags {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  flex-shrink: 0;
}

.tag-chip {
  padding: 1px 7px;
  border-radius: 999px;
  background: rgba(47, 143, 219, 0.12);
  color: var(--azure-soft);
  font-size: 11px;
  font-weight: 600;
}

.tag-chip--scope {
  background: rgba(18, 179, 154, 0.12);
  color: var(--gold-soft);
}

.model-opt-price,
.meta-quote {
  font-size: 11px;
  color: var(--mute);
  margin-inline-start: auto;
}

.empty-model-box {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 10px 12px;
  border-radius: 12px;
  background: var(--bg);
  border: 1px dashed var(--line-strong);
  font-size: 12px;
  color: var(--mute);
}

.neg-row {
  display: flex;
  justify-content: flex-end;
}

.neg-toggle {
  padding: 0;
  border: none;
  background: transparent;
  color: var(--mute);
  font-size: 12px;
  cursor: pointer;
}

.neg-toggle:hover {
  color: var(--ink);
}

.dock-submit-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 8px;
  width: 100%;
  height: 44px;
  border: none;
  border-radius: 12px;
  background: var(--grad-primary);
  color: var(--on-accent);
  font-size: 15px;
  font-weight: 700;
  cursor: pointer;
  box-shadow: var(--glow-gold);
  transition: transform 0.18s var(--ease-out), box-shadow 0.2s var(--ease-out), opacity 0.2s ease;
}

.dock-submit-btn:hover:not(:disabled) {
  transform: translateY(-1px);
  box-shadow: 0 12px 30px rgba(18, 179, 154, 0.34);
}

.dock-submit-btn:disabled {
  opacity: 0.55;
  cursor: not-allowed;
  box-shadow: none;
}

@media (max-width: 1040px) {
  .studio-dock {
    position: static;
    max-height: none;
    overflow: visible;
  }
}

@media (prefers-reduced-motion: reduce) {
  .mode-tab,
  .dock-submit-btn {
    transition: none;
  }
}
</style>
