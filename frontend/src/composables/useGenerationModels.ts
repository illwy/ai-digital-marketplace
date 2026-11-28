import { computed, onUnmounted, shallowRef, watch, type Ref } from 'vue'
import { fetchGenerationModels } from '../api/generation'
import { formatApiError } from '../api/http'
import type { GenerationModelView } from '../types/api'
import { isCanceledRequest, shouldApplyGenerationModels } from './generationTaskStatus'

export type GenerationMediaType = 'IMAGE' | 'VIDEO'

export function useGenerationModels(mediaType: Ref<GenerationMediaType>) {
  const models = shallowRef<GenerationModelView[]>([])
  const modelId = shallowRef<number | undefined>(undefined)
  const loading = shallowRef(false)
  const errorMessage = shallowRef('')
  let requestSeq = 0
  let activeController: AbortController | null = null

  const selectedModel = computed(() => models.value.find((item) => item.id === modelId.value) ?? null)
  const promptLimit = computed(() => selectedModel.value?.maxPromptLength ?? 4000)

  function applyModels(next: GenerationModelView[]): void {
    models.value = next
    if (!next.some((item) => item.id === modelId.value)) {
      modelId.value = next[0]?.id
    }
  }

  async function loadModels(): Promise<void> {
    activeController?.abort()
    const controller = new AbortController()
    activeController = controller
    const seq = ++requestSeq
    const requestedType = mediaType.value
    loading.value = true
    errorMessage.value = ''
    applyModels([])
    try {
      const { data } = await fetchGenerationModels(requestedType, controller.signal)
      if (!shouldApplyGenerationModels(seq, requestSeq, requestedType, mediaType.value)) {
        return
      }
      applyModels(data.data)
    } catch (error) {
      if (isCanceledRequest(error, controller.signal) || !shouldApplyGenerationModels(seq, requestSeq, requestedType, mediaType.value)) {
        return
      }
      applyModels([])
      errorMessage.value = formatApiError(error)
    } finally {
      if (seq === requestSeq) {
        loading.value = false
        if (activeController === controller) {
          activeController = null
        }
      }
    }
  }

  function stop(): void {
    requestSeq += 1
    activeController?.abort()
    activeController = null
  }

  watch(mediaType, () => {
    void loadModels()
  }, { immediate: true })

  onUnmounted(stop)

  return {
    models,
    modelId,
    loading,
    errorMessage,
    selectedModel,
    promptLimit,
    loadModels,
    stop,
  }
}
