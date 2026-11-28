export const GENERATION_CANCEL_HINT =
  '取消表示本站停止跟踪该任务。上游会尽力取消，但不保证任务立即停止，也不保证停止计费。'

const TERMINAL_STATUSES = new Set(['SUCCEEDED', 'FAILED', 'CANCELLED'])

export function isGenerationTaskTerminal(status: string): boolean {
  return TERMINAL_STATUSES.has(status)
}

export function hasNonTerminalGenerationTask(tasks: Array<{ status: string }>): boolean {
  return tasks.some((task) => !isGenerationTaskTerminal(task.status))
}

export function isCanceledRequest(error: unknown, signal?: AbortSignal): boolean {
  if (signal?.aborted) {
    return true
  }
  if (!error || typeof error !== 'object') {
    return false
  }
  const maybe = error as { code?: string; name?: string }
  return maybe.code === 'ERR_CANCELED' || maybe.name === 'CanceledError' || maybe.name === 'AbortError'
}

export function shouldApplyGenerationModels(
  seq: number,
  currentSeq: number,
  requestedType: string,
  currentType: string,
): boolean {
  return seq === currentSeq && requestedType === currentType
}

export function shouldApplyGenerationTasks(
  seq: number,
  currentSeq: number,
  requestedPage: number,
  currentPage: number,
  disposed: boolean,
): boolean {
  return !disposed && seq === currentSeq && requestedPage === currentPage
}
