import type { GenerationAdapterCode } from '../types/api'
import type { GenerationExtraParamScalarOrList } from './generationTaskIntent'
import type { GenerationMediaType } from './useGenerationModels'

export interface AspectPresetOption {
  value: string
  label: string
  hint: string
  ratioW: number
  ratioH: number
}

export interface StudioParamsState {
  size: string
  aspectRatio: string
  resolution: string
  quality: string
  n: number
  duration: number
  outputFormat: string
  background: string
  style: string
  seed: string
  referenceImages: string[]
}

export const OPENAI_IMAGE_SIZE_OPTIONS: AspectPresetOption[] = [
  { value: '1024x1024', label: '1:1 方图', hint: '1024×1024', ratioW: 1, ratioH: 1 },
  { value: '1536x1024', label: '3:2 横版', hint: '1536×1024', ratioW: 3, ratioH: 2 },
  { value: '1024x1536', label: '2:3 竖版', hint: '1024×1536', ratioW: 2, ratioH: 3 },
  { value: 'auto', label: 'Auto', hint: '模型自适应', ratioW: 4, ratioH: 3 },
]

export const IMAGE_ASPECT_OPTIONS: AspectPresetOption[] = [
  { value: '1:1', label: '1:1', hint: '正方形', ratioW: 1, ratioH: 1 },
  { value: '16:9', label: '16:9', hint: '宽屏壁纸', ratioW: 16, ratioH: 9 },
  { value: '9:16', label: '9:16', hint: '手机竖屏', ratioW: 9, ratioH: 16 },
  { value: '4:3', label: '4:3', hint: '经典横版', ratioW: 4, ratioH: 3 },
  { value: '3:4', label: '3:4', hint: '海报竖版', ratioW: 3, ratioH: 4 },
  { value: '3:2', label: '3:2', hint: '摄影横版', ratioW: 3, ratioH: 2 },
  { value: '2:3', label: '2:3', hint: '人像竖版', ratioW: 2, ratioH: 3 },
]

export const VIDEO_ASPECT_OPTIONS: AspectPresetOption[] = [
  { value: '16:9', label: '16:9', hint: '横屏影片', ratioW: 16, ratioH: 9 },
  { value: '9:16', label: '9:16', hint: '短视频竖屏', ratioW: 9, ratioH: 16 },
  { value: '1:1', label: '1:1', hint: '方形动态', ratioW: 1, ratioH: 1 },
  { value: '4:3', label: '4:3', hint: '复古画幅', ratioW: 4, ratioH: 3 },
  { value: '3:4', label: '3:4', hint: '竖版海报', ratioW: 3, ratioH: 4 },
]

export const OPENAI_QUALITY_OPTIONS = [
  { value: 'auto', label: '自动' },
  { value: 'low', label: '快速' },
  { value: 'medium', label: '标准' },
  { value: 'high', label: '高清' },
] as const

export const IMAGE_RESOLUTION_OPTIONS = [
  { value: '1k', label: '1K' },
  { value: '2k', label: '2K' },
] as const

export const VIDEO_RESOLUTION_OPTIONS = [
  { value: '480p', label: '480p' },
  { value: '720p', label: '720p' },
  { value: '1080p', label: '1080p' },
] as const

export const VIDEO_DURATION_OPTIONS = [5, 6, 8, 10, 15] as const

export const IMAGE_COUNT_OPTIONS = [1, 2, 3, 4] as const

export const OUTPUT_FORMAT_OPTIONS = [
  { value: 'png', label: 'PNG' },
  { value: 'webp', label: 'WebP' },
  { value: 'jpeg', label: 'JPEG' },
] as const

export const BACKGROUND_OPTIONS = [
  { value: 'auto', label: '自动' },
  { value: 'transparent', label: '透明背景' },
  { value: 'opaque', label: '纯色实底' },
] as const

export function createDefaultStudioParams(): StudioParamsState {
  return {
    size: '1024x1024',
    aspectRatio: '16:9',
    resolution: '720p',
    quality: 'auto',
    n: 1,
    duration: 6,
    outputFormat: 'png',
    background: 'auto',
    style: '',
    seed: '',
    referenceImages: [],
  }
}

export function isOpenAiSub2Model(
  adapterCode?: GenerationAdapterCode | null,
  sub2Platform?: 'openai' | 'grok' | null,
): boolean {
  return adapterCode === 'SUB2API_MEDIA' && sub2Platform === 'openai'
}

export function buildTaskExtraParams(
  state: StudioParamsState,
  mediaType: GenerationMediaType,
  options: {
    adapterCode?: GenerationAdapterCode | null
    sub2Platform?: 'openai' | 'grok' | null
  } = {},
): Record<string, GenerationExtraParamScalarOrList> | undefined {
  const out: Record<string, GenerationExtraParamScalarOrList> = {}
  const refs = state.referenceImages
    .map((item) => item.trim())
    .filter(Boolean)
    .slice(0, 4)

  if (mediaType === 'VIDEO') {
    if (state.aspectRatio) {
      out.aspect_ratio = state.aspectRatio
    }
    if (state.resolution) {
      out.resolution = state.resolution
    }
    if (Number.isFinite(state.duration) && state.duration > 0) {
      out.duration = Math.round(state.duration)
    }
  } else if (isOpenAiSub2Model(options.adapterCode, options.sub2Platform)) {
    if (state.size) {
      out.size = state.size
    }
    if (state.quality && state.quality !== 'auto') {
      out.quality = state.quality
    }
    if (state.n > 1) {
      out.n = state.n
    }
    if (state.outputFormat && state.outputFormat !== 'png') {
      out.output_format = state.outputFormat
    }
    if (state.background && state.background !== 'auto') {
      out.background = state.background
    }
    if (state.style.trim()) {
      out.style = state.style.trim()
    }
  } else {
    const aspect = state.aspectRatio || '1:1'
    out.aspect_ratio = aspect
    if (state.resolution === '1k' || state.resolution === '2k') {
      out.resolution = state.resolution
    }
    if (state.n > 1) {
      out.n = state.n
    }
    if (state.style.trim()) {
      out.style = state.style.trim()
    }
  }

  if (state.seed.trim()) {
    const seedNum = Number(state.seed.trim())
    if (Number.isFinite(seedNum)) {
      out.seed = Math.round(seedNum)
    }
  }

  if (refs.length > 0) {
    out.image_url = refs[0]
    if (refs.length > 1) {
      out.reference_images = refs
    }
  }

  return Object.keys(out).length > 0 ? out : undefined
}

