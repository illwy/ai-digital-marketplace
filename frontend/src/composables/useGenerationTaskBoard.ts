import { onUnmounted, shallowRef } from 'vue'
import { cancelGenerationTask, fetchGenerationTasks } from '../api/generation'
import { formatApiError } from '../api/http'
import type { GenerationTaskView } from '../types/api'
import {
  hasNonTerminalGenerationTask,
  isCanceledRequest,
  shouldApplyGenerationTasks,
} from './generationTaskStatus'

const POLL_INTERVAL_MS = 4000

export function useGenerationTaskBoard() {
  const tasks = shallowRef<GenerationTaskView[]>([])
  const loading = shallowRef(false)
  const errorMessage = shallowRef('')
  const page = shallowRef(1)
  const total = shallowRef(0)
  const mediaTypeFilter = shallowRef<'' | 'IMAGE' | 'VIDEO'>('')
  const statusFilter = shallowRef<string>('')

  let disposed = false
  let requestSeq = 0
  let activeController: AbortController | null = null
  let pollTimer: ReturnType<typeof setTimeout> | null = null

  function stopTimer(): void {
    if (pollTimer != null) {
      clearTimeout(pollTimer)
      pollTimer = null
    }
  }

  function abortInFlight(): void {
    activeController?.abort()
    activeController = null
  }

  function schedulePoll(): void {
    stopTimer()
    if (disposed || activeController || !hasNonTerminalGenerationTask(tasks.value)) {
      return
    }
    pollTimer = setTimeout(() => {
      pollTimer = null
      if (disposed || activeController) {
        return
      }
      void load({ silent: true })
    }, POLL_INTERVAL_MS)
  }

  async function load(options: { silent?: boolean } = {}): Promise<void> {
    if (disposed) {
      return
    }
    stopTimer()
    abortInFlight()
    const controller = new AbortController()
    activeController = controller
    const seq = ++requestSeq
    const requestedPage = page.value
    if (!options.silent) {
      loading.value = true
      errorMessage.value = ''
    }
    try {
      const { data } = await fetchGenerationTasks(
        {
          page: requestedPage,
          mediaType: mediaTypeFilter.value || undefined,
          status: statusFilter.value || undefined,
        },
        controller.signal,
      )
      if (!shouldApplyGenerationTasks(seq, requestSeq, requestedPage, page.value, disposed)) {
        return
      }
      tasks.value = data.data
      total.value = data.pagination.totalItems
    } catch (error) {
      if (
        isCanceledRequest(error, controller.signal) ||
        !shouldApplyGenerationTasks(seq, requestSeq, requestedPage, page.value, disposed)
      ) {
        return
      }
      errorMessage.value = formatApiError(error)
    } finally {
      if (activeController === controller) {
        activeController = null
      }
      if (seq === requestSeq && !disposed) {
        loading.value = false
      }
      if (seq === requestSeq && !disposed) {
        schedulePoll()
      }
    }
  }

  async function changePage(next: number): Promise<void> {
    page.value = next
    await load()
  }

  async function applyFilters(filters: { mediaType?: '' | 'IMAGE' | 'VIDEO'; status?: string }): Promise<void> {
    if (filters.mediaType !== undefined) {
      mediaTypeFilter.value = filters.mediaType
    }
    if (filters.status !== undefined) {
      statusFilter.value = filters.status
    }
    page.value = 1
    await load()
  }

  async function cancel(id: number): Promise<void> {
    if (disposed) {
      return
    }
    errorMessage.value = ''
    try {
      await cancelGenerationTask(id)
      await load()
    } catch (error) {
      if (!isCanceledRequest(error)) {
        errorMessage.value = formatApiError(error)
      }
    }
  }

  function prependCreated(task: GenerationTaskView): void {
    page.value = 1
    tasks.value = [task, ...tasks.value.filter((item) => item.id !== task.id)]
    void load({ silent: true })
  }

  function stop(): void {
    disposed = true
    requestSeq += 1
    abortInFlight()
    stopTimer()
  }

  onUnmounted(stop)

  return {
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
    stop,
  }
}
