/// <reference types="vite/client" />

interface ImportMetaEnv {
  /** 接口前缀，默认 /api/v1，由 Nginx / Vite 代理转发到网关 */
  readonly VITE_API_BASE?: string
  /** 开发代理目标，例如 http://localhost:8088 */
  readonly VITE_PROXY_TARGET?: string
}

interface ImportMeta {
  readonly env: ImportMetaEnv
}
