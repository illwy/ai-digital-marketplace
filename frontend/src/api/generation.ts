import { http } from './http'
import type {
  DataResponse,
  GenerationModelView,
  GenerationModelWritePayload,
  GenerationProviderView,
  GenerationProviderWritePayload,
  GenerationTaskView,
  ListResponse,
  UserGenerationModelView,
  UserGenerationProviderView,
  UserGenerationProviderWritePayload,
  GenerationDiscoveredModel,
  UploadedReferenceImageView,
} from '../types/api'

export type {
  GenerationModelWritePayload,
  GenerationProviderView,
  GenerationProviderWritePayload,
} from '../types/api'

export function fetchAdminGenerationProviders() {
  return http.get<DataResponse<GenerationProviderView[]>>('/admin/generation-providers')
}

export function saveAdminGenerationProvider(payload: GenerationProviderWritePayload, id?: number) {
  return id
    ? http.put<DataResponse<GenerationProviderView>>('/admin/generation-providers/' + id, payload)
    : http.post<DataResponse<GenerationProviderView>>('/admin/generation-providers', payload)
}

export function fetchAdminGenerationModels() {
  return http.get<DataResponse<GenerationModelView[]>>('/admin/generation-models')
}

export function saveAdminGenerationModel(payload: GenerationModelWritePayload, id?: number) {
  return id
    ? http.put<DataResponse<GenerationModelView>>('/admin/generation-models/' + id, payload)
    : http.post<DataResponse<GenerationModelView>>('/admin/generation-models', payload)
}

export type GenerationExtraParamValue = string | number | boolean | string[]

export interface CreateGenerationTaskPayload {
  modelId: number
  prompt: string
  negativePrompt?: string
  extraParams?: Record<string, GenerationExtraParamValue>
}

export function uploadGenerationReferenceImage(file: File) {
  const formData = new FormData()
  formData.append('file', file)
  return http.post<DataResponse<UploadedReferenceImageView>>('/generation-assets/reference-images', formData, {
    headers: { 'Content-Type': 'multipart/form-data' },
  })
}

export function fetchGenerationModels(mediaType?: string, signal?: AbortSignal) {
  return http.get<DataResponse<GenerationModelView[]>>('/generation-models', {
    params: mediaType ? { mediaType } : undefined,
    signal,
  })
}

export function fetchMyGenerationProvider(signal?: AbortSignal) {
  return http.get<DataResponse<UserGenerationProviderView | null>>('/generation-providers/me', { signal })
}

export function saveMyGenerationProvider(payload: UserGenerationProviderWritePayload) {
  return http.put<DataResponse<UserGenerationProviderView>>('/generation-providers/me', payload)
}

export function probeMyGenerationModels(signal?: AbortSignal) {
  return http.post<DataResponse<GenerationDiscoveredModel[]>>('/generation-providers/me/models/discover', undefined, { signal })
}

export function fetchMyGenerationModels(signal?: AbortSignal) {
  return http.get<DataResponse<UserGenerationModelView[]>>('/generation-models/me', { signal })
}

export interface SaveMyGenerationModelPayload {
  providerId: number
  code: string
  name: string
  mediaType: 'IMAGE' | 'VIDEO'
}

export function saveMyGenerationModel(payload: SaveMyGenerationModelPayload) {
  return http.post<DataResponse<UserGenerationModelView>>('/generation-models/me', payload)
}

export function createGenerationTask(payload: CreateGenerationTaskPayload, idempotencyKey: string) {
  const key = idempotencyKey.trim()
  if (!key) {
    return Promise.reject(new Error('Idempotency-Key is required'))
  }
  return http.post<DataResponse<GenerationTaskView>>('/generation-tasks', payload, {
    headers: { 'Idempotency-Key': key },
  })
}

export function fetchGenerationTasks(
  params: { mediaType?: string; status?: string; page?: number } = {},
  signal?: AbortSignal,
) {
  return http.get<ListResponse<GenerationTaskView>>('/generation-tasks', {
    params: { pageSize: 20, page: 1, ...params },
    signal,
  })
}

export function fetchGenerationTask(id: number, signal?: AbortSignal) {
  return http.get<DataResponse<GenerationTaskView>>(`/generation-tasks/${id}`, { signal })
}

export function cancelGenerationTask(id: number, signal?: AbortSignal) {
  return http.post<DataResponse<GenerationTaskView>>(`/generation-tasks/${id}/cancel`, undefined, { signal })
}
