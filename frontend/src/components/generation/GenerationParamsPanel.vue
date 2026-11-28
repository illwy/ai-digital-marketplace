<script setup lang="ts">
import { computed, shallowRef } from 'vue'
import { Setting } from '@element-plus/icons-vue'
import {
  BACKGROUND_OPTIONS,
  IMAGE_ASPECT_OPTIONS,
  IMAGE_COUNT_OPTIONS,
  IMAGE_RESOLUTION_OPTIONS,
  OPENAI_IMAGE_SIZE_OPTIONS,
  OPENAI_QUALITY_OPTIONS,
  OUTPUT_FORMAT_OPTIONS,
  VIDEO_ASPECT_OPTIONS,
  VIDEO_DURATION_OPTIONS,
  VIDEO_RESOLUTION_OPTIONS,
  isOpenAiSub2Model,
  type StudioParamsState,
} from '../../composables/generationStudioParams'
import type { GenerationAdapterCode } from '../../types/api'
import type { GenerationMediaType } from '../../composables/useGenerationModels'

const props = defineProps<{
  mediaType: GenerationMediaType
  adapterCode?: GenerationAdapterCode | null
  sub2Platform?: 'openai' | 'grok' | null
}>()

const state = defineModel<StudioParamsState>({ required: true })

const showAdvanced = shallowRef(false)

const isOpenAiImage = computed(
  () => props.mediaType === 'IMAGE' && isOpenAiSub2Model(props.adapterCode, props.sub2Platform),
)

const aspectOptions = computed(() => {
  if (props.mediaType === 'VIDEO') {
    return VIDEO_ASPECT_OPTIONS
  }
  return isOpenAiImage.value ? OPENAI_IMAGE_SIZE_OPTIONS : IMAGE_ASPECT_OPTIONS
})

const currentAspectValue = computed(() =>
  isOpenAiImage.value ? state.value.size : state.value.aspectRatio,
)

function selectAspect(value: string): void {
  if (isOpenAiImage.value) {
    state.value = { ...state.value, size: value }
  } else {
    state.value = { ...state.value, aspectRatio: value }
  }
}

function updateField<K extends keyof StudioParamsState>(key: K, value: StudioParamsState[K]): void {
  state.value = { ...state.value, [key]: value }
}

function ratioGlyphStyle(ratioW: number, ratioH: number): Record<string, string> {
  const max = Math.max(ratioW, ratioH)
  const w = Math.max(10, Math.round((ratioW / max) * 18))
  const h = Math.max(10, Math.round((ratioH / max) * 18))
  return {
    width: `${w}px`,
    height: `${h}px`,
  }
}
</script>

<template>
  <div class="params-panel">
    <div class="param-block">
      <div class="param-label-row">
        <span class="param-label">{{ isOpenAiImage ? '输出尺寸' : '画幅比例' }}</span>
        <span class="param-current font-mono">{{ currentAspectValue }}</span>
      </div>
      <div class="aspect-grid">
        <button
          v-for="item in aspectOptions"
          :key="item.value"
          type="button"
          class="aspect-chip"
          :class="{ 'is-active': currentAspectValue === item.value }"
          :title="item.hint"
          @click="selectAspect(item.value)"
        >
          <span class="aspect-glyph" :style="ratioGlyphStyle(item.ratioW, item.ratioH)" aria-hidden="true"></span>
          <span class="aspect-text">{{ item.label }}</span>
        </button>
      </div>
    </div>

    <template v-if="mediaType === 'VIDEO'">
      <div class="param-row-split">
        <div class="param-block">
          <span class="param-label">清晰度</span>
          <div class="pill-group">
            <button
              v-for="opt in VIDEO_RESOLUTION_OPTIONS"
              :key="opt.value"
              type="button"
              class="pill-btn"
              :class="{ 'is-active': state.resolution === opt.value }"
              @click="updateField('resolution', opt.value)"
            >
              {{ opt.label }}
            </button>
          </div>
        </div>

        <div class="param-block">
          <span class="param-label">视频时长</span>
          <div class="pill-group">
            <button
              v-for="sec in VIDEO_DURATION_OPTIONS"
              :key="sec"
              type="button"
              class="pill-btn"
              :class="{ 'is-active': state.duration === sec }"
              @click="updateField('duration', sec)"
            >
              {{ sec }}s
            </button>
          </div>
        </div>
      </div>
    </template>

    <template v-else-if="isOpenAiImage">
      <div class="param-row-split">
        <div class="param-block">
          <span class="param-label">画质档位</span>
          <div class="pill-group">
            <button
              v-for="opt in OPENAI_QUALITY_OPTIONS"
              :key="opt.value"
              type="button"
              class="pill-btn"
              :class="{ 'is-active': state.quality === opt.value }"
              @click="updateField('quality', opt.value)"
            >
              {{ opt.label }}
            </button>
          </div>
        </div>

        <div class="param-block">
          <span class="param-label">生成张数</span>
          <div class="pill-group">
            <button
              v-for="count in IMAGE_COUNT_OPTIONS"
              :key="count"
              type="button"
              class="pill-btn"
              :class="{ 'is-active': state.n === count }"
              @click="updateField('n', count)"
            >
              {{ count }}
            </button>
          </div>
        </div>
      </div>
    </template>

    <template v-else>
      <div class="param-row-split">
        <div class="param-block">
          <span class="param-label">分辨率</span>
          <div class="pill-group">
            <button
              v-for="opt in IMAGE_RESOLUTION_OPTIONS"
              :key="opt.value"
              type="button"
              class="pill-btn"
              :class="{ 'is-active': state.resolution === opt.value }"
              @click="updateField('resolution', opt.value)"
            >
              {{ opt.label }}
            </button>
          </div>
        </div>

        <div class="param-block">
          <span class="param-label">生成张数</span>
          <div class="pill-group">
            <button
              v-for="count in IMAGE_COUNT_OPTIONS"
              :key="count"
              type="button"
              class="pill-btn"
              :class="{ 'is-active': state.n === count }"
              @click="updateField('n', count)"
            >
              {{ count }}
            </button>
          </div>
        </div>
      </div>
    </template>

    <div class="advanced-wrap">
      <button type="button" class="advanced-toggle" @click="showAdvanced = !showAdvanced">
        <el-icon><Setting /></el-icon>
        <span>{{ showAdvanced ? '收起高级参数' : '高级参数（格式 / 风格 / Seed）' }}</span>
      </button>

      <div v-if="showAdvanced" class="advanced-grid">
        <template v-if="isOpenAiImage">
          <div class="adv-field">
            <span class="adv-label">输出格式</span>
            <el-select
              :model-value="state.outputFormat"
              size="small"
              style="width: 100%"
              @update:model-value="(val: string) => updateField('outputFormat', val)"
            >
              <el-option v-for="opt in OUTPUT_FORMAT_OPTIONS" :key="opt.value" :label="opt.label" :value="opt.value" />
            </el-select>
          </div>
          <div class="adv-field">
            <span class="adv-label">背景模式</span>
            <el-select
              :model-value="state.background"
              size="small"
              style="width: 100%"
              @update:model-value="(val: string) => updateField('background', val)"
            >
              <el-option v-for="opt in BACKGROUND_OPTIONS" :key="opt.value" :label="opt.label" :value="opt.value" />
            </el-select>
          </div>
        </template>

        <div v-if="mediaType === 'IMAGE'" class="adv-field">
          <span class="adv-label">风格提示（可选）</span>
          <el-input
            :model-value="state.style"
            size="small"
            placeholder="如 vivid / natural"
            @update:model-value="(val: string) => updateField('style', val)"
          />
        </div>

        <div class="adv-field">
          <span class="adv-label">随机种子 Seed</span>
          <el-input
            :model-value="state.seed"
            size="small"
            placeholder="留空则随机"
            @update:model-value="(val: string) => updateField('seed', val)"
          />
        </div>
      </div>
    </div>
  </div>
