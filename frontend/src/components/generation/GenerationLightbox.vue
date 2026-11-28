<script setup lang="ts">
import { computed, onMounted, onUnmounted, shallowRef, useTemplateRef, watch } from 'vue'
import { Close, CopyDocument, Download, Picture, RefreshRight, VideoCamera } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import { formatTaskParamChips } from '../../composables/generationStudioParams'
import type { GenerationMediaType } from '../../composables/useGenerationModels'
import { generationStatusLabel } from '../../utils/labels'
import { formatDateTime } from '../../utils/time'
import type { GenerationTaskView } from '../../types/api'

const props = defineProps<{
  task: GenerationTaskView | null
}>()

const emit = defineEmits<{
  close: []
  useAsReference: [url: string, targetMedia: GenerationMediaType]
  reuseParams: [task: GenerationTaskView]
}>()

const dialogRef = useTemplateRef<HTMLDialogElement>('lightboxDialog')
const activeAssetIndex = shallowRef(0)

const activeAsset = computed(() => {
  if (!props.task || !props.task.assets.length) return null
  return props.task.assets[activeAssetIndex.value] ?? props.task.assets[0] ?? null
})

const paramChips = computed(() => formatTaskParamChips(props.task?.paramsJson))

function handleBackdropFallback(event: MouseEvent): void {
  const dialog = dialogRef.value
  if (!dialog || 'closedBy' in HTMLDialogElement.prototype) return
  if (event.target !== dialog) return
  const rect = dialog.getBoundingClientRect()
  const inside =
    rect.top <= event.clientY &&
    event.clientY <= rect.top + rect.height &&
    rect.left <= event.clientX &&
    event.clientX <= rect.left + rect.width
  if (!inside) {
    dialog.close()
  }
}

function onNativeClose(): void {
  emit('close')
}

function closeModal(): void {
  dialogRef.value?.close()
}

async function copyPrompt(): Promise<void> {
  if (!props.task?.prompt) return
  try {
    await navigator.clipboard.writeText(props.task.prompt)
    ElMessage.success('已复制提示词')
  } catch {
    ElMessage.warning('浏览器未授权剪贴板访问')
  }
}

function downloadName(): string {
  const ext = props.task?.mediaType === 'VIDEO' ? 'mp4' : 'png'
  return `${props.task?.taskNo || 'generation'}.${ext}`
}

watch(
  () => props.task,
  (next) => {
    activeAssetIndex.value = 0
    const dialog = dialogRef.value
    if (!dialog) return
    if (next) {
      if (!dialog.open) {
        dialog.showModal()
      }
    } else if (dialog.open) {
      dialog.close()
    }
  },
)

onMounted(() => {
  const dialog = dialogRef.value
  if (!dialog) return
  dialog.addEventListener('click', handleBackdropFallback)
  if (props.task && !dialog.open) {
    dialog.showModal()
  }
})

onUnmounted(() => {
  dialogRef.value?.removeEventListener('click', handleBackdropFallback)
})
</script>

<template>
  <dialog
    ref="lightboxDialog"
    closedby="any"
    class="studio-lightbox"
    :aria-label="task ? task.modelName + ' 作品预览' : '生成产物预览'"
    @close="onNativeClose"
  >
    <div v-if="task" class="lightbox-shell">
      <div class="lightbox-stage">
        <template v-if="activeAsset">
          <video
            v-if="task.mediaType === 'VIDEO'"
            :key="activeAsset.url"
            :src="activeAsset.url"
            controls
            autoplay
            loop
            playsinline
            class="lightbox-media"
          />
          <img
            v-else
            :key="activeAsset.url"
            :src="activeAsset.url"
            :alt="task.prompt"
            class="lightbox-media"
          />
        </template>
        <div v-else class="lightbox-empty">暂无可预览的产物</div>

        <div v-if="task.assets.length > 1" class="lightbox-thumbs">
          <button
            v-for="(asset, idx) in task.assets"
            :key="asset.id"
            type="button"
            class="lightbox-thumb-btn"
            :class="{ 'is-active': idx === activeAssetIndex }"
            @click="activeAssetIndex = idx"
          >
            <img :src="asset.url" :alt="'产物 ' + (idx + 1)" class="lightbox-thumb-img" />
          </button>
        </div>
      </div>

      <aside class="lightbox-aside">
        <header class="lightbox-head">
          <div>
            <p class="lightbox-taskno font-mono">{{ task.taskNo }}</p>
            <h3 class="lightbox-title">{{ task.modelName }}</h3>
          </div>
          <button type="button" class="lightbox-close-btn" aria-label="关闭预览" @click="closeModal">
            <el-icon><Close /></el-icon>
          </button>
        </header>

        <div class="lightbox-meta-row">
          <span class="meta-pill">{{ task.mediaType === 'VIDEO' ? '视频' : '图片' }}</span>
          <span class="meta-pill">{{ generationStatusLabel(task.status) }}</span>
          <span v-for="chip in paramChips" :key="chip" class="meta-pill meta-pill--soft">{{ chip }}</span>
        </div>

        <div class="lightbox-prompt-box">
          <div class="prompt-box-head">
            <span>提示词</span>
            <button type="button" class="inline-copy-btn" @click="copyPrompt">
              <el-icon><CopyDocument /></el-icon>
              复制
            </button>
          </div>
          <p class="lightbox-prompt-text">{{ task.prompt }}</p>
          <p v-if="task.negativePrompt" class="lightbox-neg-text">反向：{{ task.negativePrompt }}</p>
        </div>

        <p class="lightbox-time">创建于 {{ formatDateTime(task.createdAt) }}</p>

        <div class="lightbox-actions">
          <a
            v-if="activeAsset"
            :href="activeAsset.url"
            :download="downloadName()"
            target="_blank"
            rel="noopener noreferrer"
            class="action-link-btn"
          >
            <el-icon><Download /></el-icon>
            下载原文件
          </a>

          <template v-if="activeAsset && task.mediaType === 'IMAGE'">
            <el-button plain @click="emit('useAsReference', activeAsset.url, 'IMAGE'); closeModal()">
              <el-icon><Picture /></el-icon>
              用于图生图
            </el-button>
            <el-button plain @click="emit('useAsReference', activeAsset.url, 'VIDEO'); closeModal()">
              <el-icon><VideoCamera /></el-icon>
              用于图生视频
            </el-button>
          </template>

          <el-button type="primary" @click="emit('reuseParams', task); closeModal()">
            <el-icon><RefreshRight /></el-icon>
            同参再来一次
          </el-button>
        </div>
      </aside>
    </div>
  </dialog>
