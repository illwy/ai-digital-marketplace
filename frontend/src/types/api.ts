export interface ApiErrorBody {
  code: string
  message: string
  details?: unknown
}

export interface ApiErrorResponse {
  error: ApiErrorBody
}

export interface DataResponse<T> {
  data: T
}

export interface Pagination {
  page: number
  pageSize: number
  totalItems: number
  totalPages: number
}

export interface ListResponse<T> {
  data: T[]
  pagination: Pagination
}

export interface UserView {
  id: number
  username: string
  nickname: string
  roles: string[]
}

export interface TokenPayload {
  accessToken: string
  refreshToken: string
  expiresIn: number
  user: UserView
}

export interface CategoryView {
  id: number
  name: string
  sortOrder: number
  status: string
}

export interface ProductView {
  id: number
  categoryId: number
  name: string
  description: string | null
  coverUrl: string | null
  priceFen: number
  deliveryType: string
  status: string
  availableCount: number
}

export interface InventoryView {
  id: number
  productId: number
  maskedContent: string
  status: string
  orderId: number | null
  remark: string | null
  createdAt: string
}

export interface OrderView {
  id: number
  orderNo: string
  userId: number
  amountFen: number
  payStatus: string
  deliveryStatus: string
  aftersaleStatus: string
  inventoryId: number | null
  productId: number
  productName: string
  expireAt: string | null
  paidAt: string | null
  createdAt: string
}

export interface PaymentView {
  id: number
  paymentNo: string
  orderId: number
  channel: string
  amountFen: number
  status: string
  paymentHtml?: string | null
}

export interface PayChannelView {
  alipayEnabled: boolean
  walletEnabled: boolean
  sandboxEnabled: boolean
}

export interface DeliveryView {
  id: number
  orderId: number
  inventoryId: number
  orderNo: string
  productName: string
  status: string
  content: string
  remark: string | null
  deliveredAt: string
}

export interface NodeSubscriptionView {
  id: number
  productId: number
  clientName: string
  trafficBytes: number
  deviceLimit: number
  region: string
  expiresAt: string
  subscriptionUrl: string
  clashConfig: string
  status: string
  usedBytes?: number | null
  uploadBytes?: number | null
  downloadBytes?: number | null
}

export interface AdminNodeSubscriptionView {
  id: number
  userId: number
  productId: number
  username: string
  clientName: string
  region: string
  expiresAt: string
  subscriptionUrl: string
  status: string
}

export interface NodeProvisionJobView {
  id: number
  orderId: number
  userId: number
  productId: number
  action: string
  status: string
  attempts: number
  nextRunAt: string
  lastError: string
  updatedAt: string
}

export interface WalletView {
  userId: number
  balanceFen: number
}

export interface AnnouncementView {
  id: number
  title: string
  body: string
  status: string
  publishedAt: string | null
  createdAt: string
}

export interface AfterSaleView {
  id: number
  orderId: number
  userId: number
  orderNo: string
  productName: string
  reason: string
  status: string
  adminReply: string | null
  createdAt: string
}

export interface AdminUserView {
  id: number
  username: string
  nickname: string
  status: string
  roles: string[]
  createdAt: string
}

export interface InventoryStatsView {
  available: number
  locked: number
  sold: number
  invalid: number
}

export interface AdminOverviewView {
  userCount: number
  productOnSaleCount: number
  availableInventoryCount: number
  pendingOrderCount: number
  paidOrderCount: number
  openAfterSaleCount: number
  enabledAnnouncementCount: number
}

export interface GenerationModelView {
  id: number
  providerId: number
  providerName: string
  code: string
  name: string
  mediaType: string
  status: string
  priceFen: number
  maxPromptLength: number
  scope?: 'GLOBAL' | 'USER'
  ownerUserId?: number | null
  adapterCode?: GenerationAdapterCode | null
  sub2Platform?: 'openai' | 'grok' | null
}

export type GenerationAuthType = 'NONE' | 'BEARER' | 'HEADER' | 'QUERY'
export type GenerationAdapterCode = 'GENERIC_HTTP' | 'SUB2API_MEDIA'
export type GenerationMediaType = 'IMAGE' | 'VIDEO'

export interface GenerationProviderView {
  id: number
  code: string
  name: string
  adapterCode: GenerationAdapterCode
  status: 'ENABLED' | 'DISABLED'
  baseUrl: string
  authType: GenerationAuthType
  authHeaderName: string | null
  authQueryName: string | null
  credentialEnvName: string | null
  credentialConfigured: boolean
  submitPath: string
  submitMethod: 'GET' | 'POST' | 'PUT' | 'PATCH'
  queryPath: string | null
  queryMethod: 'GET' | 'POST' | 'PUT' | 'PATCH' | null
  cancelPath: string | null
  cancelMethod: 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE' | null
  executionMode: 'SYNC' | 'ASYNC'
  timeoutMs: number
  sub2Platform: 'openai' | 'grok' | null
}

export interface GenerationProviderWritePayload {
  code: string
  name: string
  adapterCode: GenerationAdapterCode
  status: 'ENABLED' | 'DISABLED'
  baseUrl: string
  authType: GenerationAuthType
  authHeaderName?: string
  authQueryName?: string
  credentialEnvName?: string
  apiKey?: string
  submitPath: string
  submitMethod: 'GET' | 'POST' | 'PUT' | 'PATCH'
  queryPath?: string
  queryMethod?: 'GET' | 'POST' | 'PUT' | 'PATCH'
  cancelPath?: string
  cancelMethod?: 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE'
  executionMode: 'SYNC' | 'ASYNC'
  requestTemplateJson?: string
  responseMappingJson?: string
  extraConfigJson?: string
  timeoutMs?: number
}

export interface UserGenerationProviderView {
  id: number
  name: string
  adapterCode: GenerationAdapterCode
  sub2Platform: 'openai' | 'grok' | null
  baseUrl: string
  authType: GenerationAuthType
  authHeaderName: string | null
  authQueryName: string | null
  credentialConfigured: boolean
  updatedAt?: string | null
}

export interface UserGenerationProviderWritePayload {
  name: string
  adapterCode: GenerationAdapterCode
  platform?: 'openai' | 'grok'
  baseUrl: string
  authType: GenerationAuthType
  authHeaderName?: string
  authQueryName?: string
  apiKey?: string
}

export interface GenerationModelWritePayload {
  providerId: number
  code: string
  name: string
  mediaType: GenerationMediaType
  status: 'ENABLED' | 'DISABLED'
  priceFen: number
  maxPromptLength?: number
  defaultParamsJson?: string
  extraConfigJson?: string
}

export interface GenerationDiscoveredModel {
  code: string
  mediaType: GenerationMediaType | 'UNKNOWN'
  displayName?: string | null
}

export interface UserGenerationModelView extends GenerationModelView {
  scope: 'USER'
}

export interface GenerationAssetView {
  id: number
  mediaType: string
  url: string
  mimeType: string | null
  width: number | null
  height: number | null
  durationMs: number | null
  createdAt: string
}

export interface GenerationTaskView {
  id: number
  taskNo: string
  modelId: number
  modelName: string
  mediaType: string
  status: string
  prompt: string
  negativePrompt: string | null
  quotedPriceFen: number
  settlementStatus: string
  errorCode: string | null
  errorMessage: string | null
  assets: GenerationAssetView[]
  createdAt: string
  updatedAt: string
  finishedAt: string | null
  paramsJson?: string | null
}

export interface UploadedReferenceImageView {
  url: string
  mimeType: string
}