</template>

<style scoped>
.params-panel {
  display: flex;
  flex-direction: column;
  gap: 12px;
  padding: 12px 14px;
  border-radius: 14px;
  background: rgba(255, 255, 255, 0.7);
  border: 1px solid var(--line);
}

.param-block {
  display: flex;
  flex-direction: column;
  gap: 7px;
  min-inline-size: 0;
}

.param-label-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.param-label {
  font-size: 12px;
  font-weight: 600;
  color: var(--ink-soft);
}

.param-current {
  font-size: 11px;
  color: var(--gold-soft);
  background: rgba(18, 179, 154, 0.12);
  padding: 1px 8px;
  border-radius: 999px;
}

.aspect-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(66px, 1fr));
  gap: 6px;
}

.aspect-chip {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 5px;
  padding: 8px 4px;
  border-radius: 10px;
  border: 1px solid var(--line);
  background: rgba(255, 255, 255, 0.9);
  color: var(--ink-soft);
  cursor: pointer;
  transition: border-color 0.2s ease, background-color 0.2s ease, color 0.2s ease;
}

.aspect-chip:hover {
  border-color: rgba(18, 179, 154, 0.45);
}

.aspect-chip.is-active {
  border-color: var(--gold);
  background: rgba(18, 179, 154, 0.12);
  color: var(--gold-soft);
  font-weight: 600;
}

.aspect-glyph {
  border: 1.5px solid currentColor;
  border-radius: 3px;
  opacity: 0.85;
}

.aspect-text {
  font-size: 11px;
  line-height: 1.1;
  white-space: nowrap;
}

.param-row-split {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
}

.pill-group {
  display: flex;
  flex-wrap: wrap;
  gap: 5px;
}

.pill-btn {
  padding: 5px 10px;
  border-radius: 999px;
  border: 1px solid var(--line);
  background: rgba(255, 255, 255, 0.9);
  color: var(--ink-soft);
  font-size: 12px;
  cursor: pointer;
  transition: all 0.18s ease;
}

.pill-btn:hover {
  border-color: rgba(18, 179, 154, 0.45);
}

.pill-btn.is-active {
  border-color: transparent;
  background: var(--grad-primary);
  color: var(--on-accent);
  font-weight: 600;
  box-shadow: 0 4px 12px rgba(18, 179, 154, 0.24);
}

.advanced-wrap {
  border-top: 1px solid var(--line);
  padding-top: 8px;
}

.advanced-toggle {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 2px 0;
  border: none;
  background: transparent;
  color: var(--mute);
  font-size: 12px;
  cursor: pointer;
}

.advanced-toggle:hover {
  color: var(--ink);
}

.advanced-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px;
  margin-top: 8px;
}

.adv-field {
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.adv-label {
  font-size: 11px;
  color: var(--mute);
}

@media (max-width: 520px) {
  .param-row-split,
  .advanced-grid {
    grid-template-columns: 1fr;
  }
}
</style>
