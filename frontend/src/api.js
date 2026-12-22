import axios from 'axios'
import { getAccessToken } from './auth/session'

// Single shared Axios client. Requests use relative URLs (e.g. /api/...), so the
// Vite dev proxy forwards them to the backend and no backend URL is hardcoded.
const api = axios.create({ timeout: 15000 })

// Error that always carries a readable message (see getErrorMessage).
// `code` is the backend's machine-readable error code (for example RATE_LIMITED) and `retryAfter` is the
// Retry-After header in whole seconds. Each is null when absent. Nothing else from the request or the
// response (headers, body, request config, tokens) is kept on the error.
export class ApiError extends Error {
  constructor(message, status, code = null, retryAfter = null) {
    super(message)
    this.name = 'ApiError'
    this.status = status
    this.code = code
    this.retryAfter = retryAfter
  }
}

let unauthorizedHandler = null

// The store registers a callback here, so this module never imports the store.
export function setUnauthorizedHandler(handler) {
  unauthorizedHandler = handler
}

const FALLBACK_BY_STATUS = {
  400: 'The request was not valid. Please check your input.',
  401: 'You are not signed in.',
  403: 'You do not have permission to do that.',
  404: 'The requested item was not found.',
  409: 'This conflicts with existing data.',
  500: 'The server ran into a problem. Please try again.',
}

function fromBody(data) {
  if (typeof data === 'string') {
    const text = data.trim()
    // Ignore HTML error pages and absurdly long bodies.
    return text && !text.startsWith('<') && text.length <= 300 ? text : ''
  }
  if (data && typeof data === 'object') {
    if (typeof data.message === 'string' && data.message.trim()) return data.message.trim()
    if (typeof data.error === 'string' && data.error.trim()) return data.error.trim()
    if (typeof data.detail === 'string' && data.detail.trim()) return data.detail.trim()
    if (Array.isArray(data.errors)) {
      const messages = data.errors
        .map(item => (typeof item === 'string' ? item : item?.defaultMessage || item?.message))
        .filter(Boolean)
      if (messages.length) return messages.join(' ')
    }
  }
  return ''
}

// Turns any Axios error into a readable message. Handles raw-string and JSON bodies.
export function getErrorMessage(error) {
  if (error instanceof ApiError) return error.message
  if (error?.response) {
    return fromBody(error.response.data)
      || FALLBACK_BY_STATUS[error.response.status]
      || 'Something went wrong. Please try again.'
  }
  if (error?.code === 'ECONNABORTED') return 'The request timed out. Please try again.'
  if (error?.request) return 'Cannot reach the server. Check your connection and try again.'
  return error?.message || 'Something went wrong. Please try again.'
}

// Reads the backend's error code (a short UPPER_SNAKE_CASE string) from the response body, or null.
function getErrorCode(error) {
  const code = error?.response?.data?.code
  return typeof code === 'string' && /^[A-Z][A-Z0-9_]{0,63}$/.test(code) ? code : null
}

// Reads the Retry-After header as a positive whole number of seconds, or null.
// Only the delay-seconds form is accepted (that is what the backend sends); anything else is ignored.
function getRetryAfter(error) {
  const value = error?.response?.headers?.['retry-after']
  if (typeof value !== 'string' && typeof value !== 'number') return null
  const text = String(value).trim()
  if (!/^\d+$/.test(text)) return null
  const seconds = Number(text)
  return Number.isSafeInteger(seconds) && seconds > 0 ? seconds : null
}

api.interceptors.request.use(config => {
  // Endpoints flagged skipAuth (login, register) never get a token attached.
  const token = config.skipAuth ? null : getAccessToken()
  if (token) config.headers.Authorization = `Bearer ${token}`
  return config
})

api.interceptors.response.use(
  response => response,
  error => {
    const status = error.response?.status
    // A 401 on a request that carried a token means the session is no longer valid.
    const hadToken = Boolean(error.config?.headers?.Authorization)
    if (status === 401 && hadToken && !error.config?.skipAuth && unauthorizedHandler) {
      unauthorizedHandler()
    }
    // Rethrow a clean error so no request config (which may hold a password) travels with it.
    return Promise.reject(new ApiError(getErrorMessage(error), status, getErrorCode(error), getRetryAfter(error)))
  },
)

export default api

// Kept for existing callers (OrganizationsPage): request(path, { method, headers, body }).
export async function request(path, options = {}) {
  const response = await api({
    url: path,
    method: options.method || 'GET',
    headers: options.headers,
    data: options.body,
  })
  return response.data
}
