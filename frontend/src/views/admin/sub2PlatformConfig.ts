export type Sub2Platform = 'openai' | 'grok'

function parseObject(raw: string): Record<string, unknown> {
  if (!raw.trim()) return {}
  const parsed = JSON.parse(raw) as unknown
  if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
    throw new Error('额外配置必须是 JSON 对象')
  }
  return { ...(parsed as Record<string, unknown>) }
}

/** Send only the user's edits; the server merges them with stored private config. */
export function mergeSub2Platform(typed: string, platform: Sub2Platform): string {
  const merged = parseObject(typed)
  merged.platform = platform
  return JSON.stringify(merged)
}
