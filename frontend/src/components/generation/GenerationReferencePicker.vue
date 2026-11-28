<script setup lang="ts">
import { computed, shallowRef, useTemplateRef } from 'vue'
import { Delete, Picture, Plus, UploadFilled } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import { uploadGenerationReferenceImage } from '../../api/generation'
import { formatApiError } from '../../api/http'
import type { GenerationMediaType } from '../../composables/useGenerationModels'

const MAX_REFS = 4
const MAX_FILE_BYTES = 5 * 1024 * 1024

const props = defineProps<{
  mediaType: GenerationMediaType
}>()

const refs = defineModel<string[]>({ required: true })

const fileInput = useTemplateRef<HTMLInputElement>('fileInput')
const urlDraft = shallowRef('')
const uploading = shallowRef(false)
const dragging = shallowRef(false)
const localError = shallowRef('')

const canAddMore = computed(() => refs.value.length < MAX_REFS)
const modeHint = computed(() => {
  if (!refs.value.length) {
    return props.mediaType === 'VIDEO'
      ? '可选：上传或粘贴参考图作为视频首帧 / 参考画面'
      : '可选：添加参考图后将自动切换为图像编辑 / 图生图模式'
  }
  return props.mediaType === 'VIDEO'
    ? `已选 ${refs.value.length}/${MAX_REFS} 张参考图 · 将作为视频参考画面`
    : `已选 ${refs.value.length}/${MAX_REFS} 张参考图 · 将走 /images/edits 图像编辑`
})

function triggerPick(): void {
  if (!canAddMore.value || uploading.value) return
  fileInput.value?.click()
}

function appendRef(url: string): boolean {
  const trimmed = url.trim()
  if (!trimmed) return false
  if (refs.value.includes(trimmed)) {
    ElMessage.info('该参考图已在列表中')
    return false
  }
  if (!canAddMore.value) {
    localError.value = `最多支持 ${MAX_REFS} 张参考图`
    return false
  }
  refs.value = [...refs.value, trimmed]
  localError.value = ''
  return true
}

function addUrlRef(): void {
  const raw = urlDraft.value.trim()
  if (!raw) return
  if (!/^https?:\/\/\S+$/i.test(raw) && !/^\/api\/v1\/uploads\/[0-9a-f]{32}\.(png|jpe?g|webp|gif)$/i.test(raw)) {
    localError.value = '请输入有效的 http(s) 图片地址或上传本地图片'
    return
  }
  if (appendRef(raw)) {
    urlDraft.value = ''
  }
}

async function handleFiles(fileList: FileList | null): Promise<void> {
  if (!fileList || !fileList.length) return
  localError.value = ''
  const files = Array.from(fileList).slice(0, MAX_REFS - refs.value.length)
  if (!files.length) {
    localError.value = `最多支持 ${MAX_REFS} 张参考图`
    return
  }
  uploading.value = true
  try {
    for (const file of files) {
      if (!file.type.startsWith('image/')) {
        localError.value = `文件「${file.name}」不是图片格式`
        continue
      }
      if (file.size > MAX_FILE_BYTES) {
        localError.value = `文件「${file.name}」超过 5MB 上限`
        continue
      }
      const { data } = await uploadGenerationReferenceImage(file)
      appendRef(data.data.url)
    }
  } catch (error) {
    localError.value = formatApiError(error)
  } finally {
    uploading.value = false
    if (fileInput.value) {
      fileInput.value.value = ''
    }
  }
}

function onFileChange(event: Event): void {
  const target = event.target as HTMLInputElement | null
  void handleFiles(target?.files ?? null)
}

function onDrop(event: DragEvent): void {
  dragging.value = false
  if (!canAddMore.value || uploading.value) return
  void handleFiles(event.dataTransfer?.files ?? null)
}

function removeAt(index: number): void {
  refs.value = refs.value.filter((_, idx) => idx !== index)
  localError.value = ''
}

function clearAll(): void {
  refs.value = []
  localError.value = ''
}
</script>

