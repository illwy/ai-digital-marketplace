<script setup lang="ts">
import { computed } from 'vue'
import {
  CopyDocument,
  Download,
  Picture,
  Refresh,
  RefreshRight,
  VideoCamera,
  ZoomIn,
} from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import FoilBadge from '../shop/FoilBadge.vue'
import { formatTaskParamChips } from '../../composables/generationStudioParams'
import { GENERATION_CANCEL_HINT, isGenerationTaskTerminal } from '../../composables/generationTaskStatus'
import type { GenerationMediaType } from '../../composables/useGenerationModels'
import { generationStatusLabel } from '../../utils/labels'
import { formatDateTime } from '../../utils/time'
import type { GenerationTaskView } from '../../types/api'

const props = defineProps<{
  tasks: GenerationTaskView[]
  loading: boolean
  page: number
  total: number
  mediaTypeFilter: '' | 'IMAGE' | 'VIDEO'
  statusFilter: string
}>()

const emit = defineEmits<{
  pageChange: [page: number]
  filterChange: [filters: { mediaType?: '' | 'IMAGE' | 'VIDEO'; status?: string }]
  cancel: [id: number]
  refresh: []
  preview: [task: GenerationTaskView]
  useAsReference: [url: string, targetMedia: GenerationMediaType]
  reuseParams: [task: GenerationTaskView]
}>()

const STATUS_OPTIONS = [
  { value: '', label: '全部状态' },
  { value: 'SUCCEEDED', label: '已完成' },
  { value: 'RUNNING', label: '生成中' },
  { value: 'QUEUED', label: '排队中' },
  { value: 'FAILED', label: '失败' },
  { value: 'CANCELLED', label: '已取消' },
]

function tone(status: string): 'warn' | 'ok' | 'mute' | 'danger' {
  if (status === 'SUCCEEDED') return 'ok'
  if (status === 'FAILED') return 'danger'
  if (status === 'QUEUED' || status === 'DISPATCHING' || status === 'RUNNING') return 'warn'
  return 'mute'
}

function canCancel(status: string): boolean {
  return !isGenerationTaskTerminal(status)
}

function paramChips(task: GenerationTaskView): string[] {
  return formatTaskParamChips(task.paramsJson)
}

async function copyPrompt(prompt: string): Promise<void> {
  try {
    await navigator.clipboard.writeText(prompt)
    ElMessage.success('已复制提示词')
  } catch {
    ElMessage.warning('浏览器未授权剪贴板访问')
  }
}

const empty = computed(() => !props.loading && props.tasks.length === 0)
</script>