</template>

<style scoped>
.studio-lightbox {
  width: min(1060px, 94vw);
  max-width: 94vw;
  max-height: 90dvh;
  padding: 0;
  border: 1px solid rgba(255, 255, 255, 0.14);
  border-radius: 20px;
  background: #ffffff;
  color: var(--ink);
  box-shadow: 0 30px 90px rgba(10, 18, 28, 0.42);
  overflow: auto;
}

.studio-lightbox:modal {
  overscroll-behavior: contain;
}

.studio-lightbox::backdrop {
  overflow: hidden;
  overscroll-behavior: contain;
  background: rgba(11, 18, 28, 0.72);
  backdrop-filter: blur(8px);
  -webkit-backdrop-filter: blur(8px);
}

.lightbox-shell {
  display: grid;
  grid-template-columns: minmax(0, 1.4fr) minmax(280px, 0.85fr);
  min-height: 520px;
}

.lightbox-stage {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 12px;
  padding: 20px;
  background: radial-gradient(circle at center, #1b2738 0%, #0d141e 100%);
  min-inline-size: 0;
}

.lightbox-media {
  display: block;
  max-width: 100%;
  max-height: 70dvh;
  border-radius: 12px;
  object-fit: contain;
}

.lightbox-empty {
  color: rgba(255, 255, 255, 0.65);
  font-size: 14px;
}

.lightbox-thumbs {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
  justify-content: center;
}

.lightbox-thumb-btn {
  width: 56px;
  height: 56px;
  padding: 0;
  border-radius: 8px;
  overflow: clip;
  border: 2px solid transparent;
  background: #101822;
  cursor: pointer;
}

.lightbox-thumb-btn.is-active {
  border-color: var(--gold);
}

.lightbox-thumb-img {
  display: block;
  width: 100%;
  height: 100%;
  object-fit: cover;
}

.lightbox-aside {
  display: flex;
  flex-direction: column;
  gap: 14px;
  padding: 20px 22px;
  min-inline-size: 0;
}

.lightbox-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
}

.lightbox-taskno {
  margin: 0 0 4px;
  font-size: 12px;
  color: var(--mute);
}

.lightbox-title {
  margin: 0;
  font-size: 18px;
  font-weight: 700;
}

.lightbox-close-btn {
  width: 34px;
  height: 34px;
  display: grid;
  place-items: center;
  border: 1px solid var(--line);
  border-radius: 10px;
  background: var(--bg);
  color: var(--ink-soft);
  cursor: pointer;
  flex-shrink: 0;
}

.lightbox-close-btn:hover {
  border-color: var(--line-strong);
  color: var(--ink);
}

.lightbox-meta-row {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.meta-pill {
  padding: 3px 10px;
  border-radius: 999px;
  background: rgba(18, 179, 154, 0.12);
  color: var(--gold-soft);
  font-size: 12px;
  font-weight: 600;
}

.meta-pill--soft {
  background: rgba(47, 143, 219, 0.10);
  color: var(--azure-soft);
  font-weight: 500;
}

.lightbox-prompt-box {
  padding: 12px 14px;
  border-radius: 12px;
  background: var(--bg);
  border: 1px solid var(--line);
}

.prompt-box-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 6px;
  font-size: 12px;
  font-weight: 600;
  color: var(--mute);
}

.inline-copy-btn {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 2px 8px;
  border: 1px solid var(--line);
  border-radius: 999px;
  background: #fff;
  color: var(--ink-soft);
  font-size: 12px;
  cursor: pointer;
}

.lightbox-prompt-text {
  margin: 0;
  font-size: 13px;
  line-height: 1.6;
  color: var(--ink);
  white-space: pre-wrap;
  word-break: break-word;
}

.lightbox-neg-text {
  margin: 8px 0 0;
  font-size: 12px;
  color: var(--mute);
  white-space: pre-wrap;
}

.lightbox-time {
  margin: 0;
  font-size: 12px;
  color: var(--mute);
}

.lightbox-actions {
  margin-top: auto;
  display: grid;
  gap: 8px;
}

.lightbox-actions :deep(.el-button) {
  margin-left: 0;
}

.action-link-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  height: 34px;
  padding: 0 14px;
  border-radius: 10px;
  border: 1px solid var(--line-strong);
  background: var(--bg);
  color: var(--ink);
  text-decoration: none;
  font-size: 13px;
  font-weight: 600;
}

.action-link-btn:hover {
  border-color: var(--gold);
  color: var(--gold-soft);
}

@media (max-width: 820px) {
  .lightbox-shell {
    grid-template-columns: 1fr;
  }

  .lightbox-stage {
    min-height: 260px;
  }
}
</style>
