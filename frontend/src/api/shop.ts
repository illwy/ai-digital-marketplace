import { http, newIdempotencyKey } from './http'
import type {
  AfterSaleView,
  AnnouncementView,
  CategoryView,
  DataResponse,
  DeliveryView,
  ListResponse,
  OrderView,
  PayChannelView,
  PaymentView,
  ProductView,
  NodeSubscriptionView,
  WalletView,
} from '../types/api'

export function fetchCategories() {
  return http.get<DataResponse<CategoryView[]>>('/categories')
}

export function fetchProducts(params: { categoryId?: number; page?: number; pageSize?: number }) {
  return http.get<ListResponse<ProductView>>('/products', { params })
}

export function fetchProduct(id: number) {
  return http.get<DataResponse<ProductView>>(`/products/${id}`)
}

export function fetchAnnouncements() {
  return http.get<DataResponse<AnnouncementView[]>>('/announcements')
}

export function createOrder(productId: number) {
  return http.post<DataResponse<OrderView>>(
    '/orders',
    { productId },
    { headers: { 'Idempotency-Key': newIdempotencyKey() } },
  )
}

export function fetchOrders(page = 1) {
  return http.get<ListResponse<OrderView>>('/orders', { params: { page, pageSize: 20 } })
}

export function fetchOrder(id: number) {
  return http.get<DataResponse<OrderView>>(`/orders/${id}`)
}

export function cancelOrder(id: number) {
  return http.post<DataResponse<OrderView>>(`/orders/${id}/cancel`)
}

export function payOrder(id: number, channel: 'WALLET' | 'SANDBOX' | 'ALIPAY') {
  return http.post<DataResponse<PaymentView>>(
    `/orders/${id}/payments`,
    { channel },
    { headers: { 'Idempotency-Key': newIdempotencyKey() } },
  )
}

export function fetchPayChannels() {
  return http.get<DataResponse<PayChannelView>>('/payments/channels')
}

export function syncAlipayPayment(orderId: number) {
  return http.post<DataResponse<PaymentView>>(`/orders/${orderId}/payments/sync`)
}

export function submitAlipayForm(paymentHtml: string, target = 'alipayCashier'): void {
  if (!paymentHtml.trim()) {
    throw new Error('支付宝未返回有效支付表单')
  }
  const container = document.createElement('div')
  const parsed = new DOMParser().parseFromString(paymentHtml, 'text/html')
  parsed.querySelectorAll('script, iframe, object, embed').forEach((node) => node.remove())
  const form = parsed.querySelector('form')
  if (!form) {
    throw new Error('支付宝未返回有效支付表单')
  }
  const action = new URL(form.getAttribute('action') || '', window.location.origin)
  const allowedHosts = new Set(['openapi.alipay.com', 'openapi-sandbox.dl.alipaydev.com'])
  if (action.protocol !== 'https:' || !allowedHosts.has(action.hostname)) {
    throw new Error('支付宝支付地址不受信任')
  }
  form.setAttribute('target', target)
  container.appendChild(form)
  container.style.display = 'none'
  document.body.appendChild(container)
  form.submit()
  window.setTimeout(() => container.remove(), 2000)
}

export function fetchDeliveries(params: { orderId?: number; page?: number } = {}) {
  return http.get<ListResponse<DeliveryView>>('/deliveries', { params: { pageSize: 20, page: 1, ...params } })
}

export function fetchNodeSubscriptions() {
  return http.get<DataResponse<NodeSubscriptionView[]>>('/node-subscriptions')
}

export function fetchNodeSubscription(id: number) {
  return http.get<DataResponse<NodeSubscriptionView>>(`/node-subscriptions/${id}`)
}

export function renewNodeSubscription(id: number) {
  return http.post<DataResponse<OrderView>>(
    `/node-subscriptions/${id}/renew`,
    {},
    { headers: { 'Idempotency-Key': newIdempotencyKey() } },
  )
}

export function fetchDelivery(id: number) {
  return http.get<DataResponse<DeliveryView>>(`/deliveries/${id}`)
}

export function fetchWallet() {
  return http.get<DataResponse<WalletView>>('/wallet')
}

export function sandboxTopup(amountFen: number) {
  return http.post<DataResponse<WalletView>>('/wallet/sandbox-credits', { amountFen })
}

export function createAfterSale(orderId: number, reason: string) {
  return http.post<DataResponse<AfterSaleView>>('/after-sale-tickets', { orderId, reason })
}

export function fetchAfterSales(page = 1) {
  return http.get<ListResponse<AfterSaleView>>('/after-sale-tickets', { params: { page, pageSize: 20 } })
}
