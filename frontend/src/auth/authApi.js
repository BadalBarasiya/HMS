import api from '../api'

// skipAuth: these public endpoints never receive a token, and a 401 from them
// (wrong credentials) must not be treated as an expired session.

export async function loginRequest({ email, password }) {
  const response = await api.post('/api/auth/login', { email, password }, { skipAuth: true })
  return response.data // { accessToken, tokenType, expiresIn }
}

export async function registerRequest({ name, email, password }) {
  const response = await api.post('/api/auth/register', { name, email, password }, { skipAuth: true })
  return response.data // { id, name, email } (no token)
}

// The signed-in user's own account details. Authenticated: the token identifies the user.
export async function getCurrentUserRequest() {
  const response = await api.get('/api/auth/me')
  return response.data // { id, name, email, emailVerified }
}

// Public: the verification token in the body is the proof, so no session token is sent (and a 401 can never
// end a session). The token is only passed through here: it is never logged or stored.
export async function verifyEmailRequest(token) {
  const response = await api.post('/api/auth/verify-email', { token }, { skipAuth: true })
  return response.status // 204 on success; failures reject with an ApiError (400 INVALID_VERIFICATION_TOKEN)
}

// Authenticated: sends a new link to the signed-in user's own address. No body: no email or token is sent.
export async function resendVerificationRequest() {
  const response = await api.post('/api/auth/resend-verification')
  return response.status // 202 on success; failures reject with an ApiError (409, 429, 503)
}