<template>
  <section class="gallery-panel">
    <header class="gallery-toolbar">
      <div class="toolbar-left">
        <div class="type-pills" role="tablist" aria-label="作品类型筛选">
          <button
            type="button"
            class="type-pill"
            :class="{ 'is-active': mediaTypeFilter === '' }"
            @click="emit('filterChange', { mediaType: '' })"
          >
            全部
          </button>
          <button
            type="button"
            class="type-pill"
            :class="{ 'is-active': mediaTypeFilter === 'IMAGE' }"
            @click="emit('filterChange', { mediaType: 'IMAGE' })"
          >
            图片
          </button>
          <button
            type="button"
            class="type-pill"
            :class="{ 'is-active': mediaTypeFilter === 'VIDEO' }"
            @click="emit('filterChange', { mediaType: 'VIDEO' })"
          >
            视频
          </button>
        </div>

        <el-select
          :model-value="statusFilter"
          size="small"
          placeholder="全部状态"
          class="status-select"
          @update:model-value="(val: string) => emit('filterChange', { status: val })"
        >
          <el-option v-for="opt in STATUS_OPTIONS" :key="opt.value" :label="opt.label" :value="opt.value" />
        </el-select>
      </div>

      <div class="toolbar-right">
        <span class="total-count font-mono">共 {{ total }} 项</span>
        <el-button size="small" plain @click="emit('refresh')">
          <el-icon><Refresh /></el-icon>
          刷新
        </el-button>
      </div>
    </header>

    <p class="gallery-hint">{{ GENERATION_CANCEL_HINT }}</p>

    <el-skeleton v-if="loading && !tasks.length" :rows="6" animated />
    <el-empty v-else-if="empty" description="暂无符合条件的创作记录，在左侧提交你的第一条提示词吧" />

    <div v-else class="gallery-grid">
      <article v-for="task in tasks" :key="task.id" class="art-card">
        <div class="art-media-stage" :class="{ 'is-clickable': task.assets.length > 0 }">
          <template v-if="task.assets.length > 0">
            <div v-if="task.mediaType === 'VIDEO'" class="video-frame" @click="emit('preview', task)">
              <video :src="task.assets[0].url" controls preload="metadata" class="art-video" @click.stop />
            </div>

            <div
              v-else-if="task.assets.length === 1"
              class="single-image-frame"
              @click="emit('preview', task)"
            >
              <img :src="task.assets[0].url" :alt="task.prompt" loading="lazy" class="art-img" />
              <span class="zoom-pill">
                <el-icon><ZoomIn /></el-icon>
                查看大图
              </span>
            </div>

            <div v-else class="multi-image-grid" @click="emit('preview', task)">
              <img
                v-for="asset in task.assets.slice(0, 4)"
                :key="asset.id"
                :src="asset.url"
                :alt="task.prompt"
                loading="lazy"
                class="art-grid-img"
              />
              <span class="zoom-pill">{{ task.assets.length }} 张 · 点击预览</span>
            </div>
          </template>

          <div v-else-if="!isGenerationTaskTerminal(task.status)" class="art-pending-stage">
            <div class="pending-orb"></div>
            <strong>{{ generationStatusLabel(task.status) }}</strong>
            <small>{{ task.mediaType === 'VIDEO' ? '视频渲染中，页面会自动刷新结果…' : '图像绘制中，马上呈现…' }}</small>
          </div>

          <div v-else class="art-failed-stage">
            <strong>{{ generationStatusLabel(task.status) }}</strong>
            <small>{{ task.errorMessage || '本次任务未产出媒体文件' }}</small>
          </div>

          <div class="stage-top-badge">
            <FoilBadge :label="generationStatusLabel(task.status)" :tone="tone(task.status)" />
          </div>
        </div>

        <div class="art-body">
          <div class="art-head-row">
            <span class="art-model">{{ task.modelName }}</span>
            <span class="art-kind">{{ task.mediaType === 'VIDEO' ? '视频' : '图片' }}</span>
          </div>

          <p class="art-prompt" :title="task.prompt">{{ task.prompt }}</p>

          <div v-if="paramChips(task).length" class="art-chips">
            <span v-for="chip in paramChips(task)" :key="chip" class="art-chip">{{ chip }}</span>
          </div>

          <div class="art-footer">
            <span class="art-time">{{ formatDateTime(task.createdAt) }}</span>
            <div class="art-actions">
              <button
                type="button"
                class="icon-btn"
                title="复制提示词"
                @click="copyPrompt(task.prompt)"
              >
                <el-icon><CopyDocument /></el-icon>
              </button>

              <button
                type="button"
                class="icon-btn"
                title="同参复用"
                @click="emit('reuseParams', task)"
              >
                <el-icon><RefreshRight /></el-icon>
              </button>

              <template v-if="task.assets.length && task.mediaType === 'IMAGE'">
                <button
                  type="button"
                  class="icon-btn"
                  title="用于图生图"
                  @click="emit('useAsReference', task.assets[0].url, 'IMAGE')"
                >
                  <el-icon><Picture /></el-icon>
                </button>
                <button
                  type="button"
                  class="icon-btn"
                  title="用于图生视频"
                  @click="emit('useAsReference', task.assets[0].url, 'VIDEO')"
                >
                  <el-icon><VideoCamera /></el-icon>
                </button>
              </template>

              <a
                v-if="task.assets.length"
                :href="task.assets[0].url"
                :download="task.taskNo + (task.mediaType === 'VIDEO' ? '.mp4' : '.png')"
                target="_blank"
                rel="noopener noreferrer"
                class="icon-btn"
                title="下载产物"
              >
                <el-icon><Download /></el-icon>
              </a>

              <el-button
                v-if="canCancel(task.status)"
                size="small"
                type="danger"
                plain
                @click="emit('cancel', task.id)"
              >
                取消
              </el-button>
            </div>
          </div>
        </div>
      </article>
    </div>

    <div v-if="total > 0" class="gallery-pagination">
      <el-pagination
        background
        :current-page="page"
        :page-size="20"
        :total="total"
        layout="total, prev, pager, next"
        @current-change="(next: number) => emit('pageChange', next)"
      />
    </div>
  </section>
</template>

<style scoped>
.gallery-panel {
  display: flex;
  flex-direction: column;
  gap: 14px;
  min-inline-size: 0;
}

.gallery-toolbar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 10px 14px;
  padding: 12px 16px;
  border-radius: 16px;
  background: rgba(255, 255, 255, 0.84);
  border: 1px solid var(--line);
}

.toolbar-left,
.toolbar-right {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px 10px;
}

.type-pills {
  display: inline-flex;
  padding: 3px;
  border-radius: 999px;
  background: var(--bg);
  border: 1px solid var(--line);
}

.type-pill {
  padding: 5px 14px;
  border: none;
  border-radius: 999px;
  background: transparent;
  color: var(--mute);
  font-size: 13px;
  font-weight: 600;
  cursor: pointer;
  transition: all 0.18s ease;
}

.type-pill.is-active {
  background: var(--grad-primary);
  color: var(--on-accent);
  box-shadow: 0 3px 10px rgba(18, 179, 154, 0.24);
}

.status-select {
  width: 120px;
}

.total-count {
  font-size: 12px;
  color: var(--mute);
}

.gallery-hint {
  margin: 0;
  font-size: 12px;
  color: var(--mute);
  line-height: 1.5;
}

.gallery-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(280px, 1fr));
  gap: 16px;
}