<template>
  <div class="ref-picker">
    <div class="ref-head">
      <div class="ref-title-wrap">
        <span class="ref-title">
          <el-icon><Picture /></el-icon>
          参考图
        </span>
        <span class="ref-hint">{{ modeHint }}</span>
      </div>
      <button v-if="refs.length" type="button" class="ref-clear-btn" @click="clearAll">清空</button>
    </div>

    <div v-if="refs.length" class="ref-strip">
      <div v-for="(url, index) in refs" :key="url" class="ref-thumb-card">
        <img :src="url" :alt="'参考图 ' + (index + 1)" class="ref-thumb-img" />
        <span class="ref-thumb-badge">{{ index === 0 ? (mediaType === 'VIDEO' ? '首帧' : '主图') : '#' + (index + 1) }}</span>
        <button
          type="button"
          class="ref-thumb-remove"
          :aria-label="'移除参考图 ' + (index + 1)"
          @click="removeAt(index)"
        >
          <el-icon><Delete /></el-icon>
        </button>
      </div>

      <button
        v-if="canAddMore"
        type="button"
        class="ref-add-tile"
        :disabled="uploading"
        @click="triggerPick"
      >
        <el-icon><Plus /></el-icon>
        <span>{{ uploading ? '上传中' : '继续添加' }}</span>
      </button>
    </div>

    <div
      v-else
      class="ref-dropzone"
      :class="{ 'is-dragging': dragging, 'is-uploading': uploading }"
      role="button"
      tabindex="0"
      @click="triggerPick"
      @keydown.enter.prevent="triggerPick"
      @keydown.space.prevent="triggerPick"
      @dragover.prevent="dragging = true"
      @dragleave.prevent="dragging = false"
      @drop.prevent="onDrop"
    >
      <el-icon class="ref-drop-icon"><UploadFilled /></el-icon>
      <div class="ref-drop-copy">
        <strong>{{ uploading ? '正在安全校验并上传…' : '点击或拖拽上传参考图' }}</strong>
        <small>支持 PNG / JPG / WebP / GIF，单张 ≤ 5MB，最多 4 张</small>
      </div>
    </div>

    <input
      ref="fileInput"
      type="file"
      accept="image/png,image/jpeg,image/webp,image/gif"
      multiple
      class="ref-hidden-input"
      @change="onFileChange"
    />

    <div v-if="canAddMore" class="ref-url-row">
      <el-input
        v-model="urlDraft"
        size="small"
        placeholder="或粘贴图片 https:// URL 后回车添加"
        @keydown.enter.prevent="addUrlRef"
      />
      <el-button size="small" :disabled="!urlDraft.trim()" @click="addUrlRef">添加</el-button>
    </div>

    <p v-if="localError" class="ref-error">{{ localError }}</p>
  </div>
</template>

<style scoped>
.ref-picker {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 12px 14px;
  border-radius: 14px;
  background: rgba(255, 255, 255, 0.7);
  border: 1px solid var(--line);
}

.ref-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 8px;
}

.ref-title-wrap {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-inline-size: 0;
}

.ref-title {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 13px;
  font-weight: 600;
  color: var(--ink);
}

.ref-hint {
  font-size: 12px;
  color: var(--mute);
  line-height: 1.4;
}

.ref-clear-btn {
  padding: 2px 8px;
  border: none;
  border-radius: 999px;
  background: rgba(225, 29, 72, 0.08);
  color: var(--red);
  font-size: 12px;
  cursor: pointer;
  flex-shrink: 0;
}

.ref-clear-btn:hover {
  background: rgba(225, 29, 72, 0.16);
}

.ref-dropzone {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 12px 14px;
  border-radius: 12px;
  border: 1.5px dashed var(--line-strong);
  background: rgba(246, 244, 239, 0.65);
  cursor: pointer;
  transition: border-color 0.2s ease, background-color 0.2s ease;
}

.ref-dropzone:hover,
.ref-dropzone.is-dragging {
  border-color: var(--gold);
  background: rgba(18, 179, 154, 0.07);
}

.ref-drop-icon {
  font-size: 22px;
  color: var(--gold-soft);
  flex-shrink: 0;
}

.ref-drop-copy {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-inline-size: 0;
}

.ref-drop-copy strong {
  font-size: 13px;
  color: var(--ink-soft);
}

.ref-drop-copy small {
  font-size: 11px;
  color: var(--mute);
}

.ref-strip {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(72px, 1fr));
  gap: 8px;
}

.ref-thumb-card {
  position: relative;
  aspect-ratio: 1 / 1;
  border-radius: 10px;
  overflow: clip;
  border: 1px solid var(--line-strong);
  background: #101822;
}

.ref-thumb-img {
  display: block;
  width: 100%;
  height: 100%;
  object-fit: cover;
}

.ref-thumb-badge {
  position: absolute;
  left: 4px;
  bottom: 4px;
  padding: 1px 6px;
  border-radius: 999px;
  background: rgba(16, 24, 34, 0.78);
  color: #fff;
  font-size: 10px;
  font-weight: 600;
}

.ref-thumb-remove {
  position: absolute;
  top: 4px;
  right: 4px;
  width: 22px;
  height: 22px;
  display: grid;
  place-items: center;
  border: none;
  border-radius: 999px;
  background: rgba(16, 24, 34, 0.78);
  color: #fff;
  font-size: 12px;
  cursor: pointer;
}

.ref-thumb-remove:hover {
  background: var(--red);
}

.ref-add-tile {
  aspect-ratio: 1 / 1;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 4px;
  border-radius: 10px;
  border: 1.5px dashed var(--line-strong);
  background: rgba(246, 244, 239, 0.7);
  color: var(--mute);
  font-size: 11px;
  cursor: pointer;
}

.ref-add-tile:hover {
  border-color: var(--gold);
  color: var(--gold-soft);
}

.ref-hidden-input {
  display: none;
}

.ref-url-row {
  display: flex;
  gap: 6px;
  align-items: center;
}

.ref-error {
  margin: 0;
  font-size: 12px;
  color: var(--red);
}
</style>