export function parseTaskParams(paramsJson?: string | null): StudioParamsState {
  const next = createDefaultStudioParams()
  if (!paramsJson || !paramsJson.trim()) {
    return next
  }
  try {
    const parsed = JSON.parse(paramsJson) as Record<string, unknown>
    if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
      return next
    }
    if (typeof parsed.size === 'string' && parsed.size.trim()) {
      next.size = parsed.size.trim()
    }
    if (typeof parsed.aspect_ratio === 'string' && parsed.aspect_ratio.trim()) {
      next.aspectRatio = parsed.aspect_ratio.trim()
    }
    if (typeof parsed.resolution === 'string' && parsed.resolution.trim()) {
      next.resolution = parsed.resolution.trim()
    }
    if (typeof parsed.quality === 'string' && parsed.quality.trim()) {
      next.quality = parsed.quality.trim()
    }
    if (typeof parsed.n === 'number' && Number.isFinite(parsed.n) && parsed.n >= 1 && parsed.n <= 4) {
      next.n = Math.round(parsed.n)
    }
    if (typeof parsed.duration === 'number' && Number.isFinite(parsed.duration) && parsed.duration > 0) {
      next.duration = Math.round(parsed.duration)
    }
    if (typeof parsed.output_format === 'string' && parsed.output_format.trim()) {
      next.outputFormat = parsed.output_format.trim()
    }
    if (typeof parsed.background === 'string' && parsed.background.trim()) {
      next.background = parsed.background.trim()
    }
    if (typeof parsed.style === 'string' && parsed.style.trim()) {
      next.style = parsed.style.trim()
    }
    if (typeof parsed.seed === 'number' && Number.isFinite(parsed.seed)) {
      next.seed = String(parsed.seed)
    }
    const refs: string[] = []
    const pushRef = (candidate: unknown) => {
      if (typeof candidate === 'string') {
        const trimmed = candidate.trim()
        if (trimmed && !refs.includes(trimmed) && refs.length < 4) {
          refs.push(trimmed)
        }
      }
    }
    pushRef(parsed.image_url)
    pushRef(parsed.image)
    if (Array.isArray(parsed.reference_images)) {
      parsed.reference_images.forEach(pushRef)
    }
    if (Array.isArray(parsed.images)) {
      parsed.images.forEach(pushRef)
    }
    next.referenceImages = refs
    return next
  } catch {
    return next
  }
}

export function formatTaskParamChips(paramsJson?: string | null): string[] {
  if (!paramsJson || !paramsJson.trim()) {
    return []
  }
  try {
    const parsed = JSON.parse(paramsJson) as Record<string, unknown>
    if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
      return []
    }
    const chips: string[] = []
    if (typeof parsed.aspect_ratio === 'string' && parsed.aspect_ratio.trim()) {
      chips.push(parsed.aspect_ratio.trim())
    } else if (typeof parsed.size === 'string' && parsed.size.trim()) {
      chips.push(parsed.size.trim())
    }
    if (typeof parsed.resolution === 'string' && parsed.resolution.trim()) {
      chips.push(parsed.resolution.trim().toUpperCase())
    }
    if (typeof parsed.quality === 'string' && parsed.quality.trim() && parsed.quality !== 'auto') {
      chips.push(`画质 ${parsed.quality.trim()}`)
    }
    if (typeof parsed.duration === 'number' && Number.isFinite(parsed.duration) && parsed.duration > 0) {
      chips.push(`${Math.round(parsed.duration)}s`)
    }
    if (typeof parsed.n === 'number' && Number.isFinite(parsed.n) && parsed.n > 1) {
      chips.push(`${Math.round(parsed.n)} 张`)
    }
    const refCount = countReferenceImages(parsed)
    if (refCount > 0) {
      chips.push(refCount === 1 ? '参考图' : `参考图 ×${refCount}`)
    }
    if (typeof parsed.seed === 'number' && Number.isFinite(parsed.seed)) {
      chips.push(`Seed ${parsed.seed}`)
    }
    return chips
  } catch {
    return []
  }
}

function countReferenceImages(parsed: Record<string, unknown>): number {
  const unique = new Set<string>()
  const add = (val: unknown) => {
    if (typeof val === 'string' && val.trim()) {
      unique.add(val.trim())
    }
  }
  add(parsed.image_url)
  add(parsed.image)
  if (Array.isArray(parsed.reference_images)) {
    parsed.reference_images.forEach(add)
  }
  if (Array.isArray(parsed.images)) {
    parsed.images.forEach(add)
  }
  return unique.size
}
