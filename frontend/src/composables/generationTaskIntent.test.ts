import {
  createGenerationIdempotencyState,
  fingerprintGenerationPayload,
} from './generationTaskIntent'
import {
  buildTaskExtraParams,
  createDefaultStudioParams,
  formatTaskParamChips,
  parseTaskParams,
} from './generationStudioParams'
import {
  GENERATION_CANCEL_HINT,
  hasNonTerminalGenerationTask,
  isCanceledRequest,
  isGenerationTaskTerminal,
  shouldApplyGenerationModels,
  shouldApplyGenerationTasks,
} from './generationTaskStatus'

function assert(condition: unknown, message: string): void {
  if (!condition) {
    throw new Error(message)
  }
}

export function runGenerationFrontendChecks(): string[] {
  const logs: string[] = []

  const payload = {
    modelId: 7,
    prompt: 'a fox',
    extraParams: { seed: 3, style: 'ink' },
  }
  const sameFingerprint = fingerprintGenerationPayload({
    modelId: 7,
    prompt: 'a fox',
    extraParams: { style: 'ink', seed: 3 },
  })
  assert(fingerprintGenerationPayload(payload) === sameFingerprint, 'payload fingerprint should ignore extraParams key order')

  let nextKey = 0
  const state = createGenerationIdempotencyState(() => `key-${++nextKey}`)

  const first = state.beginSubmit(payload)
  assert(first === 'key-1', 'first submit should mint a key')
  assert(state.beginSubmit(payload) === null, 'concurrent submit of the same intent must be blocked')
  state.endSubmit(false)
  assert(state.beginSubmit(payload) === 'key-1', 'failed retry of the same intent should reuse the key')
  state.endSubmit(true)
  assert(state.beginSubmit(payload) === 'key-2', 'success should mint a new key even for the same payload')
  state.endSubmit(true)

  const changed = state.beginSubmit({ ...payload, prompt: 'a cat' })
  assert(changed === 'key-3', 'changed payload should mint a new key')
  state.endSubmit(false)
  assert(state.beginSubmit({ ...payload, prompt: 'a cat' }) === 'key-3', 'failed retry after payload change should keep the new key')
  logs.push('idempotency key reuse/rotation passed')

  assert(!shouldApplyGenerationModels(1, 2, 'IMAGE', 'IMAGE'), 'stale model request must be ignored')
  assert(!shouldApplyGenerationModels(2, 2, 'IMAGE', 'VIDEO'), 'model result for previous media type must be ignored')
  assert(shouldApplyGenerationModels(3, 3, 'VIDEO', 'VIDEO'), 'latest matching model request should apply')
  logs.push('model race guard passed')

  assert(!shouldApplyGenerationTasks(1, 2, 1, 1, false), 'older poll must not overwrite newer request')
  assert(!shouldApplyGenerationTasks(2, 2, 1, 2, false), 'old page result must not overwrite current page')
  assert(!shouldApplyGenerationTasks(3, 3, 1, 1, true), 'unmounted poll must not apply')
  assert(shouldApplyGenerationTasks(4, 4, 2, 2, false), 'latest matching page result should apply')
  logs.push('task poll race guard passed')

  assert(!isGenerationTaskTerminal('RUNNING'), 'RUNNING is not terminal')
  assert(isGenerationTaskTerminal('SUCCEEDED'), 'SUCCEEDED is terminal')
  assert(hasNonTerminalGenerationTask([{ status: 'QUEUED' }, { status: 'FAILED' }]), 'queued task should keep polling')
  assert(!hasNonTerminalGenerationTask([{ status: 'FAILED' }, { status: 'CANCELLED' }]), 'all-terminal list should stop polling')
  assert(isCanceledRequest({ code: 'ERR_CANCELED' }), 'axios cancel should be recognized')
  assert(GENERATION_CANCEL_HINT.includes('本站停止跟踪'), 'cancel copy must mention local tracking stop')
  assert(GENERATION_CANCEL_HINT.includes('不保证停止计费'), 'cancel copy must mention billing is not guaranteed to stop')
  logs.push('status and cancel copy passed')

  const openAiParams = createDefaultStudioParams()
  openAiParams.size = '1536x1024'
  openAiParams.quality = 'high'
  openAiParams.n = 2
  openAiParams.referenceImages = ['/api/v1/uploads/aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa.png']
  const builtOpenAi = buildTaskExtraParams(openAiParams, 'IMAGE', {
    adapterCode: 'SUB2API_MEDIA',
    sub2Platform: 'openai',
  })
  assert(builtOpenAi?.size === '1536x1024', 'OpenAI image size should be mapped')
  assert(builtOpenAi?.quality === 'high', 'OpenAI image quality should be mapped')
  assert(builtOpenAi?.n === 2, 'image batch count should be mapped')
  assert(builtOpenAi?.image_url === '/api/v1/uploads/aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa.png', 'single reference image should set image_url')

  const videoParams = createDefaultStudioParams()
  videoParams.aspectRatio = '16:9'
  videoParams.resolution = '720p'
  videoParams.duration = 8
  videoParams.referenceImages = [
    '/api/v1/uploads/aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa.png',
    'https://cdn.example.com/ref2.png',
  ]
  const builtVideo = buildTaskExtraParams(videoParams, 'VIDEO', {
    adapterCode: 'SUB2API_MEDIA',
    sub2Platform: 'grok',
  })
  assert(builtVideo?.duration === 8, 'video duration should be mapped')
  assert(Array.isArray(builtVideo?.reference_images) && builtVideo.reference_images.length === 2, 'multi reference images should populate reference_images')

  const roundTripped = parseTaskParams(JSON.stringify(builtVideo))
  assert(roundTripped.duration === 8 && roundTripped.referenceImages.length === 2, 'parseTaskParams should round-trip video params and refs')
  const chips = formatTaskParamChips(JSON.stringify(builtVideo))
  assert(chips.includes('16:9') && chips.includes('720P') && chips.includes('8s') && chips.includes('参考图 ×2'), 'chips should summarize key params')
  logs.push('studio params mapping and chips passed')

  return logs
}
