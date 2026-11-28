export type GenerationExtraParamScalarOrList = string | number | boolean | string[]

export interface GenerationSubmitPayload {
  modelId: number
  prompt: string
  negativePrompt?: string
  extraParams?: Record<string, GenerationExtraParamScalarOrList>
}

export interface GenerationIdempotencyState {
  beginSubmit: (payload: GenerationSubmitPayload) => string | null
  endSubmit: (success: boolean) => void
  isBusy: () => boolean
  peekKey: () => string
}

export function fingerprintGenerationPayload(payload: GenerationSubmitPayload): string {
  const extraParams = payload.extraParams ?? {}
  const extraKeys = Object.keys(extraParams).sort()
  const stableExtra: Record<string, GenerationExtraParamScalarOrList> = {}
  for (const key of extraKeys) {
    const value = extraParams[key]
    stableExtra[key] = Array.isArray(value) ? [...value] : value
  }
  return JSON.stringify({
    modelId: payload.modelId,
    prompt: payload.prompt,
    negativePrompt: payload.negativePrompt ?? '',
    extraParams: stableExtra,
  })
}

export function createGenerationIdempotencyState(createKey: () => string): GenerationIdempotencyState {
  let currentKey = ''
  let currentFingerprint = ''
  let inFlight = false

  function beginSubmit(payload: GenerationSubmitPayload): string | null {
    if (inFlight) {
      return null
    }
    const fingerprint = fingerprintGenerationPayload(payload)
    if (!currentKey || fingerprint !== currentFingerprint) {
      currentKey = createKey()
      currentFingerprint = fingerprint
    }
    inFlight = true
    return currentKey
  }

  function endSubmit(success: boolean): void {
    inFlight = false
    if (success) {
      currentKey = ''
      currentFingerprint = ''
    }
  }

  function isBusy(): boolean {
    return inFlight
  }

  function peekKey(): string {
    return currentKey
  }

  return { beginSubmit, endSubmit, isBusy, peekKey }
}