.art-card {
  display: flex;
  flex-direction: column;
  border-radius: 18px;
  overflow: clip;
  background: rgba(255, 255, 255, 0.9);
  border: 1px solid var(--line);
  box-shadow: 0 10px 30px rgba(20, 40, 38, 0.05);
  transition: transform 0.22s var(--ease-out), box-shadow 0.22s var(--ease-out), border-color 0.22s ease;
}

.art-card:hover {
  transform: translateY(-2px);
  border-color: rgba(18, 179, 154, 0.4);
  box-shadow: 0 16px 38px rgba(18, 179, 154, 0.12);
}

.art-media-stage {
  position: relative;
  aspect-ratio: 4 / 3;
  background: radial-gradient(circle at 30% 20%, #1c2838 0%, #0d141e 100%);
  overflow: clip;
}

.art-media-stage.is-clickable {
  cursor: pointer;
}

.single-image-frame,
.video-frame {
  width: 100%;
  height: 100%;
}

.art-img,
.art-video {
  display: block;
  width: 100%;
  height: 100%;
  object-fit: cover;
}

.multi-image-grid {
  display: grid;
  grid-template-columns: repeat(2, 1fr);
  grid-template-rows: repeat(2, 1fr);
  gap: 2px;
  width: 100%;
  height: 100%;
}

.art-grid-img {
  display: block;
  width: 100%;
  height: 100%;
  object-fit: cover;
}

.zoom-pill {
  position: absolute;
  right: 10px;
  bottom: 10px;
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 4px 10px;
  border-radius: 999px;
  background: rgba(13, 20, 30, 0.72);
  color: #fff;
  font-size: 11px;
  backdrop-filter: blur(6px);
  opacity: 0;
  transition: opacity 0.2s ease;
}

.art-media-stage:hover .zoom-pill {
  opacity: 1;
}

.stage-top-badge {
  position: absolute;
  top: 10px;
  left: 10px;
}

.art-pending-stage,
.art-failed-stage {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 8px;
  width: 100%;
  height: 100%;
  padding: 20px;
  text-align: center;
  color: rgba(255, 255, 255, 0.9);
  box-sizing: border-box;
}

.art-pending-stage small,
.art-failed-stage small {
  color: rgba(255, 255, 255, 0.68);
  font-size: 12px;
  line-height: 1.45;
  max-width: 240px;
}

.pending-orb {
  width: 34px;
  height: 34px;
  border-radius: 50%;
  background: linear-gradient(135deg, #5eead4, #2f8fdb);
  box-shadow: 0 0 24px rgba(18, 179, 154, 0.6);
  animation: pulse-orb 1.8s ease-in-out infinite;
}

@keyframes pulse-orb {
  0%,
  100% {
    transform: scale(0.92);
    opacity: 0.78;
  }
  50% {
    transform: scale(1.08);
    opacity: 1;
  }
}

.art-body {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 13px 15px 14px;
  flex: 1;
  min-inline-size: 0;
}

.art-head-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.art-model {
  font-size: 14px;
  font-weight: 700;
  color: var(--ink);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.art-kind {
  padding: 1px 8px;
  border-radius: 999px;
  background: var(--bg);
  color: var(--mute);
  font-size: 11px;
  font-weight: 600;
  flex-shrink: 0;
}

.art-prompt {
  margin: 0;
  font-size: 13px;
  line-height: 1.5;
  color: var(--ink-soft);
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  line-clamp: 2;
  overflow: clip;
  word-break: break-word;
}

.art-chips {
  display: flex;
  flex-wrap: wrap;
  gap: 5px;
}

.art-chip {
  padding: 2px 8px;
  border-radius: 999px;
  background: rgba(18, 179, 154, 0.09);
  color: var(--gold-soft);
  font-size: 11px;
  font-family: var(--font-mono);
}

.art-footer {
  margin-top: auto;
  padding-top: 8px;
  border-top: 1px solid var(--line);
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.art-time {
  font-size: 11px;
  color: var(--mute);
  white-space: nowrap;
}

.art-actions {
  display: flex;
  align-items: center;
  gap: 5px;
  flex-wrap: wrap;
}

.icon-btn {
  width: 28px;
  height: 28px;
  display: grid;
  place-items: center;
  border: 1px solid var(--line);
  border-radius: 8px;
  background: var(--bg);
  color: var(--ink-soft);
  text-decoration: none;
  font-size: 13px;
  cursor: pointer;
  transition: border-color 0.16s ease, color 0.16s ease, background-color 0.16s ease;
}

.icon-btn:hover {
  border-color: var(--gold);
  color: var(--gold-soft);
  background: rgba(18, 179, 154, 0.08);
}

.gallery-pagination {
  display: flex;
  justify-content: flex-end;
  padding-top: 4px;
}

@media (prefers-reduced-motion: reduce) {
  .art-card,
  .type-pill,
  .zoom-pill,
  .icon-btn {
    transition: none;
  }

  .pending-orb {
    animation: none;
  }
}
</style>
